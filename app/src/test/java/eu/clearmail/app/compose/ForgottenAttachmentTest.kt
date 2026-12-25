package eu.clearmail.app.compose

import org.junit.Assert.assertEquals
import org.junit.Test

private const val TITLE = "Weitergeleitete Mail"

class ForgottenAttachmentTest {
    private fun announces(text: String, subject: String = "", signature: String = "") = announcesAttachment(subject, text, signature, TITLE)

    @Test
    fun wordsThatAnnounceAFile() {
        for (text in listOf(
            "Im Anhang findest du die Liste.", "Hallo,\nanbei das Bild", "Ich habe es angehängt.", "Die Datei ist beigefügt", "Siehe die Pläne in der Anlage.",
            "IM ANHANG!", "die angehängten Dateien", "Ich habe es angeha\u0308ngt.", "Please see attached.", "I’ve attached the file", "Open the attachment", "The form is enclosed.",
        )) assertEquals(text, true, announces(text))
        assertEquals(true, announces("Hallo", subject = "Rechnung im Anhang"))
    }

    @Test
    fun wordsThatOnlyLookAlike() {
        for (text in listOf("Die Anlage im Garten", "Der Anhänger ist kaputt", "unattached", "Anbeißen", "", "Bis morgen")) assertEquals(text, false, announces(text))
    }

    @Test
    fun onlyWhatTheUserHasWritten() {
        assertEquals(false, announces("Danke\n\nAnna schrieb:\n> Im Anhang ist die Liste\n>> see attached"))
        assertEquals(false, announces("Danke\n\n-- \nMax\nKeine Angebote im Anhang", signature = "Max\nKeine Angebote im Anhang"))
        assertEquals(false, announces("Zur Info\n\n$TITLE\nVon: Anna\n\nIm Anhang ist die Liste"))
        assertEquals(true, announces("Im Anhang\n\n-- \nMax\n\n$TITLE\nVon: Anna", signature = "Max"))
    }

    @Test
    fun theSubjectOfAnAnswerIsNotTheUsers() {
        for (subject in listOf("Re: Anhang", "AW: Anhang", "Fwd: Anhang", "WG: Anhang")) assertEquals(subject, false, announces("Danke", subject))
    }
}
