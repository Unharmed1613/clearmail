package eu.clearmail.app.mail

import com.fsck.k9.mail.ssl.LocalKeyStore
import com.fsck.k9.mail.ssl.TrustManagerFactory
import com.icegreen.greenmail.user.GreenMailUser
import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.ServerSetup
import jakarta.mail.Flags as MailFlags
import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.security.KeyStore
import java.util.Date
import java.util.Properties
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate

const val USER = "max@example.org"
const val PASSWORD = "correct horse"

/** An IMAP and SMTP server with TLS on this computer. Only its certificate is trusted, and only for "localhost". */
object TestServer {
    private val folder: File = Files.createTempDirectory("clearmail-test").toFile().apply { deleteOnExit() }
    private val certificate = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").rsa2048().build()

    init {
        val key = File(folder, "server.p12")
        store(key) { setKeyEntry("server", certificate.keyPair.private, "changeit".toCharArray(), arrayOf(certificate.certificate)) }
        System.setProperty("greenmail.tls.keystore.file", key.path)
        System.setProperty("greenmail.tls.keystore.password", "changeit")
        System.setProperty("greenmail.tls.key.password", "changeit")
        // The trust store of the system, as far as this test is concerned.
        val trust = File(folder, "trust.p12")
        store(trust) { setCertificateEntry("server", certificate.certificate) }
        System.setProperty("javax.net.ssl.trustStore", trust.path)
        System.setProperty("javax.net.ssl.trustStorePassword", "changeit")
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12")
    }

    private fun store(file: File, fill: KeyStore.() -> Unit) {
        val store = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        store.fill()
        file.outputStream().use { store.store(it, "changeit".toCharArray()) }
        file.deleteOnExit()
    }

    fun sockets() = TlsSocketFactory(TrustManagerFactory.createInstance(LocalKeyStore { folder }))

    /** Where the mail core puts what it has just loaded. */
    val parts = File(folder, "parts").apply { mkdirs() }

    fun factory() = ImapMailServerFactory(sockets(), parts, "test")

    internal val tls = HandshakeCertificates.Builder().heldCertificate(certificate).addTrustedCertificate(certificate.certificate).build()

    fun start(): GreenMail = GreenMail(
        arrayOf(
            ServerSetup(0, "localhost", ServerSetup.PROTOCOL_IMAPS),
            ServerSetup(0, "localhost", ServerSetup.PROTOCOL_SMTPS),
        ),
    ).apply { start() }
}

fun GreenMail.imapConfig(host: String = "localhost") = ServerConfig(host, imaps.port, Security.TLS, USER)
fun GreenMail.smtpConfig(host: String = "localhost") = ServerConfig(host, smtps.port, Security.TLS, USER)

fun mail(name: String): MimeMessage =
    object {}.javaClass.getResourceAsStream("/mails/$name")!!.use { MimeMessage(Session.getInstance(Properties()), it) }

fun GreenMail.deliver(user: GreenMailUser, name: String, at: Long = 1_800_000_000_000) =
    managers.imapHostManager.getInbox(user).appendMessage(mail(name), MailFlags(), Date(at))

/** Passes everything on to [target], but answers NO itself to the lines that [refuse] picks and leaves the words of [hide] out of the answers. */
class RefusingServer(private val target: Int, private val hide: Set<String> = emptySet(), private val refuse: (String) -> Boolean) : AutoCloseable {
    private val socket = TestServer.tls.sslContext().serverSocketFactory.createServerSocket(0)
    val port get() = socket.localPort

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: java.io.IOException) { break }
                val server = TestServer.tls.sslSocketFactory().createSocket("localhost", target)
                thread(isDaemon = true) {
                    runCatching { if (hide.isEmpty()) server.getInputStream().copyTo(client.getOutputStream()) else copyWithoutHidden(server, client) }
                    runCatching { client.close() }
                }
                thread(isDaemon = true) {
                    runCatching {
                        client.getInputStream().bufferedReader(Charsets.ISO_8859_1).forEachLine { line ->
                            val (to, text) = if (refuse(line)) {
                                client to "${line.substringBefore(' ')} NO [UNAVAILABLE] try again later"
                            } else {
                                server to line
                            }
                            to.getOutputStream().write("$text\r\n".toByteArray(Charsets.ISO_8859_1))
                            to.getOutputStream().flush()
                        }
                    }
                    runCatching { server.close() }
                }
            }
        }
    }

    private fun copyWithoutHidden(server: java.net.Socket, client: java.net.Socket) =
        server.getInputStream().bufferedReader(Charsets.ISO_8859_1).forEachLine { line ->
            val text = line.split(' ').filter { it.trim('[', ']') !in hide }.joinToString(" ")
            client.getOutputStream().write("$text\r\n".toByteArray(Charsets.ISO_8859_1))
            client.getOutputStream().flush()
        }

    override fun close() = socket.close()
}

/** Speaks no TLS, answers each line with what [answer] says and writes down all it receives. */
class PlainServer(private val greeting: String, private val hangUp: Boolean = false, private val answer: (String) -> String?) : AutoCloseable {
    private val socket = ServerSocket(0)
    val port get() = socket.localPort
    val received = CopyOnWriteArrayList<String>()

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: java.io.IOException) { break }
                thread(isDaemon = true) {
                    client.use {
                        val out = it.getOutputStream()
                        out.write("$greeting\r\n".toByteArray())
                        if (hangUp) return@use
                        it.getInputStream().bufferedReader().forEachLine { line ->
                            received += line
                            answer(line)?.let { reply -> out.write("$reply\r\n".toByteArray()) }
                        }
                    }
                }
            }
        }
    }

    override fun close() = socket.close()
}

/**
 * An SMTP server that answers each command with what [answer] says and hangs up on null. The end of a message arrives as ".".
 * Without a word from [answer] everything works.
 */
class SmtpScript(private val size: Int = 0, private val answer: (String) -> String?) : AutoCloseable {
    private val socket = TestServer.tls.sslContext().serverSocketFactory.createServerSocket(0)
    val config get() = ServerConfig("localhost", socket.localPort, Security.TLS, USER)
    val commands = CopyOnWriteArrayList<String>()

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: java.io.IOException) { break }
                thread(isDaemon = true) { runCatching { client.use(::serve) } }
            }
        }
    }

    private fun serve(client: java.net.Socket) {
        val lines = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        fun reply(text: String) = client.getOutputStream().apply { write("$text\r\n".toByteArray()); flush() }
        reply("220 test")
        while (true) {
            val line = lines.readLine() ?: return
            commands += line
            val word = line.substringBefore(' ')
            reply(if (word == "EHLO") "250-localhost\r\n250-SIZE $size\r\n250 AUTH PLAIN" else answer(line) ?: return)
            if (word == "DATA") {
                while (lines.readLine().also { if (it == null) return } != ".") Unit
                commands += "."
                reply(answer(".") ?: return)
            }
        }
    }

    override fun close() = socket.close()

    companion object {
        /** What a server says when all is well. */
        fun fine(line: String) = when (line.substringBefore(' ')) {
            "AUTH" -> "235 ok"
            "DATA" -> "354 go on"
            else -> "250 ok"
        }
    }
}
