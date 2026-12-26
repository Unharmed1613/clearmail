package eu.clearmail.app.setup

import android.net.DnsResolver
import android.os.Build
import android.os.CancellationSignal
import eu.clearmail.app.mail.Security
import eu.clearmail.app.mail.ServerConfig
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine

const val DNS_MX = 15
const val DNS_SRV = 33

/** Asks the DNS server of the phone. Gives the raw answer, or null without one. */
fun interface DnsQuery {
    suspend fun ask(name: String, type: Int): ByteArray?
}

/** Only from Android 10 on. Before that Android looks up nothing but addresses of servers. */
class PhoneDns : DnsQuery {
    @Suppress("DEPRECATION") // Android 10 to 16 have no other way to get the resolver.
    override suspend fun ask(name: String, type: Int): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return suspendCancellableCoroutine { waiting ->
            val signal = CancellationSignal()
            waiting.invokeOnCancellation { signal.cancel() }
            val callback = object : DnsResolver.Callback<ByteArray> {
                override fun onAnswer(answer: ByteArray, rcode: Int) = waiting.resume(answer.takeIf { rcode == 0 })
                override fun onError(error: DnsResolver.DnsException) = waiting.resume(null)
            }
            DnsResolver.getInstance().rawQuery(null, name, DnsResolver.CLASS_IN, type, DnsResolver.FLAG_EMPTY, Runnable::run, signal, callback)
        }
    }
}

/**
 * The servers that the DNS names for [domain] (RFC 6186 and RFC 8314). Anyone who controls the network can forge
 * these answers, so the user sees the servers before entering the password.
 */
suspend fun DnsQuery.mailServers(domain: String, email: String): Lookup.Found? = coroutineScope {
    fun service(name: String, security: Security) = async {
        find("_$name._tcp.$domain", DNS_SRV)?.takeIf { it.port != 0 }?.let { ServerConfig(it.host, it.port, security, email.trim()) }
    }
    val imaps = service("imaps", Security.TLS)
    val imap = service("imap", Security.STARTTLS)
    val submissions = service("submissions", Security.TLS)
    val submission = service("submission", Security.STARTTLS)
    val incoming = imaps.await() ?: imap.await()
    val outgoing = submissions.await() ?: submission.await()
    if (incoming != null && outgoing != null) return@coroutineScope Lookup.Found(incoming, outgoing, hint = null)

    val receiver = find(domain, DNS_MX)?.host ?: return@coroutineScope null
    if (receiver.endsWith(".your-server.de", ignoreCase = true)) hetzner(email) else null
}

// Checked on 26 December 2026 against https://autoconfig.thunderbird.net/v1.1/your-server.de.
private fun hetzner(email: String) = Lookup.Found(
    incoming = ServerConfig("mail.your-server.de", 993, Security.TLS, email.trim()),
    outgoing = ServerConfig("mail.your-server.de", 465, Security.TLS, email.trim()),
    hint = null,
)

/** The best record with a usable host. A single dot as host means: not offered. */
private suspend fun DnsQuery.find(name: String, type: Int): DnsRecord? =
    ask(name, type)?.let { parseDnsAnswer(it, type) }?.firstOrNull { hostPattern.matches(it.host) }

/** [port] and [weight] are 0 for [DNS_MX]. */
data class DnsRecord(val host: String, val port: Int, val priority: Int, val weight: Int)

/** The records of [type] in a DNS message (RFC 1035), the best first. Empty if the message is broken. */
fun parseDnsAnswer(message: ByteArray, type: Int): List<DnsRecord> = try {
    val buffer = ByteBuffer.wrap(message)
    fun short() = buffer.short.toInt() and 0xFFFF
    buffer.position(4)
    val questions = short()
    val answers = short()
    buffer.position(12)
    repeat(questions) { buffer.readName(); buffer.skip(4) }
    List(answers) {
        buffer.readName()
        val found = short()
        buffer.skip(6) // class and time to live
        val length = short()
        val end = buffer.position() + length
        val record = if (found != type) null else {
            val priority = short()
            val weight = if (type == DNS_SRV) short() else 0
            val port = if (type == DNS_SRV) short() else 0
            DnsRecord(buffer.readName(), port, priority, weight)
        }
        buffer.position(end)
        record
    }.filterNotNull().sortedWith(compareBy<DnsRecord> { it.priority }.thenByDescending { it.weight })
} catch (_: BufferUnderflowException) {
    emptyList()
} catch (_: IllegalArgumentException) { // a position outside of the message, or a name without end
    emptyList()
}

private fun ByteBuffer.skip(count: Int) {
    position(position() + count)
}

/** Reads a name and leaves the position behind it. Parts of a name may stand elsewhere in the message. */
private fun ByteBuffer.readName(): String {
    val labels = mutableListOf<String>()
    var behind = -1
    var jumps = 0
    while (true) {
        val length = get().toInt() and 0xFF
        if (length == 0) break
        if (length >= 0xC0) {
            val target = (length and 0x3F shl 8) or (get().toInt() and 0xFF)
            if (behind < 0) behind = position()
            require(++jumps <= 20)
            position(target)
        } else {
            require(length < 64 && labels.size < 128)
            labels += String(ByteArray(length).also(::get), Charsets.US_ASCII)
        }
    }
    if (behind >= 0) position(behind)
    return labels.joinToString(".")
}
