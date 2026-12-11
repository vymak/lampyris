package cz.vymak.lampyris.data.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ServerUrlTest {

    @Test
    fun `adds https to a bare domain`() {
        assertEquals("https://firefly.example.com", ServerUrl.normalize("firefly.example.com"))
        assertEquals("https://firefly.example.com", ServerUrl.normalize("  Firefly.Example.com/  "))
    }

    @Test
    fun `keeps scheme port and path and strips api suffix`() {
        assertEquals("http://192.168.0.107:30105", ServerUrl.normalize("http://192.168.0.107:30105/"))
        assertEquals("http://192.168.0.107:30105", ServerUrl.normalize("http://192.168.0.107:30105/api/v1"))
        assertEquals("https://example.com/firefly", ServerUrl.normalize("https://example.com/firefly/api/v1/"))
        assertEquals("https://example.com/firefly", ServerUrl.normalize("https://example.com/firefly/api"))
    }

    @Test
    fun `rejects unusable input`() {
        assertNull(ServerUrl.normalize(""))
        assertNull(ServerUrl.normalize("ftp://example.com"))
        assertNull(ServerUrl.normalize("http://"))
        assertNull(ServerUrl.normalize("exa mple.com"))
        assertNull(ServerUrl.normalize("https://example.com/?a=b"))
        assertNull(ServerUrl.normalize("https://user:pw@example.com"))
    }

    @Test
    fun `api base always ends with api v1 slash`() {
        assertEquals("https://example.com/firefly/api/v1/", ServerUrl.apiBase("https://example.com/firefly"))
        assertEquals("http://10.0.0.2:8080/api/v1/", ServerUrl.apiBase("http://10.0.0.2:8080"))
    }

    @Test
    fun `detects local hosts`() {
        assertTrue(ServerUrl.isLocalHost("http://192.168.0.107:30105"))
        assertTrue(ServerUrl.isLocalHost("http://10.1.2.3"))
        assertTrue(ServerUrl.isLocalHost("http://172.20.0.1"))
        assertTrue(ServerUrl.isLocalHost("http://truenas"))
        assertTrue(ServerUrl.isLocalHost("http://firefly.local"))
        assertTrue(ServerUrl.isLocalHost("http://localhost:8080"))
        assertFalse(ServerUrl.isLocalHost("http://172.32.0.1"))
        assertFalse(ServerUrl.isLocalHost("https://firefly.example.com"))
        assertFalse(ServerUrl.isLocalHost("http://8.8.8.8"))
    }

    @Test
    fun `detects cleartext`() {
        assertTrue(ServerUrl.isCleartext("http://192.168.0.107:30105"))
        assertFalse(ServerUrl.isCleartext("https://example.com"))
    }
}
