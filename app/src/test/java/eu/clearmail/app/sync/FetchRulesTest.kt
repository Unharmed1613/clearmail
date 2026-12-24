package eu.clearmail.app.sync

import eu.clearmail.app.mail.Flags
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MessageHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val HOUR = 60 * 60 * 1000L
private const val NOW = 1_800_000_000_000

class FetchRulesTest {
    private fun header(uid: Long = 11, seen: Boolean = false, receivedAt: Long = NOW, messageId: String? = "<a@x>") = MessageHeader(
        uid, messageId, null, null, null, null, null, "", "", "", "", null, receivedAt, 1, Flags(seen, flagged = false, answered = false),
    )

    @Test
    fun theFirstFetchBringsNothingNew() = assertFalse(isNew(header(), newestUid = null, fetchedAt = null))

    @Test
    fun anUnreadMessageAboveTheNewestIsNew() = assertTrue(isNew(header(), newestUid = 10, fetchedAt = NOW - HOUR))

    @Test
    fun aReadMessageIsNotNew() = assertFalse(isNew(header(seen = true), newestUid = 10, fetchedAt = NOW - HOUR))

    @Test
    fun olderMessagesThatAreLoadedAreNotNew() = assertFalse(isNew(header(uid = 10), newestUid = 10, fetchedAt = NOW - HOUR))

    @Test
    fun anOldMessagePutBackIntoTheInboxIsNotNew() =
        assertFalse(isNew(header(receivedAt = NOW - 24 * HOUR - 1), newestUid = 10, fetchedAt = NOW))

    @Test
    fun aWrongClockOfTheServerDoesNotHideAMessage() =
        assertTrue(isNew(header(receivedAt = NOW - 23 * HOUR), newestUid = 10, fetchedAt = NOW))

    @Test
    fun theKeyOutlivesANewUidWhenThereIsAMessageId() {
        assertEquals("<a@x>", announcementKey(header(uid = 1), 7))
        assertEquals("<a@x>", announcementKey(header(uid = 2), 8))
        assertEquals("uid 7 1", announcementKey(header(uid = 1, messageId = null), 7))
        assertEquals("uid 7 2", announcementKey(header(uid = 2, messageId = " "), 7))
    }

    private fun due(problem: MailProblem?, failures: Int, triedAt: Long?) = dueInBackground(problem, failures, triedAt, NOW)

    @Test
    fun everyAccountIsDueUnlessItsPasswordIsRejected() {
        assertTrue(due(null, 0, NOW))
        for (problem in listOf(MailProblem.NO_CONNECTION, MailProblem.SERVER, MailProblem.CERTIFICATE)) assertTrue(due(problem, 50, NOW))
    }

    @Test
    fun aRejectedPasswordIsTriedTwiceAndThenRarely() {
        assertTrue(due(MailProblem.SIGN_IN, 1, NOW))
        assertFalse(due(MailProblem.SIGN_IN, 2, NOW - 6 * HOUR + 1))
        assertTrue(due(MailProblem.SIGN_IN, 2, NOW - 6 * HOUR))
        assertTrue(due(MailProblem.SIGN_IN, 2, null))
    }

    @Test
    fun aClockThatWasSetBackDoesNotStopTheTrying() = assertTrue(due(MailProblem.SIGN_IN, 9, NOW + HOUR))

    @Test
    fun theUserLearnsOfARejectedPasswordAfterTheSecondTime() {
        assertFalse(shouldTell(MailProblem.SIGN_IN, 1, NOW, NOW))
        assertTrue(shouldTell(MailProblem.SIGN_IN, 2, NOW, NOW))
    }

    @Test
    fun otherProblemsAreToldAfterADayWithoutAFetch() {
        assertFalse(shouldTell(MailProblem.NO_CONNECTION, 90, NOW - 24 * HOUR, NOW))
        assertTrue(shouldTell(MailProblem.NO_CONNECTION, 1, NOW - 24 * HOUR - 1, NOW))
        assertFalse(shouldTell(MailProblem.SERVER, 90, null, NOW))
        assertFalse(shouldTell(null, 0, 0, NOW))
    }
}
