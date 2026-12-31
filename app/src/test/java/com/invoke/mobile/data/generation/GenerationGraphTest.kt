package com.invoke.mobile.data.generation

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Per-family graph-shape tests. Each test builds a family graph and compares it with the
 * structure the InvokeAI 7.0.2 web frontend produces
 * (frontend/web/src/features/generation/core/graph.ts, tag v7.0.2 — node ids, node types,
 * fields and edges transcribed from the cited builder functions).
 */
class GenerationGraphTest {

    private fun model(base: String, name: String = "Test $base", variant: String? = null): JSONObject {
        val o = JSONObject()
            .put("key", "key-$base")
            .put("name", name)
            .put("base", base)
            .put("type", "main")
            .put("format", "diffusers")
        if (variant != null) o.put("variant", variant)
        return o
    }

    private fun ctx(
        model: JSONObject,
        vae: JSONObject? = null,
        components: Map<String, JSONObject> = emptyMap(),
        settings: GenSettings? = null,
        loras: Map<String, JSONObject> = emptyMap(),
        refiner: JSONObject? = null,
        controlRecords: Map<String, JSONObject> = emptyMap(),
        pidDecoder: JSONObject? = null,
        gemma2: JSONObject? = null,
    ): GraphContext {
        val base = model.optString("base")
        val caps = fallbackCapsFor(base)
        val s = settings ?: GenSettings(
            prompt = "a cat",
            negativePrompt = "a dog",
            width = caps.defaults.width,
            height = caps.defaults.height,
            steps = caps.defaults.steps,
            cfgScale = caps.defaults.cfgScale,
            scheduler = caps.defaults.scheduler,
        )
        // The UI enables each LoRA with a pick; mirror that when the test provides records.
        for ((key, _) in loras) {
            if (s.loras.none { it.key == key }) s.loras.add(LoraPick(key = key, weight = 0.8))
        }
        return GraphContext(
            s = s,
            model = model,
            caps = caps,
            vae = vae,
            componentRecords = components,
            loraRecords = loras,
            refinerRecord = refiner,
            controlRecords = controlRecords,
            pidDecoderRecord = pidDecoder,
            gemma2Record = gemma2,
        )
    }

    private fun vae(base: String): JSONObject = JSONObject()
        .put("key", "vae-$base").put("name", "VAE $base").put("base", base).put("type", "vae")

    /** Outgoing edges of a node as (source field, destination node id) pairs. */
    private fun edgeTargets(g: JSONObject, fromNodeId: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        val edges = g.optJSONArray("edges") ?: JSONArray()
        for (i in 0 until edges.length()) {
            val e = edges.optJSONObject(i) ?: continue
            val src = e.optJSONObject("source") ?: continue
            if (src.optString("node_id") == fromNodeId) {
                val d = e.optJSONObject("destination")!!
                out.add(src.optString("field") to d.optString("node_id"))
            }
        }
        return out
    }

    private fun node(g: JSONObject, id: String): JSONObject? = g.optJSONObject("nodes")?.optJSONObject(id)

    private fun nodesByType(g: JSONObject, type: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val nodes = g.optJSONObject("nodes") ?: JSONObject()
        val keys = nodes.keys()
        while (keys.hasNext()) {
            val n = nodes.optJSONObject(keys.next()) ?: continue
            if (n.optString("type") == type) out.add(n)
        }
        return out
    }

    /** Destination fields of edges between two nodes (e.g. prompt+style into one cond node). */
    private fun edgeDestFields(g: JSONObject, fromNodeId: String, toNodeId: String): List<String> {
        val out = mutableListOf<String>()
        val edges = g.optJSONArray("edges") ?: JSONArray()
        for (i in 0 until edges.length()) {
            val e = edges.optJSONObject(i) ?: continue
            val d = e.optJSONObject("destination") ?: continue
            if (e.optJSONObject("source")?.optString("node_id") == fromNodeId && d.optString("node_id") == toNodeId) {
                out.add(d.optString("field"))
            }
        }
        return out
    }

    private fun destNodes(g: JSONObject, fromNodeId: String, field: String): List<String> =
        edgeTargets(g, fromNodeId).filter { it.first == field }.map { it.second }

    private fun loraRecord(base: String): JSONObject = JSONObject()
        .put("key", "lora-1").put("name", "Lora 1").put("base", base).put("type", "lora")

    // ------------------------------------------------------------------ SD family

    @Test
    fun `sd-1 graph matches the frontend buildSdPipeline non-sdxl branch`() {
        val g = compileGenerateGraph(ctx(model("sd-1")))
        // graph.ts:618-619: graph id comes from createId(`${base}_graph`)
        assertTrue(g.optString("id").startsWith("sd-1_graph"))
        assertNotNull(node(g, "positive_prompt")); assertNotNull(node(g, "negative_prompt")); assertNotNull(node(g, "seed"))
        assertEquals("main_model_loader", node(g, "model_loader")!!.optString("type"))
        assertEquals("compel", node(g, "pos_cond")!!.optString("type"))
        assertEquals("denoise_latents", node(g, "denoise_latents")!!.optString("type"))
        // graph.ts:634-641: clip_skip node between loader and both conds
        assertEquals("clip_skip", node(g, "clip_skip")!!.optString("type"))
        assertTrue(destNodes(g, "model_loader", "clip").contains("clip_skip"))
        assertTrue(destNodes(g, "clip_skip", "clip").contains("pos_cond"))
        assertTrue(destNodes(g, "clip_skip", "clip").contains("neg_cond"))
        // graph.ts:701-706: collects feed denoise conditioning; seed feeds noise
        assertTrue(destNodes(g, "pos_cond_collect", "collection").contains("denoise_latents"))
        assertTrue(destNodes(g, "seed", "value").contains("noise"))
        assertTrue(destNodes(g, "noise", "noise").contains("denoise_latents"))
        assertTrue(destNodes(g, "denoise_latents", "latents").contains("canvas_output"))
        assertEquals("l2i", node(g, "canvas_output")!!.optString("type"))
        // metadata: created via createId, records prompts/seed and the model
        val metadata = nodesByType(g, "core_metadata").single()
        assertTrue(destNodes(g, "seed", "value").contains(metadata.optString("id")))
        assertTrue(destNodes(g, "positive_prompt", "value").contains(metadata.optString("id")))
        assertTrue(destNodes(g, "negative_prompt", "value").contains(metadata.optString("id")))
        assertEquals("txt2img", metadata.optString("generation_mode"))
        assertEquals("cpu", metadata.optString("rand_device")) // useCpuNoise default true
        assertEquals(0, metadata.optInt("clip_skip"))
    }

