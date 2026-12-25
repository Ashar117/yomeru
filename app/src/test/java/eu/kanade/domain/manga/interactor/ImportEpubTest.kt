package eu.kanade.domain.manga.interactor

import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

class ImportEpubTest {

    @Test
    fun `a title can't leave the folder of the books`() {
        sanitizeFileName("..") shouldBe "_"
        sanitizeFileName("../../Yomeru") shouldBe ".._.._Yomeru"
        sanitizeFileName("Dr. Who...") shouldBe "Dr. Who..."
    }

    @Test
    fun `a book that lost its file gets its old folder back`() {
        val library = listOf("The Well-00c0ffee", "The Well 2-00c0ffee", "Old Book", "Twins-00000001", "Twins-00000002")
        fun find(title: String, vararg onPhone: String) = lostFolder(title, library) { it in onPhone }

        find("The Well") shouldBe "The Well-00c0ffee"
        find("Old Book") shouldBe "Old Book"
        find("The Well", "The Well-00c0ffee") shouldBe null
        find("Twins") shouldBe null
        find("Twins", "Twins-00000001") shouldBe "Twins-00000002"
        find("Something new") shouldBe null
    }

    @Test
    fun `details keep every character`() {
        val odd = "A \"title\" with \\ and\r\n\ttabs"
        val details = Json.parseToJsonElement(detailsJson(odd, odd, odd, listOf(odd))).jsonObject

        listOf("title", "author", "description").forEach { details.getValue(it).jsonPrimitive.content shouldBe odd }
        details.getValue("genre").jsonArray.single().jsonPrimitive.content shouldBe odd
    }
}
