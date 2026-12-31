package com.invoke.mobile.data.generation

import org.json.JSONArray
import org.json.JSONObject

/** Generation defaults straight from the backend architecture table (MainModelDefaultSettings). */
data class FamilyDefaults(val scheduler: String, val steps: Int, val cfgScale: Double, val width: Int, val height: Int)

/**
 * What one model family supports — the mobile reading of GET api/v2/models/capabilities
 * (ArchitectureCapabilities.features), with v7.0.2 def-file values as offline fallbacks.
 */
data class FamilyCaps(
    val base: String,
    val grid: Int,
    val maxDim: Int,
    val optimalSide: Int,
    val guidanceLabel: String, // "CFG" or "Guidance"
    val guidanceMin: Double,
    val guidanceMax: Double?,
    val schedulerSet: String?, // standard | flow | flow-no-lcm | anima | null
    val schedulerApplies: Boolean,
    val negativeVisible: Boolean,
    val negativeUsage: String, // always | cfg-gated | never
    val maxReferenceImages: Int,
    val clipSkipMax: Int?,
    val seamless: Boolean,
    val cfgRescale: Boolean,
    val sdVaeOverride: Boolean,
    val vaePrecision: Boolean,
    val defaults: FamilyDefaults,
    /** Control adapter kinds this family's denoise accepts (frontend architectureCapabilities control_kinds). */
    val controlKinds: List<String> = emptyList(),
) {
    fun negativeUsedInGraph(cfgScale: Double, negativeEnabled: Boolean): Boolean =
        negativeEnabled && (negativeUsage == "always" || (negativeUsage == "cfg-gated" && cfgScale > 1))

    fun clampDimension(v: Int): Int {
        val gridded = (Math.round(v.toDouble() / grid) * grid).toInt()
        return gridded.coerceIn(grid, maxDim)
    }

    fun coerceScheduler(pick: String?): String? {
        if (!schedulerApplies) return null
        val options = schedulerOptionsFor(schedulerSet)
        val value = pick ?: defaults.scheduler
        return if (value == null || options.none { it.second == value }) defaults.scheduler else value
    }

    fun schedulerOptions(): List<Pair<String, String>> = schedulerOptionsFor(schedulerSet)

    companion object {
        /** Fallback mirrors the frontend FALLBACK_GENERATION_CONFIG (base with no served row). */
        fun fallback(base: String): FamilyCaps = FamilyCaps(
            base = base, grid = 8, maxDim = 4096, optimalSide = 1024, guidanceLabel = "CFG",
            guidanceMin = 1.0, guidanceMax = null, schedulerSet = null, schedulerApplies = false,
            negativeVisible = true, negativeUsage = "never", maxReferenceImages = 0, clipSkipMax = null,
            seamless = false, cfgRescale = false, sdVaeOverride = false, vaePrecision = false,
            defaults = FamilyDefaults("euler_a", 30, 7.0, 1024, 1024),
        )
    }
}

/** (label, value) options per scheduler set — the frontend SCHEDULER_OPTIONS / flow / anima lists. */
fun schedulerOptionsFor(set: String?): List<Pair<String, String>> = when (set) {
    "flow" -> listOf("Euler" to "euler", "Heun (2nd order)" to "heun", "LCM" to "lcm")
    "flow-no-lcm" -> listOf("Euler" to "euler", "Heun (2nd order)" to "heun")
    "anima" -> listOf(
        "Euler" to "euler", "Heun (2nd order)" to "heun", "DPM++ 2M" to "dpmpp_2m",
        "DPM++ 2M SDE" to "dpmpp_2m_sde", "ER-SDE" to "er_sde", "LCM" to "lcm",
    )
    null -> emptyList()
    else -> listOf(
        "DDIM" to "ddim", "DDPM" to "ddpm", "DEIS" to "deis", "DEIS Karras" to "deis_k",
        "DPM++ 2S" to "dpmpp_2s", "DPM++ 2S Karras" to "dpmpp_2s_k", "DPM++ 2M" to "dpmpp_2m",
        "DPM++ 2M Karras" to "dpmpp_2m_k", "DPM++ 2M SDE" to "dpmpp_2m_sde",
        "DPM++ 2M SDE Karras" to "dpmpp_2m_sde_k", "DPM++ 3M" to "dpmpp_3m", "DPM++ 3M Karras" to "dpmpp_3m_k",
        "DPM++ SDE" to "dpmpp_sde", "DPM++ SDE Karras" to "dpmpp_sde_k", "ER-SDE" to "er_sde",
        "Euler" to "euler", "Euler Karras" to "euler_k", "Euler Ancestral" to "euler_a", "Heun" to "heun",
        "Heun Karras" to "heun_k", "KDPM 2" to "kdpm_2", "KDPM 2 Karras" to "kdpm_2_k",
        "KDPM 2 Ancestral" to "kdpm_2_a", "KDPM 2 Ancestral Karras" to "kdpm_2_a_k", "LCM" to "lcm",
        "LMS" to "lms", "LMS Karras" to "lms_k", "PNDM" to "pndm", "TCD" to "tcd", "UniPC" to "unipc",
        "UniPC Karras" to "unipc_k",
    )
}

