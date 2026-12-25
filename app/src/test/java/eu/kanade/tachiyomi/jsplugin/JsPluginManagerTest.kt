package eu.kanade.tachiyomi.jsplugin

import eu.kanade.tachiyomi.jsplugin.model.JsPlugin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JsPluginManagerTest {

    private val own = plugin(version = "1.9", store = "https://own")
    private val stranger = plugin(version = "99", store = "https://stranger")
    private val stores = setOf("https://own", "https://stranger")

    private fun plugin(version: String, store: String, id: String = "plugin") = JsPlugin(
        id = id,
        name = "Plugin",
        site = "https://site",
        lang = "English",
        version = version,
        url = "$store/plugin.js",
        iconUrl = "",
        repositoryUrl = store,
    )

    @Test
    fun `another store can't replace an installed plugin`() {
        val installedFrom = mapOf("plugin" to "https://own")

        assertEquals(listOf(own), newestPlugins(listOf(own, stranger), installedFrom, stores))
        // The own store may be offline, that must not let the stranger in.
        assertEquals(emptyList<JsPlugin>(), newestPlugins(listOf(stranger), installedFrom, stores))
    }

    @Test
    fun `any store can update a plugin whose store is gone`() {
        val installedFrom = mapOf("plugin" to "https://removed")

        assertEquals(listOf(stranger), newestPlugins(listOf(own, stranger), installedFrom, stores))
    }

    @Test
    fun `the newest version of a plugin that isn't installed wins`() {
        val newer = plugin(version = "1.10", store = "https://stranger")

        assertEquals(listOf(newer), newestPlugins(listOf(own, newer), emptyMap(), stores))
    }

    @Test
    fun `an id can't point to another folder`() {
        assertTrue(own.hasSafeId())
        assertFalse(plugin(version = "1", store = "", id = "../../shared_prefs/x").hasSafeId())
    }
}
