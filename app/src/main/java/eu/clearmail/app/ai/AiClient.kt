package eu.clearmail.app.ai

import java.io.IOException
import java.io.InterruptedIOException
import java.time.Duration
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MAX_BYTES = 2 * 1024 * 1024L
private const val CLAUDE_VERSION = "2026-10-21"

/** The most a model of Claude may write, its thinking included. Claude wants a number. */
private const val CLAUDE_MAX_TOKENS = 16_000

private val json = "application/json".toMediaType()
private val otherUses = listOf("audio", "realtime", "image", "transcribe", "tts", "search")
private val cutReasons = setOf("max_tokens", "model_context_window_exceeded", "length", "model_length")
private val refusedReasons = setOf("refusal", "content_filter")
private val creditCodes = setOf(
    "insufficient_quota", "credit_balance_exhausted",
    "organization_spend_limit_exceeded", "project_spend_limit_exceeded", "api_key_spend_limit_exceeded", "organization_usage_limit_exceeded",
    "enforced_spend_limit_reached", "contract_spend_limit_reached",
)
private val modelCodes = setOf("model_not_found", "invalid_model")
private val lengthCodes = setOf("context_length_exceeded", "invalid_request_prompt_too_long")

private sealed interface Reply {
    class Json(val content: JSONObject) : Reply
    class Failed(val problem: AiProblem) : Reply
}

/** What a provider writes about an error is never passed on: it can contain parts of the key. */
class HttpAiClient(client: OkHttpClient, timeoutMillis: Long = 120_000) : AiClient {
    private val client = client.newBuilder()
        // The key and the text go to the address the user has agreed to and nowhere else.
        .followRedirects(false)
        .followSslRedirects(false)
        // Every request costs the user money.
        .retryOnConnectionFailure(false)
        // A model may think for a while before the first byte. Only the time for the whole call counts.
        .readTimeout(Duration.ZERO)
        .callTimeout(Duration.ofMillis(timeoutMillis))
        .build()

    override suspend fun models(server: AiServer): AiModels {
        val path = if (server.provider == AiProvider.CLAUDE) "/models?limit=1000" else "/models"
        return when (val reply = ask(server, path, null)) {
            is Reply.Failed -> AiModels.Failed(reply.problem)
            is Reply.Json -> {
                val data = reply.content.optJSONArray("data") ?: return AiModels.Failed(AiProblem.PROVIDER)
                AiModels.Found(data.objects().filter { it.canWrite(server.provider) }.mapNotNull { it.toModel() }.distinctBy { it.id })
            }
        }
    }

    override suspend fun write(server: AiServer, model: String, prompt: AiPrompt): AiAnswer {
        val claude = server.provider == AiProvider.CLAUDE
        val reply = if (claude) ask(server, "/messages", forClaude(model, prompt)) else ask(server, "/chat/completions", forChat(server.provider, model, prompt))
        return when (reply) {
            is Reply.Failed -> AiAnswer.Failed(reply.problem)
            is Reply.Json -> if (claude) answerOfClaude(reply.content) else answerOfChat(reply.content)
        }
    }

    private suspend fun ask(server: AiServer, path: String, body: JSONObject?): Reply {
        val key = server.key
        // OkHttp would name the key in its exception.
        val sound = if (key == null) server.provider == AiProvider.OWN else key.isNotEmpty() && key.all { it in '!'..'~' }
        if (!sound) return Reply.Failed(AiProblem.KEY)
        val url = (server.baseUrl + path).toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return Reply.Failed(AiProblem.PROVIDER)
        val request = Request.Builder().url(url)
        if (server.provider == AiProvider.CLAUDE) request.header("anthropic-version", CLAUDE_VERSION)
        if (key != null) {
            if (server.provider == AiProvider.CLAUDE) request.header("x-api-key", key) else request.header("Authorization", "Bearer $key")
        }
        if (body != null) request.post(body.toString().toRequestBody(json))
        return client.newCall(request.build()).reply()
    }
}

/** Ends the request when the coroutine is cancelled. */
private suspend fun Call.reply(): Reply = suspendCancellableCoroutine { waiting ->
    waiting.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = waiting.resume(Reply.Failed(problemOf(e)))

        override fun onResponse(call: Call, response: Response) = waiting.resume(
            try {
                response.use(::read)
            } catch (e: IOException) {
                Reply.Failed(problemOf(e))
            },
        )
    })
}

