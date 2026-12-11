package cz.vymak.lampyris.ui.permissions

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.net.InetAddress

class LocalNetworkAddressesTest {

    @ParameterizedTest
    @ValueSource(
        strings = [
            // Normalized URLs and raw onboarding input with private IPv4 literals (RFC 1918).
            "http://192.168.0.107:30105",
            "192.168.0.107:30105",
            "192.168.0.107",
            "https://192.168.1.10/firefly",
            "http://10.0.0.5",
            "10.255.255.254:8080",
            "http://172.16.0.1",
            "http://172.31.255.255:8443",
            // Link-local and carrier-grade NAT (Tailscale and similar use 100.64.0.0/10).
            "http://169.254.10.20",
            "http://100.64.0.1",
            "http://100.127.255.254",
            // IPv6: unique local, link-local, IPv4-mapped private, with and without brackets.
            "http://[fd00::10]:8080",
            "[fd12:3456:789a::1]",
            "fd00::10",
            "http://[fe80::1]",
            "http://[::ffff:192.168.0.1]",
            // Local host names (no DNS lookup).
            "http://truenas:30105",
            "truenas",
            "https://firefly.local",
            "http://nas.lan",
            "https://firefly.home.arpa",
            "http://firefly.internal",
        ],
    )
    fun `local network addresses`(url: String) {
        assertTrue(LocalNetworkAddresses.isLocalNetworkUrl(url), url)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            // Public hosts and addresses.
            "https://firefly.example.com",
            "firefly.example.cz",
            "http://8.8.8.8",
            "http://172.32.0.1",
            "http://172.15.255.255",
            "http://192.169.0.1",
            "http://100.128.0.1",
            "http://100.63.255.255",
            "http://[2001:db8::1]",
            "2a00:1450:4001:80b::200e",
            // Loopback is not a local network (no broadcast-capable interface).
            "http://localhost:8080",
            "http://firefly.localhost",
            "http://127.0.0.1:8080",
            "http://[::1]",
            // Unusable input.
            "",
            "   ",
            "ftp://192.168.0.1",
            "http://",
            "192.168.0.1 extra",
            "http://256.1.1.1",
        ],
    )
    fun `not local network addresses`(url: String) {
        assertFalse(LocalNetworkAddresses.isLocalNetworkUrl(url), url)
    }

    @Test
    fun `null is not local`() {
        assertFalse(LocalNetworkAddresses.isLocalNetworkUrl(null))
        assertNull(LocalNetworkAddresses.hostOf(null))
    }

    @Test
    fun `host of urls and bare literals`() {
        assertEquals("192.168.0.107", LocalNetworkAddresses.hostOf("http://192.168.0.107:30105"))
        assertEquals("192.168.0.107", LocalNetworkAddresses.hostOf(" 192.168.0.107:30105/ "))
        assertEquals("firefly.example.cz", LocalNetworkAddresses.hostOf("https://Firefly.Example.cz/api/v1"))
        assertEquals("fd00::10", LocalNetworkAddresses.hostOf("http://[fd00::10]:8080"))
        assertEquals("fd00::10", LocalNetworkAddresses.hostOf("fd00::10"))
        assertEquals("fd00::10", LocalNetworkAddresses.hostOf("[fd00::10]"))
        assertNull(LocalNetworkAddresses.hostOf("not a url"))
    }

    @Test
    fun `ip literals are recognised without dns`() {
        assertTrue(LocalNetworkAddresses.isIpLiteral("192.168.0.107"))
        assertTrue(LocalNetworkAddresses.isIpLiteral("fd00::10"))
        assertTrue(LocalNetworkAddresses.isIpLiteral("[fe80::1]"))
        assertFalse(LocalNetworkAddresses.isIpLiteral("truenas"))
        assertFalse(LocalNetworkAddresses.isIpLiteral("firefly.example.com"))
        // Legacy shorthand forms that InetAddress would accept are treated as names.
        assertFalse(LocalNetworkAddresses.isIpLiteral("192.168.1"))
        assertFalse(LocalNetworkAddresses.isIpLiteral("1.2.3.256"))
    }

    @Test
    fun `loopback hosts`() {
        assertTrue(LocalNetworkAddresses.isLoopbackHost("localhost"))
        assertTrue(LocalNetworkAddresses.isLoopbackHost("app.localhost"))
        assertTrue(LocalNetworkAddresses.isLoopbackHost("127.0.0.1"))
        assertTrue(LocalNetworkAddresses.isLoopbackHost("::1"))
        assertFalse(LocalNetworkAddresses.isLoopbackHost("192.168.0.1"))
        assertFalse(LocalNetworkAddresses.isLoopbackHost("truenas"))
    }

    @Test
    fun `resolved addresses use the android local network ranges`() {
        fun local(literal: String) = LocalNetworkAddresses.isLocalNetworkAddress(InetAddress.getByName(literal))

        assertTrue(local("192.168.0.107"))
        assertTrue(local("10.1.2.3"))
        assertTrue(local("172.20.0.1"))
        assertTrue(local("169.254.1.1"))
        assertTrue(local("100.100.100.100"))
        assertTrue(local("224.0.0.251")) // mDNS multicast
        assertTrue(local("255.255.255.255"))
        assertTrue(local("fe80::1"))
        assertTrue(local("fd00::1"))
        assertTrue(local("fc00::1"))
        assertTrue(local("ff02::fb"))

        assertFalse(local("127.0.0.1"))
        assertFalse(local("0.0.0.0"))
        assertFalse(local("8.8.8.8"))
        assertFalse(local("172.32.0.1"))
        assertFalse(local("::1"))
        assertFalse(local("::"))
        assertFalse(local("2001:4860:4860::8888"))
    }
}
