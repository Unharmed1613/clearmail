package eu.clearmail.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageSendersTest {
    private val db = testDb()
    private val senders = db.imageSenders()

    @After fun tearDown() = db.close()

    @Test
    fun theSpellingOfAnAddressDoesNotMatter() = runBlocking {
        senders.allow(ImageSender("News@Example.org"))
        senders.allow(ImageSender("news@example.ORG"))
        assertTrue(senders.allowed("NEWS@example.org"))
        assertFalse(senders.allowed("news@example.com"))
        assertEquals(1, senders.observeAll().first().size)
        senders.remove("news@example.org")
        assertFalse(senders.allowed("News@Example.org"))
    }

    @Test
    fun theyComeSorted() = runBlocking {
        for (address in listOf("c@example.org", "B@example.org", "a@example.org")) senders.allow(ImageSender(address))
        assertEquals(listOf("a@example.org", "B@example.org", "c@example.org"), senders.observeAll().first().map { it.address })
    }
}
