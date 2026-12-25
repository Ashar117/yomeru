package app.yomeru.move

import java.net.InetAddress

/**
 * What the code on the old phone says: the addresses it can be reached at, the fingerprint of its certificate, and the
 * key to its library.
 */
data class MoveCode(val hosts: List<String>, val port: Int, val certificate: String, val key: String) {

    override fun toString() = (listOf(START, certificate, key, port.toString()) + hosts).joinToString("/")

    companion object {
        private const val START = "yomeru-move-1"

        // Anything else that looks like it would be asked for in the internet.
        private const val BYTE = """(25[0-5]|2[0-4]\d|1?\d?\d)"""
        private val number = Regex("""$BYTE(\.$BYTE){3}""")

        /** Null for every other code. */
        fun parse(text: String): MoveCode? {
            val parts = text.trim().split('/')
            if (parts.size < 5 || parts[0] != START) return null
            val port = parts[3].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            // Only numbers of the own network, so a code from a web page can't fetch a library from the internet.
            val hosts = parts.drop(4).filter { host ->
                number.matches(host) &&
                    InetAddress.getByName(host).let { it.isSiteLocalAddress || it.isLoopbackAddress }
            }
            if (hosts.isEmpty()) return null
            return MoveCode(hosts, port, certificate = parts[1], key = parts[2])
        }
    }
}
