package eu.clearmail.app.mail

import com.fsck.k9.mail.ssl.TrustManagerFactory
import com.fsck.k9.mail.ssl.TrustedSocketFactory
import java.net.Socket
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

private val allowedProtocols = setOf("TLSv1.2", "TLSv1.3")

/** TLS 1.2 or newer. The trust manager checks the chain and the host name; there is no exception for bad certificates. */
class TlsSocketFactory(private val trust: TrustManagerFactory) : TrustedSocketFactory {
    /** With a [socket], as after STARTTLS, TLS is put on top of it. Without one the result is not connected yet. */
    override fun createSocket(socket: Socket?, host: String, port: Int, clientCertificateAlias: String?): Socket {
        val trustManager = synchronized(trust) { trust.getTrustManagerForDomain(host, port) }
        val factory = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }.socketFactory
        val secure = (if (socket == null) factory.createSocket() else factory.createSocket(socket, host, port, true)) as SSLSocket
        secure.enabledProtocols = secure.supportedProtocols.filter { it in allowedProtocols }.toTypedArray()
        try {
            secure.sslParameters = secure.sslParameters.apply { serverNames = listOf(SNIHostName(host)) }
        } catch (_: IllegalArgumentException) {
            // An IP address has no server name to send.
        }
        return secure
    }
}
