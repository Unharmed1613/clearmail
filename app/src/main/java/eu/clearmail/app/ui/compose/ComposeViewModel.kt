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
import eu.clearmail.app.compose.Recipients
import eu.clearmail.app.compose.Suggestion
import eu.clearmail.app.compose.Suggestions
import eu.clearmail.app.compose.attachFiles
import eu.clearmail.app.data.IdentityEntity
import eu.clearmail.app.data.OutgoingAttachmentEntity
import eu.clearmail.app.data.OutgoingEntity
import eu.clearmail.app.data.OutgoingKind
import eu.clearmail.app.data.OutgoingState
import eu.clearmail.app.mail.MailAddress
import eu.clearmail.app.sync.SubmitError
import eu.clearmail.app.sync.senderOf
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

private const val SAVE_AFTER = 1_000L

enum class RecipientKind { TO, CC, BCC }

enum class ComposeError { NO_RECIPIENT, INVALID_RECIPIENT, ATTACHMENT_LOADING, ATTACHMENT_MISSING }

enum class FileState { READY, LOADING, FAILED }

class ComposeFile(val attachment: OutgoingAttachmentEntity, val state: FileState)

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
    var sender by mutableStateOf<IdentityEntity?>(null)
        private set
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
        sender = graph.db.senderOf(row)
        stored = content()
        ready = true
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
                sender = graph.db.senderOf(row)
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

    fun send(withoutSubject: Boolean = false) {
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