private fun problemOf(e: IOException) = if (e is InterruptedIOException) AiProblem.TIMEOUT else AiProblem.NO_CONNECTION

internal fun jsonOf(text: String): JSONObject? = try {
    JSONObject(text)
} catch (_: JSONException) {
    null
} catch (_: StackOverflowError) {
    null // nested without end
}

private fun read(response: Response): Reply {
    val source = response.body.source()
    val content = if (source.request(MAX_BYTES + 1)) null else jsonOf(source.readUtf8())
    return when {
        !response.isSuccessful -> Reply.Failed(problemOf(response.code, content?.let { it.optJSONObject("error") ?: it }))
        content == null -> Reply.Failed(AiProblem.PROVIDER)
        else -> Reply.Json(content)
    }
}

private fun problemOf(code: Int, error: JSONObject?): AiProblem {
    val names = listOfNotNull(error?.text("type"), error?.text("code"), error?.optJSONObject("details")?.text("error_code"))
    return when {
        code == 402 || names.any { it in creditCodes || it.startsWith("billing_") } -> AiProblem.CREDIT
        names.any { it in modelCodes } -> AiProblem.MODEL
        names.any { it in lengthCodes } -> AiProblem.TOO_LARGE
        code == 401 || code == 403 -> AiProblem.KEY
        code == 429 -> AiProblem.LIMIT
        code == 404 -> AiProblem.MODEL
        code == 413 -> AiProblem.TOO_LARGE
        else -> AiProblem.PROVIDER
    }
}

private fun JSONObject.canWrite(provider: AiProvider): Boolean = when (provider) {
    AiProvider.OPENAI -> text("id").orEmpty().let { id -> id.startsWith("gpt-") && otherUses.none { it in id } }
    AiProvider.MISTRAL -> optJSONObject("capabilities")?.optBoolean("completion_chat") == true
    AiProvider.CLAUDE, AiProvider.OWN -> true
}

private fun JSONObject.toModel(): AiModel? {
    val id = text("id")?.takeIf { it.isNotBlank() } ?: return null
    return AiModel(id, text("display_name")?.takeIf { it.isNotBlank() } ?: id)
}

private fun message(role: String, content: String) = JSONObject().put("role", role).put("content", content)

private fun forClaude(model: String, prompt: AiPrompt) = JSONObject()
    .put("model", model)
    .put("max_tokens", CLAUDE_MAX_TOKENS)
    .put("system", prompt.system)
    .put("messages", JSONArray().put(message("user", prompt.user)))

private fun forChat(provider: AiProvider, model: String, prompt: AiPrompt): JSONObject {
    val openAi = provider == AiProvider.OPENAI
    val body = JSONObject().put("model", model)
        .put("messages", JSONArray().put(message(if (openAi) "developer" else "system", prompt.system)).put(message("user", prompt.user)))
    return if (openAi) body.put("store", false) else body
}

private fun answerOfClaude(content: JSONObject) = answer(content.optJSONArray("content")?.texts(), content.text("stop_reason"), refused = false)

private fun answerOfChat(content: JSONObject): AiAnswer {
    val choice = content.optJSONArray("choices")?.optJSONObject(0)
    val message = choice?.optJSONObject("message")
    val text = message?.text("content") ?: message?.optJSONArray("content")?.texts()
    return answer(text, choice?.text("finish_reason"), refused = !message?.text("refusal").isNullOrEmpty())
}

private fun answer(text: String?, reason: String?, refused: Boolean): AiAnswer = when {
    refused || reason in refusedReasons -> AiAnswer.Failed(AiProblem.REFUSED)
    text.isNullOrBlank() -> AiAnswer.Failed(AiProblem.PROVIDER)
    else -> AiAnswer.Text(text, cut = reason in cutReasons)
}

/** Parts of other types are the thinking of the model. */
private fun JSONArray.texts(): String = objects().filter { it.text("type") == "text" }.mapNotNull { it.text("text") }.joinToString("")

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)

/** Null also for a null in the JSON: Android's optString makes the word "null" of it. */
private fun JSONObject.text(name: String): String? = opt(name) as? String
