package app.gamenative.ui.screen.wow

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.ui.component.focusHighlight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.gamenative.R
import kotlin.math.roundToInt

@Composable
internal fun WowRenderScaleControl(
    percent: Int,
    enabled: Boolean,
    onChange: (Int) -> Unit,
) {
    val label = stringResource(R.string.cf_launcher_render_scale, percent)
    Text(label, color = WowForeverDialogStyle.border)
    Slider(
        value = percent.coerceIn(33, 200).toFloat(),
        onValueChange = { onChange(it.roundToInt()) },
        modifier = Modifier.focusHighlight(RoundedCornerShape(5.dp)).semantics { contentDescription = label },
        valueRange = 33f..200f,
        enabled = enabled,
        colors = SliderDefaults.colors(thumbColor = WowForeverDialogStyle.border, activeTrackColor = WowForeverDialogStyle.border, inactiveTrackColor = Color(0xFF8A5728)),
    )
}

@Composable
internal fun WowCameraSensitivityControl(
    percent: Int,
    enabled: Boolean,
    onChange: (Int) -> Unit,
) {
    val label = stringResource(R.string.wow_camera_sensitivity, percent)
    Text(label, color = WowForeverDialogStyle.border)
    Slider(
        value = percent.coerceIn(25, 200).toFloat(),
        onValueChange = { onChange(it.roundToInt()) },
        modifier = Modifier.focusHighlight(RoundedCornerShape(5.dp)).semantics { contentDescription = label },
        valueRange = 25f..200f,
        steps = 34,
        enabled = enabled,
        colors = SliderDefaults.colors(thumbColor = WowForeverDialogStyle.border, activeTrackColor = WowForeverDialogStyle.border, inactiveTrackColor = Color(0xFF8A5728)),
    )
}

@Composable
internal fun WowGpuDriverControl(
    family: String,
    options: List<GpuDriverOption>,
    selected: GpuDriverOption,
    recommended: String,
    enabled: Boolean,
    onSelect: (GpuDriverOption) -> Unit,
) {
    val context = LocalContext.current
    val renderer = remember { com.winlator.core.GPUInformation.getRenderer(context) }
    val incompatibleAdreno = WowGraphicsProfile.hasAdrenoSchedulerWarning(renderer)
    val recommendedLabel = options.firstOrNull { it.driver == recommended }?.let {
        if (it.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER) context.getString(R.string.cf_launcher_system_vulkan) else it.label
    } ?: recommended
    val selectedLabel = if (selected.automatic) {
        context.getString(R.string.cf_launcher_gpu_automatic, recommendedLabel)
    } else if (selected.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER) {
        context.getString(R.string.cf_launcher_system_vulkan)
    } else selected.label
    val selectorOptions = options.mapIndexed { index, option ->
        val optionLabel = when {
            option.automatic -> context.getString(R.string.cf_launcher_gpu_auto_title)
            option.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER -> context.getString(R.string.cf_launcher_system_vulkan)
            else -> option.label
        }
        val version = option.panvkVersion
        val subtitle = when {
            version != null -> context.getString(R.string.cf_launcher_gpu_panvk_subtitle, version.releaseDate, version.mesaVersion)
            option.automatic -> recommendedLabel
            option.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER -> context.getString(R.string.cf_launcher_gpu_builtin)
            option.driver == WowGraphicsProfile.ADRENO_TEST_DRIVER && incompatibleAdreno -> context.getString(R.string.cf_launcher_adreno_compat_warning)
            option.driver == "Turnip-v27.0.0" -> "Adreno 6xx / 7xx"
            option.driver == WowGraphicsProfile.ADRENO_TEST_DRIVER -> "Adreno 740"
            else -> "Adreno 8xx"
        }
        WowSelectorOption(
            id = option.driver,
            title = optionLabel,
            subtitle = subtitle,
            recommended = !option.automatic && option.driver == recommended,
            accentDividerBefore = index > 0 && (options[index - 1].automatic || options[index - 1].driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER || option.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER),
        )
    }
    Column {
        WowSelector(
            label = stringResource(R.string.cf_launcher_gpu_driver, family, selectedLabel),
            title = stringResource(R.string.cf_launcher_graphics_driver),
            current = selected.driver,
            options = selectorOptions,
            enabled = enabled,
            onSelect = { id -> options.firstOrNull { it.driver == id }?.let(onSelect) },
        )
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.cf_launcher_gpu_order), color = Color(0xFFAAA29A), fontSize = 10.sp, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

@Composable
private fun WowChoiceDialog(title: String, onDismiss: () -> Unit, options: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(12.dp).widthIn(max = 440.dp).fillMaxWidth(),
            shape = WowForeverDialogStyle.shape,
            color = Color(0xFF23292F),
            contentColor = WowForeverDialogStyle.muted,
            border = BorderStroke(1.dp, WowForeverDialogStyle.border),
            shadowElevation = 12.dp,
        ) {
            Column {
                Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title, Modifier.weight(1f),
                        color = WowForeverDialogStyle.gold, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    )
                    WowLauncherButton(onClick = onDismiss) {
                        Text(stringResource(R.string.cf_launcher_close))
                    }
                }
                HorizontalDivider(color = WowForeverDialogStyle.border)
                Column(Modifier.weight(1f, fill = false).heightIn(max = 392.dp).verticalScroll(rememberScrollState())) {
                    options()
                }
            }
        }
    }
}

