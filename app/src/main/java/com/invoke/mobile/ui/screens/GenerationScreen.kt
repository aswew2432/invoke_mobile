package com.invoke.mobile.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import org.json.JSONObject
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.invoke.mobile.R
import com.invoke.mobile.data.api.ModelInfo
import com.invoke.mobile.ui.InvokeViewModel
import com.invoke.mobile.ui.components.MediaThumb
import com.invoke.mobile.ui.generation.GenerationUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The native Generate screen: real InvokeAI generation through the same graph builders and
 * queue submission the web frontend uses (see data/generation/GraphFamilies.kt). No WebView,
 * no placeholders — every value here reaches the server's queue.
 */
@Composable
fun GenerationScreen(viewModel: InvokeViewModel) {
    val state by viewModel.generation.state.collectAsState()
    val controller = viewModel.generation
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { controller.refreshLibrary() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(stringResource(R.string.nav_generate), style = MaterialTheme.typography.titleLarge)
        ModelPicker(state, onPick = { controller.selectModel(it) })
        if (state.selected == null && !state.capabilitiesLoading) {
            Text(stringResource(R.string.gen_no_models), style = MaterialTheme.typography.bodyMedium)
        }
        if (state.capabilitiesLoading) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.gen_loading_models), style = MaterialTheme.typography.bodySmall)
            }
        }

        val caps = state.caps
        val sel = state.selected
        if (sel != null && caps != null) {
            PromptFields(state, caps, controller)

            PickerField(
                label = stringResource(R.string.gen_scheduler),
                value = state.settings.scheduler ?: caps.defaults.scheduler,
                options = caps.schedulerOptions().map { (label, value) -> value to label },
                enabled = caps.schedulerApplies,
            ) { pick -> controller.updateSettings { it.scheduler = pick } }

            if (state.showVae) {
                PickerField(
                    label = stringResource(R.string.gen_vae),
                    value = state.settings.vaeKey ?: "",
                    options = listOf("" to stringResource(R.string.gen_vae_default)) +
                        state.candidates.vae.mapNotNull { m -> m.key?.let { it to m.name } },
                ) { pick -> controller.updateSettings { it.vaeKey = pick.ifBlank { null } } }
            }

            state.slots.forEach { slot ->
                val options = state.candidates.slots[slot.key].orEmpty()
                val chosen = state.settings.componentKeys[slot.key]
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (slot.required) stringResource(R.string.gen_required_component, slot.label) else slot.label,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Spacer(Modifier.width(4.dp))
                    PickerField(
                        label = slot.label,
                        value = chosen ?: "",
                        options = listOf("" to stringResource(R.string.gen_none)) + options.mapNotNull { m -> m.key?.let { it to m.name } },
                    ) { pick -> controller.updateSettings { it.componentKeys[slot.key] = pick.ifBlank { null } } }
                }
                if (slot.required && chosen == null && options.isEmpty()) {
                    Text(
                        stringResource(R.string.gen_missing_component, slot.labelForError),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            DimensionSection(state, caps, controller)
            SamplingSection(state, caps, controller)
            AdvancedToggles(state, caps, controller)
            LoraSection(state, controller)
            ReferenceSection(viewModel, state, controller)
            if (caps.controlKinds.isNotEmpty()) {
                ControlNetSection(viewModel, state, caps, controller)
            }
            if (com.invoke.mobile.data.generation.pidDecodeNodeType(sel.base ?: "") != null) {
                PidSection(state, controller)
            }
            FamilyExtrasSection(state, caps, controller)
            if (sel.base == "sdxl") {
                RefinerSection(state, controller)
            }
        }

        ProgressSection(state, controller, scope)
        ResultsSection(state, viewModel)

        // The result lands in the server Gallery automatically (destination: "gallery").
        if (state.resultNames.isNotEmpty()) {
            Text(stringResource(R.string.gen_saved_gallery), style = MaterialTheme.typography.bodySmall)
        }

        ErrorSection(state)

        Button(
            onClick = { scope.launch { controller.invoke() } },
            enabled = state.selected != null && !state.submitting,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            colors = ButtonDefaults.buttonColors(),
        ) {
            if (state.submitting) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.gen_invoking))
            } else {
                Text(stringResource(R.string.gen_invoke), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun ModelPicker(state: GenerationUiState, onPick: (ModelInfo) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val selected = state.selected
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(
                selected?.let { "${it.name}  ·  ${it.base ?: it.type ?: ""}" } ?: stringResource(R.string.gen_pick_model),
                modifier = Modifier.weight(1f),
            )
        }
        // The M3 DropdownMenu scrolls its own content; a nested verticalScroll here crashes
        // with infinite-height constraints (the model picker crash).
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 420.dp)) {
            state.models.forEach { model ->
                DropdownMenuItem(
                    text = { Text("${model.name}  ·  ${model.base ?: model.type ?: ""}") },
                    onClick = { onPick(model); open = false },
                )
            }
        }
    }
}

