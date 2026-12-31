package com.invoke.mobile.data.generation

import org.json.JSONArray
import org.json.JSONObject

/**
 * Ports every Generate-tab graph builder of InvokeAI 7.0.2
 * (frontend/web/src/features/generation/core/graph.ts, tag v7.0.2) node-for-node:
 * same node types, same literal ids, same fields, same edges, same metadata.
 * Reference lines cited in comments point into that file.
 */
class GenBuildException(message: String) : Exception(message)

/** Resolves a component pick key to the full model record chosen in the UI. */
class GraphContext(
    val s: GenSettings,
    val model: JSONObject,
    val caps: FamilyCaps,
    val vae: JSONObject?,
    val componentRecords: Map<String, JSONObject>,
    val loraRecords: Map<String, JSONObject>,
    val refinerRecord: JSONObject?,
    /** Control adapter records keyed by ControlPick.modelKey (canvas addControlLayers layer.model). */
    val controlRecords: Map<String, JSONObject> = emptyMap(),
    /** PiD decode chain records (pidGraph.ts pidDecoderModel / gemma2EncoderModel). */
    val pidDecoderRecord: JSONObject? = null,
    val gemma2Record: JSONObject? = null,
) {
    /** coerceSchedulerForGraph: always a string; !applies → the family default. */
    val scheduler: String by lazy {
        if (!caps.schedulerApplies) caps.defaults.scheduler
        else caps.coerceScheduler(s.scheduler) ?: caps.defaults.scheduler
    }

    fun component(slot: ComponentSlot): JSONObject? = componentRecords[slot.key]

    /** requireComponent (graph.ts:266): throws the exact frontend wording. */
    fun require(slot: ComponentSlot): JSONObject {
        val rec = component(slot)
        if (rec == null) throw GenBuildException("${slot.labelForError} is required for this model family.")
        return rec
    }

    fun requireVae(label: String): JSONObject {
        if (vae == null) throw GenBuildException("$label is required for this model family.")
        return vae
    }

    val isDiffusers: Boolean get() = model.optString("format") == "diffusers"

    /** hasSubmodels(componentCompatibility.ts:40): sdnq_quantized pipelines carrying every submodel. */
    fun isBundledSdnqPipeline(required: List<String> = listOf("transformer", "vae", "text_encoder", "tokenizer")): Boolean {
        if (model.optString("format") != "sdnq_quantized") return false
        val subs = model.optJSONObject("submodels") ?: return false
        return required.all { !subs.optJSONObject(it)?.optString("key").isNullOrBlank() || subs.has(it) }
    }

    val activeLoras: List<Pair<LoraPick, JSONObject>> =
        s.loras.mapNotNull { pick -> loraRecords[pick.key]?.let { pick to it } }
}

// ---------------------------------------------------------------------------
// Shared helpers (graph.ts + graphBuilder.ts ports)
// ---------------------------------------------------------------------------

/** Lora selector + collector + collection loader (graph.ts:274-336 addLoraSelectors et al). */
private fun addLoraSelectors(g: GraphBuilder, loras: List<Pair<LoraPick, JSONObject>>, loaderType: String): NodeRef {
    val collector = g.node("lora_collector", "collect")
    val loader = g.node(loaderType, loaderType)
    g.edge(collector, "collection", loader, "loras")
    for ((pick, record) in loras) {
        val selector = g.node("lora_selector", "lora_selector") {
            put("lora", modelIdentifier(record))
            put("weight", pick.weight)
        }
        g.edge(selector, "lora", collector, "item")
    }
    return loader
}

/** addLoraCollectionLoader (SD family): wires unet/clip/clip2 sources through the loader. */
internal fun addSdLoraCollectionLoader(
    g: GraphBuilder, loras: List<Pair<LoraPick, JSONObject>>, base: String,
    unet: NodeRef, clip: NodeRef, clip2: NodeRef?,
): NodeRef {
    val loaderType = if (base == "sdxl") "sdxl_lora_collection_loader" else "lora_collection_loader"
    val loader = addLoraSelectors(g, loras, loaderType)
    g.edge(unet, "unet", loader, "unet")
    g.edge(clip, "clip", loader, "clip")
    if (clip2 != null) g.edge(clip2, "clip2", loader, "clip2")
    return loader
}

