package com.invoke.mobile.data.generation

import org.json.JSONArray
import org.json.JSONObject

/**
 * The 18 Generate-tab family builders of InvokeAI 7.0.2, ported node-for-node from
 * frontend/web/src/features/generation/core/graph.ts (tag v7.0.2). Literal node ids
 * ('model_loader', 'pos_cond', …), fields and edge order match the source; line cites
 * in comments point there. PiD decode is the frontend's default-off path (no extra models).
 */

/** getMiniMaxH3ImageCanvasSize (minimaxH3ImageCanvas.ts): grow small requests to ≥2048² area. */
private fun roundHalfToEven(value: Double): Int {
    val floor = kotlin.math.floor(value)
    val diff = value - floor
    if (diff == 0.5) return if (floor % 2 == 0.0) floor.toInt() else (floor + 1).toInt()
    return if (diff < 0.5) floor.toInt() else (floor + 1).toInt()
}

fun minimaxCanvasSize(width: Int, height: Int, grid: Int, max: Int): Pair<Int, Int> {
    val area = 2048.0 * 2048.0
    val scale = kotlin.math.max(1.0, kotlin.math.sqrt(area / (width.toDouble() * height)))
    fun toGrid(side: Double): Int = kotlin.math.min(max, kotlin.math.max(grid, roundHalfToEven(side * scale / grid) * grid))
    return toGrid(width.toDouble()) to toGrid(height.toDouble())
}

// ---------------------------------------------------------------------------
// SD family: sd-1, sd-2, sdxl (buildSdPipeline graph.ts:604-745 + buildSDGraph 747-802)
// ---------------------------------------------------------------------------