@Composable
private fun PromptFields(state: GenerationUiState, caps: com.invoke.mobile.data.generation.FamilyCaps, controller: com.invoke.mobile.ui.generation.GenerationController) {
    OutlinedTextField(
        value = state.settings.prompt,
        onValueChange = { v -> controller.updateSettings { it.prompt = v } },
        label = { Text(stringResource(R.string.gen_prompt)) },
        modifier = Modifier.fillMaxWidth(),
        minLines = 3,
    )
    if (caps.negativeVisible) {
        OutlinedTextField(
            value = state.settings.negativePrompt,
            onValueChange = { v -> controller.updateSettings { it.negativePrompt = v; it.negativeEnabled = true } },
            label = { Text(stringResource(R.string.gen_negative)) },
            supportingText = {
                Text(
                    when (caps.negativeUsage) {
                        "cfg-gated" -> stringResource(R.string.gen_negative_cfg_gated)
                        "never" -> stringResource(R.string.gen_negative_unused)
                        else -> ""
                    },
                    style = MaterialTheme.typography.labelSmall,
                )
            },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
        )
    }
}

/** One dropdown field backed by a DropdownMenu (scrollable for long model lists). */
@Composable
private fun PickerField(
    label: String,
    value: String,
    options: List<Pair<String, String>>, // (id, display)
    enabled: Boolean = true,
    onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val display = options.firstOrNull { it.first == value }?.second ?: value
    Column {
        Box {
            OutlinedButton(onClick = { if (enabled) open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text("$label:  ${display.ifBlank { stringResource(R.string.gen_none) }}", modifier = Modifier.weight(1f))
            }
            // Same rule as ModelPicker: no nested verticalScroll inside a DropdownMenu.
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 380.dp)) {
                options.forEach { (id, text) ->
                    DropdownMenuItem(text = { Text(text) }, onClick = { onPick(id); open = false })
                }
            }
        }
    }
}

@Composable
private fun DimensionSection(
    state: GenerationUiState,
    caps: com.invoke.mobile.data.generation.FamilyCaps,
    controller: com.invoke.mobile.ui.generation.GenerationController,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.gen_dimensions), style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberStepper(
                label = stringResource(R.string.gen_width),
                value = state.settings.width,
                onUp = { controller.updateSettings { it.width = caps.clampDimension(it.width + caps.grid) } },
                onDown = { controller.updateSettings { it.width = caps.clampDimension(it.width - caps.grid) } },
            )
            NumberStepper(
                label = stringResource(R.string.gen_height),
                value = state.settings.height,
                onUp = { controller.updateSettings { it.height = caps.clampDimension(it.height + caps.grid) } },
                onDown = { controller.updateSettings { it.height = caps.clampDimension(it.height - caps.grid) } },
            )
        }
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AspectChip("1:1", caps, state, controller, 1.0)
            AspectChip("3:2", caps, state, controller, 1.5)
            AspectChip("2:3", caps, state, controller, 2.0 / 3.0)
            AspectChip("16:9", caps, state, controller, 16.0 / 9.0)
            AspectChip("9:16", caps, state, controller, 9.0 / 16.0)
            AspectChip("4:5", caps, state, controller, 4.0 / 5.0)
            AspectChip("5:4", caps, state, controller, 1.25)
        }
    }
}