/** addTransformerLoraCollectionLoader: model loader feeds each listed field into the loader. */
internal fun addTransformerLoraCollectionLoader(
    g: GraphBuilder, loras: List<Pair<LoraPick, JSONObject>>, loaderType: String,
    modelLoader: NodeRef, fields: List<String>,
): NodeRef {
    val loader = addLoraSelectors(g, loras, loaderType)
    for (field in fields) g.edge(modelLoader, field, loader, field)
    return loader
}

/** addWanLoraLoaders (graph.ts:340-390): plain collection, or chained per-expert wan_lora_loader nodes. */
internal fun addWanLoraLoaders(
    g: GraphBuilder, loras: List<Pair<LoraPick, JSONObject>>, modelLoader: NodeRef,
): NodeRef {
    if (loras.all { (p, _) -> p.target == null && p.lowNoiseWeight == null }) {
        return addTransformerLoraCollectionLoader(g, loras, "wan_lora_collection_loader", modelLoader, listOf("transformer"))
    }
    var source = modelLoader
    for ((pick, record) in loras) {
        if (pick.lowNoiseWeight != null && pick.lowNoiseWeight != pick.weight) {
            val high = g.node("wan_lora_loader", "wan_lora_loader") {
                put("lora", modelIdentifier(record)); put("target", "high"); put("weight", pick.weight)
            }
            g.edge(source, "transformer", high, "transformer")
            val low = g.node("wan_lora_loader", "wan_lora_loader") {
                put("lora", modelIdentifier(record)); put("target", "low"); put("weight", pick.lowNoiseWeight!!)
            }
            g.edge(high, "transformer", low, "transformer")
            source = low
        } else {
            val loader = g.node("wan_lora_loader", "wan_lora_loader") {
                put("lora", modelIdentifier(record)); put("target", pick.target ?: "auto"); put("weight", pick.weight)
            }
            g.edge(source, "transformer", loader, "transformer")
            source = loader
        }
    }
    return source
}

/** addPromptAndSeedNodes (graph.ts:427): the three fixed-id primitive nodes every family gets. */
internal fun addPromptAndSeedNodes(g: GraphBuilder): Triple<NodeRef, NodeRef, NodeRef> {
    val positivePrompt = g.node("positive_prompt", "string", fixedId = "positive_prompt")
    val negativePrompt = g.node("negative_prompt", "string", fixedId = "negative_prompt")
    val seed = g.node("seed", "integer", fixedId = "seed")
    return Triple(positivePrompt, negativePrompt, seed)
}

/** addImageOutputNode (graph.ts:433). */
internal fun addImageOutputNode(g: GraphBuilder, type: String, outputIsIntermediate: Boolean): NodeRef =
    g.node("canvas_output", type, fixedId = "canvas_output") {
        put("is_intermediate", outputIsIntermediate)
        put("use_cache", false)
    }

/** addVaeDecode (graph.ts:459): the output VAE decode node plus vae/latents edges. */
internal fun addVaeDecode(
    g: GraphBuilder, denoise: NodeRef, vaeSource: NodeRef?, vaeField: String, l2iType: String,
    outputIsIntermediate: Boolean, l2iProps: JSONObject.() -> Unit = {},
): NodeRef =
    g.node("canvas_output", l2iType, fixedId = "canvas_output") {
        put("is_intermediate", outputIsIntermediate)
        put("use_cache", false)
        l2iProps()
    }.also { node ->
        if (vaeSource != null) g.edge(vaeSource, vaeField, node, "vae")
        g.edge(denoise, "latents", node, "latents")
    }

