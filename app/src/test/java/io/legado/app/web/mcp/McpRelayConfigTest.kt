package io.legado.app.web.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpRelayConfigTest {
    @Test
    fun acceptsTlsEndpointsWithoutEmbeddedCredentials() {
        val url = checkNotNull(McpRelayConfig.parseAddress(" wss://relay.example/legado/connect "))
        assertTrue(url.isHttps)
        assertEquals("wss://relay.example/legado/connect", McpRelayConfig.create(url, "a".repeat(32)).address)
        assertEquals(url, McpRelayConfig.parseAddress("https://relay.example/legado/connect"))
        listOf(
            "ws://relay.example/legado/connect",
            "wss://user:pass@relay.example/legado/connect",
            "wss://relay.example/legado/connect?token=abc",
            "wss://relay.example/legado/connect#fragment",
            "wss://relay.example"
        ).forEach { assertNull(it, McpRelayConfig.parseAddress(it)) }
    }

    @Test
    fun acceptsOnlyBase64UrlTokensOfSupportedLength() {
        assertTrue(McpRelayConfig.validToken("aA0_-".repeat(8)))
        assertFalse(McpRelayConfig.validToken("a".repeat(31)))
        assertFalse(McpRelayConfig.validToken("a".repeat(129)))
        assertFalse(McpRelayConfig.validToken("a".repeat(32) + "\n"))
        assertFalse(McpRelayConfig.validToken("a".repeat(32) + "+"))
    }
}
