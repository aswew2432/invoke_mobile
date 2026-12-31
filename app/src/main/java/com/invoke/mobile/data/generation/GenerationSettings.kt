package com.invoke.mobile.data.generation

import org.json.JSONArray
import org.json.JSONObject

data class LoraPick(val key: String, val weight: Double, val lowNoiseWeight: Double? = null, val target: String? = null)
data class ControlPick(
    val modelKey: String,
    val imageName: String,
    val weight: Double = 1.0,
    val begin: Double = 0.0,
    val end: Double = 1.0,
    /** addControlLayers.ts CONTROL_ADAPTER_KINDS: controlnet | t2i_adapter | control_lora | z_image_control | anima_lllite | qwen_image_control | flux2_control */
    val kind: String = "controlnet",
    /** SD-family control_mode; FLUX carries instantx_control_mode instead. */
    val mode: String? = null,
)
data class RefImagePick(
    val kind: String,
    val imageName: String,
    var modelKey: String? = null, // ip_adapter / flux_redux adapter model
    val weight: Double = 1.0,
    val method: String? = null, // ip_adapter method
    val begin: Double = 0.0,
    val end: Double = 1.0,
    val styleStrength: Double = 0.0, // krea-2 style reference
)
data class RefinerPick(
    val modelKey: String,
    val start: Double = 0.8,
    val steps: Int = 20,
    val cfg: Double = 7.5,
    val scheduler: String? = null,
    val posAesthetic: Double = 6.0,
    val negAesthetic: Double = 2.5,
)