@Composable
private fun AspectChip(
    label: String,
    caps: com.invoke.mobile.data.generation.FamilyCaps,
    state: GenerationUiState,
    controller: com.invoke.mobile.ui.generation.GenerationController,
    ratio: Double,
) {
    val side = caps.optimalSide.toDouble()
    val w = caps.clampDimension(Math.round(side * kotlin.math.sqrt(ratio)).toInt())
    val h = caps.clampDimension(Math.round(side / kotlin.math.sqrt(ratio)).toInt())
    val selected = state.settings.width == w && state.settings.height == h
    FilterChip(
        selected = selected,
        onClick = { controller.updateSettings { it.width = w; it.height = h } },
        label = { Text(label) },
    )
}

@Composable
private fun NumberStepper(label: String, value: Int, onUp: () -> Unit, onDown: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$label $value", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 2.dp))
        IconButton(onClick = onDown) { Text("−") }
        IconButton(onClick = onUp) { Text("+") }
    }
}

@Composable
private fun SamplingSection(
    state: GenerationUiState,
    caps: com.invoke.mobile.data.generation.FamilyCaps,
    controller: com.invoke.mobile.ui.generation.GenerationController,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val cfgLabel = if (caps.guidanceLabel == "Guidance") stringResource(R.string.gen_guidance) else stringResource(R.string.gen_cfg)
        Text(stringResource(R.string.gen_sampling), style = MaterialTheme.typography.titleSmall)
        Text("${stringResource(R.string.gen_steps)}: ${state.settings.steps}", style = MaterialTheme.typography.bodySmall)
        Slider(
            value = state.settings.steps.toFloat(),
            onValueChange = { v -> controller.updateSettings { it.steps = v.toInt().coerceIn(1, 150) } },
            valueRange = 1f..150f,
        )
        Text("$cfgLabel: ${state.settings.cfgScale}", style = MaterialTheme.typography.bodySmall)
        Slider(
            value = state.settings.cfgScale.toFloat(),
            onValueChange = { v ->
                controller.updateSettings {
                    var d = v.toDouble()
                    caps.guidanceMax?.let { max -> if (d > max) d = max }
                    if (d < caps.guidanceMin) d = caps.guidanceMin
                    it.cfgScale = d
                }
            },
            valueRange = caps.guidanceMin.toFloat()..(caps.guidanceMax?.toFloat() ?: 30f),
        )
        if (caps.cfgRescale) {
            Text("${stringResource(R.string.gen_cfg_rescale)}: ${state.settings.cfgRescale}", style = MaterialTheme.typography.bodySmall)
            Slider(
                value = state.settings.cfgRescale.toFloat(),
                onValueChange = { v -> controller.updateSettings { it.cfgRescale = v.toDouble() } },
                valueRange = 0f..1f,
            )
        }
        if (caps.clipSkipMax != null && state.selected?.base != "sdxl") {
            Text("${stringResource(R.string.gen_clip_skip)}: ${state.settings.clipSkip}", style = MaterialTheme.typography.bodySmall)
            Slider(
                value = state.settings.clipSkip.toFloat(),
                onValueChange = { v -> controller.updateSettings { it.clipSkip = v.toInt().coerceIn(0, caps.clipSkipMax ?: 12) } },
                valueRange = 0f..(caps.clipSkipMax ?: 12).toFloat(),
                steps = ((caps.clipSkipMax ?: 12) - 1).coerceAtLeast(0),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = if (state.settings.seedRandom) "" else state.settings.seed.toString(),
                onValueChange = { v -> controller.updateSettings { it.seed = v.toLongOrNull()?.coerceIn(0, 4294967295L) ?: 0L; it.seedRandom = v.isBlank() } },
                label = { Text(stringResource(R.string.gen_seed)) },
                enabled = !state.settings.seedRandom,
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = { controller.updateSettings { it.seedRandom = !it.seedRandom } }) {
                    Icon(
                        Icons.Filled.Casino,
                        contentDescription = stringResource(R.string.gen_seed_random),
                        tint = if (state.settings.seedRandom) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Column {
                Text(stringResource(R.string.gen_images), style = MaterialTheme.typography.bodySmall)
                NumberStepper(
                    label = "",
                    value = state.settings.imageCount,
                    onUp = { controller.updateSettings { it.imageCount = (it.imageCount + 1).coerceAtMost(10) } },
                    onDown = { controller.updateSettings { it.imageCount = (it.imageCount - 1).coerceAtLeast(1) } },
                )
            }
        }
    }
}

@Composable
private fun AdvancedToggles(
    state: GenerationUiState,
    caps: com.invoke.mobile.data.generation.FamilyCaps,
    controller: com.invoke.mobile.ui.generation.GenerationController,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.gen_advanced), style = MaterialTheme.typography.titleSmall)
        if (caps.seamless) {
            ToggleRow(stringResource(R.string.gen_seamless_x), state.settings.seamlessX) { v -> controller.updateSettings { it.seamlessX = v } }
            ToggleRow(stringResource(R.string.gen_seamless_y), state.settings.seamlessY) { v -> controller.updateSettings { it.seamlessY = v } }
        }
        if (caps.vaePrecision) {
            ToggleRow(stringResource(R.string.gen_fp32), state.settings.vaeFp32) { v -> controller.updateSettings { it.vaeFp32 = v } }
        }
        ToggleRow(stringResource(R.string.gen_cpu_noise), state.settings.useCpuNoise) { v -> controller.updateSettings { it.useCpuNoise = v } }
        ToggleRow(stringResource(R.string.gen_nsfw), state.settings.nsfwChecker) { v -> controller.updateSettings { it.nsfwChecker = v } }
        ToggleRow(stringResource(R.string.gen_watermark), state.settings.watermark) { v -> controller.updateSettings { it.watermark = v } }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(8.dp))
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun LoraSection(state: GenerationUiState, controller: com.invoke.mobile.ui.generation.GenerationController) {
    val loras = state.candidates.loras
    if (loras.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.gen_loras), style = MaterialTheme.typography.titleSmall)
        loras.forEach { lora ->
            val key = lora.key ?: return@forEach
            val pick = state.settings.loras.firstOrNull { it.key == key }
            val active = pick != null
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = active,
                    onClick = {
                        controller.updateSettings {
                            if (active) it.loras.removeAll { l -> l.key == key } else it.loras.add(com.invoke.mobile.data.generation.LoraPick(key = key, weight = 0.8))
                        }
                    },
                    label = { Text(lora.name, modifier = Modifier.width(180.dp)) },
                )
                if (active) {
                    Text(
                        stringResource(R.string.gen_weight_value, pick!!.weight),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                    Slider(
                        value = pick!!.weight.toFloat(),
                        onValueChange = { v ->
                            controller.updateSettings { s ->
                                val idx = s.loras.indexOfFirst { l -> l.key == key }
                                if (idx >= 0) s.loras[idx] = s.loras[idx].copy(weight = v.toDouble())
                            }
                        },
                        valueRange = -1f..2f,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReferenceSection(
    viewModel: InvokeViewModel,
    state: GenerationUiState,
    controller: com.invoke.mobile.ui.generation.GenerationController,
) {
    if (state.kinds.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.gen_references), style = MaterialTheme.typography.titleSmall)
        var pickingKind by remember { mutableStateOf<String?>(null) }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            val kind = pickingKind
            pickingKind = null
            if (uri != null && kind != null) {
                viewModel.uploadGenerationReference(listOf(uri), kind, isControl = false, controlModelKey = null)
            }
        }
        state.kinds.forEach { kind ->
            AssistChip(
                onClick = {
                    pickingKind = kind
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                label = { Text(stringResource(R.string.gen_add_reference, kindLabel(kind))) },
            )
        }
        state.settings.refImages.forEachIndexed { index, ref ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MediaThumb(
                    url = thumbUrl(viewModel, ref.imageName),
                    client = viewModel.apiClient,
                    isVideo = false,
                    contentDescription = ref.imageName,
                    modifier = Modifier.size(56.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(kindLabel(ref.kind), style = MaterialTheme.typography.labelSmall)
                    when (ref.kind) {
                        "ip_adapter" -> {
                            val options = state.candidates.ipAdapters.mapNotNull { m -> m.key?.let { it to m.name } }
                            if (options.isNotEmpty()) {
                                PickerField(
                                    label = stringResource(R.string.gen_adapter),
                                    value = ref.modelKey ?: "",
                                    options = options,
                                ) { pick -> controller.updateSettings { s -> s.refImages[index].modelKey = pick } }
                            }
                            Text("${stringResource(R.string.gen_weight)}: ${ref.weight}", style = MaterialTheme.typography.labelSmall)
                            Slider(
                                value = ref.weight.toFloat(),
                                onValueChange = { v -> controller.updateSettings { s -> s.refImages[index] = s.refImages[index].copy(weight = v.toDouble()) } },
                                valueRange = 0f..2f,
                            )
                        }
                        "flux_redux" -> {
                            val options = state.candidates.fluxRedux.mapNotNull { m -> m.key?.let { it to m.name } }
                            if (options.isNotEmpty()) {
                                PickerField(
                                    label = stringResource(R.string.gen_adapter),
                                    value = ref.modelKey ?: "",
                                    options = options,
                                ) { pick -> controller.updateSettings { s -> s.refImages[index].modelKey = pick } }
                            }
                            val influences = listOf("lowest", "low", "medium", "high", "highest")
                            PickerField(
                                label = stringResource(R.string.gen_influence),
                                value = ref.method ?: "medium",
                                options = influences.map { it to it },
                            ) { pick -> controller.updateSettings { s -> s.refImages[index] = s.refImages[index].copy(method = pick) } }
                        }
                    }
                }
                IconButton(onClick = { controller.removeReference(index) }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.gen_remove))
                }
            }
        }
    }
}

