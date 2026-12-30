package eu.clearmail.app.mail

import com.icegreen.greenmail.store.FolderException
import com.icegreen.greenmail.user.GreenMailUser
import com.icegreen.greenmail.util.GreenMail
import eu.clearmail.app.data.FolderKind
import com.fsck.k9.mail.ssl.TrustedSocketFactory
import java.io.File
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val INBOX = "INBOX"

class ImapMailServerTest {
    private lateinit var greenMail: GreenMail
    private lateinit var user: GreenMailUser
    private lateinit var server: MailServer

    @Before
    fun setUp() {
        greenMail = TestServer.start()
        user = greenMail.setUser(USER, USER, PASSWORD)
        server = connect()
    }

    @After
    fun tearDown() {
        server.close()
        greenMail.stop()
    }

    private fun connect(config: ServerConfig = greenMail.imapConfig(), password: String = PASSWORD) =
        TestServer.factory().open(config, password)

    private fun problem(config: ServerConfig = greenMail.imapConfig(), password: String = PASSWORD): MailException =
        connect(config, password).use { fails { it.folders() } }

    private fun fails(block: suspend () -> Unit): MailException = try {
        runBlocking { block() }
        throw AssertionError("Expected a MailException")
    } catch (e: MailException) {
        e
    }

    private fun onlyUid(): Long = runBlocking { server.window(INBOX, 200).flags.keys.single() }

    /** The newest message. [name] null: it is there already. */
    private fun load(name: String?): LoadedBody = runBlocking {
        if (name != null) greenMail.deliver(user, name)
        server.body(INBOX, server.window(INBOX, 200).flags.keys.max())
    }

    @Test
    fun foldersHaveReadableNames() = runBlocking {
        greenMail.managers.imapHostManager.createMailbox(user, "Entw&APw-rfe")
        val folders = server.folders()
        assertEquals(FolderKind.INBOX, folders.single { it.serverId == INBOX }.kind)
        assertEquals("Entwürfe", folders.single { it.serverId != INBOX }.name)
    }

    @Test
    fun usualNamesCountWhenTheServerNamesNoKind() {
        fun kinds(vararg folders: Pair<String, FolderKind>) =
            guessKinds(folders.map { (name, kind) -> ServerFolder(name, name, kind) }).associate { it.name to it.kind }
        val none = FolderKind.OTHER
        for (name in listOf("Sent", "SENT ITEMS", "Sent Messages", "Gesendet", "Gesendete Objekte", "INBOX.Gesendete Elemente", "INBOX/Sent")) {
            assertEquals(name, FolderKind.SENT, kinds(name to none, "Other" to none).getValue(name))
        }
        for (name in listOf("Drafts", "ENTWÜRFE", "INBOX.Drafts")) assertEquals(name, FolderKind.DRAFTS, kinds(name to none).getValue(name))
        assertEquals(none, kinds("Sent" to none, "Outgoing" to FolderKind.SENT).getValue("Sent"))
        assertEquals(1, kinds("Sent" to none, "Gesendet" to none, "INBOX.Sent" to none).values.count { it == FolderKind.SENT })
        assertEquals(FolderKind.TRASH, kinds("Sent" to FolderKind.TRASH).getValue("Sent"))
        assertEquals(none, kinds("Sent 2019" to none).getValue("Sent 2019"))
        val names = mapOf(
            FolderKind.ARCHIVE to listOf("Archive", "Archives", "Archiv", "INBOX.Archive"),
            FolderKind.SPAM to listOf("Spam", "Junk", "Junk E-mail", "Junk Mail", "Spamverdacht", "Unerwünscht"),
            FolderKind.TRASH to listOf(
                "Trash", "Deleted", "Deleted Items", "Deleted Messages", "Papierkorb", "Gelöscht", "Gelöschte Objekte", "Gelöschte Elemente",
            ),
        )
        for ((kind, all) in names) for (name in all) assertEquals(name, kind, kinds(name to none, "Other" to none).getValue(name))
    }

    @Test
    fun missingFoldersAreCreated() = runBlocking {
        assertTrue(server.createFolder(FolderKind.SENT))
        assertTrue(server.createFolder(FolderKind.DRAFTS))
        val kinds = server.folders().map { it.kind }
        assertTrue(kinds.containsAll(listOf(FolderKind.SENT, FolderKind.DRAFTS)))
        assertTrue(server.createFolder(FolderKind.ARCHIVE))
        assertTrue(server.createFolder(FolderKind.TRASH))
        assertTrue(server.folders().map { it.kind }.containsAll(listOf(FolderKind.ARCHIVE, FolderKind.TRASH)))
    }

