package eu.clearmail.app.ai

import eu.clearmail.app.data.CredentialStore
import eu.clearmail.app.data.Settings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class AiTask { DRAFT, REPLY, CORRECT, REPHRASE, TRANSLATE, SUMMARIZE }

/** [agreed]: the user knows what goes to this address. */
class AiChoice(val provider: AiProvider, val baseUrl: String, val model: String, val tasks: Set<AiTask>, val agreed: Boolean) {
    fun change(model: String = this.model, tasks: Set<AiTask> = this.tasks, agreed: Boolean = this.agreed) = AiChoice(provider, baseUrl, model, tasks, agreed)
}

/** The provider the user has set up, one at a time, and the key for it. */
class AiSettings(private val settings: Settings, private val credentials: CredentialStore) {
    private val changing = Mutex()

    /** Null: not set up. */
    val choice: Flow<AiChoice?> = settings.ai

    suspend fun save(server: AiServer, model: String) = changing.withLock {
        val before = settings.ai.first()
        val same = before != null && before.provider == server.provider && before.baseUrl == server.baseUrl
        // In this order a key never stands beside an address it was not entered for, even if the app ends in between.
        settings.setAi(null)
        credentials.putAiKey(server.key.orEmpty())
        settings.setAi(AiChoice(server.provider, server.baseUrl, model, AiTask.entries.toSet(), agreed = same && before.agreed))
    }

    suspend fun setModel(model: String) = change { it.change(model = model) }

    suspend fun setTask(task: AiTask, on: Boolean) = change { it.change(tasks = if (on) it.tasks + task else it.tasks - task) }

    suspend fun agree() = change { it.change(agreed = true) }

    private suspend fun change(how: (AiChoice) -> AiChoice) = changing.withLock {
        settings.ai.first()?.let { settings.setAi(how(it)) }
        Unit
    }

    /** Null: not set up, or the key cannot be read any more. */
    suspend fun server(): AiServer? = changing.withLock {
        val choice = settings.ai.first() ?: return@withLock null
        val key = credentials.aiKey() ?: return@withLock null
        AiServer(choice.provider, choice.baseUrl, key.ifEmpty { null })
    }

    suspend fun remove() = changing.withLock {
        settings.setAi(null)
        credentials.removeAiKey()
    }
}
