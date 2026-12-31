package com.invoke.mobile.data

import android.webkit.CookieManager
import com.invoke.mobile.util.ServerUrl
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp client for InvokeAI REST calls, uploads and authenticated media downloads.
 * Uses the Android platform trust store (which honors our network security config and therefore
 * both system and user-installed CAs such as a Caddy root CA). HTTPS is enforced at the
 * application layer as well as by the network security config.
 */
class HttpClientProvider(
    private val secureStore: SecureStore,
    private var serverUrl: ServerUrl?,
) {
    private val cookieManager = CookieManager.getInstance().apply { setAcceptCookie(true) }

    private val cookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            cookies.forEach { cookie ->
                cookieManager.setCookie(url.toString(), cookie.toString())
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val header = cookieManager.getCookie(url.toString()) ?: return emptyList()
            return header.split(';').mapNotNull { part ->
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq <= 0) return@mapNotNull null
                runCatching {
                    Cookie.Builder()
                        .name(trimmed.substring(0, eq).trim())
                        .value(trimmed.substring(eq + 1).trim())
                        .domain(url.host)
                        .path("/")
                        .build()
                }.getOrNull()
            }
        }
    }

    private val httpsOnlyInterceptor = okhttp3.Interceptor { chain ->
        val request = chain.request()
        if (!request.url.isHttps) throw IOException("Plain HTTP is not allowed")
        chain.proceed(request)
    }

    private val authInterceptor = okhttp3.Interceptor { chain ->
        val request = chain.request()
        val current = serverUrl
        val token = current?.let { target ->
            if (request.url.toString().startsWith(target.origin)) {
                secureStore.profiles.firstOrNull { it.baseUrl.trimEnd('/') == target.baseUrl.trimEnd('/') }
                    ?.let { secureStore.getToken(it.id) }
            } else null
        }
        val builder = request.newBuilder()
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        val response = chain.proceed(builder.build())
        val refreshed = response.header("X-Refreshed-Token")
        if (!refreshed.isNullOrBlank() && current != null) {
            secureStore.profiles.firstOrNull { it.baseUrl.trimEnd('/') == current.baseUrl.trimEnd('/') }
                ?.let { secureStore.setToken(it.id, refreshed) }
        }
        response
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .cookieJar(cookieJar)
        .addInterceptor(httpsOnlyInterceptor)
        .addInterceptor(authInterceptor)
        .build()

    fun setServerUrl(url: ServerUrl?) {
        serverUrl = url
    }

    fun newRequest(url: String): Request.Builder = Request.Builder().url(url)

    fun ensureAuthCookie(profile: ServerProfile): Boolean {
        val target = com.invoke.mobile.util.UrlUtils.validate(
            profile.baseUrl,
            com.invoke.mobile.R.string.error_invalid_url,
        ) as? com.invoke.mobile.util.UrlValidation.Valid ?: return false
        val request = Request.Builder()
            .url(target.value.apiUrl("api/v1/auth/media-cookie"))
            .post("".toRequestBody(null))
            .build()
        return client.newCall(request).execute().use { it.isSuccessful }
    }
}