    @Test
    fun aMessagePutIntoAFolder() = runBlocking {
        server.createFolder(FolderKind.DRAFTS)
        val file = File.createTempFile("clearmail", null).apply { writeBytes(ByteArray(5_000) { it.toByte() }); deleteOnExit() }
        val mail = outgoing(
            "Grüße\n.\nEnde", bcc = listOf(MailAddress("bcc@example.org", "Klein, Eva")),
            files = listOf(OutgoingFile(file, "Übersicht.pdf", "application/pdf")),
        )
        val uid = server.append("Drafts", mail, draft = true)!!
        assertEquals(uid, server.find("Drafts", mail.messageId))
        assertNull(server.find("Drafts", "<other@example.org>"))

        val header = server.headers("Drafts", listOf(uid)).single()
        assertEquals(listOf(mail.subject, "Anna <anna@example.org>", "\"Klein, Eva\" <bcc@example.org>"), listOf(header.subject, header.to, header.bcc))
        assertEquals(mail.messageId, header.messageId)
        assertEquals(AT, header.sentAt)
        assertTrue(header.flags.seen)
        val body = server.body("Drafts", uid)
        assertEquals("Grüße\n.\nEnde", body.text!!.replace("\r\n", "\n").trimEnd())
        val attachment = body.attachments.single()
        assertEquals("Übersicht.pdf", attachment.name)
        val target = File.createTempFile("clearmail", null).apply { deleteOnExit() }
        server.download("Drafts", uid, attachment, target)
        assertArrayEquals(file.readBytes(), target.readBytes())
    }

    @Test
    fun deletingLeavesOtherMarkedMessagesAlone() = runBlocking {
        repeat(3) { greenMail.deliver(user, "plain.eml") }
        val (first, second, third) = server.window(INBOX, 200).flags.keys.sorted()
        val inbox = greenMail.managers.imapHostManager.getInbox(user)
        inbox.setFlags(jakarta.mail.Flags(jakarta.mail.Flags.Flag.DELETED), true, second, null, true)
        server.delete(INBOX, listOf(first))
        assertEquals(setOf(third), server.window(INBOX, 200).flags.keys)
        assertEquals(listOf(second, third), inbox.messageUids.toList())
    }

    @Test
    fun answeredIsAFlag() = runBlocking {
        greenMail.deliver(user, "plain.eml")
        server.setFlag(INBOX, listOf(onlyUid()), MessageFlag.ANSWERED, true)
        assertTrue(server.window(INBOX, 200).flags.values.single().answered)
    }

    @Test
    fun theWindowHoldsTheNewestMessages() = runBlocking {
        val empty = server.window(INBOX, 200)
        assertEquals(emptyMap<Long, Flags>(), empty.flags)
        assertTrue(empty.complete)

        repeat(5) { greenMail.deliver(user, "plain.eml") }
        val all = server.window(INBOX, 200)
        assertEquals(5, all.flags.size)
        assertTrue(all.complete)
        assertTrue(all.uidValidity!! > 0)

        val newest = server.window(INBOX, 3)
        assertEquals(all.flags.keys.sorted().takeLast(3).toSet(), newest.flags.keys)
        assertFalse(newest.complete)
        assertEquals(Flags(seen = false, flagged = false, answered = false), newest.flags.values.first())
    }

    @Test
    fun headers() = runBlocking {
        greenMail.deliver(user, "plain.eml", at = 1_700_000_000_000)
        val header = server.headers(INBOX, listOf(onlyUid())).single()
        assertEquals("plain", header.subject)
        assertEquals("Anna Berg", header.fromName)
        assertEquals("anna@example.org", header.fromAddress)
        assertEquals("<plain@example.org>", header.messageId)
        assertEquals("<first@example.org>", header.inReplyTo)
        assertEquals("<first@example.org>", header.references)
        assertEquals("Max Mustermann <max@example.org>", header.to)
        assertEquals("Eva <eva@example.org>", header.cc)
        assertEquals("list@example.org", header.replyTo)
        assertEquals(1_797_239_700_000, header.sentAt)
        assertEquals(1_700_000_000_000, header.receivedAt)
        assertTrue(header.size > 100)
    }

    @Test
    fun namesWithACommaCanBeReadBack() = runBlocking {
        greenMail.deliver(user, "comma.eml")
        val header = server.headers(INBOX, listOf(onlyUid())).single()
        assertEquals("Berg, Anna", header.fromName)
        assertEquals(
            listOf("max@example.org" to "Mustermann, Max", "ben@example.org" to null),
            parseAddresses(header.to).valid.map { it.address to it.name },
        )
    }

    @Test
    fun aMessageWithoutSubjectSenderAndDate() = runBlocking {
        greenMail.deliver(user, "nothing.eml", at = 1_700_000_000_000)
        val header = server.headers(INBOX, listOf(onlyUid())).single()
        assertNull(header.subject)
        assertNull(header.fromName)
        assertNull(header.fromAddress)
        assertNull(header.sentAt)
        assertEquals("", header.to)
        assertEquals(1_700_000_000_000, header.receivedAt)
    }

