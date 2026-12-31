package com.invoke.mobile.ui.generation

import android.content.Context
import com.invoke.mobile.data.generation.GenSettings
import org.json.JSONObject

/**
 * Persists the last Generate settings per model family ("last settings remembered for each
 * model family"), the model chosen per family, and the globally last-used model. Plain
 * SharedPreferences JSON — nothing sensitive is stored here (no credentials, no tokens).
 */
class GenerationStore(context: Context) {
    private val prefs = context.getSharedPreferences("invoke_generation_settings", Context.MODE_PRIVATE)

    fun loadFamily(base: String): GenSettings? {
        val raw = prefs.getString("family:$base", null) ?: return null
        return runCatching { GenSettings.fromJSON(JSONObject(raw)) }.getOrNull()
    }

    fun saveFamily(base: String, settings: GenSettings) {
        prefs.edit().putString("family:$base", settings.toJSON().toString()).apply()
    }

    /** The model key last selected within a family. */
    fun familyModel(base: String): String? = prefs.getString("family_model:$base", null)

    fun setFamilyModel(base: String, modelKey: String) {
        prefs.edit().putString("family_model:$base", modelKey).apply()
    }

    /** The model key of the last generation (restored when the screen opens). */
    fun lastModelKey(): String? = prefs.getString("last_model", null)

    fun setLastModelKey(modelKey: String) {
        prefs.edit().putString("last_model", modelKey).apply()
    }
}
