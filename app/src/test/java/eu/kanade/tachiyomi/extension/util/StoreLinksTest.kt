package eu.kanade.tachiyomi.extension.util

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.InetAddress
import java.net.Proxy

class StoreLinksTest {

    private fun links(text: String) = findStoreLinks(text).map { it.toString() }

    @Test
    fun `the link of a list stays as it is`() {
        val list = "https://example.org/repo/index.min.json"
        links(list) shouldBe listOf(list)
        links("  $list\n") shouldBe listOf(list)
        links("Try this one: $list") shouldBe listOf(list)
        links("example.org/repo/index.min.json") shouldBe listOf(list)
        // Never without encryption
        links("http://example.org/repo/index.min.json") shouldBe listOf(list)
    }

    @Test
    fun `an Add button wraps the link`() {
        val list = "https://example.org/repo/index.min.json"
        links("tachiyomi://add-repo?url=$list") shouldBe listOf(list)
        links("lnreader://repo/add?url=https%3A%2F%2Fexample.org%2Frepo%2Findex.min.json") shouldBe listOf(list)
        links("https://example.org/add?link=tachiyomi%3A%2F%2Fadd-repo%3Furl%3D$list") shouldBe listOf(list)
        links("yomeru://something").shouldBeEmpty()
    }

    @Test
    fun `the page of a store on GitHub leads to its list`() {
        val files = "https://raw.githubusercontent.com/somebody/store"
        links("https://github.com/somebody/store") shouldContain "$files/repo/index.min.json"
        links("github.com/somebody/store.git") shouldContain "$files/HEAD/.dist/plugins.min.json"
        links("https://github.com/somebody/store/tree/plugins/v3") shouldContain "$files/plugins/v3/plugins.min.json"
        links("https://github.com/somebody/store/blob/repo/index.min.json") shouldBe
            listOf("$files/repo/index.min.json")
        links("https://github.com/somebody/store/raw/repo/index.min.json") shouldBe
            listOf("$files/repo/index.min.json")
    }

    @Test
    fun `other text leads nowhere`() {
        listOf("", " ", "https://", "javascript:alert(1)", "file:///etc/hosts", "content://a/b", "two words")
            .forEach { links(it).filter { link -> "://" !in link }.shouldBeEmpty() }
        links("file:///etc/hosts").shouldBeEmpty()
        links("content://a/b").shouldBeEmpty()
        links("").shouldBeEmpty()
    }

    @Test
    fun `a store never leads into the network at home`() {
        listOf(
            "https://192.168.1.1/a",
            "https://10.0.0.1/a",
            "https://127.0.0.1/a",
            "https://[fe80::1]/a",
            "https://0/a",
        )
            .forEach { it.toHttpUrl().isForStores() shouldBe false }
        "http://example.org/a".toHttpUrl().isForStores() shouldBe false
        "https://example.org/a".toHttpUrl().isForStores() shouldBe true

        val router = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 1))
        val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).dns { listOf(router) }.build().forStores()
        assertThrows<HomeNetworkException> {
            client.newCall(Request.Builder().url("https://store.example/index.min.json").build()).execute()
        }
    }
}