/** RECORDED_COMPONENT_FIELDS (graphBuilder.ts:221-297): loader field → metadata key(s). */
private val RECORDED_COMPONENT_FIELDS: Map<String, Map<String, List<String>>> = mapOf(
    "anima_model_loader" to mapOf(
        "qwen3_5_encoder_model" to listOf("qwen3_5_encoder"),
        "qwen3_encoder_model" to listOf("qwen3_encoder"),
        "vae_model" to listOf("vae"),
    ),
    "ernie_image_model_loader" to mapOf("text_encoder_model" to listOf("mistral_encoder"), "vae_model" to listOf("vae")),
    "flux2_dev_model_loader" to mapOf(
        "mistral_encoder_model" to listOf("mistral_encoder"),
        "mistral_source_model" to listOf("mistral_source"),
        "vae_model" to listOf("vae"),
    ),
    "flux2_klein_model_loader" to mapOf(
        "qwen3_encoder_model" to listOf("qwen3_encoder"),
        "qwen3_source_model" to listOf("qwen3_source"),
        "vae_model" to listOf("vae"),
    ),
    "flux3_model_loader" to mapOf("qwen3_vl_encoder_model" to listOf("qwen3_vl_encoder"), "vae_model" to listOf("vae")),
    "flux3_prompt_upsampler" to mapOf("upsampler_model" to listOf("flux3_prompt_upsampler")),
    "flux_model_loader" to mapOf("clip_embed_model" to listOf("clip_embed_model"), "t5_encoder_model" to listOf("t5_encoder"), "vae_model" to listOf("vae")),
    "ideogram4_model_loader" to mapOf(
        "qwen3_vl_encoder_model" to listOf("qwen3_vl_encoder"),
        "unconditional_model" to listOf("ideogram4_unconditional_model"),
        "vae_model" to listOf("vae"),
    ),
    "krea2_model_loader" to mapOf(
        "qwen3_vl_encoder_model" to listOf("qwen3_vl_encoder"),
        "qwen3_vl_vision_tower_model" to listOf("qwen3_vl_vision_tower"),
        "vae_model" to listOf("vae"),
    ),
    "minimax_h3_image_model_loader" to mapOf(
        "component_source" to listOf("minimax_h3_image_component_source"),
        "qwen3_vl_encoder_model" to listOf("qwen3_vl_encoder"),
    ),
    "moss_image_model_loader" to mapOf("qwen3_5_encoder_model" to listOf("qwen3_5_encoder"), "vae_model" to listOf("vae")),
    "qwen_image_2_1_model_loader" to mapOf(
        "qwen3_vl_encoder_model" to listOf("qwen3_vl_encoder"),
        "qwen3_vl_vision_tower_model" to listOf("qwen3_vl_vision_tower"),
        "vae_model" to listOf("vae"),
    ),
    "qwen_image_model_loader" to mapOf(
        "component_source" to listOf("qwen_image_component_source"),
        "qwen_vl_encoder_model" to listOf("qwen_image_qwen_vl_encoder"),
        "vae_model" to listOf("vae", "qwen_image_vae"),
    ),
    "sd3_model_loader" to mapOf(
        "clip_g_model" to listOf("clip_g_model"),
        "clip_l_model" to listOf("clip_l_model"),
        "t5_encoder_model" to listOf("t5_encoder"),
        "vae_model" to listOf("vae"),
    ),
    "sdxl_refiner_model_loader" to mapOf("model" to listOf("refiner_model")),
    "vae_loader" to mapOf("vae_model" to listOf("vae")),
    "wan_model_loader" to mapOf(
        "component_source" to listOf("wan_component_source"),
        "transformer_low_noise_model" to listOf("wan_transformer_low_noise"),
        "vae_model" to listOf("vae"),
        "wan_t5_encoder_model" to listOf("wan_t5_encoder_model"),
    ),
    "z_image_model_loader" to mapOf(
        "qwen3_encoder_model" to listOf("qwen3_encoder"),
        "qwen3_source_model" to listOf("qwen3_source"),
        "vae_model" to listOf("vae"),
    ),
)

