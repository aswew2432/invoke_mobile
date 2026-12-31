package com.invoke.mobile.util

import io.socket.engineio.client.EngineIOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

class CertIssuesTest {

    private fun handshake(message: String = "Trust anchor for certification path not found.") =
        SSLHandshakeException(message)

    @Test
    fun `untrusted trust anchor handshake is recognized`() {
        assertTrue(CertIssues.isCertificateFailure(handshake()))
    }

    @Test
    fun `wrapped ssl failures are recognized through the cause chain`() {
        val wrapped = RuntimeException("okhttp dispatcher", handshake("PKIX path building failed"))
        assertTrue(CertIssues.isCertificateFailure(wrapped))
    }

    @Test
    fun `deeply wrapped ssl failures are recognized`() {
        val outer = RuntimeException(
            "socket.io",
            EngineIOException("websocket error").apply { initCause(handshake()) },
        )
        assertTrue(CertIssues.isCertificateFailure(outer))
    }

    @Test
    fun `peer unverified exceptions are recognized`() {
        assertTrue(CertIssues.isCertificateFailure(SSLPeerUnverifiedException("Hostname not verified")))
    }

    @Test
    fun `certificate exceptions are recognized`() {
        assertTrue(CertIssues.isCertificateFailure(CertificateException("bad cert")))
    }

    @Test
    fun `plain network errors are not certificate failures`() {
        assertFalse(CertIssues.isCertificateFailure(IOException("Connection refused")))
        assertFalse(CertIssues.isCertificateFailure(SocketTimeoutException("timeout")))
        assertFalse(CertIssues.isCertificateFailure(RuntimeException("unexpected")))
    }

    @Test
    fun `null and empty inputs are handled`() {
        assertFalse(CertIssues.isCertificateFailure(null))
        assertFalse(CertIssues.isCertificateFailure(IOException(null as String?)))
    }

    @Test
    fun `engine io error without ssl cause is not a certificate failure`() {
        val e = EngineIOException("websocket error")
        assertFalse(CertIssues.isCertificateFailure(e))
    }

    @Test
    fun `ssl error codes map to human readable reasons`() {
        assertTrue(CertIssues.describeSslError(android.net.http.SslError.SSL_UNTRUSTED).contains("trust"))
        assertTrue(CertIssues.describeSslError(android.net.http.SslError.SSL_IDMISMATCH).contains("match"))
        assertTrue(CertIssues.describeSslError(9999).contains("9999"))
    }
}