@Composable
private fun kindLabel(kind: String): String = when (kind) {
    "ip_adapter" -> "IP-Adapter"
    "flux_redux" -> "FLUX Redux"
    "flux_kontext_reference_image" -> "Kontext"
    "flux2_reference_image" -> "FLUX.2 edit"
    "qwen_image_reference_image" -> "Qwen-Image edit"
    "qwen_image_2_1_reference_image" -> "Qwen 2.1 edit"
    "krea2_edit_reference_image" -> "Krea-2 edit"
    "krea2_reference_image" -> "Krea-2 style"
    "minimax_h3_image_reference_image" -> "MiniMax edit"
    "external_reference_image" -> "Provider input"
    else -> kind
}

@Composable
private fun ControlNetSection(
    viewModel: InvokeViewModel,
    state: GenerationUiState,
    caps: com.invoke.mobile.data.generation.FamilyCaps,
    controller: com.invoke.mobile.ui.generation.GenerationController,
) {
    val kinds = caps.controlKinds
    if (kinds.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.gen_controlnet), style = MaterialTheme.typography.titleSmall)
        var picking by remember { mutableStateOf(false) }
        var chosenModel by remember(state.selected?.key) { mutableStateOf<String?>(null) }
        var kindIndex by remember(state.selected?.key) { mutableStateOf(0) }
        val kind = kinds[kindIndex.coerceIn(0, kinds.lastIndex)]
        // addControlLayers kind → model type: only control_lora has its own model type.
        val pool = if (kind == "control_lora") state.candidates.controlLoras else state.candidates.controlAdapters
        if (pool.isEmpty() && state.selected != null) return@Column
        controller.pendingControlKind = kind
        PickerField(
            label = stringResource(R.string.gen_control_kind),
            value = kind,
            options = kinds.map { it to controlKindLabel(it) },
        ) { pick -> kindIndex = kinds.indexOf(pick).coerceAtLeast(0) }
        if (kind == "controlnet") {
            PickerField(
                label = stringResource(R.string.gen_control_mode),
                value = "balanced",
                options = listOf("balanced" to "balanced", "more_prompt" to "more prompt", "more_adaptive" to "more adaptive"),
            ) { pick ->
                // The mode applies to control layers added from now on.
                controller.pendingControlMode = pick
            }
        }
        PickerField(
            label = stringResource(R.string.gen_controlnet_model),
            value = chosenModel ?: "",
            options = pool.mapNotNull { m -> m.key?.let { it to m.name } },
        ) { pick -> chosenModel = pick }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            picking = false
            if (uri != null) {
                viewModel.uploadGenerationReference(listOf(uri), kind, isControl = true, controlModelKey = chosenModel)
            }
        }
        OutlinedButton(onClick = {
            if (chosenModel != null) {
                picking = true
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        }) { Text(stringResource(R.string.gen_add_control_image)) }
        state.settings.controlNets.forEachIndexed { index, control ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MediaThumb(
                    url = thumbUrl(viewModel, control.imageName),
                    client = viewModel.apiClient,
                    isVideo = false,
                    contentDescription = control.imageName,
                    modifier = Modifier.size(56.dp),
                )
                Column(Modifier.weight(1f)) {
                    val models = if (control.kind == "control_lora") state.candidates.controlLoras else state.candidates.controlAdapters
                    val name = models.firstOrNull { it.key == control.modelKey }?.name ?: control.modelKey
                    Text(controlKindLabel(control.kind), style = MaterialTheme.typography.labelSmall)
                    Text(name, style = MaterialTheme.typography.labelSmall)
                    Text("${stringResource(R.string.gen_weight)}: ${control.weight}", style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = control.weight.toFloat(),
                        onValueChange = { v -> controller.updateSettings { s -> s.controlNets[index] = s.controlNets[index].copy(weight = v.toDouble()) } },
                        valueRange = 0f..2f,
                    )
                }
                IconButton(onClick = { controller.removeControl(index) }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.gen_remove))
                }
            }
        }
    }
}

