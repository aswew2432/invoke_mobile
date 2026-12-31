package com.invoke.mobile.data

import com.invoke.mobile.R
import com.invoke.mobile.util.ServerUrl
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Real TLS tests for the connection probe against a local MockWebServer with a self-signed
 * certificate: an untrusted certificate must be reported (never thrown, never bypassed),
 * and a properly trusted certificate must succeed.
 */
class ServerProbeCertTest {

    private fun serverUrl(server: MockWebServer): ServerUrl {
        val origin = "https://${server.hostName}:${server.port}"
        return ServerUrl(
            scheme = "https",
            host = server.hostName,
            port = server.port,
            basePath = "",
            baseUrl = "$origin/",
            origin = origin,
        )
    }

    @Test
    fun `untrusted certificate is reported as a certificate failure, not a crash`() {
        // A certificate for a name the phone cannot trust (self-signed, no trust anchor).
        val held = HeldCertificate.Builder()
            .commonName("invoke.local")
            .addSubjectAlternativeName("invoke.local")
            .build()
        val serverCerts = HandshakeCertificates.Builder().heldCertificate(held).build()
        val server = MockWebServer()
        server.useHttps(serverCerts.sslContext().socketFactory, false)
        server.enqueue(MockResponse().setBody("{\"setup_required\": false, \"multiuser_enabled\": true}"))
        server.start()
        try {
            // Default platform trust store: does not know the self-signed certificate.
            val client = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            val probe = ServerProbe(null)
            val result = runBlocking { probe.probe(serverUrl(server), client) }
            assertTrue("Expected Failure but was $result", result is ProbeResult.Failure)
            assertEquals(R.string.error_certificate, (result as ProbeResult.Failure).errorRes)
            assertTrue(result.detail != null)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `trusted certificate probe succeeds and validates the invoke endpoint`() {
        val held = HeldCertificate.Builder()
            .commonName("localhost")
            .addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1")
            .build()
        val serverCerts = HandshakeCertificates.Builder().heldCertificate(held).build()
        val server = MockWebServer()
        server.useHttps(serverCerts.sslContext().socketFactory, false)
        server.enqueue(MockResponse().setBody("{\"setup_required\": false, \"multiuser_enabled\": true}"))
        server.start()
        try {
            val clientCerts = HandshakeCertificates.Builder()
                .addTrustedCertificate(held.certificate())
                .build()
            val client = OkHttpClient.Builder()
                .sslSocketFactory(clientCerts.sslContext().socketFactory, clientCerts.trustManager())
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            val probe = ServerProbe(null)
            val result = runBlocking { probe.probe(serverUrl(server), client) }
            assertTrue("Expected Success but was $result", result is ProbeResult.Success)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `probeProfile never throws for a certificate failure`() {
        val held = HeldCertificate.Builder().commonName("invoke.local").build()
        val serverCerts = HandshakeCertificates.Builder().heldCertificate(held).build()
        val server = MockWebServer()
        server.useHttps(serverCerts.sslContext().socketFactory, false)
        server.start()
        try {
            val profile = ServerProfile.new("Test", serverUrl(server).baseUrl, isTailscale = false)
            val client = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            val probe = ServerProbe(null)
            val result = runBlocking { probe.probeProfile(profile, client) }
            assertTrue(result is ProbeResult.Failure)
            assertEquals(R.string.error_certificate, (result as ProbeResult.Failure).errorRes)
        } finally {
            server.shutdown()
        }
    }
}