    @Test
    fun `sdxl graph uses sdxl loaders and style edges without clip_skip`() {
        val g = compileGenerateGraph(ctx(model("sdxl")))
        assertEquals("sdxl_model_loader", node(g, "model_loader")!!.optString("type"))
        assertEquals("sdxl_compel_prompt", node(g, "pos_cond")!!.optString("type"))
        assertNull(node(g, "clip_skip"))
        // graph.ts:625-630: positive_prompt.value feeds both prompt and style fields
        assertTrue(edgeDestFields(g, "positive_prompt", "pos_cond").containsAll(listOf("prompt", "style")))
        // graph.ts:646-653: clip and clip2 both reach the conds
        assertTrue(destNodes(g, "model_loader", "clip2").contains("pos_cond"))
        assertTrue(destNodes(g, "model_loader", "clip").contains("pos_cond"))
        assertEquals("sdxl_txt2img", nodesByType(g, "core_metadata").single().optString("generation_mode"))
    }

    @Test
    fun `sdxl refiner grafts the second denoise stage like addSDXLRefinerStage`() {
        val refiner = JSONObject()
            .put("key", "refiner-1").put("name", "SDXL Refiner").put("base", "sdxl-refiner").put("type", "main")
        val settings = GenSettings(
            width = 1024, height = 1024, steps = 30, cfgScale = 7.0, scheduler = "euler_a",
            refiner = RefinerPick(modelKey = "refiner-1", start = 0.8),
        )
        val g = compileGenerateGraph(ctx(model("sdxl"), refiner = refiner, settings = settings))
        assertNotNull(node(g, "refiner_model_loader"))
        assertEquals("sdxl_refiner_model_loader", node(g, "refiner_model_loader")!!.optString("type"))
        assertEquals("sdxl_refiner_compel_prompt", node(g, "refiner_pos_cond")!!.optString("type"))
        val rd = node(g, "refiner_denoise_latents")!!
        assertEquals(0.8, rd.optDouble("denoising_start"), 1e-9)
        // sdxlRefiner.ts:66-70: the base pass ends at the hand-over
        assertEquals(0.8, node(g, "denoise_latents")!!.optDouble("denoising_end"), 1e-9)
        assertTrue(destNodes(g, "denoise_latents", "latents").contains("refiner_denoise_latents"))
        assertTrue(destNodes(g, "refiner_denoise_latents", "latents").contains("canvas_output"))
        val metadata = nodesByType(g, "core_metadata").single()
        assertEquals(0.8, metadata.optDouble("refiner_start"), 1e-9)
    }

    @Test
    fun `sd-1 with a vae override routes decode through vae_loader`() {
        val g = compileGenerateGraph(ctx(model("sd-1"), vae = vae("sd-1")))
        assertNotNull(node(g, "vae_loader"))
        assertEquals("vae_loader", node(g, "vae_loader")!!.optString("type"))
        assertTrue(destNodes(g, "vae_loader", "vae").contains("canvas_output"))
        val metadata = nodesByType(g, "core_metadata").single()
        assertEquals("vae-sd-1", metadata.optJSONObject("vae")!!.optString("key"))
    }

    @Test
    fun `sd-1 with loras wires the collection loader like addLoraCollectionLoader`() {
        val g = compileGenerateGraph(ctx(model("sd-1"), loras = mapOf("lora-1" to loraRecord("sd-1"))))
        // GraphCore defaults give the loader a createId-style id; find it by type
        val loader = nodesByType(g, "lora_collection_loader").single()
        val collector = nodesByType(g, "collect").first { destNodes(g, it.optString("id"), "collection").contains(loader.optString("id")) }
        val selector = nodesByType(g, "lora_selector").single()
        assertEquals(0.8, selector.optDouble("weight"), 1e-9)
        assertTrue(destNodes(g, collector.optString("id"), "item").isEmpty())
        assertTrue(destNodes(g, selector.optString("id"), "lora").contains(collector.optString("id")))
        // unet + clip now flow through the loader into the conds/denoise
        assertTrue(destNodes(g, loader.optString("id"), "unet").contains("denoise_latents"))
        assertTrue(destNodes(g, loader.optString("id"), "clip").contains("pos_cond"))
        assertEquals(1, nodesByType(g, "core_metadata").single().optJSONArray("loras")!!.length())
    }

    @Test
    fun `sdxl with loras uses the sdxl collection loader and clip2`() {
        val g = compileGenerateGraph(ctx(model("sdxl"), loras = mapOf("lora-1" to loraRecord("sdxl"))))
        val loader = nodesByType(g, "sdxl_lora_collection_loader").single()
        assertTrue(destNodes(g, loader.optString("id"), "clip2").contains("pos_cond"))
    }

    @Test
    fun `ip adapter reference reaches denoise ip_adapter like addIPAdapterReferenceImages`() {
        val settings = GenSettings(
            width = 512, height = 512, steps = 30, cfgScale = 7.0,
            refImages = mutableListOf(RefImagePick(kind = "ip_adapter", imageName = "ref.png", modelKey = "ipa-1", weight = 0.9, method = "style")),
        )
        val adapter = JSONObject().put("key", "ipa-1").put("name", "IPA").put("base", "sd-1").put("type", "ip_adapter")
        val g = compileGenerateGraph(ctx(model("sd-1"), components = mapOf("__ip_adapter_ipa-1" to adapter), settings = settings))
        val adapterNode = nodesByType(g, "ip_adapter").single()
        assertEquals(0.9, adapterNode.optDouble("weight"), 1e-9)
        assertEquals("style", adapterNode.optString("method"))
        assertEquals("ViT-H", adapterNode.optString("clip_vision_model"))
        val collector = nodesByType(g, "collect").first { it.optString("id").startsWith("ip_adapter_collector") }
        assertTrue(destNodes(g, adapterNode.optString("id"), "ip_adapter").contains(collector.optString("id")))
        assertTrue(destNodes(g, collector.optString("id"), "collection").contains("denoise_latents"))
    }

    // ------------------------------------------------------------------ SD-3

    @Test
    fun `sd-3 graph matches buildSD3Graph exactly`() {
        val g = compileGenerateGraph(ctx(model("sd-3")))
        assertEquals("sd3_model_loader", node(g, "model_loader")!!.optString("type"))
        assertEquals("sd3_text_encoder", node(g, "pos_cond")!!.optString("type"))
        val d = node(g, "denoise_latents")!!
        assertEquals("sd3_denoise", d.optString("type"))
        assertFalse(d.has("scheduler")) // graph.ts:836-844: no scheduler field on sd3_denoise
        assertTrue(destNodes(g, "model_loader", "t5_encoder").containsAll(listOf("pos_cond", "neg_cond")))
        assertTrue(destNodes(g, "model_loader", "clip_l").containsAll(listOf("pos_cond", "neg_cond")))
        assertTrue(destNodes(g, "model_loader", "clip_g").containsAll(listOf("pos_cond", "neg_cond")))
        assertTrue(destNodes(g, "pos_cond", "conditioning").contains("denoise_latents"))
        assertEquals("sd3_l2i", node(g, "canvas_output")!!.optString("type"))
        assertNull(nodesByType(g, "core_metadata").single().optString("scheduler").ifBlank { null })
        assertEquals("sd3_txt2img", nodesByType(g, "core_metadata").single().optString("generation_mode"))
    }

    // ------------------------------------------------------------------ FLUX.1