fun buildSDGraph(ctx: GraphContext): JSONObject {
    val base = ctx.model.optString("base")
    val s = ctx.s
    val g = GraphBuilder("${base}_graph")
    val modelLoaderType = if (base == "sdxl") "sdxl_model_loader" else "main_model_loader"
    val compelType = if (base == "sdxl") "sdxl_compel_prompt" else "compel"

    val (positivePrompt, negativePrompt, seed) = addPromptAndSeedNodes(g)
    val modelLoader = g.node("model_loader", modelLoaderType, fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
    }
    val posCond = g.node("pos_cond", compelType, fixedId = "pos_cond")
    val negCond = g.node("neg_cond", compelType, fixedId = "neg_cond")
    val posCondCollect = g.node("pos_cond_collect", "collect", fixedId = "pos_cond_collect")
    val negCondCollect = g.node("neg_cond_collect", "collect", fixedId = "neg_cond_collect")
    val (noiseWidth, noiseHeight) = pidDenoiseSize(ctx, base)
    val noise = g.node("noise", "noise", fixedId = "noise") {
        put("width", noiseWidth)
        put("height", noiseHeight)
        put("use_cpu", s.useCpuNoise)
    }
    val supportsHiDiffusion = base == "sd-1" || base == "sdxl"
    val refiner = activeRefiner(ctx)
    val denoise = g.node("denoise_latents", "denoise_latents", fixedId = "denoise_latents") {
        put("cfg_rescale_multiplier", s.cfgRescale)
        put("cfg_scale", s.cfgScale)
        // getBaseDenoisingRange (sdxlRefiner.ts:66): refiner splits the schedule, else full range.
        if (refiner != null) {
            put("denoising_start", 0.0)
            put("denoising_end", ctx.s.refiner!!.start)
        } else {
            put("denoising_end", 1.0)
            put("denoising_start", 0.0)
        }
        put("scheduler", ctx.scheduler)
        put("steps", s.steps)
        if (supportsHiDiffusion) {
            put("hidiffusion", s.extras.optBoolean("hiDiffusionEnabled", false))
            put("hidiffusion_raunet", s.extras.optBoolean("hiDiffusionRauNetEnabled", false))
            put("hidiffusion_window_attn", s.extras.optBoolean("hiDiffusionWindowAttentionEnabled", false))
            if (s.extras.optBoolean("hiDiffusionEnabled", false)) {
                put("hidiffusion_auto_ratios", true)
                put("hidiffusion_t1_ratio", 0.0)
                put("hidiffusion_t2_ratio", 0.0)
            }
        }
    }
    val vaeLoader = ctx.vae?.let {
        g.node("vae_loader", "vae_loader", fixedId = "vae_loader") { put("vae_model", modelIdentifier(it)) }
    }
    val hasSeamless = s.seamlessX || s.seamlessY
    val seamless = if (hasSeamless) {
        g.node("seamless", "seamless", fixedId = "seamless") {
            put("seamless_x", s.seamlessX); put("seamless_y", s.seamlessY)
        }
    } else null

    var unetSource = seamless ?: modelLoader
    var clipSource: NodeRef = modelLoader
    var clip2Source: NodeRef? = null

    if (base == "sdxl") {
        clip2Source = modelLoader
        g.edge(positivePrompt, "value", posCond, "prompt")
        g.edge(positivePrompt, "value", posCond, "style")
        g.edge(negativePrompt, "value", negCond, "prompt")
        g.edge(negativePrompt, "value", negCond, "style")
    } else {
        val clipSkip = g.node("clip_skip", "clip_skip", fixedId = "clip_skip") {
            put("skipped_layers", s.clipSkip)
        }
        g.edge(modelLoader, "clip", clipSkip, "clip")
        clipSource = clipSkip
        g.edge(positivePrompt, "value", posCond, "prompt")
        g.edge(negativePrompt, "value", negCond, "prompt")
    }

    val loras = ctx.activeLoras
    if (loras.isNotEmpty()) {
        val loraLoader = addSdLoraCollectionLoader(g, loras, base, unetSource, clipSource, clip2Source)
        unetSource = loraLoader
        clipSource = loraLoader
        clip2Source = if (base == "sdxl") loraLoader else null
    }

    if (base == "sdxl") {
        g.edge(clipSource, "clip", posCond, "clip")
        g.edge(clip2Source ?: modelLoader, "clip2", posCond, "clip2")
        g.edge(clipSource, "clip", negCond, "clip")
        g.edge(clip2Source ?: modelLoader, "clip2", negCond, "clip2")
    } else {
        g.edge(clipSource, "clip", posCond, "clip")
        g.edge(clipSource, "clip", negCond, "clip")
    }
    g.edge(posCond, "conditioning", posCondCollect, "item")
    g.edge(posCondCollect, "collection", denoise, "positive_conditioning")
    g.edge(negCond, "conditioning", negCondCollect, "item")
    g.edge(negCondCollect, "collection", denoise, "negative_conditioning")
    g.edge(seed, "value", noise, "seed")

    if (seamless != null) {
        g.edge(modelLoader, "unet", seamless, "unet")
        g.edge(vaeLoader ?: modelLoader, "vae", seamless, "vae")
    }

    g.edge(unetSource, "unet", denoise, "unet")
    g.edge(noise, "noise", denoise, "noise")

    // afterDenoise (graph.ts:760-765): IP-Adapter, then the SDXL refiner stage.
    addIPAdapterReferenceImages(g, ctx, denoise, base)
    var decoded = denoise
    if (refiner != null) {
        decoded = addSDXLRefinerStage(g, ctx, refiner, denoise, positivePrompt, negativePrompt, seamless)
    }

    val vaeSource = seamless ?: vaeLoader ?: modelLoader
    // addControlLayers (canvas): ControlNet/T2I conditioning feeds the base denoise.
    addControlLayers(g, ctx, denoise, base, vaeSource, "", s.width, s.height)
    val output = if (base == "sdxl" && shouldUsePidDecode(ctx, base)) {
        addPidDecode(g, ctx, base, decoded, positivePrompt, seed, vaeSource, "vae", false)
    } else {
        addVaeDecode(g, decoded, vaeSource, "vae", "l2i", false) {
            put("fp32", s.vaeFp32)
        }
    }

    val extras = JSONObject()
    if (supportsHiDiffusion) {
        extras.put("hidiffusion", s.extras.optBoolean("hiDiffusionEnabled", false))
        extras.put("hidiffusion_raunet", s.extras.optBoolean("hiDiffusionRauNetEnabled", false))
        extras.put("hidiffusion_window_attn", s.extras.optBoolean("hiDiffusionWindowAttentionEnabled", false))
    }
    if (refiner != null) {
        extras.put("refiner_cfg_scale", refiner.cfg)
        extras.put("refiner_negative_aesthetic_score", refiner.negAesthetic)
        extras.put("refiner_positive_aesthetic_score", refiner.posAesthetic)
        extras.put("refiner_scheduler", ctx.scheduler)
        extras.put("refiner_start", refiner.start)
        extras.put("refiner_steps", refiner.steps)
    }
    addMetadata(g, output, ctx, if (base == "sdxl") "sdxl_txt2img" else "txt2img", extras)
    addReferenceImageMetadata(g, ctx)
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

/** getActiveRefiner (sdxlRefiner.ts:48): sdxl-refiner model on an sdxl main, start < 1. */
private fun activeRefiner(ctx: GraphContext): RefinerPick? {
    if (ctx.model.optString("base") != "sdxl" || ctx.model.optString("type") != "main") return null
    val r = ctx.s.refiner ?: return null
    if (ctx.refinerRecord == null) return null
    if (r.start >= 1.0) return null
    if (ctx.refinerRecord.optString("base") != "sdxl-refiner") {
        throw GenBuildException("${ctx.refinerRecord.optString("name")} is not an SDXL Refiner model. Pick a refiner or clear the slot.")
    }
    return r
}

/** addSDXLRefinerStage (sdxlRefinerGraph.ts:52-112). */
private fun addSDXLRefinerStage(
    g: GraphBuilder, ctx: GraphContext, refiner: RefinerPick, baseDenoise: NodeRef,
    positivePrompt: NodeRef, negativePrompt: NodeRef, seamless: NodeRef?,
): NodeRef {
    val s = ctx.s
    val modelLoader = g.node("refiner_model_loader", "sdxl_refiner_model_loader", fixedId = "refiner_model_loader") {
        put("model", modelIdentifier(ctx.refinerRecord))
    }
    val posCond = g.node("refiner_pos_cond", "sdxl_refiner_compel_prompt", fixedId = "refiner_pos_cond") {
        put("aesthetic_score", refiner.posAesthetic)
    }
    val negCond = g.node("refiner_neg_cond", "sdxl_refiner_compel_prompt", fixedId = "refiner_neg_cond") {
        put("aesthetic_score", refiner.negAesthetic)
    }
    val refinerDenoise = g.node("refiner_denoise_latents", "denoise_latents", fixedId = "refiner_denoise_latents") {
        put("cfg_scale", refiner.cfg)
        put("denoising_end", 1.0)
        put("denoising_start", refiner.start)
        put("scheduler", ctx.scheduler)
        put("steps", refiner.steps)
    }
    if (seamless != null) {
        val refinerSeamless = g.node("refiner_seamless", "seamless", fixedId = "refiner_seamless") {
            put("seamless_x", g.nodes.getJSONObject(seamless.id).optBoolean("seamless_x"))
            put("seamless_y", g.nodes.getJSONObject(seamless.id).optBoolean("seamless_y"))
        }
        g.edge(modelLoader, "unet", refinerSeamless, "unet")
        g.edge(refinerSeamless, "unet", refinerDenoise, "unet")
    } else {
        g.edge(modelLoader, "unet", refinerDenoise, "unet")
    }
    g.edge(modelLoader, "clip2", posCond, "clip2")
    g.edge(modelLoader, "clip2", negCond, "clip2")
    g.edge(positivePrompt, "value", posCond, "style")
    g.edge(negativePrompt, "value", negCond, "style")
    g.edge(posCond, "conditioning", refinerDenoise, "positive_conditioning")
    g.edge(negCond, "conditioning", refinerDenoise, "negative_conditioning")
    g.edge(baseDenoise, "latents", refinerDenoise, "latents")
    return refinerDenoise
}

// ---------------------------------------------------------------------------
// SD-3 (buildSD3Graph graph.ts:806-885)
// ---------------------------------------------------------------------------

fun buildSD3Graph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    val g = GraphBuilder("sd3_graph")
    val (positivePrompt, negativePrompt, seed) = addPromptAndSeedNodes(g)
    val modelLoader = g.node("model_loader", "sd3_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
        ctx.componentRecords["t5EncoderModel"]?.let { put("t5_encoder_model", modelIdentifier(it)) }
        ctx.componentRecords["clipLEmbedModel"]?.let { put("clip_l_model", modelIdentifier(it)) }
        ctx.componentRecords["clipGEmbedModel"]?.let { put("clip_g_model", modelIdentifier(it)) }
        ctx.vae?.let { put("vae_model", modelIdentifier(it)) }
    }
    val loras = ctx.activeLoras
    val loraSource = if (loras.isNotEmpty()) {
        addTransformerLoraCollectionLoader(g, loras, "sd3_lora_collection_loader", modelLoader, listOf("transformer", "clip_l", "clip_g"))
    } else modelLoader
    val posCond = g.node("pos_cond", "sd3_text_encoder", fixedId = "pos_cond")
    val negCond = g.node("neg_cond", "sd3_text_encoder", fixedId = "neg_cond")
        val (dw, dh) = pidDenoiseSize(ctx, "sd-3")
val denoise = g.node("denoise_latents", "sd3_denoise", fixedId = "denoise_latents") {
        put("cfg_scale", s.cfgScale)
        put("denoising_end", 1.0)
        put("denoising_start", 0.0)
        put("height", dh)
        put("steps", s.steps)
        put("width", dw)
    }
    val output = if (shouldUsePidDecode(ctx, "sd-3")) {
        addPidDecode(g, ctx, "sd-3", denoise, positivePrompt, seed, modelLoader, "vae", false)
    } else addVaeDecode(g, denoise, modelLoader, "vae", "sd3_l2i", false)

    g.edge(loraSource, "transformer", denoise, "transformer")
    g.edge(loraSource, "clip_l", posCond, "clip_l")
    g.edge(loraSource, "clip_l", negCond, "clip_l")
    g.edge(loraSource, "clip_g", posCond, "clip_g")
    g.edge(loraSource, "clip_g", negCond, "clip_g")
    g.edge(modelLoader, "t5_encoder", posCond, "t5_encoder")
    g.edge(modelLoader, "t5_encoder", negCond, "t5_encoder")
    g.edge(positivePrompt, "value", posCond, "prompt")
    g.edge(negativePrompt, "value", negCond, "prompt")
    g.edge(posCond, "conditioning", denoise, "positive_conditioning")
    g.edge(negCond, "conditioning", denoise, "negative_conditioning")
    g.edge(seed, "value", denoise, "seed")
    addMetadata(g, output, ctx, "sd3_txt2img", JSONObject(), removeKeys = listOf("scheduler"))
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// FLUX.1 (getFluxDypeFields graph.ts:889 + buildFluxPipeline 905-977 + buildFluxGraph 979-1002)
// ---------------------------------------------------------------------------

private fun fluxDypeFields(ctx: GraphContext): Pair<JSONObject, String?> {
    val preset = ctx.s.extras.optString("fluxDypePreset", "off")
    if (preset == "off") return JSONObject() to null
    val fields = JSONObject().put("dype_preset", preset)
    var metaPreset = preset
    if (preset == "manual") {
        fields.put("dype_exponent", ctx.s.extras.optDouble("fluxDypeExponent", 1.0))
        fields.put("dype_scale", ctx.s.extras.optDouble("fluxDypeScale", 1.0))
    }
    return fields to metaPreset
}

fun buildFluxGraph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    val bundled = ctx.isBundledSdnqPipeline(listOf("transformer", "vae", "text_encoder", "tokenizer", "text_encoder_2", "tokenizer_2"))
    if (!bundled) {
        ctx.require(componentSlots("flux", false).first { it.key == "t5EncoderModel" })
        ctx.require(componentSlots("flux", false).first { it.key == "clipEmbedModel" })
        ctx.requireVae("FLUX VAE")
    }
    val (dype, dypePreset) = fluxDypeFields(ctx)
    val g = GraphBuilder("flux_graph")
    val (positivePrompt, _, seed) = addPromptAndSeedNodes(g)
    val modelLoader = g.node("model_loader", "flux_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
        ctx.componentRecords["t5EncoderModel"]?.let { put("t5_encoder_model", modelIdentifier(it)) }
        ctx.componentRecords["clipEmbedModel"]?.let { put("clip_embed_model", modelIdentifier(it)) }
        ctx.vae?.let { put("vae_model", modelIdentifier(it)) }
    }
    val loras = ctx.activeLoras
    val loraSource = if (loras.isNotEmpty()) {
        addTransformerLoraCollectionLoader(g, loras, "flux_lora_collection_loader", modelLoader, listOf("transformer", "clip", "t5_encoder"))
    } else modelLoader
    val posCond = g.node("pos_cond", "flux_text_encoder", fixedId = "pos_cond")
    val posCondCollect = g.node("pos_cond_collect", "collect", fixedId = "pos_cond_collect")
        val (dw, dh) = pidDenoiseSize(ctx, "flux")
val denoise = g.node("denoise_latents", "flux_denoise", fixedId = "denoise_latents") {
        put("denoising_end", 1.0)
        put("denoising_start", 0.0)
        put("guidance", s.cfgScale)
        put("height", dh)
        put("num_steps", s.steps)
        put("scheduler", ctx.scheduler)
        put("width", dw)
        val dk = dype.keys()
        while (dk.hasNext()) { val k = dk.next(); put(k, dype.opt(k)) }
    }
    val output = if (shouldUsePidDecode(ctx, "flux")) {
        addPidDecode(g, ctx, "flux", denoise, positivePrompt, seed, modelLoader, "vae", false)
    } else addVaeDecode(g, denoise, modelLoader, "vae", "flux_vae_decode", false)

    g.edge(loraSource, "clip", posCond, "clip")
    g.edge(loraSource, "t5_encoder", posCond, "t5_encoder")
    g.edge(modelLoader, "max_seq_len", posCond, "t5_max_seq_len")
    g.edge(loraSource, "transformer", denoise, "transformer")
    g.edge(modelLoader, "vae", denoise, "controlnet_vae")
    g.edge(positivePrompt, "value", posCond, "prompt")
    g.edge(posCond, "conditioning", posCondCollect, "item")
    g.edge(posCondCollect, "collection", denoise, "positive_text_conditioning")
    g.edge(seed, "value", denoise, "seed")

    addFluxKontextReferenceImages(g, ctx, denoise, "flux_kontext_reference_image")
    addIPAdapterReferenceImages(g, ctx, denoise, "flux")
    addFluxReduxReferenceImages(g, ctx, denoise, "flux")
    addControlLayers(g, ctx, denoise, "flux", modelLoader, "flux_vae_encode", s.width, s.height)

    val extras = JSONObject().put("guidance", s.cfgScale)
    val ek = dype.keys(); while (ek.hasNext()) { val k = ek.next(); extras.put(k, dype.opt(k)) }
    extras.put("dype_preset", dypePreset ?: "off")
    addMetadata(g, output, ctx, "flux_txt2img", extras)
    addReferenceImageMetadata(g, ctx)
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// FLUX.2 dev / klein (buildFlux2Pipeline graph.ts:1004-1110 + buildFlux2Graph 1112-1131)
// ---------------------------------------------------------------------------

fun buildFlux2Graph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    val isDev = ctx.model.optString("variant") == "dev"
    val bundled = ctx.isBundledSdnqPipeline()
    val encoderSlotKey = "flux2EncoderModel"
    val encoder = ctx.componentRecords[encoderSlotKey]
    if (!bundled && (ctx.vae == null || encoder == null)) {
        throw GenBuildException(
            "This FLUX.2 model needs a VAE and ${if (isDev) "Mistral" else "Qwen3"} Encoder, or a FLUX.2 pipeline its loader can take them from."
        )
    }
    val g = GraphBuilder("flux2_graph")
    val (positivePrompt, _, seed) = addPromptAndSeedNodes(g)
    val encoderField = if (isDev) "mistral_encoder" else "qwen3_encoder"
    val modelLoader = g.node("model_loader", if (isDev) "flux2_dev_model_loader" else "flux2_klein_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
        if (!bundled) {
            encoder?.let { put("${if (isDev) "mistral" else "qwen3"}_encoder_model", modelIdentifier(it)) }
            ctx.vae?.let { put("vae_model", modelIdentifier(it)) }
        }
    }
    val loras = ctx.activeLoras
    val loraSource = if (loras.isNotEmpty()) {
        addTransformerLoraCollectionLoader(
            g, loras,
            if (isDev) "flux2_dev_lora_collection_loader" else "flux2_klein_lora_collection_loader",
            modelLoader, listOf("transformer", encoderField),
        )
    } else modelLoader
    val posCond = g.node("pos_cond", if (isDev) "flux2_dev_text_encoder" else "flux2_klein_text_encoder", fixedId = "pos_cond")
    val posCondCollect = g.node("pos_cond_collect", "collect", fixedId = "pos_cond_collect")
        val (dw, dh) = pidDenoiseSize(ctx, "flux2")
val denoise = g.node("denoise_latents", "flux2_denoise", fixedId = "denoise_latents") {
        put("cfg_scale", 1)
        put("denoising_end", 1.0)
        put("denoising_start", 0.0)
        put("guidance", s.cfgScale)
        put("height", dh)
        put("num_steps", s.steps)
        put("scheduler", ctx.scheduler)
        put("width", dw)
    }
    val output = if (shouldUsePidDecode(ctx, "flux2")) {
        addPidDecode(g, ctx, "flux2", denoise, positivePrompt, seed, modelLoader, "vae", false)
    } else addVaeDecode(g, denoise, modelLoader, "vae", "flux2_vae_decode", false)

    g.edge(loraSource, encoderField, posCond, encoderField)
    g.edge(modelLoader, "max_seq_len", posCond, "max_seq_len")
    g.edge(loraSource, "transformer", denoise, "transformer")
    g.edge(modelLoader, "vae", denoise, "vae")
    g.edge(positivePrompt, "value", posCond, "prompt")
    g.edge(posCond, "conditioning", posCondCollect, "item")
    g.edge(posCondCollect, "collection", denoise, "positive_text_conditioning")
    g.edge(seed, "value", denoise, "seed")

    addFluxKontextReferenceImages(g, ctx, denoise, "flux2_reference_image")
    if (ctx.s.controlNets.any { it.kind == "flux2_control" } && !isDev) {
        throw GenBuildException("FLUX.2 Control (Fun-Union) is only supported on FLUX.2 dev models.")
    }
    addControlLayers(g, ctx, denoise, "flux2", modelLoader, "flux2_vae_encode", s.width, s.height)
    addMetadata(g, output, ctx, "flux2_txt2img")
    addReferenceImageMetadata(g, ctx)
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// CogView4 (buildCogView4Graph graph.ts:1134-1180)
// ---------------------------------------------------------------------------

fun buildCogView4Graph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    val g = GraphBuilder("cogview4_graph")
    val (positivePrompt, negativePrompt, seed) = addPromptAndSeedNodes(g)
    val modelLoader = g.node("model_loader", "cogview4_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
    }
    val posCond = g.node("pos_cond", "cogview4_text_encoder", fixedId = "pos_cond")
    val negCond = g.node("neg_cond", "cogview4_text_encoder", fixedId = "neg_cond")
    val denoise = g.node("denoise_latents", "cogview4_denoise", fixedId = "denoise_latents") {
        put("cfg_scale", s.cfgScale)
        put("height", s.height)
        put("steps", s.steps)
        put("width", s.width)
    }
    val output = addImageOutputNode(g, "cogview4_l2i", false)

    g.edge(modelLoader, "transformer", denoise, "transformer")
    g.edge(modelLoader, "glm_encoder", posCond, "glm_encoder")
    g.edge(modelLoader, "glm_encoder", negCond, "glm_encoder")
    g.edge(modelLoader, "vae", output, "vae")
    g.edge(positivePrompt, "value", posCond, "prompt")
    g.edge(negativePrompt, "value", negCond, "prompt")
    g.edge(posCond, "conditioning", denoise, "positive_conditioning")
    g.edge(negCond, "conditioning", denoise, "negative_conditioning")
    g.edge(seed, "value", denoise, "seed")
    g.edge(denoise, "latents", output, "latents")
    addMetadata(g, output, ctx, "cogview4_txt2img", JSONObject(), removeKeys = listOf("scheduler"))
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// ERNIE-Image (buildErnieImageGraph graph.ts:1183-1252)
// ---------------------------------------------------------------------------

fun buildErnieImageGraph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    val isDiffusers = ctx.isDiffusers
    if (!isDiffusers) {
        ctx.require(componentSlots("ernie-image", false).first { it.key == "mistralEncoderModel" })
        ctx.requireVae("ERNIE-Image VAE")
    }
    val g = GraphBuilder("ernie_image_graph")
    val (positivePrompt, negativePrompt, seed) = addPromptAndSeedNodes(g)
    val useCfg = s.cfgScale > 1
    val modelLoader = g.node("model_loader", "ernie_image_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
        if (!isDiffusers) {
            ctx.componentRecords["mistralEncoderModel"]?.let { put("text_encoder_model", modelIdentifier(it)) }
            ctx.vae?.let { put("vae_model", modelIdentifier(it)) }
        }
        put("use_prompt_enhancer", false)
    }
    val loras = ctx.activeLoras
    val loraSource = if (loras.isNotEmpty()) {
        addTransformerLoraCollectionLoader(g, loras, "ernie_image_lora_collection_loader", modelLoader, listOf("transformer"))
    } else modelLoader
    val posCond = g.node("pos_cond", "ernie_image_text_encoder", fixedId = "pos_cond")
    val negCond = if (useCfg) g.node("neg_cond", "ernie_image_text_encoder", fixedId = "neg_cond") else null
    val denoise = g.node("denoise_latents", "ernie_image_denoise", fixedId = "denoise_latents") {
        put("denoising_end", 1.0)
        put("denoising_start", 0.0)
        put("guidance_scale", s.cfgScale)
        put("height", s.height)
        put("scheduler", ctx.scheduler)
        put("steps", s.steps)
        put("width", s.width)
    }
    val output = addImageOutputNode(g, "ernie_image_vae_decode", false)

    g.edge(loraSource, "transformer", denoise, "transformer")
    g.edge(modelLoader, "text_encoder", posCond, "text_encoder")
    g.edge(modelLoader, "vae", output, "vae")
    g.edge(positivePrompt, "value", posCond, "prompt")
    g.edge(posCond, "conditioning", denoise, "positive_conditioning")
    if (negCond != null) {
        g.edge(modelLoader, "text_encoder", negCond, "text_encoder")
        g.edge(negativePrompt, "value", negCond, "prompt")
        g.edge(negCond, "conditioning", denoise, "negative_conditioning")
    }
    g.edge(seed, "value", denoise, "seed")
    g.edge(denoise, "latents", output, "latents")
    addMetadata(g, output, ctx, "ernie_image_txt2img")
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// Qwen-Image (buildQwenImagePipeline 1254-1345 + buildQwenImageGraph 1347-1421)
// ---------------------------------------------------------------------------

fun buildQwenImageGraph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    val isDiffusers = ctx.isDiffusers
    if (!isDiffusers && (ctx.vae == null || ctx.componentRecords["qwenVLEncoderModel"] == null)) {
        throw GenBuildException("Qwen Image non-Diffusers models require a VAE and Qwen VL Encoder, or a Diffusers component source.")
    }
    val g = GraphBuilder("qwen_image_graph")
    val (positivePrompt, negativePrompt, seed) = addPromptAndSeedNodes(g)
    val useCfg = s.cfgScale > 1
    val modelLoader = g.node("model_loader", "qwen_image_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
        ctx.componentRecords["qwenVLEncoderModel"]?.let { put("qwen_vl_encoder_model", modelIdentifier(it)) }
        ctx.vae?.let { put("vae_model", modelIdentifier(it)) }
    }
    val loras = ctx.activeLoras
    val loraSource = if (loras.isNotEmpty()) {
        addTransformerLoraCollectionLoader(g, loras, "qwen_image_lora_collection_loader", modelLoader, listOf("transformer", "qwen_vl_encoder"))
    } else modelLoader
    val quantization = s.extras.optString("qwenImageEncoderQuantization", "none")
    val encoderFields: JSONObject.() -> Unit = {
        if (quantization != "none") put("quantization", quantization)
    }
    val posCond = g.node("pos_cond", "qwen_image_text_encoder", fixedId = "pos_cond", fields = encoderFields)
    val negCond = if (useCfg) g.node("neg_cond", "qwen_image_text_encoder", fixedId = "neg_cond", fields = encoderFields) else null
        val (dw, dh) = pidDenoiseSize(ctx, "qwen-image")
val denoise = g.node("denoise_latents", "qwen_image_denoise", fixedId = "denoise_latents") {
        put("cfg_scale", s.cfgScale)
        put("height", dh)
        put("steps", s.steps)
        put("width", dw)
        if (s.extras.has("qwenImageShift") && !s.extras.isNull("qwenImageShift")) put("shift", s.extras.optDouble("qwenImageShift"))
    }
    val output = if (shouldUsePidDecode(ctx, "qwen-image")) {
        addPidDecode(g, ctx, "qwen-image", denoise, positivePrompt, seed, modelLoader, "vae", false)
    } else addVaeDecode(g, denoise, modelLoader, "vae", "qwen_image_l2i", false)

    g.edge(loraSource, "transformer", denoise, "transformer")
    g.edge(modelLoader, "vae", denoise, "vae")
    g.edge(loraSource, "qwen_vl_encoder", posCond, "qwen_vl_encoder")
    g.edge(positivePrompt, "value", posCond, "prompt")
    g.edge(posCond, "conditioning", denoise, "positive_conditioning")
    if (negCond != null) {
        g.edge(loraSource, "qwen_vl_encoder", negCond, "qwen_vl_encoder")
        g.edge(negativePrompt, "value", negCond, "prompt")
        g.edge(negCond, "conditioning", denoise, "negative_conditioning")
    }
    g.edge(seed, "value", denoise, "seed")

    // Edit-variant reference images (graph.ts:1363-1399).
    if (ctx.model.optString("variant") == "edit") {
        val refs = s.refImages.filter { it.kind == "qwen_image_reference_image" && it.imageName.isNotBlank() }
        var prevCollect: NodeRef? = null
        for (ref in refs) {
            val imageNode = g.node("qwen_ref_img", "image") { put("image", imageRef(ref.imageName)) }
            val collectNode = g.node("qwen_ref_img_collect", "collect")
            g.edge(imageNode, "image", collectNode, "item")
            if (prevCollect != null) g.edge(prevCollect, "collection", collectNode, "collection")
            prevCollect = collectNode
        }
        if (prevCollect != null) g.edge(prevCollect, "collection", posCond, "reference_images")
        val first = refs.firstOrNull()
        if (first != null) {
            val refI2l = g.node("qwen_ref_i2l", "qwen_image_i2l")
            val refImageNode = g.node("qwen_ref_img_for_vae", "image") { put("image", imageRef(first.imageName)) }
            g.edge(refImageNode, "image", refI2l, "image")
            g.edge(modelLoader, "vae", refI2l, "vae")
            g.edge(refI2l, "latents", denoise, "reference_latents")
        }
    }

    if (ctx.s.controlNets.any { it.kind == "qwen_image_control" } && ctx.model.optString("variant") == "edit") {
        throw GenBuildException("Qwen-Image Control (Fun-Union) is not supported on Qwen-Image Edit models.")
    }
    addControlLayers(g, ctx, denoise, "qwen-image", modelLoader, "qwen_image_i2l", s.width, s.height)

    val extras = JSONObject()
        .put("qwen_image_quantization", quantization)
        .put("qwen_image_shift", if (s.extras.has("qwenImageShift") && !s.extras.isNull("qwenImageShift")) s.extras.optDouble("qwenImageShift") else "auto")
    addMetadata(g, output, ctx, "qwen_image_txt2img", extras, removeKeys = listOf("scheduler"))
    addReferenceImageMetadata(g, ctx)
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// Z-Image (buildZImagePipeline 1424-1522 + buildZImageGraph 1524-1554)
// ---------------------------------------------------------------------------

fun buildZImageGraph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    val isDiffusers = ctx.isDiffusers
    if (!isDiffusers && (ctx.vae == null || ctx.componentRecords["qwen3EncoderModel"] == null)) {
        throw GenBuildException("Z-Image models require a VAE and Qwen3 Encoder, or a Diffusers component source.")
    }
    val g = GraphBuilder("z_image_graph")
    val (positivePrompt, negativePrompt, seed) = addPromptAndSeedNodes(g)
    val useCfg = s.cfgScale > 1
    val modelLoader = g.node("model_loader", "z_image_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
        ctx.componentRecords["qwen3EncoderModel"]?.let { put("qwen3_encoder_model", modelIdentifier(it)) }
        ctx.vae?.let { put("vae_model", modelIdentifier(it)) }
    }
    val loras = ctx.activeLoras
    val loraSource = if (loras.isNotEmpty()) {
        addTransformerLoraCollectionLoader(g, loras, "z_image_lora_collection_loader", modelLoader, listOf("transformer", "qwen3_encoder"))
    } else modelLoader
    val posCond = g.node("pos_cond", "z_image_text_encoder", fixedId = "pos_cond")
    val posCondCollect = g.node("pos_cond_collect", "collect", fixedId = "pos_cond_collect")
    val negCond = if (useCfg) g.node("neg_cond", "z_image_text_encoder", fixedId = "neg_cond") else null
    val negCondCollect = if (useCfg) g.node("neg_cond_collect", "collect", fixedId = "neg_cond_collect") else null
        val (dw, dh) = pidDenoiseSize(ctx, "z-image")
val denoise = g.node("denoise_latents", "z_image_denoise", fixedId = "denoise_latents") {
        put("denoising_end", 1.0)
        put("denoising_start", 0.0)
        put("guidance_scale", s.cfgScale)
        put("height", dh)
        put("scheduler", ctx.scheduler)
        put("steps", s.steps)
        put("width", dw)
        if (s.extras.has("zImageShift") && !s.extras.isNull("zImageShift")) put("shift", s.extras.optDouble("zImageShift"))
    }
    val output = if (shouldUsePidDecode(ctx, "z-image")) {
        addPidDecode(g, ctx, "z-image", denoise, positivePrompt, seed, modelLoader, "vae", false)
    } else addVaeDecode(g, denoise, modelLoader, "vae", "z_image_l2i", false)

    addControlLayers(g, ctx, denoise, "z-image", modelLoader, "z_image_i2l", s.width, s.height)

    g.edge(loraSource, "transformer", denoise, "transformer")
    g.edge(loraSource, "qwen3_encoder", posCond, "qwen3_encoder")
    g.edge(modelLoader, "vae", denoise, "vae")
    g.edge(positivePrompt, "value", posCond, "prompt")
    g.edge(posCond, "conditioning", posCondCollect, "item")
    // z_image_seed_variance_enhancer (graph.ts:1504-1520): zero strength is a no-op node, left out.
    val varianceEnabled = s.extras.optBoolean("zImageSeedVarianceEnabled", false)
    val varianceStrength = s.extras.optDouble("zImageSeedVarianceStrength", 0.2)
    if (varianceEnabled && varianceStrength > 0) {
        val seedVariance = g.node("seed_variance_enhancer", "z_image_seed_variance_enhancer") {
            put("randomize_percent", s.extras.optDouble("zImageSeedVarianceRandomizePercent", 15.0))
            put("strength", varianceStrength)
        }
        g.edge(seed, "value", seedVariance, "seed")
        g.edge(posCondCollect, "collection", seedVariance, "conditioning")
        g.edge(seedVariance, "conditioning", denoise, "positive_conditioning")
    } else {
        g.edge(posCondCollect, "collection", denoise, "positive_conditioning")
    }
    if (negCond != null && negCondCollect != null) {
        g.edge(loraSource, "qwen3_encoder", negCond, "qwen3_encoder")
        g.edge(negativePrompt, "value", negCond, "prompt")
        g.edge(negCond, "conditioning", negCondCollect, "item")
        g.edge(negCondCollect, "collection", denoise, "negative_conditioning")
    }
    g.edge(seed, "value", denoise, "seed")

    val extras = JSONObject()
        .put("z_image_seed_variance_enabled", s.extras.optBoolean("zImageSeedVarianceEnabled", false))
        .put("z_image_seed_variance_randomize_percent", s.extras.optDouble("zImageSeedVarianceRandomizePercent", 15.0))
        .put("z_image_seed_variance_strength", s.extras.optDouble("zImageSeedVarianceStrength", 0.2))
        .put("z_image_shift", if (s.extras.has("zImageShift") && !s.extras.isNull("zImageShift")) s.extras.optDouble("zImageShift") else "auto")
    addMetadata(g, output, ctx, "z_image_txt2img", extras)
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// Anima (buildAnimaPipeline 1537-1622 + buildAnimaGraph 1626-1645)
// ---------------------------------------------------------------------------

fun buildAnimaGraph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    ctx.requireVae("Anima VAE")
    ctx.require(componentSlots("anima", ctx.isDiffusers).first { it.key == "qwen3EncoderModel" })
    val g = GraphBuilder("anima_graph")
    val (positivePrompt, negativePrompt, seed) = addPromptAndSeedNodes(g)
    val useCfg = s.cfgScale > 1
    val qwen35 = ctx.componentRecords["qwen35EncoderModel"]
    val modelLoader = g.node("model_loader", "anima_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
        ctx.componentRecords["qwen3EncoderModel"]?.let { put("qwen3_encoder_model", modelIdentifier(it)) }
        qwen35?.let { put("qwen3_5_encoder_model", modelIdentifier(it)) }
        ctx.vae?.let { put("vae_model", modelIdentifier(it)) }
    }
    val loras = ctx.activeLoras
    val loraSource = if (loras.isNotEmpty()) {
        addTransformerLoraCollectionLoader(g, loras, "anima_lora_collection_loader", modelLoader, listOf("transformer", "qwen3_encoder"))
    } else modelLoader
    val posCond = g.node("pos_cond", "anima_text_encoder", fixedId = "pos_cond")
    val posCondCollect = g.node("pos_cond_collect", "collect", fixedId = "pos_cond_collect")
    val negCond = if (useCfg) g.node("neg_cond", "anima_text_encoder", fixedId = "neg_cond") else null
    val negCondCollect = if (useCfg) g.node("neg_cond_collect", "collect", fixedId = "neg_cond_collect") else null
    val denoise = g.node("denoise_latents", "anima_denoise", fixedId = "denoise_latents") {
        put("denoising_end", 1.0)
        put("denoising_start", 0.0)
        put("guidance_scale", s.cfgScale)
        put("height", s.height)
        put("scheduler", ctx.scheduler)
        put("steps", s.steps)
        put("width", s.width)
    }
    val output = g.node("canvas_output", "anima_l2i", fixedId = "canvas_output") {
        put("is_intermediate", false)
        put("use_cache", false)
    }

    g.edge(loraSource, "transformer", denoise, "transformer")
    g.edge(loraSource, "qwen3_encoder", posCond, "qwen3_encoder")
    if (qwen35 != null) g.edge(modelLoader, "qwen3_5_encoder", posCond, "qwen3_5_encoder")
    g.edge(modelLoader, "vae", output, "vae")
    g.edge(positivePrompt, "value", posCond, "prompt")
    g.edge(posCond, "conditioning", posCondCollect, "item")
    g.edge(posCondCollect, "collection", denoise, "positive_conditioning")
    if (negCond != null && negCondCollect != null) {
        g.edge(loraSource, "qwen3_encoder", negCond, "qwen3_encoder")
        if (qwen35 != null) g.edge(modelLoader, "qwen3_5_encoder", negCond, "qwen3_5_encoder")
        g.edge(negativePrompt, "value", negCond, "prompt")
        g.edge(negCond, "conditioning", negCondCollect, "item")
        g.edge(negCondCollect, "collection", denoise, "negative_conditioning")
    }
    g.edge(seed, "value", denoise, "seed")
    g.edge(denoise, "latents", output, "latents")

    addIPAdapterReferenceImages(g, ctx, denoise, "anima")
    addControlLayers(g, ctx, denoise, "anima", modelLoader, "anima_i2l", s.width, s.height)
    addMetadata(g, output, ctx, "anima_txt2img")
    addReferenceImageMetadata(g, ctx)
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// Krea-2 (addKrea2EditReferences 1648-1697 + pipeline 1699-1785 + graph 1787-1852)
// ---------------------------------------------------------------------------

fun buildKrea2Graph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    val isDiffusers = ctx.isDiffusers
    if (!isDiffusers) {
        ctx.requireVae("Krea-2 VAE")
        ctx.require(componentSlots("krea-2", false).first { it.key == "qwen3VLEncoderModel" })
    }
    val g = GraphBuilder("krea2_graph")
    val (positivePrompt, negativePrompt, seed) = addPromptAndSeedNodes(g)
    val useCfg = s.cfgScale > 1
    val modelLoader = g.node("model_loader", "krea2_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
        ctx.componentRecords["qwen3VLEncoderModel"]?.let { put("qwen3_vl_encoder_model", modelIdentifier(it)) }
        ctx.vae?.let { put("vae_model", modelIdentifier(it)) }
    }
    val loras = ctx.activeLoras
    val loraSource = if (loras.isNotEmpty()) {
        addTransformerLoraCollectionLoader(g, loras, "krea2_lora_collection_loader", modelLoader, listOf("transformer", "qwen3_vl_encoder"))
    } else modelLoader
    val posCond = g.node("pos_cond", "krea2_text_encoder", fixedId = "pos_cond")
    val posCondCollect = g.node("pos_cond_collect", "collect", fixedId = "pos_cond_collect")
    val negCond = if (useCfg) g.node("neg_cond", "krea2_text_encoder", fixedId = "neg_cond") else null
    val negCondCollect = if (useCfg) g.node("neg_cond_collect", "collect", fixedId = "neg_cond_collect") else null
    val denoise = g.node("denoise_latents", "krea2_denoise", fixedId = "denoise_latents") {
        put("cfg_scale", s.cfgScale)
        put("height", s.height)
        put("steps", s.steps)
        put("width", s.width)
    }
    val output = g.node("canvas_output", "qwen_image_l2i", fixedId = "canvas_output") {
        put("is_intermediate", false)
        put("use_cache", false)
    }

    g.edge(loraSource, "transformer", denoise, "transformer")
    g.edge(loraSource, "qwen3_vl_encoder", posCond, "qwen3_vl_encoder")
    g.edge(modelLoader, "vae", output, "vae")
    g.edge(positivePrompt, "value", posCond, "prompt")
    g.edge(posCond, "conditioning", posCondCollect, "item")
    g.edge(posCondCollect, "collection", denoise, "positive_conditioning")
    if (negCond != null && negCondCollect != null) {
        g.edge(loraSource, "qwen3_vl_encoder", negCond, "qwen3_vl_encoder")
        g.edge(negativePrompt, "value", negCond, "prompt")
        g.edge(negCond, "conditioning", negCondCollect, "item")
        g.edge(negCondCollect, "collection", denoise, "negative_conditioning")
    }
    g.edge(seed, "value", denoise, "seed")
    g.edge(denoise, "latents", output, "latents")

    val editRefs = s.refImages.filter { it.kind == "krea2_edit_reference_image" && it.imageName.isNotBlank() }
    val styleRef = if (editRefs.isEmpty()) {
        s.refImages.firstOrNull { it.kind == "krea2_reference_image" && it.styleStrength > 0 && it.imageName.isNotBlank() }
    } else null

    if (editRefs.isNotEmpty()) {
        // addKrea2EditReferences: prompts carry reference_images; chained reference latents collects.
        val refImageNames = JSONArray()
        var prevCollect: NodeRef? = null
        for (ref in editRefs) {
            refImageNames.put(imageRef(ref.imageName))
            val encode = g.node("krea2_ref_i2l", "qwen_image_i2l") {
                put("image", imageRef(ref.imageName))
                put("reference", true)
            }
            val collect = g.node("krea2_ref_latents_collect", "collect")
            g.edge(modelLoader, "vae", encode, "vae")
            g.edge(encode, "latents", collect, "item")
            if (prevCollect != null) g.edge(prevCollect, "collection", collect, "collection")
            prevCollect = collect
        }
        for (nodeId in listOf(positivePrompt.id, negCond?.id)) {
            if (nodeId != null) g.nodes.getJSONObject(nodeId).put("reference_images", refImageNames)
        }
        if (prevCollect != null) g.edge(prevCollect, "collection", denoise, "reference_latents")
        if (loras.isNotEmpty()) denoise.let { g.nodes.getJSONObject(it.id).put("reference_kv_cache", s.extras.optBoolean("krea2ReferenceKvCache", false)) }
    } else if (styleRef != null) {
        val styleNode = g.node("krea2_style_reference", "krea2_style_reference", fixedId = "krea2_style_reference") {
            put("height", s.height)
            put("image", imageRef(styleRef.imageName))
            put("style_strength", styleRef.styleStrength)
            put("width", s.width)
        }
        g.edge(modelLoader, "vae", styleNode, "vae")
        g.edge(styleNode, "style_reference", denoise, "style_reference")
    }

    addControlLayers(g, ctx, denoise, "krea-2", modelLoader, "qwen_image_i2l", s.width, s.height)

    val extras = JSONObject()
        .put("krea2_rebalance_enabled", s.extras.optBoolean("krea2RebalanceEnabled", false))
        .put("krea2_rebalance_multiplier", s.extras.optDouble("krea2RebalanceMultiplier", 1.0))
        .put("krea2_rebalance_weights", s.extras.optJSONArray("krea2RebalanceWeights") ?: JSONArray())
        .put("krea2_seed_variance_enabled", s.extras.optBoolean("krea2SeedVarianceEnabled", false))
        .put("krea2_seed_variance_randomize_percent", s.extras.optDouble("krea2SeedVarianceRandomizePercent", 15.0))
        .put("krea2_seed_variance_strength", s.extras.optDouble("krea2SeedVarianceStrength", 0.2))
    if (styleRef != null) extras.put("krea2_style_strength", styleRef.styleStrength)
    addMetadata(g, output, ctx, "krea2_txt2img", extras)
    addReferenceImageMetadata(g, ctx)
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// Qwen-Image 2.1 (addQwenImage21ReferenceImages 1854-1912 + graph 1914-1998)
// ---------------------------------------------------------------------------

fun buildQwenImage21Graph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    val g = GraphBuilder("qwen_image_2_1_graph")
    val (positivePrompt, negativePrompt, seed) = addPromptAndSeedNodes(g)
    val useCfg = s.cfgScale > 1
    val modelLoader = g.node("model_loader", "qwen_image_2_1_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
        ctx.componentRecords["qwen3VLEncoderModel"]?.let { put("qwen3_vl_encoder_model", modelIdentifier(it)) }
        ctx.vae?.let { put("vae_model", modelIdentifier(it)) }
    }
    val loras = ctx.activeLoras
    val loraSource = if (loras.isNotEmpty()) {
        addTransformerLoraCollectionLoader(g, loras, "qwen_image_2_1_lora_collection_loader", modelLoader, listOf("transformer"))
    } else modelLoader
    val posCond = g.node("pos_cond", "qwen_image_2_1_text_encoder", fixedId = "pos_cond")
    val negCond = if (useCfg) g.node("neg_cond", "qwen_image_2_1_text_encoder", fixedId = "neg_cond") else null
    val denoise = g.node("denoise_latents", "qwen_image_2_1_denoise", fixedId = "denoise_latents") {
        put("cfg_scale", s.cfgScale)
        put("height", s.height)
        put("steps", s.steps)
        put("width", s.width)
    }
    val output = addImageOutputNode(g, "qwen_image_2_1_l2i", false)

    g.edge(loraSource, "transformer", denoise, "transformer")
    g.edge(modelLoader, "qwen3_vl_encoder", posCond, "qwen3_vl_encoder")
    g.edge(modelLoader, "vae", output, "vae")
    g.edge(positivePrompt, "value", posCond, "prompt")
    g.edge(posCond, "conditioning", denoise, "positive_conditioning")
    if (negCond != null) {
        g.edge(modelLoader, "qwen3_vl_encoder", negCond, "qwen3_vl_encoder")
        g.edge(negativePrompt, "value", negCond, "prompt")
        g.edge(negCond, "conditioning", denoise, "negative_conditioning")
    }
    g.edge(seed, "value", denoise, "seed")
    g.edge(denoise, "latents", output, "latents")

    // Reference images: encoder sees them via collect chain, denoise gets their latents.
    val refs = s.refImages.filter { it.kind == "qwen_image_2_1_reference_image" && it.imageName.isNotBlank() }
    if (refs.isNotEmpty()) {
        var imageCollect: NodeRef? = null
        var latentsCollect: NodeRef? = null
        for (ref in refs) {
            val imageNode = g.node("qwen21_ref_img", "image") { put("image", imageRef(ref.imageName)) }
            val i2l = g.node("qwen21_ref_i2l", "qwen_image_2_1_i2l") { put("reference", true) }
            g.edge(imageNode, "image", i2l, "image")
            g.edge(modelLoader, "vae", i2l, "vae")
            val nextImageCollect = g.node("qwen21_ref_img_collect", "collect")
            g.edge(imageNode, "image", nextImageCollect, "item")
            if (imageCollect != null) g.edge(imageCollect, "collection", nextImageCollect, "collection")
            imageCollect = nextImageCollect
            val nextLatentsCollect = g.node("qwen21_ref_latents_collect", "collect")
            g.edge(i2l, "latents", nextLatentsCollect, "item")
            if (latentsCollect != null) g.edge(latentsCollect, "collection", nextLatentsCollect, "collection")
            latentsCollect = nextLatentsCollect
        }
        if (imageCollect != null && latentsCollect != null) {
            g.edge(imageCollect, "collection", posCond, "reference_images")
            if (negCond != null) g.edge(imageCollect, "collection", negCond, "reference_images")
            g.edge(latentsCollect, "collection", denoise, "reference_latents")
        }
    }

    // Metadata rides the denoise node (it adds its own record), then flows to the output.
    addMetadata(g, denoise, ctx, "qwen_image_2_1_txt2img")
    g.edge(denoise, "metadata", output, "metadata")
    addReferenceImageMetadata(g, ctx)
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// MiniMax H3-Image (buildMiniMaxH3ImageGraph 2001-2090)
// ---------------------------------------------------------------------------

fun buildMiniMaxH3ImageGraph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    val canvas = minimaxCanvasSize(s.width, s.height, ctx.caps.grid, ctx.caps.maxDim)
    val needsResize = canvas.first != s.width || canvas.second != s.height
    val g = GraphBuilder("minimax_h3_image_graph")
    val (positivePrompt, _, seed) = addPromptAndSeedNodes(g)
    val refs = s.refImages.filter { it.kind == "minimax_h3_image_reference_image" && it.imageName.isNotBlank() }
    val modelLoader = g.node("model_loader", "minimax_h3_image_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
        ctx.componentRecords["qwen3VLEncoderModel"]?.let { put("qwen3_vl_encoder_model", modelIdentifier(it)) }
    }
    val loras = ctx.activeLoras
    val loraSource = if (loras.isNotEmpty()) {
        addTransformerLoraCollectionLoader(g, loras, "minimax_h3_image_lora_collection_loader", modelLoader, listOf("transformer"))
    } else modelLoader
    val posCond = g.node("pos_cond", "minimax_h3_image_text_encoder", fixedId = "pos_cond") {
        if (refs.isNotEmpty()) {
            val arr = JSONArray()
            for (ref in refs) arr.put(imageRef(ref.imageName))
            put("reference_images", arr)
        }
    }
    val denoise = g.node("denoise_latents", "minimax_h3_image_denoise", fixedId = "denoise_latents") {
        put("height", canvas.second)
        put("width", canvas.first)
    }
    val decode = g.node(
        if (needsResize) "minimax_h3_image_l2i" else "canvas_output",
        "minimax_h3_image_l2i",
        fixedId = if (needsResize) null else "canvas_output",
    ) {
        put("is_intermediate", needsResize)
        put("use_cache", false)
    }
    val output = if (needsResize) {
        g.node("canvas_output", "img_resize", fixedId = "canvas_output") {
            put("height", s.height)
            put("is_intermediate", false)
            put("resample_mode", "lanczos")
            put("use_cache", false)
            put("width", s.width)
        }
    } else decode

    g.edge(loraSource, "transformer", denoise, "transformer")
    g.edge(modelLoader, "text_encoder", posCond, "text_encoder")
    g.edge(modelLoader, "vae", decode, "vae")
    if (refs.isNotEmpty()) g.edge(modelLoader, "vae", denoise, "vae")
    g.edge(positivePrompt, "value", posCond, "prompt")
    g.edge(posCond, "conditioning", denoise, "positive_conditioning")
    g.edge(seed, "value", denoise, "seed")
    g.edge(denoise, "latents", decode, "latents")
    if (needsResize) g.edge(decode, "image", output, "image")

    val extras = JSONObject().put("steps", 6) // MINIMAX_H3_IMAGE_STEPS
    addMetadata(g, denoise, ctx, "minimax_h3_image_txt2img", extras, removeKeys = listOf("scheduler", "cfg_scale"))
    g.edge(denoise, "metadata", output, "metadata")
    addReferenceImageMetadata(g, ctx)
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// MOSS-Image (buildMossImagePipeline 2093-2170 + graph 2172-2206)
// ---------------------------------------------------------------------------

fun buildMossImageGraph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    val isDiffusers = ctx.isDiffusers
    if (!isDiffusers) {
        ctx.require(componentSlots("moss-image", false).first { it.key == "qwen35EncoderModel" })
        ctx.requireVae("MOSS-Image VAE")
    }
    val g = GraphBuilder("moss_image_graph")
    val (positivePrompt, negativePrompt, seed) = addPromptAndSeedNodes(g)
    val useCfg = s.cfgScale > 1
    val modelLoader = g.node("model_loader", "moss_image_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
        ctx.componentRecords["qwen35EncoderModel"]?.let { put("qwen3_5_encoder_model", modelIdentifier(it)) }
        ctx.vae?.let { put("vae_model", modelIdentifier(it)) }
    }
    val loras = ctx.activeLoras
    val loraSource = if (loras.isNotEmpty()) {
        addTransformerLoraCollectionLoader(g, loras, "moss_image_lora_collection_loader", modelLoader, listOf("transformer"))
    } else modelLoader
    val posCond = g.node("pos_cond", "moss_image_text_encoder", fixedId = "pos_cond")
    val negCond = if (useCfg) g.node("neg_cond", "moss_image_text_encoder", fixedId = "neg_cond") else null
    // layout_prompt sits between the prompt and the encoder (graph.ts:2136-2150).
    val layoutPrompt = g.node("layout_prompt", "moss_image_layout_prompt", fixedId = "layout_prompt") {
        put("height", s.height)
        put("regions", JSONArray())
        put("width", s.width)
    }
        val (dw, dh) = pidDenoiseSize(ctx, "moss-image")
val denoise = g.node("denoise_latents", "moss_image_denoise", fixedId = "denoise_latents") {
        put("cfg_scale", s.cfgScale)
        put("denoising_end", 1.0)
        put("denoising_start", 0.0)
        put("height", dh)
        put("steps", s.steps)
        put("uncond_skip_layers", JSONArray())
        put("width", dw)
    }
    val output = if (shouldUsePidDecode(ctx, "moss-image")) {
        addPidDecode(g, ctx, "moss-image", denoise, positivePrompt, seed, modelLoader, "vae", false)
    } else addVaeDecode(g, denoise, modelLoader, "vae", "flux2_vae_decode", false)

    g.edge(loraSource, "transformer", denoise, "transformer")
    g.edge(modelLoader, "vae", denoise, "vae")
    g.edge(modelLoader, "qwen3_5_encoder", posCond, "qwen3_5_encoder")
    g.edge(positivePrompt, "value", layoutPrompt, "prompt")
    g.edge(layoutPrompt, "value", posCond, "prompt")
    g.edge(posCond, "conditioning", denoise, "positive_conditioning")
    if (negCond != null) {
        g.edge(modelLoader, "qwen3_5_encoder", negCond, "qwen3_5_encoder")
        g.edge(negativePrompt, "value", negCond, "prompt")
        g.edge(negCond, "conditioning", denoise, "negative_conditioning")
    }
    g.edge(seed, "value", denoise, "seed")

    val metadata = addMetadata(g, output, ctx, "moss_image_txt2img", JSONObject().put("moss_image_uncond_skip_layers", JSONArray()))
    g.edge(layoutPrompt, "value", metadata, "moss_image_layout_prompt")
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// FLUX.3 (buildFlux3Graph 2209-2320)
// ---------------------------------------------------------------------------

fun buildFlux3Graph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    val isDiffusers = ctx.isDiffusers
    if (!isDiffusers) {
        ctx.require(componentSlots("flux3", false).first { it.key == "qwen3VLEncoderModel" })
        ctx.requireVae("FLUX.3 VAE")
    }
    val g = GraphBuilder("flux3_graph")
    val (positivePrompt, negativePrompt, seed) = addPromptAndSeedNodes(g)
    val useCfg = s.cfgScale > 1
    val modelLoader = g.node("model_loader", "flux3_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
        ctx.componentRecords["qwen3VLEncoderModel"]?.let { put("qwen3_vl_encoder_model", modelIdentifier(it)) }
        ctx.vae?.let { put("vae_model", modelIdentifier(it)) }
    }
    val loras = ctx.activeLoras
    val loraSource = if (loras.isNotEmpty()) {
        addTransformerLoraCollectionLoader(g, loras, "flux3_lora_collection_loader", modelLoader, listOf("transformer"))
    } else modelLoader
    val upsamplerEnabled = s.extras.optBoolean("flux3PromptUpsamplerEnabled", false)
    val upsamplerRecord = if (upsamplerEnabled) ctx.componentRecords["flux3PromptUpsamplerModel"] else null
    if (upsamplerEnabled && upsamplerRecord == null) {
        throw GenBuildException("FLUX.3 prompt upsampler model is required for this model family.")
    }
    val layoutPrompt: NodeRef = if (upsamplerRecord != null) {
        g.node("prompt_upsampler", "flux3_prompt_upsampler", fixedId = "prompt_upsampler") {
            put("upsampler_model", modelIdentifier(upsamplerRecord))
        }
    } else {
        g.node("layout_prompt", "flux3_layout_prompt", fixedId = "layout_prompt")
    }
    val posCond = g.node("pos_cond", "flux3_text_encoder", fixedId = "pos_cond")
    val negCond = if (useCfg) g.node("neg_cond", "flux3_text_encoder", fixedId = "neg_cond") else null
        val (dw, dh) = pidDenoiseSize(ctx, "flux3")
val denoise = g.node("denoise_latents", "flux3_denoise", fixedId = "denoise_latents") {
        put("cfg_scale", s.cfgScale)
        put("denoising_end", 1.0)
        put("denoising_start", 0.0)
        put("height", dh)
        put("steps", s.steps)
        put("width", dw)
    }
    val output = if (shouldUsePidDecode(ctx, "flux3")) {
        addPidDecode(g, ctx, "flux3", denoise, positivePrompt, seed, modelLoader, "vae", false)
    } else addVaeDecode(g, denoise, modelLoader, "vae", "flux2_vae_decode", false)

    g.edge(loraSource, "transformer", denoise, "transformer")
    g.edge(modelLoader, "qwen3_vl_encoder", posCond, "qwen3_vl_encoder")
    g.edge(modelLoader, "vae", denoise, "vae")
    g.edge(positivePrompt, "value", layoutPrompt, "prompt")
    g.edge(layoutPrompt, "value", posCond, "prompt")
    g.edge(posCond, "conditioning", denoise, "positive_conditioning")
    if (negCond != null) {
        g.edge(modelLoader, "qwen3_vl_encoder", negCond, "qwen3_vl_encoder")
        g.edge(negativePrompt, "value", negCond, "prompt")
        g.edge(negCond, "conditioning", denoise, "negative_conditioning")
    }
    g.edge(seed, "value", denoise, "seed")

    val referenceCollect = addFluxKontextReferenceImages(g, ctx, denoise, "flux2_reference_image")
    if (upsamplerRecord != null) {
        if (referenceCollect != null) g.edge(referenceCollect, "collection", layoutPrompt, "reference_images")
    } else if (referenceCollect != null) {
        g.nodes.getJSONObject(layoutPrompt.id).put("edit_targets", true)
    }

    val metadata = addMetadata(g, output, ctx, "flux3_txt2img", JSONObject().put("scheduler", "euler"))
    g.nodes.getJSONObject(metadata.id).put("scheduler", "euler")
    if (upsamplerRecord != null) g.edge(layoutPrompt, "value", metadata, "flux3_caption")
    addReferenceImageMetadata(g, ctx)
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// Ideogram 4 (buildIdeogram4Graph 2323-2400)
// ---------------------------------------------------------------------------

fun buildIdeogram4Graph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    val isDiffusers = ctx.isDiffusers
    if (!isDiffusers) {
        if (ctx.componentRecords["qwen3VLEncoderModel"] == null) {
            throw GenBuildException("Qwen3-VL Encoder is required for this model family.")
        }
        if (ctx.componentRecords["ideogram4UnconditionalModel"] == null) {
            throw GenBuildException("Ideogram 4 unconditional transformer is required for this model family.")
        }
        ctx.requireVae("Ideogram 4 VAE")
    }
    val g = GraphBuilder("ideogram4_graph")
    val (positivePrompt, _, seed) = addPromptAndSeedNodes(g)
    val modelLoader = g.node("model_loader", "ideogram4_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
        ctx.componentRecords["qwen3VLEncoderModel"]?.let { put("qwen3_vl_encoder_model", modelIdentifier(it)) }
        if (!isDiffusers) {
            ctx.componentRecords["ideogram4UnconditionalModel"]?.let { put("unconditional_model", modelIdentifier(it)) }
        }
        ctx.vae?.let { put("vae_model", modelIdentifier(it)) }
    }
    val loras = ctx.activeLoras
    val loraSource = if (loras.isNotEmpty()) {
        addTransformerLoraCollectionLoader(g, loras, "ideogram4_lora_collection_loader", modelLoader, listOf("transformer"))
    } else modelLoader
    val captionBuilder = g.node("caption_builder", "ideogram4_caption_builder", fixedId = "caption_builder") {
        if (s.extras.has("ideogram4ColorPalette") && !s.extras.isNull("ideogram4ColorPalette")) {
            put("color_palette", s.extras.optString("ideogram4ColorPalette"))
        }
    }
    val posCond = g.node("pos_cond", "ideogram4_text_encoder", fixedId = "pos_cond")
    val denoise = g.node("denoise_latents", "ideogram4_denoise", fixedId = "denoise_latents") {
        put("height", s.height)
        put("width", s.width)
        put("sampler_preset", s.extras.optString("ideogram4SamplerPreset", "V4_QUALITY_48"))
        if (s.extras.has("ideogram4Steps") && !s.extras.isNull("ideogram4Steps")) put("steps", s.extras.optInt("ideogram4Steps"))
        if (s.extras.has("ideogram4GuidanceScale") && !s.extras.isNull("ideogram4GuidanceScale")) put("guidance_scale", s.extras.optDouble("ideogram4GuidanceScale"))
        if (s.extras.has("ideogram4Mu") && !s.extras.isNull("ideogram4Mu")) put("mu", s.extras.optDouble("ideogram4Mu"))
    }
    val output = addImageOutputNode(g, "ideogram4_l2i", false)

    g.edge(loraSource, "transformer", denoise, "transformer")
    if (!isDiffusers) {
        ctx.componentRecords["ideogram4UnconditionalModel"]?.let {
            g.edge(modelLoader, "unconditional_transformer", denoise, "unconditional_transformer")
        }
    }
    g.edge(modelLoader, "qwen3_encoder", posCond, "qwen3_encoder")
    g.edge(modelLoader, "vae", output, "vae")
    g.edge(positivePrompt, "value", captionBuilder, "prompt")
    g.edge(captionBuilder, "value", posCond, "prompt")
    g.edge(posCond, "conditioning", denoise, "positive_conditioning")
    g.edge(seed, "value", denoise, "seed")
    g.edge(denoise, "latents", output, "latents")

    // getEffectiveIdeogram4Sampling (settings.ts:323): preset supplies unset overrides.
    val preset = s.extras.optString("ideogram4SamplerPreset", "V4_QUALITY_48")
    val presetSteps = if (preset == "V4_TURBO_12") 12 else if (preset == "V4_DEFAULT_20") 20 else 48
    val presetGuidance = 7.0
    val effectiveSteps = if (s.extras.has("ideogram4Steps") && !s.extras.isNull("ideogram4Steps")) s.extras.optInt("ideogram4Steps") else presetSteps
    val effectiveGuidance = if (s.extras.has("ideogram4GuidanceScale") && !s.extras.isNull("ideogram4GuidanceScale")) s.extras.optDouble("ideogram4GuidanceScale") else presetGuidance
    val extras = JSONObject()
        .put("cfg_scale", effectiveGuidance)
        .put("steps", effectiveSteps)
        .put("ideogram4_color_palette", if (s.extras.has("ideogram4ColorPalette") && !s.extras.isNull("ideogram4ColorPalette")) s.extras.optString("ideogram4ColorPalette") else JSONObject.NULL)
        .put("ideogram4_guidance_scale", if (s.extras.has("ideogram4GuidanceScale") && !s.extras.isNull("ideogram4GuidanceScale")) s.extras.optDouble("ideogram4GuidanceScale") else JSONObject.NULL)
        .put("ideogram4_sampler_preset", preset)
        .put("ideogram4_steps", if (s.extras.has("ideogram4Steps") && !s.extras.isNull("ideogram4Steps")) s.extras.optInt("ideogram4Steps") else JSONObject.NULL)
    val mu = if (s.extras.has("ideogram4Mu") && !s.extras.isNull("ideogram4Mu")) s.extras.optDouble("ideogram4Mu") else null
    if (mu != null && mu != 0.0) extras.put("ideogram4_mu", mu)
    val metadata = addMetadata(g, output, ctx, "ideogram4_txt2img", extras)
    g.edge(captionBuilder, "value", metadata, "ideogram4_caption")
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// Wan (buildWanGraph 2403-2487)
// ---------------------------------------------------------------------------

fun buildWanGraph(ctx: GraphContext): JSONObject {
    val s = ctx.s
    val isDiffusers = ctx.isDiffusers
    if (!isDiffusers && (ctx.vae == null || ctx.componentRecords["wanT5EncoderModel"] == null)) {
        throw GenBuildException("Wan models require a VAE and Wan T5 Encoder, or a Diffusers component source.")
    }
    val g = GraphBuilder("wan_graph")
    val (positivePrompt, negativePrompt, seed) = addPromptAndSeedNodes(g)
    val modelLoader = g.node("model_loader", "wan_model_loader", fixedId = "model_loader") {
        put("model", modelIdentifier(ctx.model))
        if (!isDiffusers) ctx.vae?.let { put("vae_model", modelIdentifier(it)) }
        ctx.componentRecords["wanT5EncoderModel"]?.let { put("wan_t5_encoder_model", modelIdentifier(it)) }
    }
    val loras = ctx.activeLoras
    val loraSource = if (loras.isNotEmpty()) addWanLoraLoaders(g, loras, modelLoader) else modelLoader
    val posCond = g.node("pos_cond", "wan_text_encoder", fixedId = "pos_cond")
    val negCond = g.node("neg_cond", "wan_text_encoder", fixedId = "neg_cond")
    val denoise = g.node("denoise_latents", "wan_denoise", fixedId = "denoise_latents") {
        put("guidance_scale", s.cfgScale)
        if (s.extras.has("wanGuidanceScaleLowNoise") && !s.extras.isNull("wanGuidanceScaleLowNoise")) {
            put("guidance_scale_low_noise", s.extras.optDouble("wanGuidanceScaleLowNoise"))
        }
        put("height", s.height)
        put("steps", s.steps)
        put("width", s.width)
    }
    val output = addImageOutputNode(g, "wan_l2i", false)

    g.edge(loraSource, "transformer", denoise, "transformer")
    g.edge(modelLoader, "wan_t5_encoder", posCond, "wan_t5_encoder")
    g.edge(modelLoader, "wan_t5_encoder", negCond, "wan_t5_encoder")
    g.edge(modelLoader, "vae", output, "vae")
    g.edge(positivePrompt, "value", posCond, "prompt")
    g.edge(negativePrompt, "value", negCond, "prompt")
    g.edge(posCond, "conditioning", denoise, "positive_conditioning")
    g.edge(negCond, "conditioning", denoise, "negative_conditioning")
    g.edge(seed, "value", denoise, "seed")
    g.edge(denoise, "latents", output, "latents")
    val extras = JSONObject().put("wan_guidance_scale_low_noise", if (s.extras.has("wanGuidanceScaleLowNoise") && !s.extras.isNull("wanGuidanceScaleLowNoise")) s.extras.optDouble("wanGuidanceScaleLowNoise") else JSONObject.NULL)
    addMetadata(g, output, ctx, "wan_txt2img", extras)
    addOutputPostprocessors(g, ctx, false)
    return g.json
}

// ---------------------------------------------------------------------------
// External hosted providers (buildExternalGraph graph.ts:2491-2572)
// ---------------------------------------------------------------------------

fun buildExternalGraph(ctx: GraphContext): JSONObject {
    val model = ctx.model
    if (model.optString("type") != "external_image_generator") {
        throw GenBuildException("Selected model is not an external image generator.")
    }
    val providerId = model.optString("provider_id")
    val nodeType = EXTERNAL_PROVIDER_NODE_TYPES[providerId]
        ?: throw GenBuildException("No invocation node registered for external provider '$providerId'.")
    val s = ctx.s
    val g = GraphBuilder("external_graph")
    val (positivePrompt, negativePrompt, seed) = addPromptAndSeedNodes(g)
    val caps = model.optJSONObject("capabilities")
    val output = g.node("canvas_output", nodeType, fixedId = "canvas_output") {
        put("height", s.height)
        put("image_size", if (s.extras.has("externalImageSize") && !s.extras.isNull("externalImageSize")) s.extras.optString("externalImageSize") else JSONObject.NULL)
        put("is_intermediate", false)
        put("mode", "txt2img")
        put("model", modelIdentifier(model))
        put("num_images", 1)
        put("use_cache", false)
        put("width", s.width)
        // getExternalProviderInvocationOptions (externalProvider.ts:249-283)
        when (providerId) {
            "openai" -> {
                put("quality", s.extras.optString("openaiQuality", "auto"))
                put("background", s.extras.optString("openaiBackground", "auto"))
            }
            "gemini" -> {
                if (s.extras.has("geminiTemperature") && !s.extras.isNull("geminiTemperature")) put("temperature", s.extras.optDouble("geminiTemperature"))
                if (s.extras.has("geminiThinkingLevel") && !s.extras.isNull("geminiThinkingLevel")) put("thinking_level", s.extras.optString("geminiThinkingLevel"))
            }
            "seedream" -> {
                put("watermark", s.extras.optBoolean("seedreamWatermark", true))
                put("optimize_prompt", s.extras.optBoolean("seedreamOptimizePrompt", false))
            }
        }
    }

    g.edge(positivePrompt, "value", output, "prompt")
    if (caps?.optBoolean("supports_negative_prompt", false) == true) {
        g.edge(negativePrompt, "value", output, "negative_prompt")
    }
    if (caps?.optBoolean("supports_seed", false) == true) {
        g.edge(seed, "value", output, "seed")
    }
    val extRefs = s.refImages.filter { it.kind == "external_reference_image" && it.imageName.isNotBlank() }
    if (caps?.optBoolean("supports_reference_images", false) == true && extRefs.isNotEmpty()) {
        val arr = JSONArray()
        for (ref in extRefs) arr.put(imageRef(ref.imageName))
        g.nodes.getJSONObject(output.id).put("reference_images", arr)
    }
    val extras = JSONObject()
    if (s.extras.has("externalImageSize") && !s.extras.isNull("externalImageSize")) extras.put("image_size", s.extras.optString("externalImageSize"))
    when (providerId) {
        "gemini" -> {
            if (s.extras.has("geminiTemperature") && !s.extras.isNull("geminiTemperature")) extras.put("gemini_temperature", s.extras.optDouble("geminiTemperature"))
            if (s.extras.has("geminiThinkingLevel") && !s.extras.isNull("geminiThinkingLevel")) extras.put("gemini_thinking_level", s.extras.optString("geminiThinkingLevel"))
        }
        "openai" -> {
            extras.put("openai_quality", s.extras.optString("openaiQuality", "auto"))
            extras.put("openai_background", s.extras.optString("openaiBackground", "auto"))
        }
        "seedream" -> {
            extras.put("seedream_watermark", s.extras.optBoolean("seedreamWatermark", true))
            extras.put("seedream_optimize_prompt", s.extras.optBoolean("seedreamOptimizePrompt", false))
        }
    }
    addMetadata(g, output, ctx, null, extras, removeKeys = listOf("scheduler"))
    addReferenceImageMetadata(g, ctx)
    // External providers skip the output postprocessors (compileGenerateGraph graph.ts:2638-2644).
    return g.json
}

// ---------------------------------------------------------------------------
// Dispatch (GRAPH_BUILDERS graph.ts:2575-2595)
// ---------------------------------------------------------------------------

/** The builder for a base, or null — own keys only, like getFamilyGraphBuilder (graph.ts:2600). */
fun familyGraphBuilder(base: String): ((GraphContext) -> JSONObject)? = when (base) {
    "sd-1", "sd-2", "sdxl" -> ::buildSDGraph
    "sd-3" -> ::buildSD3Graph
    "flux" -> ::buildFluxGraph
    "flux2" -> ::buildFlux2Graph
    "cogview4" -> ::buildCogView4Graph
    "ernie-image" -> ::buildErnieImageGraph
    "qwen-image" -> ::buildQwenImageGraph
    "z-image" -> ::buildZImageGraph
    "anima" -> ::buildAnimaGraph
    "krea-2" -> ::buildKrea2Graph
    "qwen-image-2-1" -> ::buildQwenImage21Graph
    "minimax-h3-image" -> ::buildMiniMaxH3ImageGraph
    "moss-image" -> ::buildMossImageGraph
    "flux3" -> ::buildFlux3Graph
    "ideogram-4" -> ::buildIdeogram4Graph
    "wan" -> ::buildWanGraph
    else -> null
}

/** compileGenerateGraph (graph.ts:2609-2648): build → postprocess. External handled inside. */
fun compileGenerateGraph(ctx: GraphContext): JSONObject {
    val base = ctx.model.optString("base")
    val builder = if (ctx.model.optString("type") == "external_image_generator") ::buildExternalGraph else familyGraphBuilder(base)
        ?: throw GenBuildException("${ctx.model.optString("name")} dimensions must be multiples of ${ctx.caps.grid}.")
    return builder(ctx)
}