@Composable
internal fun WowChoice(label: String, current: String?, choices: Map<String, String>, select: (String) -> Unit) {
    WowSelector("$label · ${choices[current] ?: current.orEmpty()}", label, current.orEmpty(), choices.map { (id, value) -> WowSelectorOption(id, value, label) }, onSelect = select)
}

private data class WowSelectorOption(
    val id: String,
    val title: String,
    val subtitle: String,
    val recommended: Boolean = false,
    val accentDividerBefore: Boolean = false,
)

@Composable
private fun WowSelector(
    label: String,
    title: String,
    current: String,
    options: List<WowSelectorOption>,
    enabled: Boolean = true,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    WowLauncherButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
    }
    if (expanded) WowChoiceDialog(title, onDismiss = { expanded = false }) {
        options.forEachIndexed { index, option ->
            if (index > 0) HorizontalDivider(color = if (option.accentDividerBefore) WowForeverDialogStyle.border.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant)
            val isSelected = option.id == current
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .background(if (isSelected) WowForeverDialogStyle.border.copy(alpha = 0.22f) else Color.Transparent)
                    .semantics { selected = isSelected }
                    .clickable { expanded = false; onSelect(option.id) }
                    .padding(horizontal = 16.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(option.title, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (option.recommended) Text(stringResource(R.string.cf_launcher_gpu_recommended_label), Modifier.padding(start = 6.dp), color = WowForeverDialogStyle.border, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(option.subtitle, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (isSelected) Icon(Icons.Default.Check, contentDescription = null, tint = WowForeverDialogStyle.border, modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
internal fun WowMaliDriverControl(
    selected: MaliDriverOption,
    enabled: Boolean,
    onSelect: (MaliDriverOption) -> Unit,
) {
    val context = LocalContext.current
    val label = if (selected.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER) {
        context.getString(R.string.cf_launcher_system_vulkan)
    } else selected.label
    Column {
        WowSelector(
            label = stringResource(R.string.cf_launcher_mali_driver, label),
            title = stringResource(R.string.cf_launcher_graphics_driver),
            current = selected.driver,
            options = WowGraphicsProfile.MALI_DRIVER_OPTIONS.map { option ->
                val detail = option.panvkVersion?.let { version ->
                    context.getString(R.string.cf_launcher_panvk_details, version.label, version.releaseDate, version.mesaVersion)
                } ?: context.getString(R.string.cf_launcher_gpu_builtin)
                WowSelectorOption(option.driver, if (option.panvkVersion == null) context.getString(R.string.cf_launcher_system_vulkan) else option.label, detail)
            },
            enabled = enabled,
            onSelect = { id -> WowGraphicsProfile.MALI_DRIVER_OPTIONS.firstOrNull { it.driver == id }?.let(onSelect) },
        )
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.cf_launcher_panvk_order), color = Color(0xFFAAA29A), fontSize = 10.sp, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

@Composable
internal fun WowResolutionControl(
    selected: VanillaRenderResolution,
    enabled: Boolean,
    onSelect: (VanillaRenderResolution) -> Unit,
) {
    Column {
        WowSelector(
            label = "Resolution · ${selected.label}",
            title = "Resolution",
            current = selected.name,
            options = VanillaRenderResolution.entries.map { WowSelectorOption(it.name, it.label, it.size) },
            enabled = enabled,
            onSelect = { id -> VanillaRenderResolution.entries.firstOrNull { it.name == id }?.let(onSelect) },
        )
        Spacer(Modifier.height(4.dp))
        Text("Resolution scaled to the window aspect ratio", color = Color(0xFFAAA29A), fontSize = 10.sp, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

internal enum class VanillaRenderResolution(val size: String, val label: String, val fitWindow: Boolean) {
    HD("1280x720", "720p fitted", true),
    FULL_HD("1920x1080", "1080p fitted", true),
    FIXED_HD("1280x720", "1280×720 fixed", false),
}

internal fun scaledRenderResolution(baseSize: String, percent: Int): String {
    val (width, height) = baseSize.split('x').map(String::toInt)
    fun scaledEven(value: Int) = ((value * percent / 100f / 2f).roundToInt() * 2).coerceAtLeast(2)
    return "${scaledEven(width)}x${scaledEven(height)}"
}