    @Test
    fun `flux graph matches buildFluxPipeline and requires t5 + clip embed for non-diffusers`() {
        // diffusers model: the mobile graph still requires the encoder picks like the frontend does
        val model = model("flux")
        model.put("format", "checkpoint")
        val e = GenBuildException::class
        val err = runCatching { compileGenerateGraph(ctx(model)) }.exceptionOrNull()
        assertNotNull(err); assertEquals(e, err!!::class)
        assertTrue(err.message!!.startsWith("T5 Encoder"))

        val t5 = JSONObject().put("key", "t5-1").put("name", "T5").put("base", "flux").put("type", "t5_encoder")
        val clip = JSONObject().put("key", "clip-1").put("name", "CLIP").put("base", "flux").put("type", "clip_embed")
        val g = compileGenerateGraph(ctx(model, vae = vae("flux"), components = mapOf("t5EncoderModel" to t5, "clipEmbedModel" to clip)))
        assertEquals("flux_model_loader", node(g, "model_loader")!!.optString("type"))
        assertEquals("flux_text_encoder", node(g, "pos_cond")!!.optString("type"))
        val d = node(g, "denoise_latents")!!
        assertEquals("flux_denoise", d.optString("type"))
        assertEquals(28, d.optInt("num_steps"))
        assertEquals(3.5, d.optDouble("guidance"), 1e-9)
        assertTrue(destNodes(g, "model_loader", "max_seq_len").contains("pos_cond")) // t5_max_seq_len edge
        assertTrue(destNodes(g, "model_loader", "vae").contains("denoise_latents")) // controlnet_vae edge
        assertTrue(destNodes(g, "pos_cond", "conditioning").let { destNodes(g, it.single(), "collection").contains("denoise_latents") })
        assertEquals("flux_vae_decode", node(g, "canvas_output")!!.optString("type"))
        val metadata = nodesByType(g, "core_metadata").single()
        assertEquals("flux_txt2img", metadata.optString("generation_mode"))
        assertEquals(3.5, metadata.optDouble("guidance"), 1e-9)
        assertEquals("off", metadata.optString("dype_preset"))
    }

    @Test
    fun `flux with loras chains transformer clip and t5 through the loader`() {
        val model = model("flux")
        val t5 = JSONObject().put("key", "t5-1").put("name", "T5").put("base", "flux").put("type", "t5_encoder")
        val clip = JSONObject().put("key", "clip-1").put("name", "CLIP").put("base", "flux").put("type", "clip_embed")
        val g = compileGenerateGraph(
            ctx(model, vae = vae("flux"), components = mapOf("t5EncoderModel" to t5, "clipEmbedModel" to clip), loras = mapOf("lora-1" to loraRecord("flux"))),
        )
        val loader = nodesByType(g, "flux_lora_collection_loader").single()
        assertTrue(destNodes(g, loader.optString("id"), "transformer").contains("denoise_latents"))
        assertTrue(destNodes(g, loader.optString("id"), "clip").contains("pos_cond"))
        assertTrue(destNodes(g, loader.optString("id"), "t5_encoder").contains("pos_cond"))
    }

    // ------------------------------------------------------------------ FLUX.2

    @Test
    fun `flux2 klein graph matches buildFlux2Pipeline and names missing components`() {
        val model = model("flux2", variant = "klein")
        val err = runCatching { compileGenerateGraph(ctx(model)) }.exceptionOrNull()
        assertNotNull(err)
        assertTrue(err!!.message!!.contains("Qwen3 Encoder"))

        val encoder = JSONObject().put("key", "enc-1").put("name", "Qwen3").put("base", "flux2").put("type", "qwen3_encoder")
        val g = compileGenerateGraph(ctx(model, vae = vae("flux2"), components = mapOf("flux2EncoderModel" to encoder)))
        assertEquals("flux2_klein_model_loader", node(g, "model_loader")!!.optString("type"))
        assertEquals("flux2_klein_text_encoder", node(g, "pos_cond")!!.optString("type"))
        val d = node(g, "denoise_latents")!!
        assertEquals("flux2_denoise", d.optString("type"))
        assertEquals(1, d.optInt("cfg_scale")) // CFG stays off; guidance drives it
        assertTrue(destNodes(g, "model_loader", "max_seq_len").contains("pos_cond"))
        assertTrue(destNodes(g, "model_loader", "vae").contains("denoise_latents"))
        assertTrue(destNodes(g, "pos_cond", "conditioning").let { destNodes(g, it.single(), "collection").contains("denoise_latents") })
        assertEquals("flux2_vae_decode", node(g, "canvas_output")!!.optString("type"))
    }

    @Test
    fun `flux2 dev graph uses the dev loaders`() {
        val model = model("flux2", variant = "dev")
        val encoder = JSONObject().put("key", "enc-1").put("name", "Mistral").put("base", "flux2").put("type", "mistral_encoder")
        val g = compileGenerateGraph(ctx(model, vae = vae("flux2"), components = mapOf("flux2EncoderModel" to encoder)))
        assertEquals("flux2_dev_model_loader", node(g, "model_loader")!!.optString("type"))
        assertEquals("flux2_dev_text_encoder", node(g, "pos_cond")!!.optString("type"))
    }

    // ------------------------------------------------------------------ CogView4

    @Test
    fun `cogview4 graph matches buildCogView4Graph exactly`() {
        val g = compileGenerateGraph(ctx(model("cogview4")))
        assertEquals("cogview4_model_loader", node(g, "model_loader")!!.optString("type"))
        assertTrue(destNodes(g, "model_loader", "glm_encoder").containsAll(listOf("pos_cond", "neg_cond")))
        assertTrue(destNodes(g, "model_loader", "transformer").contains("denoise_latents"))
        assertTrue(destNodes(g, "model_loader", "vae").contains("canvas_output"))
        val d = node(g, "denoise_latents")!!
        assertEquals("cogview4_denoise", d.optString("type"))
        assertTrue(destNodes(g, "denoise_latents", "latents").contains("canvas_output"))
        assertEquals("cogview4_l2i", node(g, "canvas_output")!!.optString("type"))
    }

    // ------------------------------------------------------------------ ERNIE-Image

    @Test
    fun `ernie graph matches buildErnieImageGraph and requires the encoder for non-diffusers`() {
        val model = model("ernie-image")
        model.put("format", "checkpoint")
        val err = runCatching { compileGenerateGraph(ctx(model)) }.exceptionOrNull()
        assertNotNull(err); assertTrue(err!!.message!!.contains("Ministral 3B Encoder"))

        val enc = JSONObject().put("key", "mist-1").put("name", "Mistral").put("base", "ernie-image").put("type", "mistral_encoder")
        val g = compileGenerateGraph(ctx(model, vae = vae("ernie-image"), components = mapOf("mistralEncoderModel" to enc)))
        val loader = node(g, "model_loader")!!
        assertEquals("ernie_image_model_loader", loader.optString("type"))
        assertEquals(false, loader.optBoolean("use_prompt_enhancer"))
        assertTrue(destNodes(g, "model_loader", "text_encoder").contains("pos_cond"))
        assertEquals("ernie_image_denoise", node(g, "denoise_latents")!!.optString("type"))
        assertEquals("ernie_image_vae_decode", node(g, "canvas_output")!!.optString("type"))
    }

