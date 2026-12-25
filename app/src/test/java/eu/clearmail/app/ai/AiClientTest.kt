package eu.clearmail.app.ai

import eu.clearmail.app.ai.AiProvider.CLAUDE
import eu.clearmail.app.ai.AiProvider.MISTRAL
import eu.clearmail.app.ai.AiProvider.OPENAI
import eu.clearmail.app.ai.AiProvider.OWN
import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val KEY = "test-key-123"

/** Only ever talks to servers on this computer. */
class AiClientTest {
    private val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val tls = HandshakeCertificates.Builder().heldCertificate(certificate).addTrustedCertificate(certificate.certificate).build()
    private val server = MockWebServer()
    private val other = MockWebServer()
    private val http = OkHttpClient.Builder().sslSocketFactory(tls.sslSocketFactory(), tls.trustManager).build()

    @Before
    fun setUp() {
        for (it in listOf(server, other)) {
            it.useHttps(tls.sslSocketFactory())
            it.start()
        }
    }

    @After
    fun tearDown() {
        server.close()
        other.close()
    }

    private fun at(provider: AiProvider, key: String? = KEY) = AiServer(provider, "https://localhost:${server.port}/v1", key)
    private fun answer(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private fun write(provider: AiProvider, key: String? = KEY, client: AiClient = HttpAiClient(http)): AiAnswer =
        runBlocking { client.write(at(provider, key), "some-model", AiPrompt("Be short", "Say \"hi\"\nplease")) }

    private fun text(provider: AiProvider, body: String): AiAnswer.Text {
        answer(body)
        return write(provider) as AiAnswer.Text
    }

    private fun problem(provider: AiProvider, body: String, code: Int = 200): AiProblem {
        answer(body, code)
        return (write(provider) as AiAnswer.Failed).problem
    }

    private fun models(provider: AiProvider, body: String, key: String? = KEY): List<AiModel> {
        answer(body)
        return (runBlocking { HttpAiClient(http).models(at(provider, key)) } as AiModels.Found).models
    }

    private fun request(): RecordedRequest = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS)) { "No request" }

    private fun assertBody(expected: String, request: RecordedRequest) {
        assertTrue(request.headers["Content-Type"]!!.startsWith("application/json"))
        assertEquals(plain(JSONObject(expected)), plain(JSONObject(request.body!!.utf8())))
    }

    /** JSON as lists and maps, which can be compared. */
    private fun plain(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { plain(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { plain(value.get(it)) }
        else -> value
    }

    // The address of the user's own server

    @Test
    fun anAddressIsCompleted() {
        assertEquals("https://ki.example.org/v1", ownServer("https://ki.example.org/v1/"))
        assertEquals("https://ki.example.org/v1", ownServer(" ki.example.org/v1 "))
        assertEquals("https://ki.example.org:8443", ownServer("ki.example.org:8443"))
    }

    @Test
    fun anUnsafeAddressIsRefused() {
        val wrong = listOf(
            "", " ", "http://ki.example.org/v1", "ftp://ki.example.org", "https://a:b@ki.example.org", "a:b@ki.example.org",
            "https://ki.example.org/v1?key=1", "https://ki.example.org/v1#x", "https://", "ki example org",
        )
        for (input in wrong) assertNull(input, ownServer(input))
    }

    // Requests

    @Test
    fun claudeIsAskedAsItsDocumentationSays() {
        text(CLAUDE, claude("Hello"))
        val request = request()
        assertEquals("POST", request.method)
        assertEquals("/v1/messages", request.url.encodedPath)
        assertEquals(KEY, request.headers["x-api-key"])
        assertEquals("2026-10-21", request.headers["anthropic-version"])
        assertNull(request.headers["Authorization"])
        assertBody(
            """{"model":"some-model","max_tokens":16000,"system":"Be short","messages":[{"role":"user","content":"Say \"hi\"\nplease"}]}""",
            request,
        )
    }

    @Test
    fun openAiIsAskedAsItsDocumentationSays() {
        text(OPENAI, chat("Hello"))
        val request = request()
        assertEquals("POST", request.method)
        assertEquals("/v1/chat/completions", request.url.encodedPath)
        assertEquals("Bearer $KEY", request.headers["Authorization"])
        assertNull(request.headers["x-api-key"])
        assertBody(
            """{"model":"some-model","store":false,
               "messages":[{"role":"developer","content":"Be short"},{"role":"user","content":"Say \"hi\"\nplease"}]}""",
            request,
        )
    }

    @Test
    fun mistralAndTheOwnServerAreAskedAlike() {
        for (provider in listOf(MISTRAL, OWN)) {
            text(provider, chat("Hello"))
            val request = request()
            assertEquals("/v1/chat/completions", request.url.encodedPath)
            assertEquals("Bearer $KEY", request.headers["Authorization"])
            assertBody(
                """{"model":"some-model","messages":[{"role":"system","content":"Be short"},{"role":"user","content":"Say \"hi\"\nplease"}]}""",
                request,
            )
        }
    }

    @Test
    fun theOwnServerWorksWithoutAKey() {
        answer(chat("Hello"))
        assertEquals("Hello", (write(OWN, key = null) as AiAnswer.Text).text)
        assertNull(request().headers["Authorization"])
    }

    // Models

    @Test
    fun modelsOfClaudeHaveNames() {
        val found = models(CLAUDE, """{"data":[{"id":"claude-a","display_name":"Claude A"},{"id":"claude-b"}],"has_more":false}""")
        assertEquals(listOf("claude-a" to "Claude A", "claude-b" to "claude-b"), found.map { it.id to it.name })
        val request = request()
        assertEquals("GET", request.method)
        assertEquals("/v1/models?limit=1000", request.url.encodedPath + "?" + request.url.encodedQuery)
        assertEquals(KEY, request.headers["x-api-key"])
        assertEquals("2026-10-21", request.headers["anthropic-version"])
    }

    @Test
    fun modelsOfOpenAiThatCannotWriteAreLeftOut() {
        val ids = listOf(
            "gpt-6.2-sol", "gpt-audio-1.5", "gpt-realtime", "gpt-image-2", "gpt-5-transcribe", "gpt-5-mini-tts", "gpt-5-search-api",
            "text-embedding-3-small", "gpt-6-luna",
        )
        val found = models(OPENAI, ids.joinToString(",", """{"data":[""", "]}") { """{"id":"$it"}""" })
        assertEquals(listOf("gpt-6.2-sol", "gpt-6-luna"), found.map { it.id })
        val request = request()
        assertEquals("/v1/models", request.url.encodedPath)
        assertNull(request.url.encodedQuery)
    }

    @Test
    fun modelsOfMistralThatCannotWriteAreLeftOut() {
        val found = models(
            MISTRAL,
            """{"data":[{"id":"mistral-medium-latest","name":null,"capabilities":{"completion_chat":true}},
               {"id":"mistral-embed","capabilities":{"completion_chat":false}},{"id":"mistral-ocr"},
               {"id":"mistral-medium-latest","capabilities":{"completion_chat":true}}]}""",
        )
        assertEquals(listOf("mistral-medium-latest" to "mistral-medium-latest"), found.map { it.id to it.name })
    }

    @Test
    fun allModelsOfTheOwnServerAreShown() {
        assertEquals(listOf("llama", "text-embed"), models(OWN, """{"data":[{"id":"llama"},{"id":"text-embed"}]}""", key = null).map { it.id })
        answer("""{"models":[]}""")
        assertEquals(AiProblem.PROVIDER, (runBlocking { HttpAiClient(http).models(at(OWN)) } as AiModels.Failed).problem)
    }

    // Answers

    @Test
    fun onlyTheTextOfClaudeCounts() {
        val answer = text(
            CLAUDE,
            """{"content":[{"type":"thinking","thinking":"secret"},{"type":"text","text":"Hello "},{"type":"text","text":"you"}],"stop_reason":"end_turn"}""",
        )
        assertEquals("Hello you", answer.text)
        assertFalse(answer.cut)
    }

    @Test
    fun textInPartsIsPutTogether() {
        val parts = """[{"type":"thinking","thinking":[{"type":"text","text":"secret"}]},{"type":"text","text":"Hello "},{"type":"text","text":"you"}]"""
        for (provider in listOf(MISTRAL, OWN)) {
            assertEquals("Hello you", text(provider, """{"choices":[{"message":{"content":$parts},"finish_reason":"stop"}]}""").text)
        }
    }

    @Test
    fun aCutAnswerIsMarked() {
        assertTrue(text(CLAUDE, claude("Hel", "max_tokens")).cut)
        assertTrue(text(OPENAI, chat("Hel", "length")).cut)
        assertTrue(text(MISTRAL, chat("Hel", "length")).cut)
        assertTrue(text(MISTRAL, chat("Hel", "model_length")).cut)
        assertFalse(text(OPENAI, chat("Hello")).cut)
    }

    @Test
    fun aRefusalIsNotAnAnswer() {
        assertEquals(AiProblem.REFUSED, problem(CLAUDE, """{"content":[],"stop_reason":"refusal"}"""))
        assertEquals(AiProblem.REFUSED, problem(CLAUDE, claude("I beg", "refusal")))
        assertEquals(AiProblem.REFUSED, problem(OPENAI, """{"choices":[{"message":{"content":null,"refusal":"No"},"finish_reason":"stop"}]}"""))
        assertEquals(AiProblem.REFUSED, problem(OPENAI, chat("I beg", "content_filter")))
        assertEquals(AiProblem.REFUSED, problem(MISTRAL, chat("I beg", "content_filter")))
        assertEquals("Hello", text(OPENAI, """{"choices":[{"message":{"content":"Hello","refusal":null},"finish_reason":"stop"}]}""").text)
    }

    // Problems

    @Test
    fun problemsHaveAName() {
        assertEquals(AiProblem.KEY, problem(CLAUDE, """{"error":{"type":"authentication_error"}}""", 401))
        assertEquals(AiProblem.KEY, problem(OPENAI, "", 403))
        assertEquals(AiProblem.CREDIT, problem(CLAUDE, """{"error":{"type":"billing_error"}}""", 402))
        assertEquals(AiProblem.CREDIT, problem(CLAUDE, """{"error":{"type":"billing_error"}}""", 400))
        assertEquals(AiProblem.CREDIT, problem(OPENAI, """{"error":{"code":"insufficient_quota"}}""", 429))
        assertEquals(AiProblem.CREDIT, problem(OPENAI, """{"error":{"type":"insufficient_quota","code":"credit_balance_exhausted"}}""", 429))
        assertEquals(
            AiProblem.CREDIT,
            problem(CLAUDE, """{"error":{"type":"rate_limit_error","details":{"error_code":"enforced_spend_limit_reached"}}}""", 429),
        )
        assertEquals(AiProblem.LIMIT, problem(CLAUDE, """{"error":{"type":"rate_limit_error"}}""", 429))
        assertEquals(AiProblem.LIMIT, problem(MISTRAL, "slow down", 429))
        assertEquals(AiProblem.MODEL, problem(OPENAI, """{"error":{"code":"model_not_found"}}""", 404))
        assertEquals(AiProblem.TOO_LARGE, problem(CLAUDE, """{"error":{"type":"request_too_large"}}""", 413))
        assertEquals(AiProblem.MODEL, problem(OPENAI, """{"error":{"code":"model_not_found"}}""", 400))
        assertEquals(AiProblem.TOO_LARGE, problem(OPENAI, """{"error":{"code":"context_length_exceeded"}}""", 400))
        for (code in listOf(302, 400, 422, 500, 529)) assertEquals(AiProblem.PROVIDER, problem(CLAUDE, "{}", code))
    }

    /** Mistral names a problem without "error" around it (error glossary of its documentation, 25.12.2026). */
    @Test
    fun theProblemsOfMistralHaveAName() {
        fun mistral(type: String, code: Int) = problem(MISTRAL, """{"object":"error","message":"m","type":"$type","param":null,"code":"1"}""", code)
        assertEquals(AiProblem.MODEL, mistral("invalid_model", 400))
        assertEquals(AiProblem.TOO_LARGE, mistral("invalid_request_prompt_too_long", 400))
        assertEquals(AiProblem.CREDIT, mistral("billing_wallet_depleted", 402))
        assertEquals(AiProblem.CREDIT, mistral("billing_spend_check_denied", 403))
        assertEquals(AiProblem.LIMIT, mistral("rate_limited", 429))
        assertEquals(AiProblem.KEY, problem(MISTRAL, """{"detail":"Invalid API Key"}""", 401))
        assertEquals(AiProblem.PROVIDER, problem(MISTRAL, """{"detail":[{"msg":"m"}]}""", 422))
    }

    @Test
    fun anAnswerThatMakesNoSenseIsAProblemOfTheProvider() {
        for (body in listOf("", "<html>", "[]", "{}", """{"choices":[]}""", chat("  "), """{"choices":[{"message":{"content":null}}]}""")) {
            assertEquals(body, AiProblem.PROVIDER, problem(OPENAI, body))
        }
        assertEquals(AiProblem.PROVIDER, problem(CLAUDE, """{"content":[],"stop_reason":"max_tokens"}"""))
        assertEquals(AiProblem.PROVIDER, problem(OPENAI, chat("a".repeat(2 * 1024 * 1024))))
    }

    @Test
    fun aSlowAnswerEnds() {
        server.enqueue(MockResponse.Builder().body(chat("Hello")).headersDelay(5, TimeUnit.SECONDS).build())
        assertEquals(AiProblem.TIMEOUT, (write(OPENAI, client = HttpAiClient(http, timeoutMillis = 300)) as AiAnswer.Failed).problem)
    }

    /** OkHttp alone would give up after 10 seconds, but a model may think for longer. */
    @Test
    fun anAnswerMayTakeLongerThanTheUsualTimeOfOkHttp() {
        server.enqueue(MockResponse.Builder().body(chat("Hello")).headersDelay(1, TimeUnit.SECONDS).build())
        val hasty = http.newBuilder().readTimeout(300, TimeUnit.MILLISECONDS).build()
        assertEquals("Hello", (write(OPENAI, client = HttpAiClient(hasty)) as AiAnswer.Text).text)
    }

    @Test
    fun noConnectionAndAWrongCertificateAreTheSame() {
        assertEquals(AiProblem.NO_CONNECTION, (write(OPENAI, client = HttpAiClient(OkHttpClient())) as AiAnswer.Failed).problem)
        server.close()
        assertEquals(AiProblem.NO_CONNECTION, (write(OPENAI) as AiAnswer.Failed).problem)
    }

    // Safety

    @Test
    fun aRedirectIsNotFollowed() {
        for (code in listOf(301, 302, 307, 308)) for (provider in AiProvider.entries) {
            server.enqueue(MockResponse.Builder().code(code).addHeader("Location", "https://localhost:${other.port}/v1").build())
            assertEquals(AiProblem.PROVIDER, (write(provider) as AiAnswer.Failed).problem)
        }
        assertEquals(0, other.requestCount)
        assertEquals(16, server.requestCount)
    }

    @Test
    fun nothingIsSentWithoutEncryption() {
        MockWebServer().use { plain ->
            plain.start()
            val answer = runBlocking { HttpAiClient(http).write(AiServer(OWN, "http://localhost:${plain.port}/v1", KEY), "m", AiPrompt("a", "b")) }
            assertEquals(AiProblem.PROVIDER, (answer as AiAnswer.Failed).problem)
            assertEquals(0, plain.requestCount)
        }
    }

    @Test
    fun secretsAreInNoDescription() {
        assertEquals("AiServer(CLAUDE)", at(CLAUDE).toString())
        assertEquals("AiPrompt", AiPrompt("system", "user").toString())
        assertFalse(AiAnswer.Text("secret", false).toString().contains("secret"))
    }

    @Test
    fun aKeyThatIsNoneIsNotSent() {
        for (provider in AiProvider.entries) for (key in listOf("abc\ndef", "abc def", "schlüssel", "")) {
            assertEquals(AiProblem.KEY, (write(provider, key) as AiAnswer.Failed).problem)
        }
        for (provider in listOf(CLAUDE, OPENAI, MISTRAL)) assertEquals(AiProblem.KEY, (write(provider, null) as AiAnswer.Failed).problem)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aRequestIsNotRepeated() {
        answer("", 503)
        answer(chat("Hello"))
        assertEquals(AiProblem.PROVIDER, (write(OPENAI) as AiAnswer.Failed).problem)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun cancellingEndsTheRequest() = runBlocking {
        server.enqueue(MockResponse.Builder().body(chat("Hello")).headersDelay(8, TimeUnit.SECONDS).build())
        val client = OkHttpClient.Builder().sslSocketFactory(tls.sslSocketFactory(), tls.trustManager).build()
        val answer = async(Dispatchers.Default) { HttpAiClient(client).write(at(OPENAI), "m", AiPrompt("a", "b")) }
        assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) })
        assertTrue(measureTimeMillis { answer.cancelAndJoin() } < 1_000)
        val end = System.nanoTime() + 1_000_000_000
        while (client.dispatcher.runningCallsCount() > 0 && System.nanoTime() < end) Thread.sleep(10)
        assertEquals(0, client.dispatcher.runningCallsCount())
    }

    private fun claude(text: String, stop: String = "end_turn") = """{"content":[{"type":"text","text":"$text"}],"stop_reason":"$stop"}"""
    private fun chat(text: String, finish: String = "stop") = """{"choices":[{"message":{"content":"$text"},"finish_reason":"$finish"}]}"""
}
