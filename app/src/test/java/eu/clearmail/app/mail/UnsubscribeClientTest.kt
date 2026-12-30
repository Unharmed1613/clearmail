package eu.clearmail.app.mail

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Only ever talks to a server on this computer. */
class UnsubscribeClientTest {
    private val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val tls = HandshakeCertificates.Builder().heldCertificate(certificate).addTrustedCertificate(certificate.certificate).build()
    private val server = MockWebServer()
    private val http = OkHttpClient.Builder().sslSocketFactory(tls.sslSocketFactory(), tls.trustManager).build()

    @Before
    fun setUp() {
        server.useHttps(tls.sslSocketFactory())
        server.start()
    }

    @After
    fun tearDown() = server.close()

    private fun end(client: OkHttpClient = http): Boolean = runBlocking {
        HttpUnsubscribeClient(client).end(Unsubscribe.Direct("https://localhost:${server.port}/u?id=1&utm_source=x", "localhost"))
    }

    private fun answer(code: Int, vararg headers: Pair<String, String>) =
        server.enqueue(MockResponse.Builder().code(code).apply { for ((name, value) in headers) addHeader(name, value) }.build())

    @Test
    fun oneRequestThatSaysNothingAboutTheUser() {
        for (code in listOf(200, 202, 204)) {
            answer(code, "Set-Cookie" to "id=1")
            assertTrue(code.toString(), end())
            val request = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("POST", request.method)
            assertEquals("/u?id=1&utm_source=x", request.target)
            assertEquals("List-Unsubscribe=One-Click", request.body!!.utf8())
            assertEquals("application/x-www-form-urlencoded", request.headers["Content-Type"])
            for (name in listOf("Cookie", "Authorization", "Referer")) assertNull(name, request.headers[name])
        }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun aRedirectIsNotFollowed() {
        for (code in listOf(301, 302, 303, 307, 308)) {
            answer(code, "Location" to "https://localhost:${server.port}/other")
            assertFalse(end())
        }
        assertEquals(5, server.requestCount)
    }

    @Test
    fun whatIsNotConfirmed() {
        for (code in listOf(404, 500, 503)) {
            answer(code, "Retry-After" to "0")
            assertFalse(end())
        }
        assertEquals(3, server.requestCount)
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        assertFalse(end())
        assertEquals(4, server.requestCount)
    }

    @Test
    fun aCertificateNobodyKnowsIsRefused() {
        answer(200)
        assertFalse(end(OkHttpClient()))
        assertEquals(0, server.requestCount)
    }

    /** The answer is not read, so it cannot keep the phone busy. */
    @Test
    fun aSlowAnswerCounts() {
        server.enqueue(MockResponse.Builder().code(200).body("x".repeat(100_000)).bodyDelay(20, TimeUnit.SECONDS).build())
        assertTrue(end())
    }

    @Test
    fun cancellingEndsTheRequest() = runBlocking {
        server.enqueue(MockResponse.Builder().headersDelay(20, TimeUnit.SECONDS).build())
        val waiting = async(Dispatchers.IO) { HttpUnsubscribeClient(http).end(Unsubscribe.Direct("https://localhost:${server.port}/", "localhost")) }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS)!! }
        waiting.cancelAndJoin()
        assertTrue(waiting.isCancelled)
    }
}