/** getRecordedComponents (graphBuilder.ts:313): record every loader's component picks on metadata. */
private fun recordedComponents(g: GraphBuilder): JSONObject {
    val out = JSONObject()
    val keys = g.nodes.keys()
    while (keys.hasNext()) {
        val n = g.nodes.optJSONObject(keys.next()) ?: continue
        val fields = RECORDED_COMPONENT_FIELDS[n.optString("type")] ?: continue
        for ((field, metaKeys) in fields) {
            if (n.has(field) && !n.isNull(field)) {
                val value = n.opt(field)
                for (metaKey in metaKeys) out.put(metaKey, value)
            }
        }
    }
    return out
}

/** getRecordedVaePrecision (graphBuilder.ts:338). */
private fun recordedVaePrecision(g: GraphBuilder): JSONObject {
    val out = JSONObject()
    var anyTrue = false
    var any = false
    val keys = g.nodes.keys()
    while (keys.hasNext()) {
        val n = g.nodes.optJSONObject(keys.next()) ?: continue
        if (n.has("fp32") && n.opt("fp32") is Boolean) {
            any = true
            if (n.optBoolean("fp32")) anyTrue = true
        }
    }
    if (any) out.put("vae_precision", if (anyTrue) "fp32" else "fp16")
    return out
}

/** getLoadedLoras (graphBuilder.ts:169): every lora_selector plus chained wan loaders. */
private fun loadedLoras(g: GraphBuilder): JSONArray {
    val out = JSONArray()
    val keys = g.nodes.keys()
    while (keys.hasNext()) {
        val n = g.nodes.optJSONObject(keys.next()) ?: continue
        when (n.optString("type")) {
            "lora_selector" -> out.put(JSONObject().put("model", n.opt("lora")).put("weight", n.optDouble("weight")))
            "wan_lora_loader" -> {
                val o = JSONObject().put("model", n.opt("lora")).put("weight", n.optDouble("weight"))
                if (n.has("target") && !n.isNull("target")) o.put("target", n.optString("target"))
                out.put(o)
            }
        }
    }
    return out
}

/** addMetadata (graphBuilder.ts:344-381): the core_metadata node and its four edges. */
internal fun addMetadata(
    g: GraphBuilder, output: NodeRef, ctx: GraphContext, generationMode: String?,
    extras: JSONObject = JSONObject(), removeKeys: List<String> = emptyList(),
): NodeRef {
    val s = ctx.s
    val metadata = g.node("core_metadata", "core_metadata") {
        put("cfg_scale", s.cfgScale)
        put("cfg_rescale_multiplier", s.cfgRescale)
        if (generationMode != null) put("generation_mode", generationMode)
        put("height", s.height)
        put("model", modelIdentifier(ctx.model))
        put("rand_device", if (s.useCpuNoise) "cpu" else "cuda")
        put("scheduler", ctx.scheduler)
        put("seamless_x", s.seamlessX)
        put("seamless_y", s.seamlessY)
        put("steps", s.steps)
        put("width", s.width)
        val ek = extras.keys()
        while (ek.hasNext()) {
            val k = ek.next()
            put(k, extras.opt(k))
        }
        // getPidMetadata (pid.ts): recorded whenever the PiD decode chain replaced the VAE decode.
        if (shouldUsePidDecode(ctx, ctx.model.optString("base"))) {
            put("pid_mode", ctx.s.pidMode)
            put("pid_steps", ctx.s.pidSteps)
        }
        val rc = recordedComponents(g)
        val rck = rc.keys()
        while (rck.hasNext()) {
            val k = rck.next()
            put(k, rc.opt(k))
        }
        val vp = recordedVaePrecision(g)
        val vpk = vp.keys()
        while (vpk.hasNext()) {
            val k = vpk.next()
            put(k, vp.opt(k))
        }
        val ll = loadedLoras(g)
        if (ll.length() > 0) put("loras", ll)
        if (ctx.model.optString("base") != "sdxl") put("clip_skip", s.clipSkip)
    }
    for (key in removeKeys) metadata.let { g.nodes.getJSONObject(it.id).remove(key) }
    val seedNode = g.nodes.optJSONObject("seed")
    val positive = g.nodes.optJSONObject("positive_prompt")
    val negative = g.nodes.optJSONObject("negative_prompt")
    if (seedNode != null) g.edge(NodeRef("seed", "integer"), "value", metadata, "seed")
    if (positive != null) g.edge(NodeRef("positive_prompt", "string"), "value", metadata, "positive_prompt")
    if (negative != null) g.edge(NodeRef("negative_prompt", "string"), "value", metadata, "negative_prompt")
    g.edge(metadata, "metadata", output, "metadata")
    return metadata
}

