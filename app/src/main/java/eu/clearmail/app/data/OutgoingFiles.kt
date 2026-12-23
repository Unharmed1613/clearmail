package eu.clearmail.app.data

import java.io.File

/** The attachments of messages the user writes, one folder per message. */
class OutgoingFiles(private val root: File) {
    fun file(outgoingId: Long, attachmentId: Long): File = File(folder(outgoingId), attachmentId.toString())

    fun delete(outgoingId: Long) {
        folder(outgoingId).deleteRecursively()
    }

    /** The messages that have files. */
    fun outgoingIds(): List<Long> = root.list().orEmpty().mapNotNull { it.toLongOrNull() }

    private fun folder(outgoingId: Long) = File(root, outgoingId.toString())
}