    // ------------------------------------------------------------------ Qwen-Image

    @Test
    fun `qwen-image graph matches buildQwenImageGraph (cfg-gated negative encoder)`() {
        val settings = GenSettings(width = 1024, height = 1024, steps = 50, cfgScale = 4.0, scheduler = "euler")
        val g = compileGenerateGraph(ctx(model("qwen-image"), settings = settings))
        // qwen_image.py: negative_prompt usage cfg-gated; cfgScale 4 > 1 → neg_cond exists
        assertNotNull(node(g, "neg_cond"))
    }

    @Test
    fun `qwen-image with cfg above 1 wires the negative encoder`() {
        val settings = GenSettings(width = 1024, height = 1024, steps = 50, cfgScale = 4.0, scheduler = "euler")
        val g = compileGenerateGraph(ctx(model("qwen-image"), settings = settings))
        assertNotNull(node(g, "neg_cond"))
        assertTrue(destNodes(g, "model_loader", "vae").contains("denoise_latents"))
        assertEquals("qwen_image_denoise", node(g, "denoise_latents")!!.optString("type"))
        assertEquals("qwen_image_l2i", node(g, "canvas_output")!!.optString("type"))
        val metadata = nodesByType(g, "core_metadata").single()
        assertEquals("qwen_image_txt2img", metadata.optString("generation_mode"))
        assertEquals("auto", metadata.optString("qwen_image_shift"))
        assertEquals("none", metadata.optString("qwen_image_quantization"))
        assertNull(metadata.optString("scheduler").ifBlank { null })
    }

    // ------------------------------------------------------------------ Z-Image

    @Test
    fun `z-image graph matches buildZImageGraph and requires vae + encoder when not diffusers`() {
        val model = model("z-image")
        model.put("format", "checkpoint")
        val err = runCatching { compileGenerateGraph(ctx(model)) }.exceptionOrNull()
        assertNotNull(err); assertTrue(err!!.message!!.contains("Z-Image models require a VAE and Qwen3 Encoder"))

        val enc = JSONObject().put("key", "q3-1").put("name", "Qwen3").put("base", "z-image").put("type", "qwen3_encoder")
        val g = compileGenerateGraph(ctx(model, vae = vae("z-image"), components = mapOf("qwen3EncoderModel" to enc)))
        assertEquals("z_image_model_loader", node(g, "model_loader")!!.optString("type"))
        assertTrue(destNodes(g, "model_loader", "vae").contains("denoise_latents"))
        assertEquals("z_image_denoise", node(g, "denoise_latents")!!.optString("type"))
        assertEquals("z_image_l2i", node(g, "canvas_output")!!.optString("type"))
    }

    // ------------------------------------------------------------------ Anima

    @Test
    fun `anima graph matches buildAnimaGraph with strength-only ip adapter`() {
        val enc = JSONObject().put("key", "q3-1").put("name", "Qwen3").put("base", "anima").put("type", "qwen3_encoder")
        val settings = GenSettings(width = 1024, height = 1024, steps = 35, cfgScale = 4.5, scheduler = "euler")
        val g = compileGenerateGraph(ctx(model("anima"), vae = vae("anima"), components = mapOf("qwen3EncoderModel" to enc), settings = settings))
        assertEquals("anima_model_loader", node(g, "model_loader")!!.optString("type"))
        assertEquals("anima_denoise", node(g, "denoise_latents")!!.optString("type"))
        assertEquals("anima_l2i", node(g, "canvas_output")!!.optString("type"))
        val metadata = nodesByType(g, "core_metadata").single()
        assertEquals("anima_txt2img", metadata.optString("generation_mode"))
        assertEquals("euler", metadata.optString("scheduler"))
    }

    // ------------------------------------------------------------------ Krea-2

    @Test
    fun `krea-2 graph matches buildKrea2Graph and requires encoder + vae for non-diffusers`() {
        val model = model("krea-2")
        model.put("format", "checkpoint")
        val err = runCatching { compileGenerateGraph(ctx(model)) }.exceptionOrNull()
        assertNotNull(err); assertTrue(err!!.message!!.contains("Krea-2 VAE"))

        val enc = JSONObject().put("key", "q3vl-1").put("name", "Qwen3-VL").put("base", "krea-2").put("type", "qwen3_vl_encoder")
        val g = compileGenerateGraph(ctx(model, vae = vae("krea-2"), components = mapOf("qwen3VLEncoderModel" to enc)))
        assertEquals("krea2_model_loader", node(g, "model_loader")!!.optString("type"))
        assertEquals("krea2_denoise", node(g, "denoise_latents")!!.optString("type"))
        assertEquals("qwen_image_l2i", node(g, "canvas_output")!!.optString("type")) // shares Qwen-Image decode
    }

    // ------------------------------------------------------------------ Qwen-Image 2.1

    @Test
    fun `qwen-image-2-1 graph matches buildQwenImage21Graph with metadata on the denoise`() {
        val settings = GenSettings(width = 1024, height = 1024, steps = 40, cfgScale = 1.0, scheduler = "euler")
        val g = compileGenerateGraph(ctx(model("qwen-image-2-1"), settings = settings))
        assertNull(node(g, "neg_cond")) // cfg 1 → no negative
        assertEquals("qwen_image_2_1_denoise", node(g, "denoise_latents")!!.optString("type"))
        assertEquals("qwen_image_2_1_l2i", node(g, "canvas_output")!!.optString("type"))
        // metadata is attached to the denoise node and flows to the output (graph.ts:1975-1977)
        val metadata = nodesByType(g, "core_metadata").single()
        assertEquals("denoise_latents", destNodes(g, metadata.optString("id"), "metadata").single())
        assertTrue(destNodes(g, "denoise_latents", "metadata").contains("canvas_output"))
    }

    // ------------------------------------------------------------------ MiniMax H3-Image

    @Test
    fun `minimax-h3-image graph matches buildMiniMaxH3ImageGraph with canvas growth and resize`() {
        val settings = GenSettings(width = 1024, height = 1024, steps = 6, cfgScale = 1.0)
        val g = compileGenerateGraph(ctx(model("minimax-h3-image"), settings = settings))
        val d = node(g, "denoise_latents")!!
        assertEquals("minimax_h3_image_denoise", d.optString("type"))
        // below 2048² area the canvas grows (minimaxH3ImageCanvas.ts) and an img_resize finishes
        assertTrue(d.optInt("width") >= 2048)
        assertEquals("img_resize", node(g, "canvas_output")!!.optString("type"))
        assertEquals("lanczos", node(g, "canvas_output")!!.optString("resample_mode"))
        val decode = nodesByType(g, "minimax_h3_image_l2i").single()
        assertTrue(decode.optBoolean("is_intermediate"))
        assertTrue(destNodes(g, "denoise_latents", "latents").contains(decode.optString("id")))
        val metadata = nodesByType(g, "core_metadata").single()
        assertEquals(6, metadata.optInt("steps"))
        assertNull(metadata.optString("scheduler").ifBlank { null })
        assertNull(metadata.optString("cfg_scale").ifBlank { null })
    }