/** addReferenceImageMetadata (graph.ts:110): ref_images list on metadata, even when empty. */
internal fun addReferenceImageMetadata(g: GraphBuilder, ctx: GraphContext) {
    val metadata = g.findNodeByType("core_metadata") ?: return
    val id = metadata.optString("id")
    val arr = JSONArray()
    for (ref in ctx.s.refImages) {
        if (ref.imageName.isNotBlank()) {
            arr.put(
                JSONObject()
                    .put("kind", ref.kind)
                    .put("image_name", ref.imageName)
                    .put("weight", ref.weight)
                    .put("begin_step_percent", ref.begin)
                    .put("end_step_percent", ref.end)
                    .let { o -> if (ref.modelKey != null) o.put("model", JSONObject().put("key", ref.modelKey)) else o }
            )
        }
    }
    g.nodes.getJSONObject(id).put("ref_images", arr)
}

/** replaceCanvasOutput + addOutputPostprocessors (graphBuilder.ts:74-122). */
internal fun addOutputPostprocessors(g: GraphBuilder, ctx: GraphContext, outputIsIntermediate: Boolean) {
    val filters = mutableListOf<String>()
    if (ctx.s.nsfwChecker) filters.add("img_nsfw")
    if (ctx.s.watermark) filters.add("img_watermark")
    var retiredId = "canvas_unfiltered_output"
    for (type in filters) {
        val old = g.nodes.optJSONObject("canvas_output") ?: break
        val metadataEdgeOld = old.optString("id")
        old.put("id", retiredId)
        g.nodes.remove(metadataEdgeOld)
        g.nodes.put(retiredId, old)
        // Move every edge that pointed at the old id to the retired id.
        for (i in 0 until g.edges.length()) {
            val e = g.edges.optJSONObject(i) ?: continue
            val dst = e.optJSONObject("destination") ?: continue
            if (dst.optString("node_id") == metadataEdgeOld) dst.put("node_id", retiredId)
        }
        old.put("is_intermediate", true)
        val next = g.node("canvas_output", type, fixedId = "canvas_output") {
            put("is_intermediate", outputIsIntermediate)
            put("use_cache", false)
        }
        for (i in 0 until g.edges.length()) {
            val e = g.edges.optJSONObject(i) ?: continue
            val dst = e.optJSONObject("destination") ?: continue
            if (dst.optString("node_id") == retiredId && dst.optString("field") == "metadata") {
                dst.put("node_id", next.id)
            }
        }
        g.edge(NodeRef(retiredId, old.optString("type")), "image", next, "image")
        retiredId = "canvas_$type"
    }
}

/** toImageField (graph.ts:67). */
internal fun imageRef(imageName: String): JSONObject = imageField(imageName)

// ---------------------------------------------------------------------------
// Reference-image helpers (graph.ts:120-264)
// ---------------------------------------------------------------------------

