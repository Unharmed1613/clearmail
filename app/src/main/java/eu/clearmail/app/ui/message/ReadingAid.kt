package eu.clearmail.app.ui.message

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import eu.clearmail.app.Graph
import eu.clearmail.app.ai.AiAnswer
import eu.clearmail.app.ai.AiChoice
import eu.clearmail.app.ai.AiProblem
import eu.clearmail.app.ai.AiTask
import eu.clearmail.app.ai.MESSAGE_LENGTH
import eu.clearmail.app.ai.Original
import eu.clearmail.app.ai.cleanAnswer
import eu.clearmail.app.ai.readingPrompt
import eu.clearmail.app.compose.shownText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A translation can be longer than the message. */
private const val READING_LENGTH = 60_000

/** What the user sees of a message, for the AI. Null: its text is not on the phone. */
suspend fun Graph.originalOf(messageId: Long): Original? {
    val message = db.messages().get(messageId) ?: return null
    val body = withContext(Dispatchers.IO) { files.read(messageId) } ?: return null
    // Some programs write the address where the name belongs. It is not needed for an answer.
    val name = message.fromName?.takeIf { '@' !in it }
    return Original(message.subject.orEmpty(), name, withContext(Dispatchers.Default) { shownText(body) })
}

/** [partly]: the message or the answer was longer. */
class Reading(val text: String, val partly: Boolean)

/** Summary and translation of the open message. They are kept only until it is closed. */
class ReadingAid(private val graph: Graph, private val messageId: Long, private val scope: CoroutineScope) {
    /** What the user has set up; null: no AI. */
    val choice: StateFlow<AiChoice?> = graph.aiSettings.choice.stateIn(scope, SharingStarted.Eagerly, null)

    /** What is offered. */
    val tasks: StateFlow<Set<AiTask>> = choice.map { it.offered() }.stateIn(scope, SharingStarted.Eagerly, emptySet())
    private fun AiChoice?.offered() = this?.tasks.orEmpty() intersect setOf(AiTask.SUMMARIZE, AiTask.TRANSLATE)

    /** The sheet that is open. */
    var task by mutableStateOf<AiTask?>(null)
        private set
    var language by mutableStateOf("")
        private set
    var result by mutableStateOf<Reading?>(null)
        private set
    var asking by mutableStateOf(false)
        private set
    var problem by mutableStateOf<AiProblem?>(null)
        private set

    private val results = mutableMapOf<Pair<AiTask, String>, Reading>()
    private var request: Job? = null

    /** [language]: a tag of [languages][eu.clearmail.app.ai.languages]. Nothing is sent yet. */
    fun open(task: AiTask, language: String) {
        cancel()
        this.task = task
        this.language = language
        problem = null
        result = results[task to language]
    }

    /** With this the user also agrees to what the sheet says about the provider. */
    fun ask() {
        val task = task ?: return
        val language = language
        val choice = choice.value?.takeIf { task in it.tasks } ?: return
        if (asking || result != null) return
        asking = true
        problem = null
        request = scope.launch {
            when (val answer = send(task, language, choice)) {
                null -> Unit
                is AiAnswer.Failed -> problem = answer.problem
                is AiAnswer.Text -> {
                    val text = cleanAnswer(answer.text, READING_LENGTH)
                    if (text.isEmpty()) problem = AiProblem.PROVIDER else {
                        result = Reading(text, partly || answer.cut).also { results[task to language] = it }
                    }
                }
            }
            asking = false
        }
    }

    private var partly = false

    /** Null: the sheet no longer says what would be sent, so nothing was. */
    private suspend fun send(task: AiTask, language: String, choice: AiChoice): AiAnswer? {
        val original = graph.originalOf(messageId) ?: return null
        partly = original.text.length > MESSAGE_LENGTH || graph.db.messages().get(messageId)?.bodyCut == true
        val server = graph.aiSettings.server() ?: return AiAnswer.Failed(AiProblem.KEY)
        if (server.provider != choice.provider || server.baseUrl != choice.baseUrl) return null
        if (!choice.agreed) graph.aiSettings.agree()
        return graph.ai.write(server, choice.model, readingPrompt(original, task, language))
    }

    fun cancel() {
        request?.cancel()
        asking = false
    }

    fun close() {
        cancel()
        task = null
    }
}
