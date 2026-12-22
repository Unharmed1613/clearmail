package eu.clearmail.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class StringsTest {
    private val english = read("values")
    private val german = read("values-de")

    @Test
    fun bothLanguagesHaveTheSameTexts() {
        assertEquals(english.keys, german.keys)
    }

    @Test
    fun placeholdersMatch() {
        val placeholder = Regex("%(\\d+\\$)?[ds]")
        for ((name, text) in english) {
            assertEquals(
                name,
                placeholder.findAll(text).map { it.value }.toSet(),
                placeholder.findAll(german.getValue(name)).map { it.value }.toSet(),
            )
        }
    }

    @Test
    fun foreignNamesAreNotUsedToDescribeTheApp() {
        for ((name, text) in english + german) {
            // The info screen says that the app is NOT open source.
            if (name == "source_visible") continue
            for (word in listOf("Thunderbird", "K-9", "Open Source")) {
                assertTrue("$name: $word", !text.contains(word, ignoreCase = true))
            }
        }
    }

    private fun read(folder: String): Map<String, String> {
        val file = File("src/main/res/$folder/strings.xml")
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        return (0 until root.childNodes.length).map { root.childNodes.item(it) }
            .filterIsInstance<Element>()
            .filter { it.getAttribute("translatable") != "false" }
            .associate { it.getAttribute("name") to it.textContent }
    }
}