    @Test
    fun plainText() {
        val body = load("plain.eml")
        assertNull(body.html)
        assertEquals("Hallo Max,\n\npasst dir 10 Uhr? Grüße\nAnna", body.text!!.lines().joinToString("\n").trim())
        assertEquals(0, body.attachments.size)
    }

    @Test
    fun htmlWithATextVersion() {
        val body = load("alternative.eml")
        assertEquals("<p>HTML <b>version</b></p>", body.html!!.trim())
        assertEquals("Text version", body.text!!.trim())
        assertEquals(0, body.attachments.size)
    }

    @Test
    fun anEmbeddedImageIsInline() {
        val body = load("inline-image.eml")
        assertTrue(body.html!!.contains("cid:logo@example.org"))
        val image = body.attachments.single()
        assertEquals("logo@example.org", image.contentId)
        assertEquals("image/png", image.mimeType)
        assertEquals("logo.png", image.name)
        assertTrue(image.inline)
    }

    @Test
    fun anAttachmentKeepsItsNameAndBytes() = runBlocking {
        val body = load("pdf.eml")
        assertEquals("Im Anhang die Rechnung.", body.text!!.trim())
        val pdf = body.attachments.single()
        assertEquals("Rechnung für März.pdf", pdf.name)
        assertEquals("application/pdf", pdf.mimeType)
        assertFalse(pdf.inline)

        val target = File.createTempFile("download", null)
        server.download(INBOX, onlyUid(), pdf, target)
        assertArrayEquals(javaClass.getResourceAsStream("/mails/pdf.bin")!!.readBytes(), target.readBytes())
        target.delete()
        Unit
    }

    @Test
    fun aMessageWithoutHeadersIsStillReadable() {
        assertEquals("No subject, sender or date.", load("nothing.eml").text!!.trim())
    }

    @Test
    fun aWrongCharsetIsRepaired() {
        assertEquals("Grüße aus Köln", load("wrong-charset.eml").text!!.trim())
    }

    @Test
    fun aForwardedMessageIsAnAttachment() = runBlocking {
        val body = load("forwarded.eml")
        assertEquals("See below.", body.text!!.trim())
        val original = body.attachments.single()
        assertEquals("original.eml", original.name)
        assertEquals("message/rfc822", original.mimeType)

        val target = File.createTempFile("download", null)
        server.download(INBOX, onlyUid(), original, target)
        assertTrue(target.readText().contains("Subject: Original"))
        assertTrue(target.readText().contains("The original text."))
        target.delete()
        Unit
    }

    @Test
    fun aHostileNameIsPassedOnAsItIs() {
        // ui/message/Attachments.kt makes it safe before it is used; files are never named after it.
        assertEquals("../../evil.apk", load("evil-name.eml").attachments.single().name)
    }

    @Test
    fun readingDoesNotMarkAsSeen() = runBlocking {
        for (name in listOf("plain.eml", "alternative.eml", "forwarded.eml")) load(name)
        assertTrue(connect().use { it.window(INBOX, 200) }.flags.values.none { it.seen })
    }

    @Test
    fun flagsReachTheServer() = runBlocking {
        greenMail.deliver(user, "plain.eml")
        greenMail.deliver(user, "plain.eml")
        val (first, second) = server.window(INBOX, 200).flags.keys.sorted()

        server.setFlag(INBOX, listOf(first), MessageFlag.SEEN, true)
        server.setFlag(INBOX, listOf(first, second), MessageFlag.FLAGGED, true)
        server.setFlag(INBOX, listOf(second), MessageFlag.FLAGGED, false)

        val flags = connect().use { it.window(INBOX, 200) }.flags
        assertEquals(Flags(seen = true, flagged = true, answered = false), flags[first])
        assertEquals(Flags(seen = false, flagged = false, answered = false), flags[second])
    }

    @Test
    fun aMessageDeletedOnTheServerIsGone() = runBlocking {
        val attachment = load("pdf.eml").attachments.single()
        val uid = onlyUid()
        greenMail.purgeEmailFromAllMailboxes()

        assertEquals(MailProblem.MESSAGE_GONE, fails { server.body(INBOX, uid) }.problem)
        val target = File.createTempFile("download", null)
        assertEquals(MailProblem.MESSAGE_GONE, fails { server.download(INBOX, uid, attachment, target) }.problem)
        target.delete()
        Unit
    }

    @Test
    fun aWrongPassword() {
        val error = problem(password = "wrong")
        assertEquals(MailProblem.SIGN_IN, error.problem)
        assertTrue(error.serverText, !error.serverText.isNullOrBlank())
        assertFalse(error.toString().contains(error.serverText!!))
    }

