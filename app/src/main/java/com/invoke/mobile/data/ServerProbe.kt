package com.invoke.mobile.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.invoke.mobile.R
import com.invoke.mobile.util.CertIssues
import com.invoke.mobile.util.ServerUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.SocketTimeoutException

sealed interface ProbeResult {
    data class Success(val url: ServerUrl) : ProbeResult
    data class Failure(val errorRes: Int, val detail: String? = null) : ProbeResult
}

/**
 * Probes InvokeAI servers over HTTPS. Never throws: every failure — including unexpected
 * runtime exceptions from OEM TLS stacks — is returned as a ProbeResult.Failure, so the
 * connection test can always render a message or the certificate screen instead of crashing.
 */
class ServerProbe(private val context: Context?) {

    /** Checks InvokeAI's real unauthenticated status endpoint over HTTPS. */
    suspend fun probe(url: ServerUrl, client: OkHttpClient): ProbeResult = withContext(Dispatchers.IO) {
        try {
            probeInternal(url, client)
        } catch (t: Throwable) {
            // Absolute last resort: a probe must never take the app down.
            if (CertIssues.isCertificateFailure(t)) {
                ProbeResult.Failure(R.string.error_certificate, t.message ?: t.javaClass.simpleName)
            } else {
                ProbeResult.Failure(R.string.error_connection_failed, t.message ?: t.javaClass.simpleName)
            }
        }
    }

    private suspend fun probeInternal(url: ServerUrl, client: OkHttpClient): ProbeResult {
        val request = Request.Builder().url(url.apiUrl("api/v1/auth/status")).get().build()
        return try {
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    200 -> {
                        val body = response.body?.string().orEmpty()
                        if (body.contains("setup_required") || body.contains("multiuser_enabled") ||
                            body.contains("strict_password_checking")
                        ) {
                            ProbeResult.Success(url)
                        } else {
                            ProbeResult.Failure(R.string.error_not_invoke, url.baseUrl)
                        }
                    }
                    404 -> ProbeResult.Failure(R.string.error_not_invoke, url.baseUrl)
                    else -> ProbeResult.Failure(R.string.error_unexpected, "HTTP ${response.code}")
                }
            }
        } catch (e: SocketTimeoutException) {
            ProbeResult.Failure(R.string.error_timeout, e.message)
        } catch (e: Exception) {
            // Covers SSLException/SSLHandshakeException/CertificateException and any OEM-specific
            // RuntimeException thrown during the TLS handshake; certificate issues get their own screen.
            if (CertIssues.isCertificateFailure(e)) {
                ProbeResult.Failure(R.string.error_certificate, e.message ?: e.javaClass.simpleName)
            } else {
                ProbeResult.Failure(R.string.error_connection_failed, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    suspend fun probeProfile(profile: ServerProfile, client: OkHttpClient): ProbeResult {
        val parsed = com.invoke.mobile.util.UrlUtils.validate(
            profile.baseUrl,
            R.string.error_invalid_url,
        )
        return when (parsed) {
            is com.invoke.mobile.util.UrlValidation.Valid -> probe(parsed.value, client)
            is com.invoke.mobile.util.UrlValidation.Invalid -> ProbeResult.Failure(parsed.errorRes)
        }
    }

    /**
     * Automatic profile switching: keep the current profile if reachable, otherwise select the
     * first reachable profile (preferring Tailscale on cellular networks).
     */
    suspend fun resolveReachableProfile(
        profiles: List<ServerProfile>,
        activeId: String?,
        client: OkHttpClient,
    ): Pair<ServerProfile, Boolean>? {
        if (profiles.isEmpty()) return null
        val onCellular = isOnCellular()
        val ordered = profiles.sortedWith(
            compareByDescending<ServerProfile> { it.id == activeId }
                .thenByDescending { if (onCellular) it.isTailscale else !it.isTailscale }
        )
        for (profile in ordered) {
            val result = try {
                probeProfile(profile, client)
            } catch (_: Throwable) {
                null
            }
            if (result is ProbeResult.Success) {
                return profile to (profile.id != activeId)
            }
        }
        return null
    }

    fun isOnline(): Boolean {
        val cm = context?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        // Do not require NET_CAPABILITY_VALIDATED: Tailscale / local DNS networks can report false.
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun isOnCellular(): Boolean {
        val cm = context?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    }
}
