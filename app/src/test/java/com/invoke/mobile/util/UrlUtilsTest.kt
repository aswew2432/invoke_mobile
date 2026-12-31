package com.invoke.mobile.util

import com.invoke.mobile.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlUtilsTest {

    private fun valid(input: String): ServerUrl {
        val result = UrlUtils.validate(input, R.string.error_invalid_url)
        assertTrue("Expected '$input' to be valid", result is UrlValidation.Valid)
        return (result as UrlValidation.Valid).value
    }

    private fun invalid(input: String): Int {
        val result = UrlUtils.validate(input, R.string.error_invalid_url)
        assertTrue("Expected '$input' to be invalid", result is UrlValidation.Invalid)
        return (result as UrlValidation.Invalid).errorRes
    }

    @Test
    fun `plain https address is accepted`() {
        val url = valid("https://192.168.1.10:9090")
        assertEquals("https://192.168.1.10:9090/", url.baseUrl)
        assertEquals(9090, url.port)
        assertEquals("", url.basePath)
    }

    @Test
    fun `trailing slash and root path are normalized`() {
        val url = valid("https://example.com/")
        assertEquals("https://example.com/", url.baseUrl)
        assertEquals("", url.basePath)
    }

    @Test
    fun `subpath deployments keep the base path`() {
        val url = valid("https://example.com/invoke")
        assertEquals("https://example.com/invoke/", url.baseUrl)
        assertEquals("/invoke", url.basePath)
        assertEquals("/invoke/ws/socket.io", url.socketPath())
        assertEquals("https://example.com/invoke/api/v1/auth/status", url.apiUrl("api/v1/auth/status"))
    }

    @Test
    fun `plain http is rejected`() {
        assertEquals(R.string.error_http_not_allowed, invalid("http://192.168.1.10:9090"))
    }

    @Test
    fun `empty input is rejected`() {
        assertEquals(R.string.error_empty_url, invalid("   "))
    }

    @Test
    fun `embedded credentials are rejected`() {
        assertEquals(R.string.error_credentials_in_url, invalid("https://user:pass@example.com"))
    }

    @Test
    fun `query strings and fragments are rejected`() {
        assertEquals(R.string.error_invalid_url, invalid("https://example.com/?foo=1"))
        assertEquals(R.string.error_invalid_url, invalid("https://example.com/#/models"))
    }

    @Test
    fun `traversal paths are rejected`() {
        assertEquals(R.string.error_invalid_url, invalid("https://example.com/../admin"))
    }

    @Test
    fun `non-http schemes are rejected`() {
        assertEquals(R.string.error_http_not_allowed, invalid("ftp://example.com"))
        assertEquals(R.string.error_invalid_url, invalid("not a url at all"))
    }

    @Test
    fun `tailscale magic dns names without dots are accepted`() {
        val url = valid("https://mybox:8443")
        assertEquals("https://mybox:8443/", url.baseUrl)
    }

    @Test
    fun `same origin matches paths under the base path`() {
        val url = valid("https://example.com/invoke/")
        assertTrue(url.isSameOrigin("https://example.com/invoke/api/v1/images/i/x/full"))
        assertFalse(url.isSameOrigin("https://example.com/api/v1/images/i/x/full"))
        assertFalse(url.isSameOrigin("https://other.com/invoke/api/v1/images/i/x/full"))
        assertFalse(url.isSameOrigin("http://example.com/invoke/api/v1/images/i/x/full"))
    }

    @Test
    fun `same origin matches root deployments`() {
        val url = valid("https://192.168.1.10:9090/")
        assertTrue(url.isSameOrigin("https://192.168.1.10:9090/api/v1/auth/status"))
        assertTrue(url.isSameOrigin("https://192.168.1.10:9090/#/models"))
        assertFalse(url.isSameOrigin("https://example.org/somewhere"))
    }

    @Test
    fun `intent routes map to real workbench intents`() {
        assertEquals("#/app?intent=generate", UrlUtils.intentRoute("generate"))
        assertEquals("#/app?intent=canvas", UrlUtils.intentRoute("canvas"))
        assertEquals("#/app?intent=workflow", UrlUtils.intentRoute("workflow"))
        assertEquals("#/app?intent=upscale", UrlUtils.intentRoute("upscale"))
        assertEquals("#/app?intent=video", UrlUtils.intentRoute("video"))
    }

    @Test
    fun `hash url appends the fragment`() {
        val url = valid("https://example.com/invoke/")
        assertEquals("https://example.com/invoke/#/models", url.hashUrl("#/models"))
    }

    @Test
    fun `socket path lands under the base path`() {
        assertEquals("/ws/socket.io", valid("https://example.com").socketPath())
    }

    @Test
    fun `media kind detection follows url and content type`() {
        assertEquals(MediaKind.VIDEO, UrlUtils.guessMediaKind("https://s/api/v1/videos/i/x/full", null))
        assertEquals(MediaKind.IMAGE, UrlUtils.guessMediaKind("https://s/api/v1/images/i/x/full", "image/png"))
        assertEquals(MediaKind.VIDEO, UrlUtils.guessMediaKind("https://s/blob/x", "video/mp4"))
        assertEquals(MediaKind.IMAGE, UrlUtils.guessMediaKind("https://s/x.png", null))
    }

    @Test
    fun `display host includes non default port only`() {
        assertEquals("example.com:9090", valid("https://example.com:9090").displayHost)
        assertNull(null)
        assertTrue(valid("https://example.com").displayHost == "example.com")
        assertFalse(valid("https://example.com").displayHost.contains(":"))
    }
}