    @Test
    fun noServer() {
        val port = java.net.ServerSocket(0).use { it.localPort }
        assertEquals(MailProblem.NO_CONNECTION, problem(ServerConfig("localhost", port, Security.TLS, USER)).problem)
        assertEquals(MailProblem.NO_CONNECTION, problem(ServerConfig("nowhere.invalid", 993, Security.TLS, USER)).problem)
    }

    @Test
    fun aForeignCertificate() {
        // Also what a wireless network with a sign-in page answers.
        val foreign = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        MockWebServer().use { portal ->
            portal.useHttps(HandshakeCertificates.Builder().heldCertificate(foreign).build().sslSocketFactory())
            portal.start()
            assertEquals(MailProblem.CERTIFICATE, problem(ServerConfig("localhost", portal.port, Security.TLS, USER)).problem)
        }
    }

    @Test
    fun aCertificateForAnotherHost() {
        assertEquals(MailProblem.CERTIFICATE, problem(greenMail.imapConfig(host = "127.0.0.1")).problem)
    }

    @Test
    fun withoutStartTlsThePasswordIsNotSent() {
        PlainServer("* OK [CAPABILITY IMAP4rev1 AUTH=PLAIN] ready") { line -> "${line.substringBefore(' ')} OK done" }.use {
            assertEquals(MailProblem.SERVER, problem(ServerConfig("localhost", it.port, Security.STARTTLS, USER)).problem)
            assertTrue(it.received.toString(), it.received.none { line -> "LOGIN" in line || "AUTHENTICATE" in line })
        }
    }

    @Test
    fun aSignInPageIsNotAWrongPassword() {
        PlainServer("HTTP/1.1 302 Found", hangUp = true) { null }.use {
            val problem = problem(ServerConfig("localhost", it.port, Security.STARTTLS, USER)).problem
            assertTrue(problem.name, problem == MailProblem.NO_CONNECTION || problem == MailProblem.SERVER)
            assertEquals(MailProblem.NO_CONNECTION, problem(ServerConfig("localhost", it.port, Security.TLS, USER)).problem)
        }
    }

    @Test
    fun cancellingClosesTheConnection() = runBlocking {
        // Accepts the connection and never answers the handshake.
        java.net.ServerSocket(0).use { silent ->
            val job = launch { connect(ServerConfig("localhost", silent.localPort, Security.TLS, USER)).use { it.folders() } }
            delay(500)
            assertTrue(measureTimeMillis { job.cancelAndJoin() } < 5_000)
        }
    }

    /** Runs [block] against a server that refuses every request that contains [refused]. */
    private fun refusing(refused: String, block: suspend (MailServer) -> Unit): MailProblem =
        RefusingServer(greenMail.imaps.port) { refused in it }.use { proxy ->
            connect(ServerConfig("localhost", proxy.port, Security.TLS, USER)).use { fails { block(it) } }.problem
        }

    @Test
    fun aRefusedRequestIsNotAnEmptyMessage() {
        val attachment = load("pdf.eml").attachments.single()
        val uid = onlyUid()
        assertEquals(MailProblem.SERVER, refusing("BODY.PEEK[1]") { it.body(INBOX, uid) })
        assertEquals(MailProblem.SERVER, refusing("HEADER.FIELDS") { it.body(INBOX, uid) })
        assertEquals(MailProblem.SERVER, refusing("HEADER.FIELDS") { it.headers(INBOX, listOf(uid)) })
        assertEquals(MailProblem.SERVER, refusing("FLAGS") { it.window(INBOX, 200) })
        val target = File.createTempFile("download", null)
        assertEquals(MailProblem.SERVER, refusing("BODY.PEEK[2]") { it.download(INBOX, uid, attachment, target) })
        target.delete()
    }

    @Test
    fun nothingOfAMessageStaysInTheTemporaryFolder() = runBlocking {
        for (name in listOf("plain.eml", "alternative.eml", "inline-image.eml", "forwarded.eml", "wrong-charset.eml")) load(name)
        val attachment = load("pdf.eml").attachments.single()
        val target = File.createTempFile("download", null)
        server.download(INBOX, server.window(INBOX, 200).flags.keys.max(), attachment, target)
        target.delete()
        server.headers(INBOX, server.window(INBOX, 200).flags.keys.toList())
        assertEquals(emptyList<String>(), TestServer.parts.list().orEmpty().toList())
    }

    @Test
    fun whatIsLeftFromACrashIsRemovedAtTheNextStart() {
        val left = File(TestServer.parts, "body1.tmp").apply { writeText("a text") }
        TestServer.factory()
        assertFalse(left.exists())
    }

