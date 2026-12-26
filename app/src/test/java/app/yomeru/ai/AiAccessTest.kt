package app.yomeru.ai

import android.app.Application
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import java.net.InetAddress

class AiAccessTest {

    @Test
    @Suppress("DEPRECATION")
    fun `only the Wi-Fi gets in`() {
        val networks = mapOf(
            "10.1.2.3" to listOf(NetworkCapabilities.TRANSPORT_CELLULAR),
            "10.8.0.2" to listOf(NetworkCapabilities.TRANSPORT_VPN, NetworkCapabilities.TRANSPORT_WIFI),
            "192.168.1.5" to listOf(NetworkCapabilities.TRANSPORT_WIFI),
        ).mapKeys { mockk<Network>(name = it.key) to InetAddress.getByName(it.key) }
        val manager = mockk<ConnectivityManager> {
            every { allNetworks } returns networks.keys.map { it.first }.toTypedArray()
            networks.forEach { (network, transports) ->
                every { getNetworkCapabilities(network.first) } returns mockk {
                    every { hasTransport(any()) } answers { firstArg<Int>() in transports }
                }
                every { getLinkProperties(network.first) } returns mockk {
                    every { linkAddresses } returns
                        listOf(mockk<LinkAddress> { every { address } returns network.second })
                }
            }
        }
        val app = mockk<Application> {
            every { getSystemService(any<String>()) } returns manager
            every { getSystemService(ConnectivityManager::class.java) } returns manager
        }
        val ai = AiAccess(app, InMemoryPreferenceStore())

        val called = listOf("192.168.1.5", "127.0.0.1", "10.1.2.3", "10.8.0.2")
        called.filter { ai.isOpenAt(InetAddress.getByName(it)) } shouldBe listOf("192.168.1.5", "127.0.0.1")
        ai.updateWifiAddress()
        ai.wifiAddress.value shouldBe "http://192.168.1.5:8787"
    }

    @Test
    fun `without a key nobody gets in`() {
        AiAccess.opens(AiAccess.path("key"), "key") shouldBe true
        AiAccess.opens(AiAccess.wifiPath("key"), "key") shouldBe true
        AiAccess.wifiPath("key") shouldNotBe AiAccess.path("key")
        AiAccess.opens(AiAccess.path("other"), "key") shouldBe false
        // Everybody can work this one out.
        AiAccess.opens(AiAccess.path(""), "") shouldBe false
        AiAccess.opens(AiAccess.wifiPath(""), "") shouldBe false
    }

    @Test
    fun `the key only leaves the phone encrypted`() {
        AiAccess.relayUrl("yomeru-relay.me.workers.dev/") shouldBe "https://yomeru-relay.me.workers.dev"
        AiAccess.relayUrl("http://yomeru-relay.me.workers.dev/mcp/abc") shouldBe "https://yomeru-relay.me.workers.dev"
        // A relay on the computer, to try it out
        AiAccess.relayUrl("http://10.0.2.2:8790") shouldBe "http://10.0.2.2:8790"
    }
}