/** addIPAdapterReferenceImages: per-adapter node + collect → denoise.ip_adapter. */
internal fun addIPAdapterReferenceImages(g: GraphBuilder, ctx: GraphContext, denoise: NodeRef, base: String): NodeRef? {
    val refs = ctx.s.refImages.filter {
        it.kind == "ip_adapter" && it.imageName.isNotBlank() && it.modelKey != null
    }
    if (refs.isEmpty()) return null
    val strengthOnly = base == "anima"
    val collector = g.node("ip_adapter_collector", "collect")
    for (ref in refs) {
        val adapterRecord = ctx.componentRecords["__ip_adapter_${ref.modelKey}"]
            ?: JSONObject().put("key", ref.modelKey).put("name", ref.modelKey).put("base", base).put("type", "ip_adapter")
        if (strengthOnly) {
            val node = g.node("anima_ip_adapter", "anima_ip_adapter") {
                put("begin_step_percent", ref.begin)
                put("end_step_percent", ref.end)
                put("image", imageRef(ref.imageName))
                put("ip_adapter_model", modelIdentifier(adapterRecord))
                put("strength", ref.weight)
            }
            g.edge(node, "ip_adapter", collector, "item")
        } else {
            val node = g.node("ip_adapter", if (base == "flux") "flux_ip_adapter" else "ip_adapter") {
                put("begin_step_percent", ref.begin)
                put("end_step_percent", ref.end)
                put("image", imageRef(ref.imageName))
                put("ip_adapter_model", modelIdentifier(adapterRecord))
                put("clip_vision_model", "ViT-H")
                put("method", ref.method ?: "full")
                put("weight", ref.weight)
            }
            g.edge(node, "ip_adapter", collector, "item")
        }
    }
    g.edge(collector, "collection", denoise, "ip_adapter")
    return collector
}

/**
 * addControlLayers (canvas/addControlLayers.ts:193-298): ControlNet / T2I-adapter / Control-LoRA /
 * Fun-Union / Z-Image / Anima-LLLite conditioning, wired to the denoise exactly as the canvas does.
 */
internal fun addControlLayers(
    g: GraphBuilder, ctx: GraphContext, denoise: NodeRef, base: String,
    vaeSource: NodeRef?, encodeType: String, width: Int, height: Int,
) {
    val layers = ctx.s.controlNets.filter { it.imageName.isNotBlank() && it.modelKey.isNotBlank() }
    if (layers.isEmpty()) return
    var controlNetCollector: NodeRef? = null
    var t2iCollector: NodeRef? = null
    var lliteCollector: NodeRef? = null
    fun controlNetCollect(): NodeRef {
        if (controlNetCollector == null) {
            val c = g.node("control_net_collector", "collect", fixedId = "control_net_collector")
            g.edge(c, "collection", denoise, "control")
            controlNetCollector = c
        }
        return controlNetCollector!!
    }
    fun t2iCollect(): NodeRef {
        if (t2iCollector == null) {
            val c = g.node("t2i_adapter_collector", "collect", fixedId = "t2i_adapter_collector")
            g.edge(c, "collection", denoise, "t2i_adapter")
            t2iCollector = c
        }
        return t2iCollector!!
    }
    fun lliteCollect(): NodeRef {
        if (lliteCollector == null) {
            val c = g.node("control_lllite_collector", "collect", fixedId = "control_lllite_collector")
            g.edge(c, "collection", denoise, "control_lllite")
            lliteCollector = c
        }
        return lliteCollector!!
    }
    for (layer in layers) {
        val record = ctx.controlRecords[layer.modelKey]
            ?: JSONObject().put("key", layer.modelKey).put("name", layer.modelKey).put("base", base).put("type", "controlnet")
        val modelId = modelIdentifier(record)
        when (layer.kind) {
            "controlnet" -> {
                val node = g.node("control_net", if (base == "flux") "flux_controlnet" else "controlnet") {
                    put("begin_step_percent", layer.begin)
                    put("control_model", modelId)
                    put("control_weight", layer.weight)
                    put("end_step_percent", layer.end)
                    put("image", imageRef(layer.imageName))
                    put("resize_mode", "just_resize")
                    if (base == "flux") put("instantx_control_mode", 0) else put("control_mode", layer.mode ?: "balanced")
                }
                g.edge(node, "control", controlNetCollect(), "item")
            }
            "t2i_adapter" -> {
                val node = g.node("t2i_adapter", "t2i_adapter") {
                    put("begin_step_percent", layer.begin)
                    put("end_step_percent", layer.end)
                    put("image", imageRef(layer.imageName))
                    put("resize_mode", "just_resize")
                    put("t2i_adapter_model", modelId)
                    put("weight", layer.weight)
                }
                g.edge(node, "t2i_adapter", t2iCollect(), "item")
            }
            "control_lora" -> if (base == "krea-2") {
                if (layer.weight == 0.0) continue // krea2_denoise turns a weight-0 Control LoRA off
                val vae = vaeSource ?: throw GenBuildException("A Krea-2 Control LoRA needs the graph VAE to encode its control image.")
                val encode = g.node("control_lora_i2l", encodeType) {
                    put("height", height)
                    put("image", imageRef(layer.imageName))
                    put("width", width)
                }
                g.edge(vae, "vae", encode, "vae")
                val node = g.node("control_lora", "krea2_control_lora") {
                    put("lora", modelId)
                    put("weight", layer.weight)
                }
                g.edge(encode, "latents", node, "control_latents")
                g.edge(node, "control_lora", denoise, "control_lora")
            } else {
                val node = g.node("control_lora", "flux_control_lora_loader") {
                    put("image", imageRef(layer.imageName))
                    put("lora", modelId)
                    put("weight", layer.weight)
                }
                g.edge(node, "control_lora", denoise, "control_lora")
            }
            "anima_lllite" -> {
                val node = g.node("anima_lllite", "anima_lllite") {
                    put("begin_step_percent", layer.begin)
                    put("control_model", modelId)
                    put("end_step_percent", layer.end)
                    put("image", imageRef(layer.imageName))
                    put("weight", layer.weight)
                }
                g.edge(node, "control", lliteCollect(), "item")
            }
            "qwen_image_control", "flux2_control" -> {
                val node = g.node("fun_union_control", layer.kind) {
                    put("begin_step_percent", layer.begin)
                    put("control_context_scale", layer.weight)
                    put("control_model", modelId)
                    put("end_step_percent", layer.end)
                    put("image", imageRef(layer.imageName))
                }
                g.edge(node, "control", denoise, "control")
            }
            else -> { // z_image_control
                val node = g.node("z_image_control", "z_image_control") {
                    put("begin_step_percent", layer.begin)
                    put("control_context_scale", layer.weight)
                    put("control_model", modelId)
                    put("end_step_percent", layer.end)
                    put("image", imageRef(layer.imageName))
                }
                g.edge(node, "control", denoise, "control")
            }
        }
    }
}

