package eu.clearmail.app.ui.compose

import android.content.ContentResolver
import android.net.Uri
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.clearmail.app.Graph
import eu.clearmail.app.ai.AiAnswer
import eu.clearmail.app.ai.AiChoice
import eu.clearmail.app.ai.AiProblem
import eu.clearmail.app.ai.AiPrompt
import eu.clearmail.app.ai.AiTask
import eu.clearmail.app.ai.Original
import eu.clearmail.app.ai.REVISE_LENGTH
import eu.clearmail.app.ai.Revision
import eu.clearmail.app.ai.cleanAnswer
import eu.clearmail.app.ai.promptFor
import eu.clearmail.app.ai.revisePrompt
import eu.clearmail.app.compose.Recipients
import eu.clearmail.app.compose.Suggestion
import eu.clearmail.app.compose.Suggestions
import eu.clearmail.app.compose.announcesAttachment
import eu.clearmail.app.compose.attachFiles
import eu.clearmail.app.compose.ownText
import eu.clearmail.app.compose.shownText
import eu.clearmail.app.data.IdentityEntity
import eu.clearmail.app.data.OutgoingAttachmentEntity
import eu.clearmail.app.data.OutgoingEntity
import eu.clearmail.app.data.OutgoingKind
import eu.clearmail.app.data.OutgoingState
import eu.clearmail.app.data.TEXT_LENGTH
import eu.clearmail.app.mail.MailAddress
import eu.clearmail.app.sync.SubmitError
import eu.clearmail.app.sync.senderOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val SAVE_AFTER = 1_000L

enum class RecipientKind { TO, CC, BCC }

enum class ComposeError { NO_RECIPIENT, INVALID_RECIPIENT, ATTACHMENT_LOADING, ATTACHMENT_MISSING }

enum class FileState { READY, LOADING, FAILED }

class ComposeFile(val attachment: OutgoingAttachmentEntity, val state: FileState)

/** What the AI has done with the text. [SUGGESTED_CUT]: the suggestion is not complete. */
enum class AiResult { SUGGESTED, SUGGESTED_CUT, REVISED }

/** What the AI is to revise, as it stood when the sheet was opened. [marked]: by the user. */
class ToRevise(val at: Int, val text: String, val marked: Boolean)

/** All that is written lies in the database a second later, so nothing but the id has to survive the end of the app. */
@OptIn(FlowPreview::class)
class ComposeViewModel(private val graph: Graph, val id: Long) : ViewModel() {
    private val dao = graph.db.outgoing()
    private val people = mutableStateMapOf<RecipientKind, Recipients>()
    val subject = TextFieldState()
    val text = TextFieldState()

    var ready by mutableStateOf(false)
        private set
    var kind by mutableStateOf(OutgoingKind.NEW)
        private set

    /** It is no longer a draft: sent or deleted meanwhile. */
    var gone by mutableStateOf(false)
        private set
    var sent by mutableStateOf(false)
        private set
    var sending by mutableStateOf(false)
        private set
    var error by mutableStateOf<ComposeError?>(null)
        private set
    var askingForSubject by mutableStateOf(false)
    var askingForAttachment by mutableStateOf(false)
    var sender by mutableStateOf<IdentityEntity?>(null)
        private set

    /** As it stands in the text, if the user has left it there. */
    private var signature = ""
    var suggestions by mutableStateOf<List<Suggestion>>(emptyList())
        private set

    /** The line that is being filled. */
    var active by mutableStateOf<RecipientKind?>(null)
        private set
    var filesFailed by mutableStateOf(0)
        private set
    private var checkingFiles by mutableStateOf(true)

