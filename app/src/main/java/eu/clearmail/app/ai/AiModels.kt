package eu.clearmail.app.ai

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** [baseUrl] null: the user enters the address. [preferredModel]: chosen first when the provider offers it. */
enum class AiProvider(val baseUrl: String?, val preferredModel: String?) {
    CLAUDE("https://api.anthropic.com/v1", "claude-opus-5-6"),
    OPENAI("https://api.openai.com/v1", "gpt-6.2-sol"),
    MISTRAL("https://api.mistral.ai/v1", "mistral-medium-latest"),
    OWN(null, null),
}

/** [key] null: only a server of the user's own works without one. */
class AiServer(val provider: AiProvider, val baseUrl: String, val key: String?) {
    // Neither the key nor the address may reach a log.
    override fun toString() = "AiServer($provider)"
}

class AiModel(val id: String, val name: String)

class AiPrompt(val system: String, val user: String) {
    // The text of messages may not reach a log.
    override fun toString() = "AiPrompt"
}

/** [INCOMPLETE]: the answer broke off. [TEXT_CHANGED]: the text is no longer the one that was sent. */
enum class AiProblem { NO_CONNECTION, TIMEOUT, KEY, CREDIT, LIMIT, MODEL, TOO_LARGE, REFUSED, PROVIDER, INCOMPLETE, TEXT_CHANGED }

sealed interface AiAnswer {
    /** [cut]: the provider stopped before the end. */
    class Text(val text: String, val cut: Boolean) : AiAnswer
    class Failed(val problem: AiProblem) : AiAnswer
}

sealed interface AiModels {
    class Found(val models: List<AiModel>) : AiModels
    class Failed(val problem: AiProblem) : AiModels
}

interface AiClient {
    suspend fun models(server: AiServer): AiModels
    suspend fun write(server: AiServer, model: String, prompt: AiPrompt): AiAnswer
}

/** The address of the user's own server as the app uses it. Null: not https, no host, or with a user, query or fragment. */
fun ownServer(input: String): String? {
    val address = input.trim()
    val url = (if ("://" in address) address else "https://$address").toHttpUrlOrNull() ?: return null
    val more = url.encodedUsername.isNotEmpty() || url.encodedPassword.isNotEmpty() || url.encodedQuery != null || url.encodedFragment != null
    return if (!url.isHttps || more) null else url.toString().trimEnd('/')
}