private fun controlKindLabel(kind: String): String = when (kind) {
    "controlnet" -> "ControlNet"
    "t2i_adapter" -> "T2I Adapter"
    "control_lora" -> "Control LoRA"
    "z_image_control" -> "Z-Image Control"
    "anima_lllite" -> "ControlNet-LLLite"
    "qwen_image_control" -> "Qwen-Image Control"
    "flux2_control" -> "FLUX.2 Control"
    else -> kind
}

/** pidGraph.ts PiD decode: replaces the VAE decode with a caption-conditioned 4x decode. */
@Composable
private fun PidSection(
    state: GenerationUiState,
    controller: com.invoke.mobile.ui.generation.GenerationController,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.gen_pid), style = MaterialTheme.typography.titleSmall)
        PickerField(
            label = stringResource(R.string.gen_pid_mode),
            value = state.settings.pidMode,
            options = listOf(
                "off" to stringResource(R.string.gen_pid_off),
                "native" to stringResource(R.string.gen_pid_native),
                "fit" to stringResource(R.string.gen_pid_fit),
            ),
        ) { pick -> controller.updateSettings { it.pidMode = pick } }
        if (state.settings.pidMode != "off") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.gen_pid_steps, state.settings.pidSteps), style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = state.settings.pidSteps.toFloat(),
                    onValueChange = { v -> controller.updateSettings { it.pidSteps = v.toInt().coerceIn(1, 16) } },
                    valueRange = 1f..16f,
                    steps = 14,
                )
            }
            val decoders = state.candidates.pidDecoders
            if (decoders.isEmpty()) {
                Text(stringResource(R.string.gen_missing_component, "PiD Decoder"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.gen_missing_component, "Gemma-2 Encoder"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            } else {
                PickerField(
                    label = stringResource(R.string.gen_pid_decoder),
                    value = state.settings.pidDecoderKey ?: "",
                    options = listOf("" to stringResource(R.string.gen_none)) + decoders.mapNotNull { m -> m.key?.let { it to m.name } },
                ) { pick -> controller.updateSettings { it.pidDecoderKey = pick.ifBlank { null } } }
                PickerField(
                    label = stringResource(R.string.gen_gemma2),
                    value = state.settings.gemma2Key ?: "",
                    options = listOf("" to stringResource(R.string.gen_none)) + state.candidates.gemma2Encoders.mapNotNull { m -> m.key?.let { it to m.name } },
                ) { pick -> controller.updateSettings { it.gemma2Key = pick.ifBlank { null } } }
            }
        }
    }
}

