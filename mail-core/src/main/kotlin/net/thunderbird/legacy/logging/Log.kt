package net.thunderbird.legacy.logging
// Changed for clearmail: rewritten without the external logging library; writes nothing unless a sink is set

import java.util.IllegalFormatException

object Log {
    fun interface Sink {
        fun log(level: Char, tag: String, message: String, error: Throwable?)
    }

    /** Null, the default: nothing is formatted or written. */
    @JvmStatic
    var sink: Sink? = null

    @JvmStatic
    fun v(tag: String, message: String?, vararg args: Any?) = write('v', tag, null, message, args)

    @JvmStatic
    fun v(tag: String, t: Throwable?, message: String?, vararg args: Any?) = write('v', tag, t, message, args)

    @JvmStatic
    fun d(tag: String, message: String?, vararg args: Any?) = write('d', tag, null, message, args)

    @JvmStatic
    fun d(tag: String, t: Throwable?, message: String?, vararg args: Any?) = write('d', tag, t, message, args)

    @JvmStatic
    fun i(tag: String, message: String?, vararg args: Any?) = write('i', tag, null, message, args)

    @JvmStatic
    fun i(tag: String, t: Throwable?, message: String?, vararg args: Any?) = write('i', tag, t, message, args)

    @JvmStatic
    fun w(tag: String, message: String?, vararg args: Any?) = write('w', tag, null, message, args)

    @JvmStatic
    fun w(tag: String, t: Throwable?, message: String?, vararg args: Any?) = write('w', tag, t, message, args)

    @JvmStatic
    fun e(tag: String, message: String?, vararg args: Any?) = write('e', tag, null, message, args)

    @JvmStatic
    fun e(tag: String, t: Throwable?, message: String?, vararg args: Any?) = write('e', tag, t, message, args)

    private fun write(level: Char, tag: String, error: Throwable?, message: String?, args: Array<out Any?>) {
        val sink = sink ?: return
        sink.log(level, tag, format(message, args), error)
    }

    private fun format(message: String?, args: Array<out Any?>): String = when {
        message == null -> ""
        args.isEmpty() -> message
        else -> try {
            String.format(message, *args)
        } catch (_: IllegalFormatException) {
            message
        }
    }
}
