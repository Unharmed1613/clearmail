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
    fun wordsInTheOtherLanguagesOfTheApp() {
        for (text in listOf(
            "Te envío la lista en el archivo adjunto.", "Vous trouverez la liste en pièce jointe.", "La liste est ci-jointe", "In allegato trovi la lista.",
            "Segue em anexo a lista.", "Zie de bijlage.", "W załączniku przesyłam listę.", "V priponki je seznam.", "Список во вложении.",
            "Список у вкладенні.", "Liste ektedir.", "Daftarnya terlampir.", "تجد القائمة في المرفق.", "सूची संलग्न है।", "清单见附件。", "清單請見附檔。",
        )) assertEquals(text, true, announces(text))
        for (text in listOf(
            "Nos vemos el lunes en la estación.", "On se voit lundi, d’accord ?", "Ci vediamo lunedì.", "Até segunda-feira!", "Tot maandag!", "Do zobaczenia!",
            "Se vidimo v ponedeljek.", "До понедельника!", "Do pondělí", "До понеділка!", "Pazartesi görüşürüz, eklemek istediğin bir şey var mı?", "Sampai jumpa!",
            "نلتقي يوم الاثنين", "सोमवार को मिलते हैं", "星期一见", "星期一見",
        )) assertEquals(text, false, announces(text))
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
