package com.invoke.mobile.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject

/**
 * Encrypted storage for server profiles and InvokeAI bearer tokens.
 *
 * Never throws: if the Android Keystore key was invalidated (reinstall, screen-lock change,
 * OEM quirks) or the encrypted file is corrupted, the store is reset once and recreated.
 * Every accessor falls back to a safe default instead of crashing the app on save.
 */
class SecureStore(context: Context) {

    private val prefs: SharedPreferences = createPrefs(context)

    private fun createPrefs(context: Context): SharedPreferences {
        return try {
            openEncrypted(context)
        } catch (_: Throwable) {
            // Keystore entry invalidated or pref file corrupted: wipe and recreate exactly once.
            try {
                context.deleteSharedPreferences(STORE_NAME)
            } catch (_: Throwable) {
                val stale = context.getSharedPreferences(STORE_NAME, Context.MODE_PRIVATE)
                stale.edit().clear().commit()
            }
            openEncrypted(context)
        }
    }

    private fun openEncrypted(context: Context): SharedPreferences =
        EncryptedSharedPreferences.create(
            context,
            STORE_NAME,
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )

    var profiles: List<ServerProfile>
        get() = runCatching {
            val raw = prefs.getString(KEY_PROFILES, null) ?: return emptyList()
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                ServerProfile(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    baseUrl = o.getString("baseUrl"),
                    isTailscale = o.optBoolean("isTailscale", false),
                    lastCheckedAt = o.optLong("lastCheckedAt", 0L),
                    lastReachable = o.optBoolean("lastReachable", false),
                )
            }
        }.getOrDefault(emptyList())
        set(value) {
            runCatching {
                val array = JSONArray()
                value.forEach { p ->
                    array.put(
                        JSONObject().apply {
                            put("id", p.id)
                            put("name", p.name)
                            put("baseUrl", p.baseUrl)
                            put("isTailscale", p.isTailscale)
                            put("lastCheckedAt", p.lastCheckedAt)
                            put("lastReachable", p.lastReachable)
                        }
                    )
                }
                prefs.edit().putString(KEY_PROFILES, array.toString()).apply()
            }
        }

    var activeProfileId: String?
        get() = runCatching { prefs.getString(KEY_ACTIVE_ID, null) }.getOrNull()
        set(value) {
            runCatching { prefs.edit().putString(KEY_ACTIVE_ID, value).apply() }
        }

    fun getToken(profileId: String): String? =
        runCatching { prefs.getString("$KEY_TOKEN$profileId", null) }.getOrNull()

    fun setToken(profileId: String, token: String?) {
        runCatching { prefs.edit().putString("$KEY_TOKEN$profileId", token).apply() }
    }

    /** Optional username for multiuser servers; blank values clear the entry. */
    fun getLoginUser(profileId: String): String? =
        runCatching { prefs.getString("$KEY_LOGIN_USER$profileId", null) }.getOrNull()

    fun getLoginPassword(profileId: String): String? =
        runCatching { prefs.getString("$KEY_LOGIN_PASS$profileId", null) }.getOrNull()

    fun setLogin(profileId: String, username: String?, password: String?) {
        runCatching {
            prefs.edit()
                .putString("$KEY_LOGIN_USER$profileId", username?.takeIf { it.isNotBlank() })
                .putString("$KEY_LOGIN_PASS$profileId", password?.takeIf { it.isNotBlank() })
                .apply()
        }
    }

    fun activeProfile(): ServerProfile? {
        val list = profiles
        val id = activeProfileId
        return list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }

    fun addOrUpdate(profile: ServerProfile) {
        val updated = profiles.toMutableList()
        val index = updated.indexOfFirst { it.id == profile.id }
        if (index >= 0) updated[index] = profile else updated.add(profile)
        profiles = updated
    }

    fun delete(profileId: String) {
        profiles = profiles.filterNot { it.id == profileId }
        setToken(profileId, null)
        setLogin(profileId, null, null)
        if (activeProfileId == profileId) activeProfileId = profiles.firstOrNull()?.id
    }

    fun clearAll() {
        runCatching { prefs.edit().clear().apply() }
    }

    companion object {
        private const val STORE_NAME = "invoke_mobile_secure"
        private const val KEY_PROFILES = "profiles"
        private const val KEY_ACTIVE_ID = "active_profile_id"
        private const val KEY_TOKEN = "auth_token_"
        private const val KEY_LOGIN_USER = "auth_user_"
        private const val KEY_LOGIN_PASS = "auth_pass_"
    }
}
