package com.invoke.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerProfileTest {

    @Test
    fun `new profile normalizes the base url`() {
        val profile = ServerProfile.new("Home", "https://192.168.1.10:9090/", isTailscale = false)
        assertEquals("https://192.168.1.10:9090/", profile.baseUrl)
        assertFalse(profile.isTailscale)
        assertEquals("Home", profile.name)
    }

    @Test
    fun `new profile trims whitespace and marks tailscale`() {
        val profile = ServerProfile.new("  Tailscale  ", "  https://mybox:8443  ", isTailscale = true)
        assertEquals("Tailscale", profile.name)
        assertEquals("https://mybox:8443/", profile.baseUrl)
        assertTrue(profile.isTailscale)
    }

    @Test
    fun `profiles get unique ids`() {
        val a = ServerProfile.new("a", "https://a.example.com", isTailscale = false)
        val b = ServerProfile.new("b", "https://b.example.com", isTailscale = false)
        assertTrue(a.id != b.id)
    }
}