/** Family-specific denoise settings (Krea-2 rebalance/seed variance, Z-Image seed variance/shift). */
@Composable
private fun FamilyExtrasSection(
    state: GenerationUiState,
    caps: com.invoke.mobile.data.generation.FamilyCaps,
    controller: com.invoke.mobile.ui.generation.GenerationController,
) {
    val base = state.selected?.base ?: return
    val isKrea2 = base == "krea-2"
    val isZImage = base == "z-image"
    if (!isKrea2 && !isZImage) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.gen_family_extras), style = MaterialTheme.typography.titleSmall)
        if (isKrea2) {
            ToggleRow(stringResource(R.string.gen_rebalance), state.settings.extras.optBoolean("krea2RebalanceEnabled", false)) { v ->
                controller.updateSettings { it.extras.put("krea2RebalanceEnabled", v) }
            }
            if (state.settings.extras.optBoolean("krea2RebalanceEnabled", false)) {
                SliderRow(stringResource(R.string.gen_rebalance_multiplier), state.settings.extras.optDouble("krea2RebalanceMultiplier", 1.0).toFloat(), 0f..2f) { v ->
                    controller.updateSettings { it.extras.put("krea2RebalanceMultiplier", v.toDouble()) }
                }
            }
            ToggleRow(stringResource(R.string.gen_seed_variance), state.settings.extras.optBoolean("krea2SeedVarianceEnabled", false)) { v ->
                controller.updateSettings { it.extras.put("krea2SeedVarianceEnabled", v) }
            }
            if (state.settings.extras.optBoolean("krea2SeedVarianceEnabled", false)) {
                SliderRow(stringResource(R.string.gen_randomize_percent), state.settings.extras.optDouble("krea2SeedVarianceRandomizePercent", 15.0).toFloat(), 0f..100f) { v ->
                    controller.updateSettings { it.extras.put("krea2SeedVarianceRandomizePercent", v.toDouble()) }
                }
                SliderRow(stringResource(R.string.gen_strength), state.settings.extras.optDouble("krea2SeedVarianceStrength", 0.2).toFloat(), 0f..1f) { v ->
                    controller.updateSettings { it.extras.put("krea2SeedVarianceStrength", v.toDouble()) }
                }
            }
        }
        if (isZImage) {
            ToggleRow(stringResource(R.string.gen_seed_variance), state.settings.extras.optBoolean("zImageSeedVarianceEnabled", false)) { v ->
                controller.updateSettings { it.extras.put("zImageSeedVarianceEnabled", v) }
            }
            if (state.settings.extras.optBoolean("zImageSeedVarianceEnabled", false)) {
                SliderRow(stringResource(R.string.gen_randomize_percent), state.settings.extras.optDouble("zImageSeedVarianceRandomizePercent", 15.0).toFloat(), 0f..100f) { v ->
                    controller.updateSettings { it.extras.put("zImageSeedVarianceRandomizePercent", v.toDouble()) }
                }
                SliderRow(stringResource(R.string.gen_strength), state.settings.extras.optDouble("zImageSeedVarianceStrength", 0.2).toFloat(), 0f..1f) { v ->
                    controller.updateSettings { it.extras.put("zImageSeedVarianceStrength", v.toDouble()) }
                }
            }
            val shift = if (state.settings.extras.has("zImageShift") && !state.settings.extras.isNull("zImageShift"))
                state.settings.extras.optDouble("zImageShift").toString() else ""
            PickerField(
                label = stringResource(R.string.gen_shift),
                value = shift,
                options = listOf("" to "auto") + (1..8).map { it.toString() to it.toString() },
            ) { pick ->
                controller.updateSettings { it.extras.put("zImageShift", if (pick.isBlank()) JSONObject.NULL else pick.toDouble()) }
            }
        }
    }
}

