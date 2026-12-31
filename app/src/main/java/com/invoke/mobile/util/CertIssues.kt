package com.invoke.mobile.util

import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * Recognizes TLS trust failures across every network stack the app uses
 * (OkHttp, the WebView callback payload, Socket.IO's EngineIOException wrapper).
 * Used to show the dedicated "certificate not trusted" screen instead of a generic
 * error — and never to bypass the failure.
 */
object CertIssues {

    private val MESSAGE_MARKERS = listOf(
        "trust anchor",
        "certification path",
        "pkix path",
        "pkix",
        "unable to find valid certification",
        "certificate",
        "ssl peer unverified",
        "hostname in certificate did not match",
        "hostname verification",
    )

    /** Walks the cause chain (bounded) so wrapped SSL failures are still recognized. */
    fun isCertificateFailure(throwable: Throwable?): Boolean {
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 6) {
            if (isCertificateThrowable(current)) return true
            val message = current.message?.lowercase().orEmpty()
            if (MESSAGE_MARKERS.any { message.contains(it) }) return true
            current = current.cause
            depth++
        }
        return false
    }

    private fun isCertificateThrowable(t: Throwable): Boolean =
        t is SSLHandshakeException ||
            t is SSLPeerUnverifiedException ||
            t is CertificateException ||
            t is CertPathValidatorException

    /** Human-readable name for a WebView SslError primary code. */
    fun describeSslError(primaryError: Int): String = when (primaryError) {
        android.net.http.SslError.SSL_UNTRUSTED ->
            "the certificate is issued by an authority this phone does not trust (SSL_UNTRUSTED)"
        android.net.http.SslError.SSL_IDMISMATCH ->
            "the certificate does not match the server's address (SSL_IDMISMATCH)"
        android.net.http.SslError.SSL_EXPIRED -> "the certificate has expired (SSL_EXPIRED)"
        android.net.http.SslError.SSL_NOTYETVALID -> "the certificate is not yet valid (SSL_NOTYETVALID)"
        android.net.http.SslError.SSL_INVALID -> "the certificate is invalid (SSL_INVALID)"
        android.net.http.SslError.SSL_DATE_INVALID -> "the certificate date is invalid (SSL_DATE_INVALID)"
        else -> "SSL error code $primaryError"
    }
}