    // ------------------------------------------------------------------ MOSS-Image

    @Test
    fun `moss-image graph matches buildMossImageGraph with layout prompt`() {
        val model = model("moss-image")
        model.put("format", "checkpoint")
        val enc = JSONObject().put("key", "q35-1").put("name", "Qwen3.5").put("base", "moss-image").put("type", "qwen3_5_encoder")
        val g = compileGenerateGraph(ctx(model, vae = vae("moss-image"), components = mapOf("qwen35EncoderModel" to enc)))
        assertEquals("moss_image_model_loader", node(g, "model_loader")!!.optString("type"))
        assertNotNull(node(g, "layout_prompt"))
        assertTrue(destNodes(g, "positive_prompt", "value").contains("layout_prompt"))
        assertTrue(destNodes(g, "layout_prompt", "value").contains("pos_cond"))
        val d = node(g, "denoise_latents")!!
        assertEquals("moss_image_denoise", d.optString("type"))
        assertEquals(0, d.optJSONArray("uncond_skip_layers")!!.length())
        assertEquals("flux2_vae_decode", node(g, "canvas_output")!!.optString("type"))
        val metadata = nodesByType(g, "core_metadata").single()
        assertTrue(destNodes(g, "layout_prompt", "value").contains(metadata.optString("id")))
    }

    // ------------------------------------------------------------------ FLUX.3

    @Test
    fun `flux3 graph matches buildFlux3Graph with layout prompt and fixed euler scheduler`() {
        val model = model("flux3")
        model.put("format", "checkpoint")
        val enc = JSONObject().put("key", "q3vl-1").put("name", "Qwen3-VL").put("base", "flux3").put("type", "qwen3_vl_encoder")
        val settings = GenSettings(width = 1024, height = 1024, steps = 16, cfgScale = 1.0)
        val g = compileGenerateGraph(ctx(model, vae = vae("flux3"), components = mapOf("qwen3VLEncoderModel" to enc), settings = settings))
        assertEquals("flux3_model_loader", node(g, "model_loader")!!.optString("type"))
        assertNotNull(node(g, "layout_prompt"))
        assertTrue(destNodes(g, "positive_prompt", "value").contains("layout_prompt"))
        assertTrue(destNodes(g, "layout_prompt", "value").contains("pos_cond"))
        assertEquals("flux3_denoise", node(g, "denoise_latents")!!.optString("type"))
        assertEquals("flux2_vae_decode", node(g, "canvas_output")!!.optString("type"))
        assertEquals("euler", nodesByType(g, "core_metadata").single().optString("scheduler"))
    }

    // ------------------------------------------------------------------ Ideogram 4

    @Test
    fun `ideogram-4 graph matches buildIdeogram4Graph with caption builder`() {
        val enc = JSONObject().put("key", "q3vl-1").put("name", "Qwen3-VL").put("base", "ideogram-4").put("type", "qwen3_vl_encoder")
        val uncond = JSONObject().put("key", "unc-1").put("name", "Unconditional").put("base", "ideogram-4").put("type", "main")
        val settings = GenSettings(width = 1024, height = 1024, steps = 48, cfgScale = 1.0)
        val g = compileGenerateGraph(
            ctx(model("ideogram-4"), vae = vae("ideogram-4"), components = mapOf("qwen3VLEncoderModel" to enc, "ideogram4UnconditionalModel" to uncond), settings = settings),
        )
        assertEquals("ideogram4_model_loader", node(g, "model_loader")!!.optString("type"))
        assertNotNull(node(g, "caption_builder"))
        assertTrue(destNodes(g, "positive_prompt", "value").contains("caption_builder"))
        assertTrue(destNodes(g, "caption_builder", "value").contains("pos_cond"))
        assertEquals("ideogram4_denoise", node(g, "denoise_latents")!!.optString("type"))
        assertEquals("ideogram4_l2i", node(g, "canvas_output")!!.optString("type"))
        val metadata = nodesByType(g, "core_metadata").single()
        assertEquals(7.0, metadata.optDouble("cfg_scale"), 1e-9) // preset effective guidance
        assertEquals("V4_QUALITY_48", metadata.optString("ideogram4_sampler_preset"))
        assertTrue(destNodes(g, "caption_builder", "value").contains(metadata.optString("id")))
    }

    // ------------------------------------------------------------------ Wan

    @Test
    fun `wan graph matches buildWanGraph and requires vae + t5 for non-diffusers`() {
        val model = model("wan")
        model.put("format", "checkpoint")
        val err = runCatching { compileGenerateGraph(ctx(model)) }.exceptionOrNull()
        assertNotNull(err); assertTrue(err!!.message!!.contains("Wan models require a VAE and Wan T5 Encoder"))

        val t5 = JSONObject().put("key", "t5w-1").put("name", "Wan T5").put("base", "wan").put("type", "wan_t5_encoder")
        val g = compileGenerateGraph(ctx(model, vae = vae("wan"), components = mapOf("wanT5EncoderModel" to t5)))
        assertEquals("wan_model_loader", node(g, "model_loader")!!.optString("type"))
        assertTrue(destNodes(g, "model_loader", "wan_t5_encoder").containsAll(listOf("pos_cond", "neg_cond")))
        assertEquals("wan_denoise", node(g, "denoise_latents")!!.optString("type"))
        assertEquals("wan_l2i", node(g, "canvas_output")!!.optString("type"))
    }

    @Test
    fun `wan loras with low-noise weights chain wan_lora_loader nodes like addWanLoraLoaders`() {
        val model = model("wan")
        model.put("format", "checkpoint")
        val t5 = JSONObject().put("key", "t5w-1").put("name", "Wan T5").put("base", "wan").put("type", "wan_t5_encoder")
        val settings = GenSettings(
            width = 1024, height = 1024, steps = 40, cfgScale = 4.0,
            loras = mutableListOf(LoraPick(key = "lora-1", weight = 1.0, lowNoiseWeight = 0.5)),
        )
        val g = compileGenerateGraph(
            ctx(model, vae = vae("wan"), components = mapOf("wanT5EncoderModel" to t5), settings = settings, loras = mapOf("lora-1" to loraRecord("wan"))),
        )
        val loaders = nodesByType(g, "wan_lora_loader")
        assertEquals(2, loaders.size) // high + low chained
        val metadata = nodesByType(g, "core_metadata").single()
        assertEquals(2, metadata.optJSONArray("loras")!!.length())
    }


    // ------------------------------------------------------------------ Control layers + PiD

    private fun controlModel(key: String, base: String, type: String): JSONObject =
        JSONObject().put("key", key).put("name", key).put("base", base).put("type", type)

