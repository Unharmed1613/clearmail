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

    fun factory() = ImapMailServerFactory(sockets(), folder, "test")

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