/** Every Generate-tab family in v7.0.2 (frontend GRAPH_BUILDERS keys, verbatim). */
val SUPPORTED_GENERATE_BASES = listOf(
    "sd-1", "sd-2", "sdxl", "sd-3", "flux", "flux2", "flux3", "cogview4", "ernie-image",
    "qwen-image", "qwen-image-2-1", "z-image", "ideogram-4", "krea-2", "anima", "moss-image",
    "minimax-h3-image", "wan",
)

/** External hosted providers (frontend EXTERNAL_PROVIDER_NODE_TYPES). */
val EXTERNAL_PROVIDER_NODE_TYPES = mapOf(
    "alibabacloud" to "alibabacloud_image_generation",
    "atlascloud" to "atlascloud_image_generation",
    "gemini" to "gemini_image_generation",
    "minimax" to "minimax_image_generation",
    "openai" to "openai_image_generation",
    "seedream" to "seedream_image_generation",
)

/** Which reference-image kinds each family's builder reads, in builder order. */
fun referenceImageKinds(base: String): List<String> = when (base) {
    "sd-1", "sd-2", "sdxl", "anima" -> listOf("ip_adapter")
    "flux" -> listOf("flux_kontext_reference_image", "ip_adapter", "flux_redux")
    "flux2", "flux3" -> listOf("flux2_reference_image")
    "qwen-image" -> listOf("qwen_image_reference_image")
    "qwen-image-2-1" -> listOf("qwen_image_2_1_reference_image")
    "krea-2" -> listOf("krea2_edit_reference_image", "krea2_reference_image")
    "minimax-h3-image" -> listOf("minimax_h3_image_reference_image")
    else -> emptyList()
}

/** Families whose denoise node takes ControlNet conditioning, with the node type the canvas uses. */
fun controlNetNodeType(base: String): String? = when (base) {
    "sd-1", "sd-2", "sdxl" -> "controlnet"
    else -> null
}

/** A text-encoder/VAE/component slot a family's loader takes (fields mirror the builder code). */
data class ComponentSlot(
    val key: String, // persisted settings key
    val label: String, // UI label (strings resolved at display time via errorText where needed)
    val field: String, // loader field the pick lands on
    val modelType: String, // ModelType string to filter the library by
    val required: Boolean, // requireComponent parity: missing pick blocks Invoke with a named error
    val labelForError: String, // exact label the frontend's requireComponent would name
)