    @Test
    fun `sd-1 control layers wire controlnet and t2i collectors like addControlLayers`() {
        val cn = controlModel("cn-1", "sd-1", "controlnet")
        val t2i = controlModel("t2i-1", "sd-1", "t2i_adapter")
        val settings = GenSettings(
            width = 512, height = 512, steps = 30, cfgScale = 7.0,
            controlNets = mutableListOf(
                ControlPick(modelKey = "cn-1", imageName = "c.png", weight = 0.7, begin = 0.1, end = 0.9, kind = "controlnet", mode = "more_prompt"),
                ControlPick(modelKey = "t2i-1", imageName = "t.png", weight = 0.5, kind = "t2i_adapter"),
            ),
        )
        val g = compileGenerateGraph(ctx(model("sd-1"), components = emptyMap(), settings = settings,
            controlRecords = mapOf("cn-1" to cn, "t2i-1" to t2i)))
        val cnNode = nodesByType(g, "controlnet").single()
        assertEquals("controlnet", cnNode.optString("type"))
        assertEquals("more_prompt", cnNode.optString("control_mode"))
        assertEquals(0.7, cnNode.optDouble("control_weight"), 1e-9)
        assertEquals("just_resize", cnNode.optString("resize_mode"))
        val t2iNode = nodesByType(g, "t2i_adapter").single()
        assertEquals(0.5, t2iNode.optDouble("weight"), 1e-9)
        val cnCollect = node(g, "control_net_collector")!!
        val t2iCollect = node(g, "t2i_adapter_collector")!!
        assertTrue(destNodes(g, cnNode.optString("id"), "control").contains("control_net_collector"))
        assertTrue(destNodes(g, t2iNode.optString("id"), "t2i_adapter").contains("t2i_adapter_collector"))
        assertTrue(destNodes(g, "control_net_collector", "collection").contains("denoise_latents"))
        assertTrue(destNodes(g, "t2i_adapter_collector", "collection").contains("denoise_latents"))
    }

    @Test
    fun `flux controlnet uses flux_controlnet and flux control lora uses the loader`() {
        val cn = controlModel("cn-1", "flux", "controlnet")
        val cl = controlModel("cl-1", "flux", "control_lora")
        val settings = GenSettings(
            width = 1024, height = 1024, steps = 28, cfgScale = 3.5,
            controlNets = mutableListOf(
                ControlPick(modelKey = "cn-1", imageName = "c.png", kind = "controlnet"),
                ControlPick(modelKey = "cl-1", imageName = "l.png", kind = "control_lora"),
            ),
        )
        val t5 = JSONObject().put("key", "t5-1").put("name", "T5").put("base", "flux").put("type", "t5_encoder")
        val clip = JSONObject().put("key", "clip-1").put("name", "CLIP").put("base", "flux").put("type", "clip_embed")
        val g = compileGenerateGraph(ctx(model("flux"), vae = vae("flux"), components = mapOf("t5EncoderModel" to t5, "clipEmbedModel" to clip), settings = settings,
            controlRecords = mapOf("cn-1" to cn, "cl-1" to cl)))
        assertEquals("flux_controlnet", nodesByType(g, "flux_controlnet").single().optString("type"))
        assertEquals("flux_control_lora_loader", nodesByType(g, "flux_control_lora_loader").single().optString("type"))
        assertTrue(destNodes(g, "control_net_collector", "collection").contains("denoise_latents"))
    }

    @Test
    fun `krea-2 control lora encodes the control image with the graph vae`() {
        val cl = controlModel("cl-1", "krea-2", "control_lora")
        val enc = JSONObject().put("key", "q3vl-1").put("name", "Qwen3-VL").put("base", "krea-2").put("type", "qwen3_vl_encoder")
        val settings = GenSettings(
            width = 1024, height = 1024, steps = 28, cfgScale = 5.5,
            controlNets = mutableListOf(ControlPick(modelKey = "cl-1", imageName = "c.png", weight = 0.8, kind = "control_lora")),
        )
        val g = compileGenerateGraph(ctx(model("krea-2"), vae = vae("krea-2"), components = mapOf("qwen3VLEncoderModel" to enc), settings = settings,
            controlRecords = mapOf("cl-1" to cl)))
        val encode = nodesByType(g, "qwen_image_i2l").first { it.optString("id").startsWith("control_lora_i2l") }
        assertEquals(1024, encode.optInt("width"))
        val lora = nodesByType(g, "krea2_control_lora").single()
        assertEquals(0.8, lora.optDouble("weight"), 1e-9)
        assertTrue(destNodes(g, encode.optString("id"), "latents").contains(lora.optString("id")))
        assertTrue(destNodes(g, lora.optString("id"), "control_lora").contains("denoise_latents"))
    }

    @Test
    fun `z-image control and seed variance enhance the conditioning chain`() {
        val zc = controlModel("zc-1", "z-image", "controlnet")
        val enc = JSONObject().put("key", "q3-1").put("name", "Qwen3").put("base", "z-image").put("type", "qwen3_encoder")
        val settings = GenSettings(
            width = 1024, height = 1024, steps = 30, cfgScale = 4.0,
            controlNets = mutableListOf(ControlPick(modelKey = "zc-1", imageName = "c.png", weight = 1.0, kind = "z_image_control")),
        )
        settings.extras.put("zImageSeedVarianceEnabled", true)
        settings.extras.put("zImageSeedVarianceStrength", 0.3)
        settings.extras.put("zImageSeedVarianceRandomizePercent", 20.0)
        val g = compileGenerateGraph(ctx(model("z-image"), vae = vae("z-image"), components = mapOf("qwen3EncoderModel" to enc), settings = settings,
            controlRecords = mapOf("zc-1" to zc)))
        val sv = nodesByType(g, "z_image_seed_variance_enhancer").single()
        assertEquals(0.3, sv.optDouble("strength"), 1e-9)
        assertEquals(20.0, sv.optDouble("randomize_percent"), 1e-9)
        assertTrue(destNodes(g, "seed", "value").contains(sv.optString("id")))
        assertTrue(destNodes(g, sv.optString("id"), "conditioning").contains("denoise_latents"))
        val zcNode = nodesByType(g, "z_image_control").single()
        assertEquals(1.0, zcNode.optDouble("control_context_scale"), 1e-9)
        assertTrue(destNodes(g, zcNode.optString("id"), "control").contains("denoise_latents"))
    }

    @Test
    fun `anima lllite joins the control_lllite collector`() {
        val ll = controlModel("ll-1", "anima", "controlnet")
        val enc = JSONObject().put("key", "q3-1").put("name", "Qwen3").put("base", "anima").put("type", "qwen3_encoder")
        val settings = GenSettings(
            width = 1024, height = 1024, steps = 35, cfgScale = 4.5,
            controlNets = mutableListOf(ControlPick(modelKey = "ll-1", imageName = "c.png", weight = 0.9, kind = "anima_lllite")),
        )
        val g = compileGenerateGraph(ctx(model("anima"), vae = vae("anima"), components = mapOf("qwen3EncoderModel" to enc), settings = settings,
            controlRecords = mapOf("ll-1" to ll)))
        val llNode = nodesByType(g, "anima_lllite").single()
        assertTrue(destNodes(g, llNode.optString("id"), "control").contains("control_lllite_collector"))
        assertTrue(destNodes(g, "control_lllite_collector", "collection").contains("denoise_latents"))
    }

