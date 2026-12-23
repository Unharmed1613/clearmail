package eu.clearmail.app

import android.app.Application

class App : Application() {
    private var created: Graph? = null

    /**
     * Built at first use, which may be a screen and the work in the background at the same moment. There must never be two:
     * a second outbox would take a message on its way for an interrupted one. Tests put their own in place before a screen opens.
     */
    @get:Synchronized
    @set:Synchronized
    var graph: Graph
        get() = created ?: createGraph(this).also { created = it }
        set(value) {
            created = value
        }
}