@Composable
private fun RefinerSection(
    state: GenerationUiState,
    controller: com.invoke.mobile.ui.generation.GenerationController,
) {
    if (state.candidates.refiners.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.gen_refiner), style = MaterialTheme.typography.titleSmall)
        val refiner = state.settings.refiner
        PickerField(
            label = stringResource(R.string.gen_refiner_model),
            value = refiner?.modelKey ?: "",
            options = listOf("" to stringResource(R.string.gen_none)) + state.candidates.refiners.mapNotNull { m -> m.key?.let { it to m.name } },
        ) { pick ->
            controller.updateSettings {
                it.refiner = pick.takeIf { k -> k.isNotBlank() }?.let { k ->
                    refiner?.copy(modelKey = k) ?: com.invoke.mobile.data.generation.RefinerPick(modelKey = k)
                }
            }
        }
        refiner?.let { r ->
            Text("${stringResource(R.string.gen_refiner_start)}: ${r.start}", style = MaterialTheme.typography.labelSmall)
            Slider(value = r.start.toFloat(), onValueChange = { v -> controller.updateSettings { it.refiner = it.refiner?.copy(start = v.toDouble()) } }, valueRange = 0.1f..0.99f)
            Text("${stringResource(R.string.gen_steps)}: ${r.steps}", style = MaterialTheme.typography.labelSmall)
            Slider(value = r.steps.toFloat(), onValueChange = { v -> controller.updateSettings { it.refiner = it.refiner?.copy(steps = v.toInt().coerceIn(1, 100)) } }, valueRange = 1f..100f)
            Text("${stringResource(R.string.gen_cfg)}: ${r.cfg}", style = MaterialTheme.typography.labelSmall)
            Slider(value = r.cfg.toFloat(), onValueChange = { v -> controller.updateSettings { it.refiner = it.refiner?.copy(cfg = v.toDouble()) } }, valueRange = 1f..15f)
        }
    }
}