    @Test
    fun `flux2 control is rejected on klein and flux native pid halves the noise size`() {
        val enc = JSONObject().put("key", "enc-1").put("name", "Qwen3").put("base", "flux2").put("type", "qwen3_encoder")
        val f2 = GenSettings(width = 1024, height = 1024, steps = 28, cfgScale = 3.5,
            controlNets = mutableListOf(ControlPick(modelKey = "fc-1", imageName = "c.png", kind = "flux2_control")))
        val err = runCatching { compileGenerateGraph(ctx(model("flux2", variant = "klein"), vae = vae("flux2"), components = mapOf("flux2EncoderModel" to enc), settings = f2)) }.exceptionOrNull()
        assertNotNull(err); assertTrue(err!!.message!!.contains("dev"))

        val decoder = JSONObject().put("key", "pid-1").put("name", "PiD").put("base", "flux").put("type", "pid_decoder")
        val gemma = JSONObject().put("key", "g2-1").put("name", "Gemma2").put("base", "flux").put("type", "gemma2_encoder")
        val t5 = JSONObject().put("key", "t5-1").put("name", "T5").put("base", "flux").put("type", "t5_encoder")
        val clip = JSONObject().put("key", "clip-1").put("name", "CLIP").put("base", "flux").put("type", "clip_embed")
        val pid = GenSettings(width = 1024, height = 1024, steps = 28, cfgScale = 3.5, pidMode = "native", pidSteps = 4)
        val g = compileGenerateGraph(ctx(model("flux"), vae = vae("flux"), components = mapOf("t5EncoderModel" to t5, "clipEmbedModel" to clip), settings = pid, pidDecoder = decoder, gemma2 = gemma))
        assertEquals("flux_pid_decode", node(g, "canvas_output")!!.optString("type"))
        assertEquals(4, node(g, "canvas_output")!!.optInt("num_inference_steps"))
        val denoise = node(g, "denoise_latents")!!
        assertEquals(256, denoise.optInt("width")) // native PiD denoises at 1/4, floored to the 16 grid
        assertEquals(256, denoise.optInt("height"))
        assertTrue(destNodes(g, "canvas_output", "latents").isEmpty())
        assertNotNull(nodesByType(g, "pid_decoder_loader").single())
        assertNotNull(nodesByType(g, "gemma2_encoder_loader").single())
    }

    @Test
    fun `flux fit pid resizes back to the requested dimensions`() {
        val decoder = JSONObject().put("key", "pid-1").put("name", "PiD").put("base", "flux").put("type", "pid_decoder")
        val gemma = JSONObject().put("key", "g2-1").put("name", "Gemma2").put("base", "flux").put("type", "gemma2_encoder")
        val t5 = JSONObject().put("key", "t5-1").put("name", "T5").put("base", "flux").put("type", "t5_encoder")
        val clip = JSONObject().put("key", "clip-1").put("name", "CLIP").put("base", "flux").put("type", "clip_embed")
        val pid = GenSettings(width = 1024, height = 1024, steps = 28, cfgScale = 3.5, pidMode = "fit", pidSteps = 6)
        val g = compileGenerateGraph(ctx(model("flux"), vae = vae("flux"), components = mapOf("t5EncoderModel" to t5, "clipEmbedModel" to clip), settings = pid, pidDecoder = decoder, gemma2 = gemma))
        assertEquals("img_resize", node(g, "canvas_output")!!.optString("type"))
        assertEquals(1024, node(g, "canvas_output")!!.optInt("width"))
        assertEquals(1024, node(g, "canvas_output")!!.optInt("height"))
        val pidDecode = nodesByType(g, "flux_pid_decode").single()
        assertTrue(pidDecode.optBoolean("is_intermediate"))
        assertEquals(6, pidDecode.optInt("num_inference_steps"))
        val metadata = nodesByType(g, "core_metadata").single()
        assertEquals("fit", metadata.optString("pid_mode"))
        assertEquals(6, metadata.optInt("pid_steps"))
    }

    // ------------------------------------------------------------------ External providers

    @Test
    fun `external openai graph matches buildExternalGraph with capability gating`() {
        val m = JSONObject()
            .put("key", "gpt-1").put("name", "GPT Image").put("base", "").put("type", "external_image_generator")
            .put("provider_id", "openai")
            .put("capabilities", JSONObject().put("supports_negative_prompt", true).put("supports_seed", true))
        val g = compileGenerateGraph(ctx(m))
        val out = node(g, "canvas_output")!!
        assertEquals("openai_image_generation", out.optString("type"))
        assertEquals("txt2img", out.optString("mode"))
        assertEquals(1, out.optInt("num_images"))
        assertTrue(destNodes(g, "positive_prompt", "value").contains("canvas_output"))
        assertTrue(destNodes(g, "negative_prompt", "value").contains("canvas_output"))
        assertTrue(destNodes(g, "seed", "value").contains("canvas_output"))
        assertEquals("auto", out.optString("quality"))
        assertNull(nodesByType(g, "core_metadata").single().optString("scheduler").ifBlank { null })
        assertNull(nodesByType(g, "core_metadata").single().optString("generation_mode").ifBlank { null })
    }

    @Test
    fun `external provider without a node type is refused like the frontend`() {
        val m = JSONObject()
            .put("key", "x-1").put("name", "X").put("base", "").put("type", "external_image_generator")
            .put("provider_id", "unknown_provider")
        val err = runCatching { compileGenerateGraph(ctx(m)) }.exceptionOrNull()
        assertNotNull(err)
        assertTrue(err!!.message!!.contains("No invocation node registered for external provider 'unknown_provider'"))
    }

    // ------------------------------------------------------------------ Batch plan + submission

    @Test
    fun `batch data zips consecutive seeds with prompts like buildGeneratePromptBatchPlan`() {
        val s = GenSettings(prompt = "cat", negativePrompt = "dog", seedRandom = true, imageCount = 3)
        val (data, runs) = Submission.buildBatchData(s, seed = 100)
        assertEquals(1, runs) // per-iteration: one run over the seed list
        val inner = data.optJSONArray(0)!!
        assertEquals(3, inner.length())
        val seedDatum = inner.optJSONObject(0)!!
        assertEquals("seed", seedDatum.optString("node_path"))
        val seeds = seedDatum.optJSONArray("items")!!
        assertEquals(3, seeds.length())
        assertEquals(100L, seeds.optLong(0))
        assertEquals(101L, seeds.optLong(1))
        assertEquals(102L, seeds.optLong(2))
        val posDatum = inner.optJSONObject(1)!!
        assertEquals("positive_prompt", posDatum.optString("node_path"))
        assertEquals(3, posDatum.optJSONArray("items")!!.length())
        val negDatum = inner.optJSONObject(2)!!
        assertEquals("negative_prompt", negDatum.optString("node_path"))
        // seed wraps over SEED_MAX like generateSeedSequence
        val (data2, _) = Submission.buildBatchData(s, seed = Submission.SEED_MAX - 1)
        val seeds2 = data2.optJSONArray(0)!!.optJSONObject(0)!!.optJSONArray("items")!!
        assertEquals(Submission.SEED_MAX - 1, seeds2.optLong(0))
        assertEquals(Submission.SEED_MAX, seeds2.optLong(1))
        assertEquals(0L, seeds2.optLong(2))
    }

