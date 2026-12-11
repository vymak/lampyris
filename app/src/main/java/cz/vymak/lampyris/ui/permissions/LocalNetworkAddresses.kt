package cz.vymak.lampyris.ui.permissions

import cz.vymak.lampyris.data.settings.ServerUrl
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

/**
 * Pure (JVM-testable, no Android, no DNS) classification of server addresses for the Android 17 local network
 * protection.
 *
 * Android's definition (developer.android.com/privacy-and-security/local-network-definition): a network on a
 * broadcast-capable interface (Wi-Fi, Ethernet), not cellular and not VPN, with the IPv4 ranges 169.254.0.0/16
 * (link-local), 100.64.0.0/10 (CGNAT), 10.0.0.0/8, 172.16.0.0/12 and 192.168.0.0/16; IPv6 link-local and directly
 * connected routes; multicast (224.0.0.0/4, ff00::/8) and 255.255.255.255. Loopback is not a local network.
 */
object LocalNetworkAddresses {

    /**
     * True when [serverUrl] points into the local network as far as can be told without a DNS lookup:
     * - an IP literal in one of Android's local ranges (IPv6 also unique-local fc00::/7 and site-local fec0::/10,
     *   which are only used on a LAN), see [isLocalNetworkAddress];
     * - a host name that [ServerUrl.isLocalHost] treats as local (`*.local`, `*.lan`, `*.home.arpa`, `*.internal`,
     *   dot-less names like `truenas`), except loopback names (`localhost`, `*.localhost`).
     *
     * Accepts a normalized URL, raw onboarding input (`192.168.0.107:30105`, `http://truenas:8080/`) or a bare host,
     * also an unbracketed IPv6 literal (`fd00::10`). A public name that resolves to a LAN address (split DNS) is only
     * recognised by [needsLocalNetworkPermissionResolved].
     */
    fun isLocalNetworkUrl(serverUrl: String?): Boolean {
        val host = hostOf(serverUrl) ?: return false
        literalAddress(host)?.let { return isLocalNetworkAddress(it) }
        if (isLoopbackName(host)) return false
        return ServerUrl.isLocalHost(urlForHost(host))
    }

    /**
     * Host of [serverUrl] in lower case, without brackets around IPv6 literals; null when there is none.
     * Accepts the same inputs as [isLocalNetworkUrl].
     */
    fun hostOf(serverUrl: String?): String? {
        val text = serverUrl?.trim().orEmpty()
        if (text.isEmpty()) return null
        bareIpv6(text)?.let { return it }
        val normalized = ServerUrl.normalize(text) ?: return null
        val host = try {
            URI(normalized).host
        } catch (e: Exception) {
            null
        }
        return host?.trim('[', ']')?.lowercase()?.takeIf { it.isNotEmpty() }
    }

    /** True when [host] is an IPv4 or IPv6 literal (no DNS lookup is needed to know its address). */
    fun isIpLiteral(host: String): Boolean = literalAddress(host) != null

    /** True for `localhost`, `*.localhost` and loopback literals (127.0.0.0/8, ::1). */
    fun isLoopbackHost(host: String): Boolean =
        isLoopbackName(host) || literalAddress(host)?.isLoopbackAddress == true

    /** True when [address] is in one of Android's local network ranges (see the class comment). */
    fun isLocalNetworkAddress(address: InetAddress): Boolean = when (address) {
        is Inet4Address -> isLocalIpv4(address.address)
        is Inet6Address -> {
            val bytes = address.address
            when {
                isIpv4Mapped(bytes) -> isLocalIpv4(bytes.copyOfRange(12, 16)) // ::ffff:a.b.c.d
                address.isLoopbackAddress || address.isAnyLocalAddress -> false
                address.isLinkLocalAddress -> true // fe80::/10
                address.isSiteLocalAddress -> true // fec0::/10 (deprecated, LAN only)
                address.isMulticastAddress -> true // ff00::/8
                ((bytes[0].toInt() and 0xFF) and 0xFE) == 0xFC -> true // fc00::/7 unique local addresses
                else -> false
            }
        }
        else -> false
    }

    private fun isIpv4Mapped(bytes: ByteArray): Boolean = bytes.size == 16 &&
        (0 until 10).all { bytes[it] == 0.toByte() } && bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()

    private fun isLocalIpv4(bytes: ByteArray): Boolean {
        if (bytes.size != 4) return false
        val a = bytes[0].toInt() and 0xFF
        val b = bytes[1].toInt() and 0xFF
        return a == 10 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254) ||
            (a == 100 && b in 64..127) ||
            a in 224..239 ||
            bytes.all { it == 0xFF.toByte() }
    }

    private fun isLoopbackName(host: String): Boolean = host == "localhost" || host.endsWith(".localhost")

    /**
     * Parses [host] as an IP literal WITHOUT any DNS lookup: strict dotted-quad IPv4 (no "1.2.3" shorthand) or an
     * IPv6 literal (an optional zone id "%wlan0" is ignored). Null for host names.
     */
    private fun literalAddress(host: String): InetAddress? {
        val text = host.trim('[', ']')
        val parts = text.split('.')
        if (parts.size == 4 && parts.all { it.length in 1..3 && it.all(Char::isDigit) }) {
            val values = parts.map { it.toInt() }
            if (values.any { it > 255 }) return null
            return InetAddress.getByAddress(ByteArray(4) { values[it].toByte() })
        }
        val withoutZone = text.substringBefore('%')
        if (withoutZone.count { it == ':' } >= 2 && withoutZone.all { it.isHexDigitOrSeparator() }) {
            // Only reached for a syntactically plain IPv6 literal, which InetAddress parses without a lookup.
            return try {
                InetAddress.getByName(withoutZone)
            } catch (e: Exception) {
                null
            }
        }
        return null
    }

    /** "fd00::10" or "[fd00::10]" typed without a scheme is not a URL that [ServerUrl.normalize] accepts. */
    private fun bareIpv6(text: String): String? {
        if (text.contains("://")) return null
        val candidate = text.removePrefix("[").removeSuffix("]")
        if (candidate.count { it == ':' } < 2) return null
        if (!candidate.substringBefore('%').all { it.isHexDigitOrSeparator() }) return null
        return candidate.lowercase().takeIf { literalAddress(it) != null }
    }

    private fun urlForHost(host: String): String = if (host.contains(':')) "http://[$host]" else "http://$host"

    private fun Char.isHexDigitOrSeparator(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F' ||
        this == ':' || this == '.'
}
