package app.yomeru.ai

import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Base64
import java.util.zip.ZipInputStream

class ComputerSetupTest {

    private val setup = ComputerSetup(
        version = "1.2.3",
        asset = { File("src/main/assets/ai/$it").readText() },
        known = { JsonObject(emptyMap()) },
    )

    private suspend fun ask(
        body: String,
        method: String = "POST",
        path: String = "/setup",
        origin: String? = "http://192.168.1.5:8787",
    ) = setup.answer(
        method = method,
        path = path,
        headers = mapOf("host" to "192.168.1.5:8787") + listOfNotNull(origin?.let { "origin" to it }),
        body = body,
        linkPath = "/mcp/secret",
    )

    @Test
    fun `a computer gets the link for the code`() = runTest {
        // Nobody looks at the page on the phone.
        ask("", method = "GET", path = "/").status shouldBe 404
        ask("").status shouldBe 404

        setup.open()
        ask("", method = "GET", path = "/").body!! shouldContain "<title>Connect an AI to Yomeru</title>"
        val answer = ask(setup.code.value!!)
        answer.status shouldBe 200
        val json = Json.parseToJsonElement(answer.body!!).jsonObject
        json.text("link") shouldBe "http://192.168.1.5:8787/mcp/secret"

        val files = mutableMapOf<String, String>()
        ZipInputStream(Base64.getDecoder().decode(json.text("bundle")).inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.forEach { files[it.name] = zip.readBytes().decodeToString() }
        }
        files.keys shouldContainExactlyInAnyOrder listOf("manifest.json", "bridge.js", "link.json", "known.json")
        files["link.json"] shouldBe "\"http://192.168.1.5:8787/mcp/secret\""
        Json.parseToJsonElement(files["manifest.json"]!!).jsonObject.text("version") shouldBe "1.2.3"

        setup.close()
        ask(setup.code.value.orEmpty()).status shouldBe 404
    }

    @Test
    fun `nobody can guess the code`() = runTest {
        setup.open()
        val code = setup.code.value!!
        // Another web page in the same browser, and something that isn't a browser.
        ask(code, origin = "https://evil.example").status shouldBe 403
        ask(code, origin = null).status shouldBe 403

        repeat(5) { ask("wrong").status shouldBe 403 }
        ask(code).status shouldBe 404
        setup.open()
        setup.code.value shouldNotBe null
    }
}
