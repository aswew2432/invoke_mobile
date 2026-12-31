package com.invoke.mobile.ui.generation

import android.app.Application
import com.invoke.mobile.data.api.InvokeApi
import com.invoke.mobile.data.api.InvokeApiException
import com.invoke.mobile.data.api.ModelInfo
import com.invoke.mobile.util.ServerUrl
import com.invoke.mobile.data.generation.ComponentSlot
import com.invoke.mobile.data.generation.FamilyCaps
import com.invoke.mobile.data.generation.GenBuildException
import com.invoke.mobile.data.generation.GenSettings
import com.invoke.mobile.data.generation.GraphContext
import com.invoke.mobile.data.generation.Submission
import com.invoke.mobile.data.generation.compileGenerateGraph
import com.invoke.mobile.data.generation.componentSlots
import com.invoke.mobile.data.generation.fallbackCapsFor
import com.invoke.mobile.data.generation.referenceImageKinds
import com.invoke.mobile.data.generation.supportsVaePick
import com.invoke.mobile.ui.ToastEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** One slot's candidate models, resolved from the server's library. */
data class ComponentCandidates(
    val vae: List<ModelInfo> = emptyList(),
    val slots: Map<String, List<ModelInfo>> = emptyMap(), // slot key -> candidates
    val loras: List<ModelInfo> = emptyList(),
    val refiners: List<ModelInfo> = emptyList(),
    val ipAdapters: List<ModelInfo> = emptyList(),
    val fluxRedux: List<ModelInfo> = emptyList(),
    val controlAdapters: List<ModelInfo> = emptyList(), // type controlnet (all control kinds except control_lora)
    val controlLoras: List<ModelInfo> = emptyList(), // type control_lora
    val pidDecoders: List<ModelInfo> = emptyList(),
    val gemma2Encoders: List<ModelInfo> = emptyList(),
)

/** Full state of the native Generate screen. */
data class GenerationUiState(
    val models: List<ModelInfo> = emptyList(),
    val selected: ModelInfo? = null,
    val caps: FamilyCaps? = null,
    val settings: GenSettings = GenSettings(),
    val candidates: ComponentCandidates = ComponentCandidates(),
    val kinds: List<String> = emptyList(), // reference-image kinds the family reads
    val slots: List<ComponentSlot> = emptyList(),
    val showVae: Boolean = false,
    val capabilitiesLoading: Boolean = false,
    val submitting: Boolean = false,
    val error: String? = null,
    val activeBatchId: String? = null,
    val progress: Double? = null,
    val progressMessage: String? = null,
    val previewDataUrl: String? = null,
    val resultNames: List<String> = emptyList(),
    val queueCount: Int = 0, // sessions enqueued by the last submit
)

/**
 * Native Generate screen controller: builds the family graph exactly like the 7.0.2 web
 * frontend (see data/generation/GraphFamilies.kt), submits it to the queue the same way
 * (enqueue_batch + acknowledge), tracks live progress from the socket events, and remembers
 * the last settings per family.
 */
