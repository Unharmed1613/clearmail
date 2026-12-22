package eu.clearmail.app.mail

enum class Security { TLS, STARTTLS }

data class ServerConfig(val host: String, val port: Int, val security: Security, val username: String) {
    /** Without the user name, which is often the address. */
    override fun toString() = "ServerConfig($host:$port $security)"
}

/** One mailbox the user has added. */
data class Account(val id: Long = 0, val email: String, val incoming: ServerConfig, val outgoing: ServerConfig) {
    override fun toString() = "Account($id)"
}