    val identities: StateFlow<List<IdentityEntity>> =
        graph.db.identities().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val files: StateFlow<List<ComposeFile>> = combine(
        dao.observeAttachments(id), graph.draftMaker.copying, snapshotFlow { checkingFiles },
    ) { files, copying, checking ->
        files.map {
            val state = when {
                it.ready -> FileState.READY
                it.id in copying || (checking && it.sourceAttachmentId != null) -> FileState.LOADING
                else -> FileState.FAILED
            }
            ComposeFile(it, state)
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The user does not want contacts among the suggestions. */
    val contactsDeclined: StateFlow<Boolean> =
        graph.settings.contactsDeclined.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** Files are on their way that may not even have a name yet. */
    val attaching: StateFlow<Boolean> = graph.draftMaker.attaching.map { id in it }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** What the user has set up; null: no AI. */
    val ai: StateFlow<AiChoice?> = graph.aiSettings.choice.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The message this answers, as long as its text is on the phone. */
    private var source by mutableStateOf<Long?>(null)

    /** Null: not offered. */
    val aiTask: StateFlow<AiTask?> = combine(ai, snapshotFlow { source }) { choice, source ->
        when {
            choice == null -> null
            source != null && AiTask.REPLY in choice.tasks -> AiTask.REPLY
            AiTask.DRAFT in choice.tasks -> AiTask.DRAFT
            else -> null
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val notes = TextFieldState()
    var askingForSuggestion by mutableStateOf(false)
        private set
    var suggesting by mutableStateOf(false)
        private set
    var aiProblem by mutableStateOf<AiProblem?>(null)
        private set

    /** Something of the AI stands in the text that has not been reported yet. */
    var aiResult by mutableStateOf<AiResult?>(null)
        private set

    /** What the user's own text can be turned into, as far as it is turned on. */
    val revisions: StateFlow<List<Revision>> = ai.map { choice -> Revision.entries.filter { choice != null && it.task in choice.tasks } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The language chosen last for the user's own text. */
    val translateTo: StateFlow<String?> = graph.settings.translateTo.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The sheet for revising is open. */
    var revising by mutableStateOf<ToRevise?>(null)
        private set
    private var inserted: Inserted? = null
    private var suggestion: Job? = null

    private val known = Suggestions(graph.db.suggestions(), graph.contacts)
    private var searching: Job? = null
    private val saving = Mutex()
    private var stored: Content? = null
    private var written = false
    private var finished = false

    private data class Content(val to: String, val cc: String, val bcc: String, val subject: String, val text: String) {
        override fun toString() = "Content"
    }

    private fun content() = Content(
        recipients(RecipientKind.TO).toText(), recipients(RecipientKind.CC).toText(), recipients(RecipientKind.BCC).toText(),
        subject.text.toString(), text.text.toString(),
    )

    init {
        viewModelScope.launch {
            val row = dao.get(id)
            if (row == null || row.state != OutgoingState.DRAFT) {
                finished = true
                gone = true
                return@launch
            }
            graph.drafts.opened(id)
            show(row)
            launch {
                // Another window may have sent or discarded it.
                dao.observeState(id).collect {
                    if (it != OutgoingState.DRAFT && !sending && !finished) {
                        finished = true
                        gone = true
                    }
                }
            }
            launch { snapshotFlow { content() }.drop(1).debounce(SAVE_AFTER).collect { save() } }
            loadFiles()
        }
    }

    private suspend fun show(row: OutgoingEntity) {
        kind = row.kind
        people[RecipientKind.TO] = Recipients.of(row.toList)
        people[RecipientKind.CC] = Recipients.of(row.ccList)
        people[RecipientKind.BCC] = Recipients.of(row.bccList)
        subject.edit { replace(0, length, row.subject) }
        text.edit {
            replace(0, length, row.text)
            selection = TextRange.Zero // the answer goes above the quote
        }
        text.undoState.clearHistory()
        subject.undoState.clearHistory()
        readSender(row)
        source = row.sourceId.takeIf { row.kind == OutgoingKind.REPLY && it != null && original(it) != null }
        stored = content()
        ready = true
    }

    private suspend fun readSender(row: OutgoingEntity) {
        sender = graph.db.senderOf(row)
        signature = graph.db.accounts().get(row.accountId)?.signature.orEmpty().trimEnd()
    }

    fun recipients(kind: RecipientKind) = people[kind] ?: Recipients()

    fun type(kind: RecipientKind, input: String) {
        val now = recipients(kind).typed(input)
        people[kind] = now
        error = null
        active = kind
        search(now.input)
    }

    /** The line has lost the focus or the user has pressed "Next". */
    fun finish(kind: RecipientKind) {
        people[kind] = recipients(kind).finished()
        if (active == kind) stopSearch()
    }

    fun choose(kind: RecipientKind, person: MailAddress) {
        people[kind] = recipients(kind).with(person)
        stopSearch()
    }

    fun remove(kind: RecipientKind, person: MailAddress) {
        people[kind] = recipients(kind).let { it.copy(people = it.people - person) }
    }

    /** Contacts may be read now. */
    fun searchAgain() {
        active?.let { search(recipients(it).input) }
    }

    fun declineContacts() {
        viewModelScope.launch { graph.settings.setContactsDeclined() }
    }

    private fun search(input: String) {
        searching?.cancel()
        val chosen = people.values.flatMap { line -> line.people.map { it.address.lowercase() } }.toSet()
        searching = viewModelScope.launch { suggestions = known.find(input, chosen) }
    }

    private fun stopSearch() {
        searching?.cancel()
        suggestions = emptyList()
        active = null
    }

    fun changeSender(identity: IdentityEntity) {
        viewModelScope.launch {
            save()
            graph.draftMaker.changeSender(id, identity.id)
            saving.withLock {
                val row = dao.get(id) ?: return@withLock
                val before = stored?.text ?: return@withLock
                // Whoever goes on writing in this moment keeps the text and the old signature.
                if (text.text.toString() == before && row.text != before) replaceChanged(before, row.text)
                stored = stored?.copy(text = row.text)
                readSender(row)
            }
        }
    }

    /** Touches only what differs, so that the cursor stays. */
    private fun replaceChanged(old: String, new: String) = text.edit {
        val start = old.commonPrefixWith(new).length
        val same = old.substring(start).commonSuffixWith(new.substring(start)).length
        replace(start, old.length - same, new.substring(start, new.length - same))
    }

    private suspend fun save() = saving.withLock {
        val now = content()
        if (!ready || now == stored) return@withLock
        if (dao.write(id, now.to, now.cc, now.bcc, now.subject, now.text, System.currentTimeMillis()) == 1) {
            stored = now
            written = true
        }
    }

    /** The app goes to the background, where Android may end it. */
    fun saveNow() {
        if (!finished) graph.scope.launch { save() }
    }

    /** Returns whether there is something to come back to. Null: it is being sent, and the window closes with that. */
    fun close(): Boolean? {
        if (sending) return null
        val changed = ready && (written || content() != stored)
        finish(discard = false)
        return changed
    }

    fun discard() = finish(discard = true)

    private fun finish(discard: Boolean) {
        cancelSuggestion()
        if (finished) return
        finished = true
        graph.scope.launch {
            if (discard) return@launch graph.drafts.discard(id)
            save()
            graph.drafts.closed(id, written)
        }
    }

    override fun onCleared() = finish(discard = false)

    fun attach(uris: List<Uri>, resolver: ContentResolver, ownAuthority: String) {
        error = null
        written = true
        val work = graph.draftMaker.attachingTo(id, graph.scope) { graph.draftMaker.attachFiles(id, uris, resolver, ownAuthority) }
        viewModelScope.launch { filesFailed += work.await() }
    }

    fun filesFailedShown() {
        filesFailed = 0
    }

    fun removeFile(file: ComposeFile) {
        error = null
        written = true
        graph.scope.launch { graph.draftMaker.removeAttachment(file.attachment) }
    }

    fun openSuggestion() {
        aiProblem = null
        askingForSuggestion = true
    }

    fun closeSuggestion() {
        cancelSuggestion()
        askingForSuggestion = false
    }

    fun cancelSuggestion() {
        suggestion?.cancel()
        suggesting = false
    }

    private suspend fun original(messageId: Long): Original? {
        val message = graph.db.messages().get(messageId) ?: return null
        val body = withContext(Dispatchers.IO) { graph.files.read(messageId) } ?: return null
        // Some programs write the address where the name belongs. It is not needed for an answer.
        val name = message.fromName?.takeIf { '@' !in it }
        return Original(message.subject.orEmpty(), name, withContext(Dispatchers.Default) { shownText(body) })
    }

    /** With this the user also agrees to what the sheet says about the provider. */
    fun suggest() {
        val task = aiTask.value ?: return
        val choice = ai.value ?: return
        if (task == AiTask.DRAFT && notes.text.isBlank()) return
        work({ ask(task, choice) }) { insert(cleanAnswer(it.text), it.cut) }
    }

    /** One request at a time. [ask] null: nothing was sent. */
    private fun work(ask: suspend () -> AiAnswer?, use: (AiAnswer.Text) -> Unit) {
        if (!ready || suggesting || sending || finished) return
        suggesting = true
        aiProblem = null
        suggestion = viewModelScope.launch {
            when (val answer = ask()) {
                null -> Unit
                is AiAnswer.Failed -> aiProblem = answer.problem
                is AiAnswer.Text -> use(answer)
            }
            suggesting = false
        }
    }

    /** Null: the sheet no longer says what would be sent, so nothing was. */
    private suspend fun ask(task: AiTask, choice: AiChoice): AiAnswer? {
        val original = if (task == AiTask.REPLY) {
            source?.let { original(it) } ?: run {
                source = null // the message was deleted meanwhile
                return null
            }
        } else {
            null
        }
        return send(choice) {
            val signed = signature.isNotEmpty() && "-- \n$signature" in text.text
            promptFor(notes.text.toString(), original, sender?.name.orEmpty(), signed)
        }
    }

    /** Null: the provider is no longer the one the sheet names, so nothing was sent. */
    private suspend fun send(choice: AiChoice, prompt: () -> AiPrompt): AiAnswer? {
        val server = graph.aiSettings.server() ?: return AiAnswer.Failed(AiProblem.KEY)
        if (server.provider != choice.provider || server.baseUrl != choice.baseUrl) return null
        if (!choice.agreed) graph.aiSettings.agree()
        return graph.ai.write(server, choice.model, prompt())
    }

    /** The marked text, else the user's own. */
    private fun toRevise(forwardTitle: String): ToRevise? {
        val all = text.text.toString()
        val marked = text.selection.run { min until max }
        val from = marked.firstOrNull { !all[it].isWhitespace() }
        val range = if (from != null) from..marked.last { !all[it].isWhitespace() } else ownText(all, signature, forwardTitle) ?: return null
        return ToRevise(range.first, all.substring(range), marked = from != null)
    }

    fun canRevise(forwardTitle: String): Boolean = toRevise(forwardTitle) != null

    /** [forwardTitle]: R.string.forward_title. */
    fun openRevision(forwardTitle: String) {
        aiProblem = null
        revising = toRevise(forwardTitle)
    }

    fun closeRevision() {
        cancelSuggestion()
        revising = null
    }

    fun chooseLanguage(tag: String) {
        viewModelScope.launch { graph.settings.setTranslateTo(tag) }
    }

    /** With this the user also agrees to what the sheet says about the provider. [language]: only for [Revision.TRANSLATE]. */
    fun revise(revision: Revision, language: String?) {
        val old = revising ?: return
        val choice = ai.value?.takeIf { revision.task in it.tasks } ?: return
        if (suggesting) return
        if (old.text.length > REVISE_LENGTH) {
            aiProblem = AiProblem.TOO_LARGE
            return
        }
        work({ send(choice) { revisePrompt(old.text, revision, language) } }) { replace(old, cleanAnswer(it.text).trim(), it.cut) }
    }

    /** Only a complete answer takes the place of what the user has written, and only as long as that is still there. */
    private fun replace(old: ToRevise, new: String, cut: Boolean) {
        aiProblem = when {
            cut -> AiProblem.INCOMPLETE
            new.isEmpty() -> AiProblem.PROVIDER
            !text.text.startsWith(old.text, old.at) -> AiProblem.TEXT_CHANGED
            text.text.length - old.text.length + new.length > TEXT_LENGTH -> AiProblem.TOO_LARGE
            else -> null
        }
        if (aiProblem != null) return
        text.edit { replace(old.at, old.at + old.text.length, new) }
        inserted = Inserted(old.at, new, before = old.text)
        aiResult = AiResult.REVISED
        revising = null
    }

    /** What was typed meanwhile stays. */
    private fun insert(suggestion: String, cut: Boolean) {
        val room = TEXT_LENGTH - text.text.length - 3 // for the line breaks around it
        if (suggestion.isEmpty() || room < suggestion.length) {
            aiProblem = if (suggestion.isEmpty()) AiProblem.PROVIDER else AiProblem.TOO_LARGE
            return
        }
        val (_, new) = withSuggestion(text.text.toString(), text.selection.end, suggestion)
        text.edit { replace(new.at, new.at, new.text) }
        inserted = new
        aiResult = if (cut) AiResult.SUGGESTED_CUT else AiResult.SUGGESTED
        askingForSuggestion = false
    }

    fun suggestionReported() {
        aiResult = null
    }

    /** False: the user has changed what the AI wrote, so it stays. */
    fun undoSuggestion(): Boolean {
        val old = inserted ?: return false
        if (withoutSuggestion(text.text.toString(), old) == null) return false
        text.edit { replace(old.at, old.at + old.text.length, old.before) }
        inserted = null
        return true
    }

    fun loadFiles() {
        checkingFiles = true
        viewModelScope.launch {
            try {
                graph.draftMaker.loadFiles(id)
            } finally {
                checkingFiles = false
            }
        }
    }

    /** [forwardTitle]: R.string.forward_title. */
    fun send(forwardTitle: String, withoutSubject: Boolean = false, withoutAttachment: Boolean = false) {
        if (!ready || sending || finished) return
        for (kind in RecipientKind.entries) finish(kind)
        val lines = RecipientKind.entries.map(::recipients)
        error = when {
            lines.any { it.input.isNotBlank() } -> ComposeError.INVALID_RECIPIENT
            lines.all { it.people.isEmpty() } -> ComposeError.NO_RECIPIENT
            id in graph.draftMaker.attaching.value || files.value.any { it.state == FileState.LOADING } -> ComposeError.ATTACHMENT_LOADING
            files.value.any { it.state == FileState.FAILED } -> ComposeError.ATTACHMENT_MISSING
            else -> null
        }
        if (error != null) return
        if (subject.text.isBlank() && !withoutSubject) {
            askingForSubject = true
            return
        }
        if (!withoutAttachment && files.value.isEmpty() && announcesAttachment(subject.text.toString(), text.text.toString(), signature, forwardTitle)) {
            askingForAttachment = true
            return
        }
        cancelSuggestion()
        sending = true
        viewModelScope.launch {
            // Goes on when the screen closes.
            val problem = graph.scope.async {
                save()
                graph.outbox.submit(id).also { if (it == null) graph.drafts.closed(id, changed = true) }
            }.await()
            error = when (problem) {
                SubmitError.NO_RECIPIENT -> ComposeError.NO_RECIPIENT
                SubmitError.INVALID_RECIPIENT -> ComposeError.INVALID_RECIPIENT
                SubmitError.ATTACHMENT_NOT_READY -> ComposeError.ATTACHMENT_LOADING
                SubmitError.NOT_A_DRAFT, null -> null
            }
            when (problem) {
                null -> {
                    finished = true
                    sent = true
                }
                SubmitError.NOT_A_DRAFT -> {
                    finished = true
                    gone = true
                }
                else -> Unit
            }
            sending = false
        }
    }
}