/** Component slots per family; `required` mirrors requireComponent/isDiffusers rules from graph.ts. */
fun componentSlots(base: String, isDiffusers: Boolean): List<ComponentSlot> = when (base) {
    "sd-3" -> listOf(
        ComponentSlot("t5EncoderModel", "T5 Encoder", "t5_encoder_model", "t5_encoder", false, "T5 Encoder"),
        ComponentSlot("clipLEmbedModel", "CLIP-L", "clip_l_model", "clip_embed", false, "CLIP-L"),
        ComponentSlot("clipGEmbedModel", "CLIP-G", "clip_g_model", "clip_embed", false, "CLIP-G"),
    )
    "flux" -> if (isDiffusers) emptyList() else listOf(
        ComponentSlot("t5EncoderModel", "T5 Encoder", "t5_encoder_model", "t5_encoder", true, "T5 Encoder"),
        ComponentSlot("clipEmbedModel", "CLIP Embed", "clip_embed_model", "clip_embed", true, "CLIP Embed"),
    )
    "flux2" -> listOf(
        ComponentSlot("flux2EncoderModel", "Text Encoder", "encoder", "mistral_encoder", true, "Mistral Encoder"),
    )
    "ernie-image" -> if (isDiffusers) emptyList() else listOf(
        ComponentSlot("mistralEncoderModel", "Ministral 3B Encoder", "text_encoder_model", "mistral_encoder", true, "Ministral 3B Encoder"),
    )
    "qwen-image" -> listOf(
        ComponentSlot("qwenVLEncoderModel", "Qwen VL Encoder", "qwen_vl_encoder_model", "qwen_vl_encoder", false, "Qwen VL Encoder"),
    )
    "z-image" -> listOf(
        ComponentSlot("qwen3EncoderModel", "Qwen3 Encoder", "qwen3_encoder_model", "qwen3_encoder", true, "Qwen3 Encoder"),
    )
    "anima" -> listOf(
        ComponentSlot("qwen3EncoderModel", "Qwen3 Encoder", "qwen3_encoder_model", "qwen3_encoder", true, "Qwen3 Encoder"),
    )
    "krea-2" -> if (isDiffusers) emptyList() else listOf(
        ComponentSlot("qwen3VLEncoderModel", "Qwen3-VL Encoder", "qwen3_vl_encoder_model", "qwen3_vl_encoder", true, "Qwen3-VL Encoder"),
    )
    "qwen-image-2-1" -> listOf(
        ComponentSlot("qwen3VLEncoderModel", "Qwen3-VL Encoder", "qwen3_vl_encoder_model", "qwen3_vl_encoder", false, "Qwen3-VL Encoder"),
    )
    "moss-image" -> if (isDiffusers) emptyList() else listOf(
        ComponentSlot("qwen35EncoderModel", "Qwen3.5 9B Encoder", "qwen3_5_encoder_model", "qwen3_5_encoder", true, "Qwen3.5 9B Encoder"),
    )
    "flux3" -> if (isDiffusers) emptyList() else listOf(
        ComponentSlot("qwen3VLEncoderModel", "Qwen3-VL Encoder", "qwen3_vl_encoder_model", "qwen3_vl_encoder", true, "Qwen3-VL Encoder"),
    )
    "minimax-h3-image" -> listOf(
        ComponentSlot("qwen3VLEncoderModel", "Qwen3-VL Encoder", "qwen3_vl_encoder_model", "qwen3_vl_encoder", false, "Qwen3-VL Encoder"),
    )
    "ideogram-4" -> if (isDiffusers) emptyList() else listOf(
        ComponentSlot("qwen3VLEncoderModel", "Qwen3-VL Encoder", "qwen3_vl_encoder_model", "qwen3_vl_encoder", true, "Qwen3-VL Encoder"),
    )
    "wan" -> listOf(
        ComponentSlot("wanT5EncoderModel", "Wan T5 Encoder", "wan_t5_encoder_model", "wan_t5_encoder", true, "Wan T5 Encoder"),
    )
    else -> emptyList()
}

/** Families whose model loader takes a separate vae_model pick (VAE dropdown is shown for these). */
fun supportsVaePick(base: String): Boolean = base in setOf(
    "sd-1", "sd-2", "sdxl", "sd-3", "flux", "flux2", "ernie-image", "qwen-image", "z-image",
    "anima", "krea-2", "qwen-image-2-1", "moss-image", "flux3", "ideogram-4", "wan",
)

/**
 * Parses the served architecture capabilities table (GET api/v2/models/capabilities →
 * list[ArchitectureCapabilities]) into FamilyCaps, falling back to the def-file values below.
 */