@Composable
private fun ProgressSection(
    state: GenerationUiState,
    controller: com.invoke.mobile.ui.generation.GenerationController,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    if (state.activeBatchId == null && state.progress == null) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider()
        Text(stringResource(R.string.gen_progress), style = MaterialTheme.typography.titleSmall)
        val pct = state.progress
        if (pct != null && pct > 0) {
            LinearProgressIndicator(progress = { pct.toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Text("${(pct * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        state.progressMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        state.previewDataUrl?.let { dataUrl -> PreviewImage(dataUrl) }
        OutlinedButton(
            onClick = { scope.launch { controller.cancel() } },
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text(stringResource(R.string.gen_cancel)) }
    }
}

/** Decodes the socket's base64 progress preview onto the screen. */
@Composable
private fun PreviewImage(dataUrl: String) {
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = dataUrl) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val b64 = dataUrl.substringAfter("base64,", "")
                if (b64.isBlank()) null else Base64.decode(b64, Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            }.getOrNull()
        }
    }
    bitmap?.let {
        Image(
            bitmap = it.asImageBitmap(),
            contentDescription = "preview",
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp),
            contentScale = ContentScale.Fit,
        )
    }
}

@Composable
private fun ResultsSection(state: GenerationUiState, viewModel: InvokeViewModel) {
    if (state.resultNames.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider()
        Text(stringResource(R.string.gen_results), style = MaterialTheme.typography.titleSmall)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            state.resultNames.forEach { name ->
                MediaThumb(
                    url = thumbUrl(viewModel, name),
                    client = viewModel.apiClient,
                    isVideo = false,
                    contentDescription = name,
                    modifier = Modifier
                        .size(120.dp)
                        .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape = MaterialTheme.shapes.small),
                )
            }
        }
    }
}

@Composable
private fun ErrorSection(state: GenerationUiState) {
    state.error?.let { error ->
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.gen_error_title), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall)
            Text(
                error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        }
    }
}

private fun thumbUrl(viewModel: InvokeViewModel, imageName: String): String {
    val server = viewModel.currentServer ?: return ""
    return server.apiUrl("api/v1/images/i/$imageName/thumbnail").toString()
}
