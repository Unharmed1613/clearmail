package eu.clearmail.app.data

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class StoredBody(val html: String?, val text: String?) {
    override fun toString() = "StoredBody"
}

private const val END_MARK = 0x454E4421

/**
 * Message texts and attachments as files, one folder per message. Android cannot read database rows over about 2 MB.
 */
class BodyFiles(private val root: File) {
    /** Text and HTML go into one file, so both are there or neither. */
    @Throws(IOException::class)
    fun write(messageId: Long, html: String?, text: String?) {
        val target = body(messageId)
        target.parentFile?.mkdirs()
        val temporary = File(target.path + ".tmp")
        try {
            FileOutputStream(temporary).use { file ->
                val out = DataOutputStream(file.buffered())
                out.writePart(html)
                out.writePart(text)
                out.writeInt(END_MARK)
                out.flush()
                file.fd.sync()
            }
            if (!temporary.renameTo(target)) throw IOException("Could not rename the message file")
        } finally {
            temporary.delete()
        }
    }

    /** Null when nothing is stored or the file is not whole. */
    fun read(messageId: Long): StoredBody? {
        val file = body(messageId)
        if (!file.exists()) return null
        return try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                val body = StoredBody(input.readPart(file.length()), input.readPart(file.length()))
                body.takeIf { input.readInt() == END_MARK }
            }
        } catch (_: IOException) {
            null
        }
    }

    fun attachment(messageId: Long, attachmentId: Long): File = File(folder(messageId), "attachment-$attachmentId")

    /** The messages that have files. */
    fun messageIds(): List<Long> = root.list().orEmpty().mapNotNull { it.toLongOrNull() }

    fun delete(messageIds: Collection<Long>) {
        for (id in messageIds) folder(id).deleteRecursively()
    }

    private fun folder(messageId: Long) = File(root, messageId.toString())
    private fun body(messageId: Long) = File(folder(messageId), "body")

    private fun DataOutputStream.writePart(value: String?) {
        if (value == null) return writeInt(-1)
        val bytes = value.toByteArray()
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readPart(limit: Long): String? {
        val size = readInt()
        if (size == -1) return null
        if (size < 0 || size > limit) throw EOFException()
        return String(ByteArray(size).also(::readFully))
    }
}
