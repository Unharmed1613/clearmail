package eu.clearmail.app.setup

import eu.clearmail.app.mail.Security
import eu.clearmail.app.mail.ServerConfig
import java.net.IDN

/** What the user has to do at the provider before signing in works. */
enum class SetupHint { APP_PASSWORD, ENABLE_IMAP }

sealed interface Lookup {
    data class Found(val incoming: ServerConfig, val outgoing: ServerConfig, val hint: SetupHint?) : Lookup

    /** The provider no longer accepts passwords from mail apps. */
    data object NeedsOAuth : Lookup
    data object Unknown : Lookup
}

/** Lower case, with special characters as punycode. Null when [email] is not an address. */
fun domainOf(email: String): String? {
    val parts = email.trim().split('@')
    if (parts.size != 2 || parts[0].isEmpty() || parts[0].any { it.isWhitespace() }) return null
    val domain = try {
        IDN.toASCII(parts[1], IDN.USE_STD3_ASCII_RULES).lowercase()
    } catch (_: IllegalArgumentException) {
        return null
    }
    val labels = domain.split('.')
    return domain.takeIf { labels.size >= 2 && labels.none(String::isEmpty) }
}

fun localPartOf(email: String): String = email.trim().substringBefore('@')

private enum class UserName { ADDRESS, LOCAL_PART }

private class Provider(
    val domains: Set<String>,
    val incomingHost: String,
    val outgoingHost: String,
    val hint: SetupHint?,
    val outgoingPort: Int = 465,
    val outgoingSecurity: Security = Security.TLS,
    val incomingUser: UserName = UserName.ADDRESS,
    val outgoingUser: UserName = UserName.ADDRESS,
)

private fun domains(name: String, vararg endings: String) = endings.map { "$name.$it" }.toSet()

// Checked on 22 December 2026 against https://autoconfig.thunderbird.net/v1.1/<domain> and the help pages of the providers.
private val providers = listOf(
    Provider(
        domains = domains("gmx", "net", "de", "at", "ch", "eu", "biz", "org", "info"),
        incomingHost = "imap.gmx.net",
        outgoingHost = "mail.gmx.net",
        hint = SetupHint.ENABLE_IMAP,
    ),
    Provider(
        domains = setOf("web.de"),
        incomingHost = "imap.web.de",
        outgoingHost = "smtp.web.de",
        hint = SetupHint.ENABLE_IMAP,
        incomingUser = UserName.LOCAL_PART,
        outgoingUser = UserName.LOCAL_PART,
    ),
    Provider(
        domains = domains(
            "posteo",
            "de", "at", "be", "ca", "ch", "cl", "co", "co.uk", "com", "com.br", "cr", "cz", "dk", "ee", "es", "eu", "fi",
            "gl", "gr", "hn", "hr", "hu", "ie", "in", "is", "it", "jp", "la", "li", "lt", "lu", "me", "mx", "my", "net",
            "nl", "no", "nz", "org", "pe", "pl", "pm", "pt", "ro", "se", "sg", "si", "tn", "uk", "us",
        ),
        incomingHost = "posteo.de",
        outgoingHost = "posteo.de",
        hint = null,
    ),
    Provider(
        domains = setOf("mailbox.org"),
        incomingHost = "imap.mailbox.org",
        outgoingHost = "smtp.mailbox.org",
        hint = null,
    ),
    Provider(
        domains = setOf("icloud.com", "me.com", "mac.com"),
        incomingHost = "imap.mail.me.com",
        outgoingHost = "smtp.mail.me.com",
        hint = SetupHint.APP_PASSWORD,
        outgoingPort = 587,
        outgoingSecurity = Security.STARTTLS,
        incomingUser = UserName.LOCAL_PART,
    ),
    Provider(
        domains = domains("yahoo", "com", "de", "fr", "it", "es", "co.uk") + setOf("ymail.com", "rocketmail.com"),
        incomingHost = "imap.mail.yahoo.com",
        outgoingHost = "smtp.mail.yahoo.com",
        hint = SetupHint.APP_PASSWORD,
    ),
    Provider(
        domains = setOf("gmail.com", "googlemail.com"),
        incomingHost = "imap.gmail.com",
        outgoingHost = "smtp.gmail.com",
        hint = SetupHint.APP_PASSWORD,
    ),
)

private val microsoft = setOf("outlook.com", "outlook.de", "hotmail.com", "hotmail.de", "live.com", "live.de", "msn.com")

/** Null: not in the list. */
fun builtInProvider(email: String): Lookup? {
    val domain = domainOf(email) ?: return null
    if (domain in microsoft) return Lookup.NeedsOAuth
    val provider = providers.firstOrNull { domain in it.domains } ?: return null
    fun name(kind: UserName) = if (kind == UserName.ADDRESS) email.trim() else localPartOf(email)
    return Lookup.Found(
        incoming = ServerConfig(provider.incomingHost, 993, Security.TLS, name(provider.incomingUser)),
        outgoing = ServerConfig(
            provider.outgoingHost, provider.outgoingPort, provider.outgoingSecurity, name(provider.outgoingUser),
        ),
        hint = provider.hint,
    )
}
