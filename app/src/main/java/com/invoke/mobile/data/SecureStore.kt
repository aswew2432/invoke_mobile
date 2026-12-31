package com.invoke.mobile.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject

/** Encrypted storage for server profiles and InvokeAI bearer tokens. */
class SecureStore(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        context,
        "invoke_mobile_secure",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    var profiles: List<ServerProfile>
        get() {
            val raw = prefs.getString(KEY_PROFILES, null) ?: return emptyList()
            return runCatching {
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
        }
        set(value) {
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

    var activeProfileId: String?
        get() = prefs.getString(KEY_ACTIVE_ID, null)
        set(value) = prefs.edit().putString(KEY_ACTIVE_ID, value).apply()

    fun getToken(profileId: String): String? = prefs.getString("$KEY_TOKEN$profileId", null)

    fun setToken(profileId: String, token: String?) {
        prefs.edit().putString("$KEY_TOKEN$profileId", token).apply()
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
        if (activeProfileId == profileId) activeProfileId = profiles.firstOrNull()?.id
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val KEY_PROFILES = "profiles"
        private const val KEY_ACTIVE_ID = "active_profile_id"
        private const val KEY_TOKEN = "auth_token_"
    }
}
