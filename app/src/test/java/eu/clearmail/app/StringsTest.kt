package eu.clearmail.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class StringsTest {
    private val folders = File("src/main/res").listFiles { file -> File(file, "strings.xml").isFile }!!.map { it.name }.sorted()
    private val english = read("values")

    /** The plural forms Android asks for in languages that need more or fewer than "one" and "other". */
    private val forms = mapOf(
        "ar" to "zero one two few many other", "es" to "one many other", "fr" to "one many other", "in" to "other", "it" to "one many other",
        "pl" to "one few many other", "pt" to "one many other", "ru" to "one few many other", "sl" to "one two few other",
        "uk" to "one few many other", "b+zh+Hans" to "other", "b+zh+Hant" to "other",
    )

    @Test
    fun thereAre17Languages() = assertEquals(17, folders.size)

    @Test
    fun allLanguagesHaveTheSameTexts() {
        for (folder in folders) assertEquals(folder, english.keys, read(folder).keys)
    }

    @Test
    fun theInfoPageIsInAllLanguages() {
        for (folder in folders) assertTrue(folder, File("src/main/res/$folder/strings_info_page.xml").isFile)
    }

    @Test
    fun pluralsHaveTheFormsOfTheLanguage() {
        for (folder in folders) {
            val expected = (forms[folder.removePrefix("values-")] ?: "one other").split(' ')
            for ((name, texts) in read(folder)) if ("" !in texts) assertEquals("$folder $name", expected, texts.keys.toList())
        }
    }

    @Test
    fun placeholdersMatch() {
        val placeholder = Regex("%(\\d+\\$)?[ds]")
        fun holes(text: String) = placeholder.findAll(text).map { it.value }.sorted().toList()
        for (folder in folders) for ((name, texts) in read(folder)) for ((form, text) in texts) {
            val source = english.getValue(name)
            val expected = holes(source[""] ?: source.getValue("other"))
            // One message is sometimes named without its number, in Arabic also none and two.
            val withoutNumber = form in listOf("zero", "one", "two") && holes(text) == expected.filterNot { it.endsWith("d") }
            if (!withoutNumber) assertEquals("$folder $name $form", expected, holes(text))
        }
    }

    @Test
    fun foreignNamesAreNotUsedToDescribeTheApp() {
        for (folder in folders) for ((name, texts) in read(folder)) for (word in listOf("Thunderbird", "K-9", "Open Source")) {
            assertTrue("$folder $name: $word", texts.values.none { it.contains(word, ignoreCase = true) })
        }
    }

    /** The texts by name; a text without plural forms has the form "". */
    private fun read(folder: String): Map<String, Map<String, String>> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/$folder/strings.xml")).documentElement
        return root.elements().filter { it.getAttribute("translatable") != "false" }.associate { entry ->
            val items = entry.elements()
            entry.getAttribute("name") to if (items.isEmpty()) mapOf("" to entry.textContent) else items.associate { it.getAttribute("quantity") to it.textContent }
        }
    }

    private fun Element.elements() = (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()
}
