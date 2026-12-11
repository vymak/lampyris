package cz.vymak.lampyris.data.settings

import java.net.InetAddress
import java.net.URI

/** Helpers for the server address the user types during onboarding. */
object ServerUrl {

    /**
     * Normalizes user input to `scheme://host[:port][/path]` without a trailing slash and without `/api/v1`.
     * A missing scheme becomes https://. Returns null for input that is not a usable http(s) URL.
     *
     * Examples: "firefly.example.com" -> "https://firefly.example.com",
     * "http://192.168.0.10:8080/" -> "http://192.168.0.10:8080",
     * "https://example.com/firefly/api/v1" -> "https://example.com/firefly".
     */
    fun normalize(input: String): String? {
        var text = input.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        if (!text.contains("://")) text = "https://$text"
        val uri = try {
            URI(text)
        } catch (e: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
        if (uri.rawQuery != null || uri.rawFragment != null || uri.rawUserInfo != null) return null
        var path = (uri.rawPath ?: "").trimEnd('/')
        for (suffix in listOf("/api/v1", "/api")) {
            if (path.endsWith(suffix, ignoreCase = true)) {
                path = path.dropLast(suffix.length).trimEnd('/')
                break
            }
        }
        val port = if (uri.port != -1) ":${uri.port}" else ""
        val hostPart = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        return "$scheme://${hostPart.lowercase()}$port$path"
    }

    /** Base URL for Retrofit: always ends with "/api/v1/". */
    fun apiBase(normalized: String): String = normalized.trimEnd('/') + "/api/v1/"

    fun isCleartext(normalized: String): Boolean = normalized.startsWith("http://", ignoreCase = true)

    /**
     * True for hosts that are only reachable on a local network (private IPv4 ranges, loopback, link-local,
     * IPv6 ULA, *.local, *.lan, *.home.arpa and dot-less names). Plain HTTP is a smaller risk there.
     * Does no DNS lookup.
     */
    fun isLocalHost(normalized: String): Boolean {
        val host = try {
            URI(normalized).host?.trim('[', ']')?.lowercase()
        } catch (e: Exception) {
            null
        } ?: return false
        if (host == "localhost" || !host.contains('.') && !host.contains(':')) return true
        if (host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa") ||
            host.endsWith(".internal") || host.endsWith(".localhost")
        ) return true
        val ipv4 = host.split('.').mapNotNull { it.toIntOrNull() }
        if (ipv4.size == 4 && host.split('.').size == 4 && ipv4.all { it in 0..255 }) {
            val (a, b) = ipv4
            return a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
                (a == 169 && b == 254) || (a == 100 && b in 64..127)
        }
        if (host.contains(':')) {
            return runCatching {
                val address = InetAddress.getByName(host) // literal IPv6: parsed, no lookup
                address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress ||
                    host.startsWith("fc") || host.startsWith("fd")
            }.getOrDefault(false)
        }
        return false
    }
}
