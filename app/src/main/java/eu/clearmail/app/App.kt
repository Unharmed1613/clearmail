package eu.clearmail.app

import android.app.Application

class App : Application() {
    private var created: Graph? = null

    /** Built at first use. Tests put their own in place before a screen opens. */
    var graph: Graph
        get() = created ?: createGraph(this).also { created = it }
        set(value) {
            created = value
        }
}