class GenerationController(
    private val app: Application,
    private val api: InvokeApi,
    private val serverProvider: () -> ServerUrl?,
    private val emit: (ToastEvent) -> Unit,
) {
    private val store = GenerationStore(app)

    private val capsByBase = HashMap<String, FamilyCaps>()

    private val _state = MutableStateFlow(GenerationUiState())
    val state: StateFlow<GenerationUiState> = _state

    fun server(): ServerUrl? = serverProvider()

    /** Loads the model library + capabilities table from the server. */
    suspend fun refreshLibrary() {
        val server = server() ?: return
        _state.value = _state.value.copy(capabilitiesLoading = true)
        try {
            val caps = withContext(Dispatchers.IO) { api.capabilities(server) }
            synchronized(capsByBase) {
                capsByBase.clear()
                caps.forEach { capsByBase[it.base] = it }
            }
        } catch (_: Exception) {
            // The table is an enhancement; per-family fallbacks from the 7.0.2 defs still apply.
        }
        try {
            val models = withContext(Dispatchers.IO) { api.models(server) }
            _state.value = _state.value.copy(models = models, capabilitiesLoading = false)
            val lastKey = store.lastModelKey()
            val target = models.firstOrNull { it.key == lastKey && isGenerative(it) }
                ?: models.firstOrNull { isGenerative(it) }
            if (target != null && _state.value.selected == null) selectModel(target)
        } catch (e: InvokeApiException) {
            _state.value = _state.value.copy(capabilitiesLoading = false, error = e.message)
        } catch (e: Exception) {
            _state.value = _state.value.copy(capabilitiesLoading = false, error = e.message ?: "refresh failed")
        }
    }

    private fun isGenerative(model: ModelInfo): Boolean =
        (model.type == "main" && model.base != null && model.base in GENERATE_BASES) ||
            model.type == "external_image_generator"

    private fun capsFor(base: String): FamilyCaps = synchronized(capsByBase) {
        capsByBase[base] ?: fallbackCapsFor(base)
    }

    /** Selects a model, loads the family's remembered settings and resolves its component lists. */
    fun selectModel(model: ModelInfo) {
        val current = _state.value
        val base = model.base ?: return
        val caps = capsFor(base)
        // Fresh family: start from the backend's MainModelDefaultSettings (defs folder).
        val saved = store.loadFamily(base) ?: GenSettings(
            width = caps.defaults.width,
            height = caps.defaults.height,
            steps = caps.defaults.steps,
            cfgScale = caps.defaults.cfgScale,
            scheduler = caps.defaults.scheduler,
        )
        val restored = applyCaps(saved, caps, model)
        _state.value = current.copy(
            selected = model,
            caps = caps,
            settings = restored,
            kinds = if (model.type == "external_image_generator") listOf("external_reference_image") else referenceImageKinds(base),
            slots = if (model.type == "external_image_generator") emptyList() else componentSlots(base, model.format == "diffusers"),
            showVae = model.type == "main" && supportsVaePick(base),
            error = null,
            progress = null,
            progressMessage = null,
            previewDataUrl = null,
            resultNames = emptyList(),
        )
        resolveCandidates(model)
        model.key?.let { store.setLastModelKey(it); store.setFamilyModel(base, it) }
    }

    /** Clamps a restored family config to the family's real limits. */
    private fun applyCaps(s: GenSettings, caps: FamilyCaps, model: ModelInfo): GenSettings {
        s.width = caps.clampDimension(s.width)
        s.height = caps.clampDimension(s.height)
        if (s.steps < 1) s.steps = caps.defaults.steps
        if (s.imageCount < 1) s.imageCount = 1
        if (s.clipSkip < 0) s.clipSkip = 0
        caps.clipSkipMax?.let { if (s.clipSkip > it) s.clipSkip = it }
        if (s.scheduler != null && caps.coerceScheduler(s.scheduler) == null) s.scheduler = caps.defaults.scheduler
        if (s.cfgScale < caps.guidanceMin) s.cfgScale = caps.defaults.cfgScale
        caps.guidanceMax?.let { if (s.cfgScale > it) s.cfgScale = it }
        if (!caps.negativeVisible || caps.negativeUsage == "never") s.negativeEnabled = false
        if (model.type == "main" && model.base != "sdxl") s.refiner = null
        // Stale component picks for other families are dropped (the frontend filters stale picks too).
        val validSlots = componentSlots(model.base ?: "", model.format == "diffusers").map { it.key }.toSet()
        s.componentKeys.keys.retainAll(validSlots)
        val validKinds = if (model.type == "external_image_generator") {
            setOf("external_reference_image")
        } else referenceImageKinds(model.base ?: "").toSet()
        s.refImages.removeAll { it.kind !in validKinds }
        return s
    }

    /** Resolves VAE / component / LoRA / refiner / adapter candidates for the selected model. */
    private fun resolveCandidates(model: ModelInfo) {
        val base = model.base ?: return
        val models = _state.value.models
        if (model.type == "external_image_generator") {
            _state.value = _state.value.copy(candidates = ComponentCandidates())
            return
        }
        val isSdFamily = base in listOf("sd-1", "sd-2", "sdxl")
        val vae = models.filter {
            it.type == "vae" && it.base != null && (it.base == base || (isSdFamily && it.base in listOf("sd-1", "sd-2", "sdxl")))
        }
        val slots = mutableMapOf<String, List<ModelInfo>>()
        for (slot in componentSlots(base, model.format == "diffusers")) {
            val types = when (slot.key) {
                "flux2EncoderModel" -> listOf("mistral_encoder", "qwen3_encoder")
                else -> listOf(slot.modelType)
            }
            slots[slot.key] = models.filter { it.type in types && it.base == base }
        }
        val loras = models.filter { it.type == "lora" && it.base == base }
        val refiners = if (base == "sdxl") models.filter { it.type == "main" && it.base == "sdxl-refiner" } else emptyList()
        val ipAdapters = models.filter { it.type == "ip_adapter" && it.base == base }
        val redux = if (base == "flux") models.filter { it.type == "flux_redux" && it.base == base } else emptyList()
        val controlAdapters = models.filter { it.type == "controlnet" && it.base == base }
        val controlLoras = models.filter { it.type == "control_lora" && it.base == base }
        val pidDecoders = models.filter { it.type == "pid_decoder" && it.base == base }
        val gemma2Encoders = models.filter { it.type == "gemma2_encoder" && it.base == base }
        _state.value = _state.value.copy(
            candidates = ComponentCandidates(vae, slots, loras, refiners, ipAdapters, redux, controlAdapters, controlLoras, pidDecoders, gemma2Encoders)
        )
    }

    fun updateSettings(block: (GenSettings) -> Unit) {
        val s = _state.value.settings
        block(s)
        persist()
        _state.value = _state.value.copy(settings = s)
    }

    private fun persist() {
        val base = _state.value.selected?.base ?: return
        store.saveFamily(base, _state.value.settings)
    }

    // --- Reference images from phone or Gallery -----------------------------------------------

    private val maxRefs: Int get() = _state.value.caps?.maxReferenceImages ?: 5

    /** Stores an uploaded/selected image as a family reference (or a ControlNet control image). */
    fun addReferenceImage(imageName: String, kind: String, controlModelKey: String? = null, isControl: Boolean = false) {
        updateSettings {
            if (isControl) {
                it.controlNets.add(
                    com.invoke.mobile.data.generation.ControlPick(
                        modelKey = controlModelKey ?: "",
                        imageName = imageName,
                        kind = pendingControlKind,
                        mode = if (pendingControlKind == "controlnet") pendingControlMode else null,
                    )
                )
            } else {
                if (it.refImages.size >= maxRefs) {
                    emit(ToastEvent.Text("This model allows at most $maxRefs reference images"))
                    return@updateSettings
                }
                val ref = com.invoke.mobile.data.generation.RefImagePick(kind = kind, imageName = imageName)
                // Default the adapter pick to the first candidate so the image is actually usable.
                when (kind) {
                    "ip_adapter" -> {
                        val first = _state.value.candidates.ipAdapters.firstOrNull()?.key
                        if (first != null) ref.modelKey = first
                    }
                    "flux_redux" -> {
                        val first = _state.value.candidates.fluxRedux.firstOrNull()?.key
                        if (first != null) ref.modelKey = first
                    }
                }
                it.refImages.add(ref)
            }
        }
    }

    /** The control adapter kind the next uploaded control image gets (chosen in the ControlNet section). */
    var pendingControlKind: String = "controlnet"

    /** The control_mode the next controlnet-kind control image gets (SD families only). */
    var pendingControlMode: String = "balanced"

    fun removeReference(index: Int) = updateSettings { it.refImages.removeAt(index) }

    fun removeControl(index: Int) = updateSettings { it.controlNets.removeAt(index) }


    // --- Invoke ---------------------------------------------------------------------------------

    /** Builds the family graph, submits the batch, acknowledges it. Server errors shown in full. */
    suspend fun invoke() {
        val server = server() ?: run { _state.value = _state.value.copy(error = "No server"); return }
        val current = _state.value
        val model = current.selected ?: run { _state.value = current.copy(error = "No model selected"); return }
        if (current.submitting) return
        _state.value = current.copy(submitting = true, error = null)
        try {
            val ctx = buildContext(model, current)
            val graph = withContext(Dispatchers.IO) { compileGenerateGraph(ctx) }
            val seed = Submission.resolveSeed(ctx.s)
            val key = Submission.newIdempotencyKey()
            val body = Submission.buildEnqueueBody(graph, ctx.s, key, seed)
            val (batchId, enqueued, _) = withContext(Dispatchers.IO) { api.enqueueBatch(server, body) }
            withContext(Dispatchers.IO) { api.acknowledgeBatch(server, key) }
            _state.value = _state.value.copy(
                submitting = false,
                activeBatchId = batchId.ifBlank { null },
                queueCount = enqueued,
                progress = 0.0,
                progressMessage = null,
                previewDataUrl = null,
                resultNames = emptyList(),
                error = null,
            )
        } catch (e: GenBuildException) {
            _state.value = _state.value.copy(submitting = false, error = e.message)
        } catch (e: InvokeApiException) {
            _state.value = _state.value.copy(submitting = false, error = e.message)
        } catch (e: Exception) {
            _state.value = _state.value.copy(submitting = false, error = e.message ?: e.javaClass.simpleName)
        }
    }

    /** Cancels the whole active batch (PUT cancel_by_batch_ids), like the web queue Cancel. */
    suspend fun cancel() {
        val server = server() ?: return
        val batchId = _state.value.activeBatchId ?: return
        try {
            withContext(Dispatchers.IO) { api.cancelByBatchIds(server, batchId) }
            _state.value = _state.value.copy(progress = null, progressMessage = null, previewDataUrl = null, activeBatchId = null)
            emit(ToastEvent.Text("Generation canceled"))
        } catch (e: Exception) {
            emit(ToastEvent.Text(e.message ?: "Cancel failed"))
        }
    }

    /** Assembles the GraphContext from the current picks, mirroring the frontend's filters. */
    private fun buildContext(model: ModelInfo, current: GenerationUiState): GraphContext {
        val base = model.base ?: ""
        val s = current.settings
        val raw = model.raw ?: JSONObject()
            .put("key", model.key ?: "").put("name", model.name)
            .put("base", base).put("type", model.type ?: "main")
        val vaeRec = s.vaeKey?.let { key -> current.candidates.vae.firstOrNull { it.key == key }?.let { it.raw } }
        val componentRecords = mutableMapOf<String, JSONObject>()
        for ((slotKey, record) in s.componentKeys) {
            if (record == null) continue
            val candidate = current.candidates.slots[slotKey]?.firstOrNull { it.key == record }?.raw
            if (candidate != null) componentRecords[slotKey] = candidate
        }
        // IP-adapter / redux adapter picks resolve from the library too.
        for (ref in s.refImages) {
            val modelKey = ref.modelKey ?: continue
            val pool = when (ref.kind) {
                "ip_adapter" -> current.candidates.ipAdapters
                "flux_redux" -> current.candidates.fluxRedux
                else -> emptyList()
            }
            pool.firstOrNull { it.key == modelKey }?.let { m ->
                m.raw?.let { rec -> componentRecords["__ip_adapter_${m.key}"] = rec }
            }
        }
        val loraRecords = HashMap<String, JSONObject>()
        for (pick in s.loras) {
            current.candidates.loras.firstOrNull { it.key == pick.key }?.let { m ->
                m.key?.let { k -> m.raw?.let { rec -> loraRecords[k] = rec } }
            }
        }
        val refinerRecord = s.refiner?.let { r -> current.candidates.refiners.firstOrNull { it.key == r.modelKey }?.raw }
        val controlRecords = HashMap<String, JSONObject>()
        for (pick in s.controlNets) {
            if (pick.modelKey.isBlank()) continue
            val pool = if (pick.kind == "control_lora") current.candidates.controlLoras else current.candidates.controlAdapters
            pool.firstOrNull { it.key == pick.modelKey }?.let { m ->
                m.key?.let { k -> m.raw?.let { rec -> controlRecords[k] = rec } }
            }
        }
        val pidDecoderRecord = s.pidDecoderKey?.let { k -> current.candidates.pidDecoders.firstOrNull { it.key == k }?.raw }
        val gemma2Record = s.gemma2Key?.let { k -> current.candidates.gemma2Encoders.firstOrNull { it.key == k }?.raw }
        return GraphContext(
            s = s,
            model = raw,
            caps = current.caps ?: capsFor(base),
            vae = vaeRec,
            componentRecords = componentRecords,
            loraRecords = loraRecords,
            refinerRecord = refinerRecord,
            controlRecords = controlRecords,
            pidDecoderRecord = pidDecoderRecord,
            gemma2Record = gemma2Record,
        )
    }

    // --- Live events (wired from the ViewModel's QueueEventListener) ----------------------------

    fun onGenerationProgress(batchId: String?, itemId: String?, message: String?, percentage: Double?, preview: String?) {
        val current = _state.value
        if (current.activeBatchId != null && batchId != null && batchId != current.activeBatchId) return
        _state.value = current.copy(
            progress = percentage ?: current.progress,
            progressMessage = message ?: current.progressMessage,
            previewDataUrl = preview ?: current.previewDataUrl,
        )
    }

    fun onGenerationImage(batchId: String?, itemId: String?, imageName: String) {
        val current = _state.value
        if (current.activeBatchId != null && batchId != null && batchId != current.activeBatchId) return
        _state.value = current.copy(resultNames = current.resultNames + imageName)
    }

    fun onQueueItemFinished(batchId: String?, failed: Boolean, errorMessage: String?) {
        val current = _state.value
        if (current.activeBatchId != null && batchId != null && batchId != current.activeBatchId) return
        if (failed) {
            _state.value = current.copy(error = errorMessage ?: current.error, progress = null, previewDataUrl = null, activeBatchId = null)
        } else if (current.resultNames.isNotEmpty()) {
            _state.value = current.copy(progress = 1.0, activeBatchId = null)
        }
    }

    companion object {
        /** GRAPH_BUILDERS keys (graph.ts:2575) — the families the Generate tab can run. */
        val GENERATE_BASES = setOf(
            "sd-1", "sd-2", "sdxl", "sd-3", "flux", "flux2", "flux3", "cogview4", "ernie-image",
            "qwen-image", "qwen-image-2-1", "z-image", "ideogram-4", "krea-2", "anima", "moss-image",
            "minimax-h3-image", "wan",
        )
    }
}