/**
 * addPidDecode (pidGraph.ts:97-149): replaces the VAE decode with a caption-conditioned 4x decode;
 * native returns canvas_output at /4 size, fit resizes back to the requested dimensions.
 */
internal fun shouldUsePidDecode(ctx: GraphContext, base: String): Boolean =
    ctx.s.pidMode != "off" && pidDecodeNodeType(base) != null && ctx.pidDecoderRecord != null && ctx.gemma2Record != null

/** getPidDenoiseSize (pid.ts): native denoises at one quarter of the requested target dimensions. */
internal fun pidDenoiseSize(ctx: GraphContext, base: String): Pair<Int, Int> {
    if (ctx.s.pidMode != "native" || pidDecodeNodeType(base) == null) return ctx.s.width to ctx.s.height
    val grid = ctx.caps.grid
    val w = Math.floor(ctx.s.width / 4.0).toInt() / grid * grid
    val h = Math.floor(ctx.s.height / 4.0).toInt() / grid * grid
    return w.coerceAtLeast(grid) to h.coerceAtLeast(grid)
}

internal fun addPidDecode(
    g: GraphBuilder, ctx: GraphContext, base: String,
    denoise: NodeRef, positivePrompt: NodeRef, seed: NodeRef,
    vaeSource: NodeRef?, vaeField: String, outputIsIntermediate: Boolean,
): NodeRef {
    val decodeNodeType = pidDecodeNodeType(base)
        ?: throw GenBuildException("PiD decoding needs a PiD decoder and a Gemma-2 encoder.")
    val decoder = ctx.pidDecoderRecord ?: throw GenBuildException("PiD decoding needs a PiD decoder and a Gemma-2 encoder.")
    val gemma = ctx.gemma2Record ?: throw GenBuildException("PiD decoding needs a PiD decoder and a Gemma-2 encoder.")
    val isNative = ctx.s.pidMode == "native"
    val gemma2Loader = g.node("gemma2_encoder_loader", "gemma2_encoder_loader") {
        put("gemma2_model", modelIdentifier(gemma))
    }
    val pidLoader = g.node("pid_decoder_loader", "pid_decoder_loader") {
        put("pid_decoder_model", modelIdentifier(decoder))
    }
    val pidDecode = g.node("pid_decode", decodeNodeType, fixedId = if (isNative) "canvas_output" else null) {
        if (isNative) put("is_intermediate", outputIsIntermediate)
        put("num_inference_steps", ctx.s.pidSteps)
        put("use_cache", false)
    }
    g.edge(denoise, "latents", pidDecode, "latents")
    g.edge(positivePrompt, "value", pidDecode, "prompt")
    g.edge(gemma2Loader, "gemma2_encoder", pidDecode, "gemma2_encoder")
    g.edge(pidLoader, "pid_decoder", pidDecode, "pid_decoder")
    g.edge(seed, "value", pidDecode, "seed")
    if (vaeSource != null && decodeNodeType in PID_DECODE_VAE_INPUT) {
        g.edge(vaeSource, vaeField, pidDecode, "vae")
    }
    if (isNative) return pidDecode
    // Fit returns the exact requested dimensions after 4x decode.
    val resize = g.node("canvas_output", "img_resize", fixedId = "canvas_output") {
        put("is_intermediate", outputIsIntermediate)
        put("height", ctx.s.height)
        put("width", ctx.s.width)
        put("use_cache", false)
    }
    g.edge(pidDecode, "image", resize, "image")
    return resize
}