/** Generate-tab settings, persisted per family (the web UI's GenerateSettings, mobile subset + JSON extras). */
data class GenSettings(
    var prompt: String = "",
    var negativePrompt: String = "",
    var width: Int = 1024,
    var height: Int = 1024,
    var steps: Int = 30,
    var cfgScale: Double = 7.0,
    var seed: Long = 0L,
    var seedRandom: Boolean = true,
    var imageCount: Int = 1,
    var scheduler: String? = null,
    var vaeKey: String? = null,
    var componentKeys: MutableMap<String, String?> = mutableMapOf(),
    var clipSkip: Int = 0,
    var cfgRescale: Double = 0.0,
    var seamlessX: Boolean = false,
    var seamlessY: Boolean = false,
    var vaeFp32: Boolean = false,
    var negativeEnabled: Boolean = true,
    var nsfwChecker: Boolean = false, // BUILT_IN_PROJECT_SETTINGS.useNsfwChecker
    var watermark: Boolean = false, // BUILT_IN_PROJECT_SETTINGS.useWatermark
    var useCpuNoise: Boolean = true, // BUILT_IN_PROJECT_SETTINGS.useCpuNoise
    var loras: MutableList<LoraPick> = mutableListOf(),
    var controlNets: MutableList<ControlPick> = mutableListOf(),
    var refImages: MutableList<RefImagePick> = mutableListOf(),
    var refiner: RefinerPick? = null,
    /** pidGraph.ts PiD decode: off | native (denoise at /4, decode 4x) | fit (decode 4x + img_resize). */
    var pidMode: String = "off",
    var pidSteps: Int = 4, // pid.ts:11 DEFAULT_PID_STEPS
    var pidDecoderKey: String? = null,
    var gemma2Key: String? = null,
    var extras: JSONObject = JSONObject(),
) {
    fun toJSON(): JSONObject = JSONObject()
        .put("prompt", prompt)
        .put("negativePrompt", negativePrompt)
        .put("width", width)
        .put("height", height)
        .put("steps", steps)
        .put("cfgScale", cfgScale)
        .put("seed", seed)
        .put("seedRandom", seedRandom)
        .put("imageCount", imageCount)
        .put("scheduler", scheduler ?: JSONObject.NULL)
        .put("vaeKey", vaeKey ?: JSONObject.NULL)
        .put("componentKeys", JSONObject(componentKeys))
        .put("clipSkip", clipSkip)
        .put("cfgRescale", cfgRescale)
        .put("seamlessX", seamlessX)
        .put("seamlessY", seamlessY)
        .put("vaeFp32", vaeFp32)
        .put("negativeEnabled", negativeEnabled)
        .put("nsfwChecker", nsfwChecker)
        .put("watermark", watermark)
        .put("useCpuNoise", useCpuNoise)
        .put("loras", JSONArray().apply { loras.forEach { put(JSONObject().put("key", it.key).put("weight", it.weight).put("lowNoiseWeight", it.lowNoiseWeight ?: JSONObject.NULL).put("target", it.target ?: JSONObject.NULL)) } })
        .put("controlNets", JSONArray().apply { controlNets.forEach { put(JSONObject().put("modelKey", it.modelKey).put("imageName", it.imageName).put("weight", it.weight).put("begin", it.begin).put("end", it.end).put("kind", it.kind).put("mode", it.mode ?: JSONObject.NULL)) } })
        .put("refImages", JSONArray().apply { refImages.forEach { put(JSONObject().put("kind", it.kind).put("imageName", it.imageName).put("modelKey", it.modelKey ?: JSONObject.NULL).put("weight", it.weight).put("method", it.method ?: JSONObject.NULL).put("begin", it.begin).put("end", it.end).put("styleStrength", it.styleStrength)) } })
        .put("refiner", refiner?.let { JSONObject().put("modelKey", it.modelKey).put("start", it.start).put("steps", it.steps).put("cfg", it.cfg).put("scheduler", it.scheduler ?: JSONObject.NULL).put("posAesthetic", it.posAesthetic).put("negAesthetic", it.negAesthetic) } ?: JSONObject.NULL)
        .put("pidMode", pidMode)
        .put("pidSteps", pidSteps)
        .put("pidDecoderKey", pidDecoderKey ?: JSONObject.NULL)
        .put("gemma2Key", gemma2Key ?: JSONObject.NULL)
        .put("extras", extras)

    companion object {
        fun fromJSON(o: JSONObject): GenSettings {
            val s = GenSettings(
                prompt = o.optString("prompt", ""),
                negativePrompt = o.optString("negativePrompt", ""),
                width = o.optInt("width", 1024),
                height = o.optInt("height", 1024),
                steps = o.optInt("steps", 30),
                cfgScale = o.optDouble("cfgScale", 7.0),
                seed = o.optLong("seed", 0L),
                seedRandom = o.optBoolean("seedRandom", true),
                imageCount = o.optInt("imageCount", 1),
                clipSkip = o.optInt("clipSkip", 0),
                cfgRescale = o.optDouble("cfgRescale", 0.0),
                seamlessX = o.optBoolean("seamlessX", false),
                seamlessY = o.optBoolean("seamlessY", false),
                vaeFp32 = o.optBoolean("vaeFp32", false),
                negativeEnabled = o.optBoolean("negativeEnabled", true),
                nsfwChecker = o.optBoolean("nsfwChecker", true),
                watermark = o.optBoolean("watermark", false),
                useCpuNoise = o.optBoolean("useCpuNoise", true),
                extras = o.optJSONObject("extras") ?: JSONObject(),
            )
            if (o.has("scheduler") && !o.isNull("scheduler")) s.scheduler = o.optString("scheduler")
            if (o.has("vaeKey") && !o.isNull("vaeKey")) s.vaeKey = o.optString("vaeKey")
            val ck = o.optJSONObject("componentKeys")
            if (ck != null) {
                ck.keys().forEach { k -> s.componentKeys[k] = if (ck.isNull(k)) null else ck.optString(k) }
            }
            val loras = o.optJSONArray("loras")
            if (loras != null) {
                for (i in 0 until loras.length()) {
                    val l = loras.optJSONObject(i) ?: continue
                    s.loras.add(
                        LoraPick(
                            key = l.optString("key"),
                            weight = l.optDouble("weight", 1.0),
                            lowNoiseWeight = if (l.has("lowNoiseWeight") && !l.isNull("lowNoiseWeight")) l.optDouble("lowNoiseWeight") else null,
                            target = if (l.has("target") && !l.isNull("target")) l.optString("target") else null,
                        )
                    )
                }
            }
            val cns = o.optJSONArray("controlNets")
            if (cns != null) {
                for (i in 0 until cns.length()) {
                    val c = cns.optJSONObject(i) ?: continue
                    s.controlNets.add(
                        ControlPick(
                            modelKey = c.optString("modelKey"),
                            imageName = c.optString("imageName"),
                            weight = c.optDouble("weight", 1.0),
                            begin = c.optDouble("begin", 0.0),
                            end = c.optDouble("end", 1.0),
                            kind = c.optString("kind", "controlnet"),
                            mode = if (c.has("mode") && !c.isNull("mode")) c.optString("mode") else null,
                        )
                    )
                }
            }
            val refs = o.optJSONArray("refImages")
            if (refs != null) {
                for (i in 0 until refs.length()) {
                    val r = refs.optJSONObject(i) ?: continue
                    s.refImages.add(
                        RefImagePick(
                            kind = r.optString("kind"),
                            imageName = r.optString("imageName"),
                            modelKey = if (r.has("modelKey") && !r.isNull("modelKey")) r.optString("modelKey") else null,
                            weight = r.optDouble("weight", 1.0),
                            method = if (r.has("method") && !r.isNull("method")) r.optString("method") else null,
                            begin = r.optDouble("begin", 0.0),
                            end = r.optDouble("end", 1.0),
                            styleStrength = r.optDouble("styleStrength", 0.0),
                        )
                    )
                }
            }
            s.pidMode = o.optString("pidMode", "off")
            s.pidSteps = o.optInt("pidSteps", 4)
            if (o.has("pidDecoderKey") && !o.isNull("pidDecoderKey")) s.pidDecoderKey = o.optString("pidDecoderKey")
            if (o.has("gemma2Key") && !o.isNull("gemma2Key")) s.gemma2Key = o.optString("gemma2Key")
            if (o.has("refiner") && !o.isNull("refiner")) {
                val r = o.optJSONObject("refiner")
                if (r != null) {
                    s.refiner = RefinerPick(
                        modelKey = r.optString("modelKey"),
                        start = r.optDouble("start", 0.8),
                        steps = r.optInt("steps", 20),
                        cfg = r.optDouble("cfg", 7.5),
                        scheduler = if (r.has("scheduler") && !r.isNull("scheduler")) r.optString("scheduler") else null,
                        posAesthetic = r.optDouble("posAesthetic", 6.0),
                        negAesthetic = r.optDouble("negAesthetic", 2.5),
                    )
                }
            }
            return s
        }
    }
}