fun parseCapabilities(body: String): List<FamilyCaps> {
    val array = if (body.trimStart().startsWith("[")) JSONArray(body) else JSONArray()
    val out = mutableListOf<FamilyCaps>()
    for (i in 0 until array.length()) {
        val row = array.optJSONObject(i) ?: continue
        val base = row.optString("base").ifBlank { continue }
        val feat = row.optJSONObject("features") ?: JSONObject()
        val def = row.optJSONObject("defaults")
        val neg = feat.optJSONObject("negative_prompt") ?: JSONObject()
        val scheduler = if (def != null && def.has("scheduler") && !def.isNull("scheduler")) def.optString("scheduler") else "euler_a"
        val steps = def?.optInt("steps", 30) ?: 30
        val cfg = def?.optDouble("cfg_scale", 7.0) ?: 7.0
        val width = def?.optInt("width", 1024) ?: 1024
        val height = def?.optInt("height", 1024) ?: 1024
        val guidance = if (def != null && def.has("guidance") && !def.isNull("guidance")) def.optDouble("guidance") else null
        val cfgScaleDefault = if (feat.optString("guidance_label") == "Guidance") (guidance ?: cfg) else (cfg.takeIf { it != 0.0 } ?: guidance ?: 7.0)
        out.add(
            FamilyCaps(
                base = base,
                grid = feat.optInt("dimension_grid", 8),
                maxDim = feat.optInt("max_dimension", 4096),
                optimalSide = Math.round(Math.sqrt((width * height).toDouble())).toInt(),
                guidanceLabel = if (feat.optString("guidance_label") == "Guidance") "Guidance" else "CFG",
                guidanceMin = if (feat.has("guidance_min") && !feat.isNull("guidance_min")) feat.optDouble("guidance_min") else 1.0,
                guidanceMax = if (feat.has("guidance_max") && !feat.isNull("guidance_max")) feat.optDouble("guidance_max") else null,
                schedulerSet = if (feat.has("scheduler_set") && !feat.isNull("scheduler_set")) feat.optString("scheduler_set") else null,
                schedulerApplies = feat.optBoolean("scheduler_applies_to_graph", false),
                negativeVisible = neg.optBoolean("visible", true),
                negativeUsage = neg.optString("usage", "always"),
                maxReferenceImages = feat.optInt("max_reference_images", 0),
                clipSkipMax = if (feat.has("clip_skip_max") && !feat.isNull("clip_skip_max")) feat.optInt("clip_skip_max") else null,
                seamless = feat.optBoolean("supports_seamless", false),
                cfgRescale = feat.optBoolean("supports_cfg_rescale", false),
                sdVaeOverride = feat.optBoolean("sd_vae_override", false),
                vaePrecision = feat.optBoolean("vae_precision", false),
                defaults = FamilyDefaults(scheduler, steps, cfgScaleDefault, width, height),
                controlKinds = feat.optJSONArray("control_kinds")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } } } ?: emptyList(),
            )
        )
    }
    return out
}

/** pidGraph.ts:6-15 — the per-base PiD decode node type, null when the family has no PiD decoder. */
fun pidDecodeNodeType(base: String): String? = when (base) {
    "flux" -> "flux_pid_decode"
    "flux2", "flux3", "moss-image" -> "flux2_pid_decode"
    "qwen-image" -> "qwen_image_pid_decode"
    "sd-3" -> "sd3_pid_decode"
    "sdxl" -> "sdxl_pid_decode"
    "z-image" -> "z_image_pid_decode"
    else -> null
}

/** pidGraph.ts:30-35 — PiD decode nodes that also take the VAE (latent normalization). */
val PID_DECODE_VAE_INPUT = setOf("flux2_pid_decode", "qwen_image_pid_decode", "sdxl_pid_decode", "z_image_pid_decode")