/** FLUX_REDUX_INFLUENCE (graph.ts:171-177). */
private val FLUX_REDUX_INFLUENCE = mapOf(
    "lowest" to (5 to 1.0), "low" to (4 to 1.0), "medium" to (3 to 1.0), "high" to (2 to 1.0), "highest" to (1 to 1.0),
)

/** addFluxReduxReferenceImages: redux node per image → collect → denoise.redux_conditioning. */
internal fun addFluxReduxReferenceImages(g: GraphBuilder, ctx: GraphContext, denoise: NodeRef, base: String): NodeRef? {
    val refs = ctx.s.refImages.filter { it.kind == "flux_redux" && it.imageName.isNotBlank() && it.modelKey != null }
    if (refs.isEmpty()) return null
    val collector = g.node("flux_redux_collector", "collect")
    for (ref in refs) {
        val reduxRecord = JSONObject().put("key", ref.modelKey).put("name", ref.modelKey).put("base", base).put("type", "flux_redux")
        val influence = FLUX_REDUX_INFLUENCE[ref.method] ?: FLUX_REDUX_INFLUENCE["medium"]!!
        val node = g.node("flux_redux", "flux_redux") {
            put("image", imageRef(ref.imageName))
            put("redux_model", modelIdentifier(reduxRecord))
            put("downsampling_factor", influence.first)
            put("weight", influence.second)
        }
        g.edge(node, "redux_cond", collector, "item")
    }
    g.edge(collector, "collection", denoise, "redux_conditioning")
    return collector
}

/** addFluxKontextReferenceImages: chained collects of kontext nodes → denoise.kontext_conditioning. */
internal fun addFluxKontextReferenceImages(
    g: GraphBuilder, ctx: GraphContext, denoise: NodeRef, kind: String,
): NodeRef? {
    val refs = ctx.s.refImages.filter { it.kind == kind && it.imageName.isNotBlank() }
    if (refs.isEmpty()) return null
    var prevCollect: NodeRef? = null
    for (ref in refs) {
        val kontext = g.node("flux_kontext", "flux_kontext") { put("image", imageRef(ref.imageName)) }
        val collect = g.node(
            if (kind == "flux2_reference_image") "flux2_kontext_collect" else "flux_kontext_collect", "collect"
        )
        g.edge(kontext, "kontext_cond", collect, "item")
        if (prevCollect != null) g.edge(prevCollect, "collection", collect, "collection")
        prevCollect = collect
    }
    g.edge(prevCollect!!, "collection", denoise, "kontext_conditioning")
    return prevCollect
}
