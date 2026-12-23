package eu.clearmail.app.compose

import eu.clearmail.app.mail.MailAddress
import eu.clearmail.app.mail.parseAddresses
import eu.clearmail.app.mail.toText

/** A line for recipients: the finished ones and what is still being typed. */
data class Recipients(val people: List<MailAddress> = emptyList(), val input: String = "") {
    /** The user has typed or pasted. A comma, a semicolon or a space after an address finishes it. */
    fun typed(text: String): Recipients {
        val here = copy(input = text)
        val list = parseAddresses(text)
        if (list.valid.isEmpty()) return here
        val pasted = text.length > input.length + 1 && text.any { it in ",;\n" }
        return when (text.last()) {
            ',', ';', '\n' -> here.finished()
            // "Berg, anna@example.org" may still become a name with a comma.
            ' ', '>' -> if (list.invalid.isEmpty()) here.finished() else here
            else -> if (pasted && list.invalid.isEmpty()) here.finished() else here
        }
    }

    /** Nothing more will be typed. What is no address stays as text. */
    fun finished(): Recipients {
        val list = parseAddresses(input)
        return Recipients(people.plusNew(list.valid), list.invalid.joinToString(", "))
    }

    fun with(person: MailAddress) = Recipients(people.plusNew(listOf(person)))

    fun toText() = listOf(people.toText(), input.trim()).filter(String::isNotEmpty).joinToString(", ")

    override fun toString() = "Recipients(${people.size})"

    companion object {
        fun of(text: String) = Recipients(input = text).finished()
    }
}

private fun List<MailAddress>.plusNew(more: List<MailAddress>) = (this + more).distinctBy { it.address.lowercase() }