/** Offline fallbacks derived from the v7.0.2 def files (defs folder MainModelDefaultSettings + FeaturesFacet). */
fun fallbackCapsFor(base: String): FamilyCaps = when (base) {
    "sd-1" -> FamilyCaps(base, 8, 4096, 512, "CFG", 1.0, null, "standard", true, true, "always", 5, 12,
        true, true, true, true, FamilyDefaults("euler_a", 30, 7.0, 512, 512), controlKinds = listOf("controlnet", "t2i_adapter"))
    "sd-2" -> FamilyCaps(base, 8, 4096, 768, "CFG", 1.0, null, "standard", true, true, "always", 5, 12,
        true, true, true, true, FamilyDefaults("euler_a", 30, 7.0, 768, 768))
    "sdxl" -> FamilyCaps(base, 8, 4096, 1024, "CFG", 1.0, null, "standard", true, true, "always", 5, null,
        true, true, true, true, FamilyDefaults("euler_a", 30, 7.0, 1024, 1024), controlKinds = listOf("controlnet", "t2i_adapter"))
    "sd-3" -> FamilyCaps(base, 16, 4096, 1024, "CFG", 1.0, null, "standard", true, true, "always", 5, null,
        false, false, false, false, FamilyDefaults("euler_a", 40, 4.5, 1024, 1024))
    "flux" -> FamilyCaps(base, 16, 4096, 1024, "Guidance", 1.0, null, "flow", true, false, "never", 5, null,
        false, false, false, false, FamilyDefaults("euler", 28, 3.5, 1024, 1024), controlKinds = listOf("control_lora", "controlnet"))
    "flux2" -> FamilyCaps(base, 16, 4096, 1024, "Guidance", 1.0, 20.0, "flow", true, false, "never", 5, null,
        false, false, false, false, FamilyDefaults("euler", 28, 3.5, 1024, 1024), controlKinds = listOf("flux2_control"))
    "flux3" -> FamilyCaps(base, 16, 4096, 1024, "CFG", 1.0, null, null, false, true, "cfg-gated", 10, null,
        false, false, false, false, FamilyDefaults("euler", 16, 1.0, 1024, 1024))
    "cogview4" -> FamilyCaps(base, 32, 4096, 1024, "CFG", 1.0, null, "standard", true, true, "always", 0, null,
        false, false, false, false, FamilyDefaults("euler_a", 50, 3.5, 1024, 1024))
    "ernie-image" -> FamilyCaps(base, 16, 4096, 1024, "CFG", 1.0, null, "flow", true, true, "cfg-gated", 0, null,
        false, false, false, false, FamilyDefaults("euler", 50, 4.0, 1024, 1024))
    "qwen-image" -> FamilyCaps(base, 16, 4096, 1024, "CFG", 1.0, null, "standard", true, true, "cfg-gated", 5, null,
        false, false, false, false, FamilyDefaults("euler", 50, 4.0, 1024, 1024), controlKinds = listOf("qwen_image_control"))
    "qwen-image-2-1" -> FamilyCaps(base, 16, 4096, 1024, "CFG", 1.0, null, "standard", true, true, "cfg-gated", 5, null,
        false, false, false, false, FamilyDefaults("euler", 40, 1.0, 1024, 1024))
    "z-image" -> FamilyCaps(base, 16, 4096, 1024, "CFG", 1.0, null, "standard", true, true, "cfg-gated", 0, null,
        false, false, false, false, FamilyDefaults("euler", 30, 4.0, 1024, 1024), controlKinds = listOf("z_image_control"))
    "ideogram-4" -> FamilyCaps(base, 16, 4096, 1024, "Guidance", 1.0, null, "flow", true, false, "never", 5, null,
        false, false, false, false, FamilyDefaults("euler", 48, 1.0, 1024, 1024))
    "krea-2" -> FamilyCaps(base, 16, 4096, 1024, "CFG", 1.0, null, "flow", true, true, "cfg-gated", 3, null,
        false, false, false, false, FamilyDefaults("euler", 28, 5.5, 1024, 1024), controlKinds = listOf("control_lora"))
    "anima" -> FamilyCaps(base, 8, 4096, 1024, "CFG", 1.0, null, "anima", true, true, "cfg-gated", 4, null,
        false, false, false, false, FamilyDefaults("euler", 35, 4.5, 1024, 1024), controlKinds = listOf("anima_lllite"))
    "moss-image" -> FamilyCaps(base, 16, 4096, 1024, "CFG", 1.0, null, "flow", true, true, "cfg-gated", 0, null,
        false, false, false, false, FamilyDefaults("euler", 50, 3.0, 1024, 1024))
    "minimax-h3-image" -> FamilyCaps(base, 32, 6272, 2048, "Guidance", 1.0, null, null, false, false, "never", 16, null,
        false, false, false, false, FamilyDefaults("euler", 6, 1.0, 2048, 2048))
    "wan" -> FamilyCaps(base, 32, 4096, 1024, "CFG", 1.0, null, "flow", true, true, "always", 0, null,
        false, false, false, false, FamilyDefaults("euler", 40, 4.0, 1024, 1024))
    else -> FamilyCaps.fallback(base)
}