    @Test
    fun inARebuiltMailboxTheOldNumbersMeanNothing() = runBlocking {
        val attachment = load("pdf.eml").attachments.single()
        val uid = onlyUid()
        val other = server.window(INBOX, 200).uidValidity!! + 1
        assertEquals(MailProblem.MESSAGE_GONE, fails { server.setFlag(INBOX, listOf(uid), MessageFlag.FLAGGED, true, other) }.problem)
        assertEquals(MailProblem.MESSAGE_GONE, fails { server.body(INBOX, uid, other) }.problem)
        val target = File.createTempFile("download", null)
        assertEquals(MailProblem.MESSAGE_GONE, fails { server.download(INBOX, uid, attachment, target, other) }.problem)
        target.delete()
        assertFalse(connect().use { it.window(INBOX, 200) }.flags.values.single().flagged)
    }

    private fun deliverLongHeaders(length: Int) {
        val long = "x".repeat(length)
        val source = "From: \"$long\" <a@example.org>\r\nTo: $long <b@example.org>\r\nSubject: $long\r\nReferences: <$long>\r\n\r\nText\r\n"
        val message = jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(java.util.Properties()), source.byteInputStream())
        greenMail.managers.imapHostManager.getInbox(user).appendMessage(message, jakarta.mail.Flags(), java.util.Date())
    }

    @Test
    fun aMessageWithUnreadableHeadersDoesNotHoldUpTheOthers() = runBlocking {
        greenMail.deliver(user, "plain.eml")
        deliverLongHeaders(400_000)
        greenMail.deliver(user, "plain.eml")
        val headers = server.headers(INBOX, server.window(INBOX, 200).flags.keys.sorted())
        assertEquals(listOf("plain", null, "plain"), headers.map { it.subject })
    }

    @Test
    fun endlessHeadersAreCut() = runBlocking {
        deliverLongHeaders(200_000)
        val header = server.headers(INBOX, listOf(onlyUid())).single()
        assertEquals(1_000, header.subject!!.length)
        assertTrue(header.fromName!!.length <= 1_000)
        assertTrue(header.to.length <= 65_536)
        assertTrue(header.references!!.length <= 65_536)
    }

    private fun deliverNewsletter(unsubscribe: String) {
        val source = "From: a@example.org\r\nSubject: News\r\nList-Unsubscribe: $unsubscribe\r\nList-Unsubscribe-Post: List-Unsubscribe=One-Click\r\n\r\nText\r\n"
        val message = jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(java.util.Properties()), source.byteInputStream())
        greenMail.managers.imapHostManager.getInbox(user).appendMessage(message, jakarta.mail.Flags(), java.util.Date())
    }

    @Test
    fun howANewsletterCanBeEnded() = runBlocking {
        deliverNewsletter("<mailto:u@example.org>,\r\n <https://n.example.org/u?id=1>")
        val header = server.headers(INBOX, listOf(onlyUid())).single()
        assertEquals("<mailto:u@example.org>, <https://n.example.org/u?id=1>", header.unsubscribe)
        assertEquals("List-Unsubscribe=One-Click", header.unsubscribePost)
    }

    /** A cut address would be a wrong one. */
    @Test
    fun anEndlessWayToEndItIsNone() = runBlocking {
        deliverNewsletter("<https://n.example.org/${"a".repeat(9_000)}>")
        assertEquals(null, server.headers(INBOX, listOf(onlyUid())).single().unsubscribe)
    }

    private fun deliverText(subject: String, text: String, from: String = "Anna <anna@example.org>") {
        val message = jakarta.mail.internet.MimeMessage(null as jakarta.mail.Session?).apply {
            setFrom(jakarta.mail.internet.InternetAddress.parse(from).single())
            setSubject(subject, "UTF-8")
            setText(text, "UTF-8")
            saveChanges()
        }
        greenMail.managers.imapHostManager.getInbox(user).appendMessage(message, jakarta.mail.Flags(), java.util.Date())
    }

    private fun deliverRaw(source: String) {
        val message = jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(java.util.Properties()), source.byteInputStream())
        greenMail.managers.imapHostManager.getInbox(user).appendMessage(message, jakarta.mail.Flags(), java.util.Date())
    }

    private fun encoded(text: String, encoding: String) = java.io.ByteArrayOutputStream().also { out ->
        jakarta.mail.internet.MimeUtility.encode(out, encoding).use { it.write(text.toByteArray()) }
    }.toString(Charsets.US_ASCII)

    /** One text part that stands alone or beside an attachment. */
    private fun textMail(text: String, encoding: String, beside: String? = null): String {
        val part = "Content-Type: text/plain; charset=utf-8\r\nContent-Transfer-Encoding: $encoding\r\n\r\n${encoded(text, encoding)}\r\n"
        if (beside == null) return "Subject: Big\r\nMIME-Version: 1.0\r\n$part"
        return "Subject: Big\r\nMIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=xx\r\n\r\n--xx\r\n$part--xx\r\n" +
            "Content-Type: application/pdf; name=a.pdf\r\nContent-Disposition: attachment; filename=a.pdf\r\n" +
            "Content-Transfer-Encoding: base64\r\n\r\n${encoded(beside, "base64")}\r\n--xx--\r\n"
    }

    @Test
    fun aHugeTextIsLoadedUpToALimit() = runBlocking {
        val line = "Grüße aus Köln, schönes Wetter ü\r\n"
        val text = line.repeat(5 * 1024 * 1024 / line.toByteArray().size)
        for (encoding in listOf("base64", "quoted-printable")) for (beside in listOf(null, "x")) {
            val body = run { deliverRaw(textMail(text, encoding, beside)); load(null) }
            val shown = body.text!!
            val case = "$encoding $beside"
            assertTrue(case, body.cut)
            assertTrue("$case ${shown.length}", shown.length in 1_000_000..2 * 1024 * 1024)
            assertEquals(case, text.take(shown.length - 10), shown.dropLast(10))
        }
    }

    @Test
    fun anOrdinaryTextIsNotCut() = runBlocking {
        deliverRaw(textMail("Grüße\r\n".repeat(15_000), "base64"))
        val body = load(null)
        assertFalse(body.cut)
        assertEquals(15_000, body.text!!.trim().lines().size)
    }

    @Test
    fun aHugeAttachmentStaysWhole() = runBlocking {
        val content = "0123456789".repeat(512 * 1024)
        deliverRaw(textMail("Hi", "base64", content))
        val body = load(null)
        assertFalse(body.cut)
        val target = File.createTempFile("download", null)
        server.download(INBOX, onlyUid(), body.attachments.single(), target)
        assertEquals(content, target.readText())
        target.delete()
        Unit
    }

    @Test
    fun ofAMessageWithAnUnreadableStructureTheBeginningIsLoaded() = runBlocking {
        val inner = "From: b@example.org\r\nSubject: Inner\r\n\r\nInner text"
        deliverRaw(
            "Subject: Big\r\nMIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=xx\r\n\r\n--xx\r\nContent-Type: text/plain\r\n\r\nFirst\r\n" +
                "--xx\r\nContent-Type: message/rfc822\r\n\r\n$inner\r\n--xx\r\nContent-Type: text/plain\r\nContent-Disposition: inline\r\n\r\n" +
                "Some more words.\r\n".repeat(12 * 1024 * 1024 / 18) + "\r\n--xx--\r\n",
        )
        val body = load(null)
        assertTrue(body.cut)
        assertTrue(body.text!!.startsWith("First"))
        assertTrue("${body.text.length}", body.text.length <= 2 * 1024 * 1024 + 100)
    }

    @Test
    fun manyHugeTextsAreNotLoadedAll() = runBlocking {
        val part = "--xx\r\nContent-Type: text/plain\r\n\r\n${"Some more words.\r\n".repeat(3 * 1024 * 1024 / 18)}\r\n"
        deliverRaw("Subject: Big\r\nMIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=xx\r\n\r\n${part.repeat(8)}--xx--\r\n")
        val body = load(null)
        assertTrue(body.cut)
        assertTrue("${body.text!!.length}", body.text.length <= 10 * 1024 * 1024 + 100)
    }

    /** The same with a server that can move and with an old one that cannot. */
    private fun movers(block: suspend (MailServer) -> Unit) {
        runBlocking { block(server) }
        RefusingServer(greenMail.imaps.port, hide = setOf("MOVE")) { "MOVE" in it }.use { proxy ->
            connect(ServerConfig("localhost", proxy.port, Security.TLS, USER)).use { runBlocking { block(it) } }
        }
    }

    private suspend fun uids(folder: String) = server.window(folder, 200).flags.keys

    @Test
    fun aMovedMessageLiesOnlyInTheTarget() = runBlocking {
        server.createFolder(FolderKind.ARCHIVE)
        movers { mover ->
            greenMail.purgeEmailFromAllMailboxes()
            repeat(3) { greenMail.deliver(user, "plain.eml") }
            val (first, second, third) = uids(INBOX).sorted()
            server.setFlag(INBOX, listOf(first), MessageFlag.SEEN, true)
            server.setFlag(INBOX, listOf(first), MessageFlag.FLAGGED, true)

            val moved = mover.move(INBOX, listOf(first, second), "Archive", server.window(INBOX, 1).uidValidity)

            assertEquals(setOf(first, second), moved.keys)
            assertEquals(setOf(third), uids(INBOX))
            assertEquals(moved.values.toSet(), uids("Archive"))
            val flags = server.window("Archive", 200).flags.getValue(moved.getValue(first))
            assertEquals(listOf(true, true), listOf(flags.seen, flags.flagged))
        }
    }

    @Test
    fun movingLeavesOtherMarkedMessagesAlone() = runBlocking {
        server.createFolder(FolderKind.ARCHIVE)
        movers { mover ->
            greenMail.purgeEmailFromAllMailboxes()
            repeat(2) { greenMail.deliver(user, "plain.eml") }
            val inbox = greenMail.managers.imapHostManager.getInbox(user)
            val (first, second) = inbox.messageUids.sorted()
            inbox.setFlags(jakarta.mail.Flags(jakarta.mail.Flags.Flag.DELETED), true, second, null, true)
            mover.move(INBOX, listOf(first), "Archive", null)
            assertEquals(listOf(second), inbox.messageUids.toList())
        }
    }

    @Test
    fun movingWhatIsNotThereAnyMoreIsNoProblem() = runBlocking {
        server.createFolder(FolderKind.ARCHIVE)
        movers { mover ->
            greenMail.deliver(user, "plain.eml")
            val uid = uids(INBOX).max()
            mover.move(INBOX, listOf(uid), "Archive", null)
            val before = uids("Archive")
            assertEquals(emptyMap<Long, Long>(), mover.move(INBOX, listOf(uid), "Archive", null))
            assertEquals(before, uids("Archive"))
        }
    }

    @Test
    fun aMoveThatCannotWorkChangesNothing() = runBlocking {
        server.createFolder(FolderKind.ARCHIVE)
        greenMail.deliver(user, "plain.eml")
        val uid = onlyUid()
        val other = server.window(INBOX, 200).uidValidity!! + 1
        movers { mover ->
            assertEquals(MailProblem.MESSAGE_GONE, fails { mover.move(INBOX, listOf(uid), "Archive", other) }.problem)
            assertEquals(MailProblem.SERVER, fails { mover.move(INBOX, listOf(uid), "Nowhere", null) }.problem)
        }
        assertEquals(setOf(uid), uids(INBOX))
        assertEquals(emptySet<Long>(), uids("Archive"))
    }

    @Test
    fun theServerIsSearchedForAllWords() = runBlocking {
        deliverText("Invoice", "for the bicycle")
        deliverText("Trip", "with the bicycle to Hamburg")
        deliverText("Greetings", "from here", from = "Eva Bicycle <eva@example.org>")
        deliverText("From Müller", "Käse")
        val (invoice, trip, greetings, umlaut) = uids(INBOX).sorted()

        assertEquals(listOf(greetings, trip, invoice), server.search(INBOX, listOf("bicycle")).uids)
        assertEquals(listOf(trip), server.search(INBOX, listOf("Hamburg", "bicycle")).uids)
        assertEquals(listOf(invoice), server.search(INBOX, listOf("invoice")).uids)
        assertEquals(listOf(umlaut), server.search(INBOX, listOf("Müller")).uids)
        assertEquals(emptyList<Long>(), server.search(INBOX, listOf("bicycle", "nowhere")).uids)
        assertEquals(emptyList<Long>(), server.search(INBOX, emptyList()).uids)
        assertEquals(server.window(INBOX, 1).uidValidity, server.search(INBOX, listOf("invoice")).uidValidity)

        val inbox = greenMail.managers.imapHostManager.getInbox(user)
        inbox.setFlags(jakarta.mail.Flags(jakarta.mail.Flags.Flag.DELETED), true, trip, null, true)
        assertEquals(listOf(greetings, invoice), server.search(INBOX, listOf("bicycle")).uids)
    }

    @Test
    fun aServerMayRefuseToSearchForUmlauts() {
        deliverText("From Müller", "Invoice")
        RefusingServer(greenMail.imaps.port) { "CHARSET" in it }.use { proxy ->
            connect(ServerConfig("localhost", proxy.port, Security.TLS, USER)).use {
                assertEquals(MailProblem.SERVER, fails { it.search(INBOX, listOf("Müller")) }.problem)
                assertEquals(1, runBlocking { it.search(INBOX, listOf("invoice")) }.uids.size)
            }
        }
    }

    @Test
    fun aSearchWordIsNeverACommand() = runBlocking {
        deliverText("Invoice", "for the bicycle")
        assertEquals(emptyList<Long>(), server.search(INBOX, listOf("a\" OR ALL \"")).uids)
        assertEquals(emptyList<Long>(), server.search(INBOX, listOf("x\r\nA1 LOGOUT")).uids)
        assertEquals(1, server.search(INBOX, listOf("invoice")).uids.size)
    }

    /** Time passes only when a test says so. */
    private class TestHost : PushHost {
        val timers = CopyOnWriteArrayList<Pair<Long, () -> Unit>>()
        val open = AtomicInteger()
        val awake = AtomicInteger()
        val waited = AtomicInteger()
        override val refreshMillis = 1_000_000L
        override fun startTimer(millis: Long, onTime: () -> Unit): AutoCloseable {
            timers += millis to onTime
            open.incrementAndGet()
            val closed = AtomicBoolean()
            return AutoCloseable { if (!closed.getAndSet(true)) open.decrementAndGet() }
        }
        override fun stayAwake() { awake.incrementAndGet() }
        override fun maySleep() { awake.decrementAndGet() }
    }

    private suspend fun until(what: () -> Boolean) = withTimeout(5_000) { while (!what()) delay(10) }

    /** [block] runs once the server listens. Afterwards nothing may be left. */
    private fun waiting(on: MailServer = server, block: suspend (TestHost, Deferred<WaitEnd>) -> Unit) = runBlocking {
        val host = TestHost()
        supervisorScope {
            val end = async { on.awaitChange(INBOX, host) { assertEquals(1, host.awake.get()); host.waited.incrementAndGet() } }
            until { host.waited.get() == 1 && host.awake.get() == 0 }
            block(host, end)
            end.join()
        }
        assertEquals(1, host.waited.get())
        assertEquals(0, host.awake.get())
        assertEquals(0, host.open.get())
    }

    @Test
    fun aNewMessageEndsTheWaiting() = waiting { host, end ->
        assertEquals(host.refreshMillis, host.timers.single().first)
        greenMail.deliver(user, "plain.eml")
        assertEquals(WaitEnd.CHANGED, withTimeout(5_000) { end.await() })
    }

    @Test
    fun theWaitingGoesOnAfterEachRefresh() = waiting { host, end ->
        for (round in 1..2) {
            host.timers.last().second()
            until { host.timers.size > round && host.awake.get() == 0 }
        }
        // The answer to the refresh comes in several lines, and each has a timer of its own.
        delay(300)
        assertFalse(end.isCompleted)
        greenMail.deliver(user, "plain.eml")
        assertEquals(WaitEnd.CHANGED, withTimeout(5_000) { end.await() })
    }

    @Test
    fun aServerWithoutIdleSaysSo() = runBlocking {
        val host = TestHost()
        RefusingServer(greenMail.imaps.port, hide = setOf("IDLE")) { false }.use { proxy ->
            connect(ServerConfig("localhost", proxy.port, Security.TLS, USER)).use {
                assertEquals(WaitEnd.NOT_SUPPORTED, it.awaitChange(INBOX, host) { host.waited.incrementAndGet() })
            }
        }
        assertEquals(listOf(0, 0), listOf(host.waited.get(), host.awake.get()))
    }

    @Test
    fun aServerThatHangsUpIsNoChange() = waiting { _, end ->
        greenMail.stop()
        val e = runCatching { withTimeout(10_000) { end.await() } }.exceptionOrNull()
        assertEquals(MailProblem.NO_CONNECTION, (e as? MailException)?.problem)
    }

    @Test
    fun theWaitingCanBeCancelled() = waiting { _, end ->
        assertTrue(measureTimeMillis { end.cancelAndJoin() } < 2_000)
        // The connection is closed, and the next call opens another one.
        assertEquals(0, server.window(INBOX, 10).flags.size)
    }

    @Test
    fun aRejectedPasswordIsNoWaiting() {
        val host = TestHost()
        connect(password = "wrong").use { other ->
            assertEquals(MailProblem.SIGN_IN, fails { other.awaitChange(INBOX, host) { host.waited.incrementAndGet() } }.problem)
        }
        assertEquals(listOf(0, 0), listOf(host.waited.get(), host.awake.get()))
    }

    /** The mail core does not notice that it was cancelled and would listen until something arrives. */
    @Test
    fun theWaitingCanBeCancelledWhileItConnects() = runBlocking {
        val host = TestHost()
        val connecting = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        val slow = object : TrustedSocketFactory {
            private val sockets = TestServer.sockets()
            override fun createSocket(socket: Socket?, host: String, port: Int, clientCertificateAlias: String?): Socket {
                connecting.countDown()
                goOn.await()
                return sockets.createSocket(socket, host, port, clientCertificateAlias)
            }
        }
        ImapMailServerFactory(slow, TestServer.parts, "test").open(greenMail.imapConfig(), PASSWORD).use { other ->
            supervisorScope {
                val end = async { other.awaitChange(INBOX, host) { host.waited.incrementAndGet() } }
                until { connecting.count == 0L }
                end.cancel()
                delay(200)
                goOn.countDown()
                try {
                    withTimeout(5_000) { end.join() }
                } finally {
                    other.close()
                }
            }
            assertEquals(listOf(0, 0), listOf(host.waited.get(), host.awake.get()))
            assertEquals(0, other.window(INBOX, 10).flags.size)
        }
    }
}
