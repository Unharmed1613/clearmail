package eu.clearmail.app.setup

import eu.clearmail.app.mail.Security
import eu.clearmail.app.mail.ServerConfig
import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

const val LOOKUP_TIMEOUT_MILLIS = 10_000L
private const val DNS_TIMEOUT_MILLIS = 5_000L
private const val MAX_BYTES = 256 * 1024L

/** Finds the servers for an address: the list in the app first, then the domain itself, then its DNS records. No one else is asked. */
class Autoconfig(
    client: OkHttpClient,
    private val dns: DnsQuery,
    private val port: Int = 443,
    timeoutMillis: Long = LOOKUP_TIMEOUT_MILLIS,
) {
    private val client = client.newBuilder()
        .followSslRedirects(false) // never from https to http
        .callTimeout(Duration.ofMillis(timeoutMillis))
        .build()

    suspend fun lookup(email: String): Lookup {
        val domain = domainOf(email) ?: return Lookup.Unknown
        builtInProvider(email)?.let { return it }
        // The address stays out of the request: some servers then do not answer, and the user enters the servers.
        val url = try {
            HttpUrl.Builder().scheme("https").host("autoconfig.$domain").port(port)
                .addPathSegments("mail/config-v1.1.xml").build()
        } catch (_: IllegalArgumentException) {
            return Lookup.Unknown
        }
        return runInterruptible(Dispatchers.IO) { download(url) }?.let { parseAutoconfig(it, email) }
            ?: withTimeoutOrNull(DNS_TIMEOUT_MILLIS) { dns.mailServers(domain, email) }
            ?: Lookup.Unknown
    }

    private fun download(url: HttpUrl): String? = try {
        client.newCall(Request(url)).execute().use { response ->
            val source = response.body.source()
            if (!response.isSuccessful || source.request(MAX_BYTES + 1)) null else source.readUtf8()
        }
    } catch (_: IOException) {
        null
    }
}

/** Reads the format of https://wiki.mozilla.org/Thunderbird:Autoconfiguration:ConfigFileFormat. */
fun parseAutoconfig(xml: String, email: String): Lookup.Found? {
    val document = Jsoup.parse(xml, "", Parser.xmlParser())
    val incoming = document.select("clientConfig incomingServer[type=imap]").firstNotNullOfOrNull { it.toServer(email) }
    val outgoing = document.select("clientConfig outgoingServer[type=smtp]").firstNotNullOfOrNull { it.toServer(email) }
    return if (incoming == null || outgoing == null) null else Lookup.Found(incoming, outgoing, hint = null)
}

private val passwordKinds = setOf("password-cleartext", "plain", "password-encrypted", "secure")
internal val hostPattern = Regex("[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?")

private fun Element.toServer(email: String): ServerConfig? {
    fun text(tag: String) = selectFirst("> $tag")?.text()?.trim().orEmpty()
        .replace("%EMAILADDRESS%", email.trim())
        .replace("%EMAILLOCALPART%", localPartOf(email))
        .replace("%EMAILDOMAIN%", domainOf(email).orEmpty())

    val security = when (text("socketType").uppercase()) {
        "SSL", "TLS" -> Security.TLS
        "STARTTLS" -> Security.STARTTLS
        else -> return null
    }
    if (select("> authentication").none { it.text().trim().lowercase() in passwordKinds }) return null
    val host = text("hostname").takeIf(hostPattern::matches) ?: return null
    val port = text("port").toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    val username = text("username").ifEmpty { email.trim() }
    return ServerConfig(host, port, security, username)
}
