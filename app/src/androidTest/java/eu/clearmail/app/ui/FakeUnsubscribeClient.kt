package eu.clearmail.app.ui

import eu.clearmail.app.mail.Unsubscribe
import eu.clearmail.app.mail.UnsubscribeClient
import java.util.concurrent.CopyOnWriteArrayList

/** Tests never ask a real server. */
class FakeUnsubscribeClient : UnsubscribeClient {
    val asked = CopyOnWriteArrayList<Unsubscribe.Direct>()
    var confirm: suspend () -> Boolean = { true }

    override suspend fun end(way: Unsubscribe.Direct): Boolean {
        asked += way
        return confirm()
    }
}