    @Test
    fun `held seed keeps one seed and runs the batch count`() {
        val s = GenSettings(prompt = "cat", negativePrompt = "dog", seedRandom = false, seed = 42, imageCount = 4)
        val (data, runs) = Submission.buildBatchData(s, seed = 42)
        assertEquals(4, runs)
        val seeds = data.optJSONArray(0)!!.optJSONObject(0)!!.optJSONArray("items")!!
        assertEquals(1, seeds.length())
        assertEquals(42L, seeds.optLong(0))
    }

    @Test
    fun `enqueue body matches submissionApi shape with destination gallery`() {
        val g = compileGenerateGraph(ctx(model("sd-1")))
        val s = GenSettings(prompt = "cat", negativePrompt = "dog", seedRandom = false, seed = 5, imageCount = 2)
        val body = Submission.buildEnqueueBody(g, s, "mobilev1:test", seed = 5)
        val batch = body.optJSONObject("batch")!!
        assertEquals("gallery", batch.optString("destination"))
        assertEquals("mobilev1:test", batch.optString("idempotency_key"))
        assertEquals(2, batch.optInt("runs"))
        assertNotNull(batch.optJSONObject("graph")!!.optJSONObject("nodes")!!.optJSONObject("model_loader"))
        val (batchId, enqueued, itemIds) = Submission.parseEnqueueResult(
            """{"queue_id":"default","enqueued":2,"requested":2,"batch":{"batch_id":"b-1"},"priority":0,"item_ids":[1,2]}""",
        )
        assertEquals("b-1", batchId); assertEquals(2, enqueued); assertEquals(listOf(1L, 2L), itemIds)
    }

    // ------------------------------------------------------------------ Capabilities

    @Test
    fun `capabilities table parses into family caps like toBaseGenerationConfig`() {
        val body = """
            [{"base":"sd-1","features":{"dimension_grid":8,"max_dimension":4096,"guidance_label":"CFG",
              "scheduler_set":"standard","scheduler_applies_to_graph":true,"negative_prompt":{"visible":true,"usage":"always"},
              "clip_skip_max":12,"supports_seamless":true,"supports_cfg_rescale":true,"sd_vae_override":true,"vae_precision":true},
             "defaults":{"scheduler":"euler_a","steps":30,"cfg_scale":7.0,"width":512,"height":512}}]
        """.trimIndent()
        val caps = parseCapabilities(body)
        assertEquals(1, caps.size)
        val sd = caps[0]
        assertEquals(8, sd.grid); assertEquals(4096, sd.maxDim); assertEquals(512, sd.optimalSide)
        assertEquals("CFG", sd.guidanceLabel); assertEquals("standard", sd.schedulerSet)
        assertEquals(12, sd.clipSkipMax); assertEquals("always", sd.negativeUsage)
        assertEquals("euler_a", sd.defaults.scheduler); assertEquals(7.0, sd.defaults.cfgScale, 1e-9)
        assertEquals("euler_a", sd.coerceScheduler("bogus"))
        assertEquals("ddim", sd.coerceScheduler("ddim"))
    }

    @Test
    fun `flow scheduler sets coerce to euler like coerceSchedulerForGraph`() {
        val flux = fallbackCapsFor("flux")
        assertEquals("flow", flux.schedulerSet)
        assertEquals("heun", flux.coerceScheduler("heun"))
        assertEquals("lcm", flux.coerceScheduler("lcm")) // lcm is valid in the flow set
        assertEquals("euler", flux.coerceScheduler("ddim")) // not in flow set
        val minimax = fallbackCapsFor("minimax-h3-image")
        assertEquals(false, minimax.schedulerApplies)
        assertNull(minimax.coerceScheduler("euler"))
        assertEquals("euler", minimax.defaults.scheduler) // metadata default, never sent to the denoise
    }

    @Test
    fun `guidance label guidance maps flux2 cfg to guidance default`() {
        val flux2 = fallbackCapsFor("flux2")
        assertEquals("Guidance", flux2.guidanceLabel)
        assertEquals(3.5, flux2.defaults.cfgScale, 1e-9)
        assertEquals(20.0, flux2.guidanceMax!!, 1e-9)
    }

    @Test
    fun `minimax canvas grows small requests like getMiniMaxH3ImageCanvasSize`() {
        val (w, h) = minimaxCanvasSize(1024, 1024, 32, 6272)
        assertEquals(2048, w); assertEquals(2048, h)
        val (w2, h2) = minimaxCanvasSize(2048, 2048, 32, 6272)
        assertEquals(2048, w2); assertEquals(2048, h2)
        val (w3, h3) = minimaxCanvasSize(512, 512, 32, 6272)
        assertEquals(2048, w3); assertEquals(2048, h3) // scale = sqrt(4194304 / 262144) = 4
    }

    // ------------------------------------------------------------------ Settings persistence

    @Test
    fun `gen settings round-trip through json`() {
        val s = GenSettings(
            prompt = "a", negativePrompt = "b", width = 768, height = 512, steps = 31, cfgScale = 6.5,
            seed = 1234, seedRandom = false, imageCount = 3, scheduler = "ddim", vaeKey = "vae-1",
            componentKeys = mutableMapOf("t5EncoderModel" to "t5-1"), clipSkip = 2, cfgRescale = 0.5,
            seamlessX = true, vaeFp32 = true,
            loras = mutableListOf(LoraPick("l1", 0.7, lowNoiseWeight = 0.2, target = "high")),
            controlNets = mutableListOf(ControlPick("c1", "img.png", weight = 0.8, begin = 0.1, end = 0.9)),
            refImages = mutableListOf(RefImagePick("ip_adapter", "r.png", modelKey = "ipa", weight = 1.1, method = "style")),
            refiner = RefinerPick("ref-1", start = 0.8),
        )
        val back = GenSettings.fromJSON(s.toJSON())
        assertEquals(s.toJSON().toString(), back.toJSON().toString())
        assertEquals("ddim", back.scheduler)
        assertEquals(2, back.clipSkip)
        assertEquals(0.7, back.loras[0].weight, 1e-9)
        assertEquals(0.2, back.loras[0].lowNoiseWeight!!, 1e-9)
        assertEquals("ipa", back.refImages[0].modelKey)
        assertEquals(0.8, back.refiner!!.start, 1e-9)
    }
}
