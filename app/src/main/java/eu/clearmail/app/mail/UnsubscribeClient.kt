package eu.clearmail.app.mail

import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.time.Duration
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

/** Tells the server of a sender that the user wants no more. */
fun interface UnsubscribeClient {
    /** False: not confirmed. */
    suspend fun end(way: Unsubscribe.Direct): Boolean
}

/** One request (RFC 8058). Only the status of the answer counts, the rest is not read. */
class HttpUnsubscribeClient(client: OkHttpClient, private val allowed: (InetAddress) -> Boolean = ::onTheInternet) : UnsubscribeClient {
    private val client = client.newBuilder()
        // The user has agreed to this server and no other.
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .cookieJar(CookieJar.NO_COOKIES)
        // Asked for right before the connection, so the name cannot lead elsewhere in between.
        .dns { name -> client.dns.lookup(name).also { if (!it.all(allowed)) throw UnknownHostException() } }
        .callTimeout(Duration.ofSeconds(30))
        .build()

    override suspend fun end(way: Unsubscribe.Direct): Boolean {
        val url = way.url.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return false
        val call = client.newCall(Request.Builder().url(url).post(Once).build())
        return suspendCancellableCoroutine { waiting ->
            waiting.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = waiting.resume(false)
                override fun onResponse(call: Call, response: Response) = response.use { waiting.resume(it.isSuccessful) }
            })
        }
    }
}

/** To be sent only once: OkHttp would ask again by itself when a busy server allows that. */
private object Once : RequestBody() {
    override fun contentType() = "application/x-www-form-urlencoded".toMediaType()
    override fun isOneShot() = true
    override fun contentLength() = TEXT.length.toLong()
    override fun writeTo(sink: BufferedSink) {
        sink.writeUtf8(TEXT)
    }

    private const val TEXT = "List-Unsubscribe=One-Click"
}
