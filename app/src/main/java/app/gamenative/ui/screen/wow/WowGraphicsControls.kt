package app.gamenative.ui.screen.wow

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
    Text(label, color = Color(0xFFC69A48))
    Slider(
        value = percent.coerceIn(33, 200).toFloat(),
        onValueChange = { onChange(it.roundToInt()) },
        modifier = Modifier.focusHighlight(RoundedCornerShape(5.dp)).semantics { contentDescription = label },
        valueRange = 33f..200f,
        enabled = enabled,
        colors = SliderDefaults.colors(thumbColor = Color(0xFFC69A48), activeTrackColor = Color(0xFFC69A48), inactiveTrackColor = Color(0xFF8A5728)),
    )
}

@Composable
internal fun WowCameraSensitivityControl(
    percent: Int,
    enabled: Boolean,
    onChange: (Int) -> Unit,
) {
    val label = stringResource(R.string.wow_camera_sensitivity, percent)
    Text(label, color = Color(0xFFC69A48))
    Slider(
        value = percent.coerceIn(25, 200).toFloat(),
        onValueChange = { onChange(it.roundToInt()) },
        modifier = Modifier.focusHighlight(RoundedCornerShape(5.dp)).semantics { contentDescription = label },
        valueRange = 25f..200f,
        steps = 34,
        enabled = enabled,
        colors = SliderDefaults.colors(thumbColor = Color(0xFFC69A48), activeTrackColor = Color(0xFFC69A48), inactiveTrackColor = Color(0xFF8A5728)),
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
    var expanded by remember { mutableStateOf(false) }
    Column {
        Box(Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { expanded = true },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                shape = RoundedCornerShape(5.dp),
            ) {
                Icon(Icons.Default.Settings, contentDescription = null, tint = Color(0xFFC69A48), modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.cf_launcher_gpu_driver, family, selectedLabel), Modifier.weight(1f), color = Color(0xFFC69A48), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = Color(0xFFC69A48), modifier = Modifier.size(18.dp))
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.widthIn(min = 360.dp),
                shape = WowForeverDialogStyle.shape,
                containerColor = WowForeverDialogStyle.background,
                border = BorderStroke(1.dp, WowForeverDialogStyle.border),
            ) {
                val accent = Color(0xFFC69A48)
                options.forEachIndexed { index, option ->
                    if (index > 0) {
                        val previous = options[index - 1]
                        val groupBoundary = previous.automatic || previous.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER ||
                            option.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER
                        HorizontalDivider(
                            color = if (groupBoundary) accent.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                    val isSelected = option == selected
                    val optionLabel = when {
                        option.automatic -> stringResource(R.string.cf_launcher_gpu_auto_title)
                        option.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER -> stringResource(R.string.cf_launcher_system_vulkan)
                        else -> option.label
                    }
                    val version = option.panvkVersion
                    val subtitle = when {
                        version != null -> stringResource(R.string.cf_launcher_gpu_panvk_subtitle, version.releaseDate, version.mesaVersion)
                        option.automatic -> recommendedLabel
                        option.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER -> stringResource(R.string.cf_launcher_gpu_builtin)
                        option.driver == WowGraphicsProfile.ADRENO_TEST_DRIVER && incompatibleAdreno ->
                            stringResource(R.string.cf_launcher_adreno_compat_warning)
                        option.driver == "Turnip-v27.0.0" -> "Adreno 6xx / 7xx"
                        option.driver == WowGraphicsProfile.ADRENO_TEST_DRIVER -> "Adreno 740"
                        else -> "Adreno 8xx"
                    }
                    DropdownMenuItem(
                        modifier = Modifier.heightIn(min = 48.dp)
                            .background(if (isSelected) accent.copy(alpha = 0.22f) else Color.Transparent),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 7.dp),
                        text = {
                            Column(Modifier.fillMaxWidth()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        optionLabel, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 18.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    if (!option.automatic && option.driver == recommended) {
                                        Text(
                                            stringResource(R.string.cf_launcher_gpu_recommended_label),
                                            Modifier.padding(start = 6.dp), color = accent,
                                            fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Text(
                                    subtitle, fontSize = 12.sp, lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        trailingIcon = {
                            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                                if (isSelected) Icon(Icons.Default.Check, contentDescription = null, tint = accent)
                            }
                        },
                        onClick = { expanded = false; onSelect(option) },
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.cf_launcher_gpu_order), color = Color(0xFFAAA29A), fontSize = 10.sp, modifier = Modifier.padding(horizontal = 4.dp))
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
    var expanded by remember { mutableStateOf(false) }
    Column {
        Box(Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { expanded = true },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().height(40.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                shape = RoundedCornerShape(5.dp),
            ) {
                Icon(Icons.Default.Settings, contentDescription = null, tint = Color(0xFFC69A48), modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.cf_launcher_mali_driver, label), Modifier.weight(1f), color = Color(0xFFC69A48), fontSize = 12.sp)
                Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = Color(0xFFC69A48), modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                WowGraphicsProfile.MALI_DRIVER_OPTIONS.forEach { option ->
                    val detail = option.panvkVersion?.let { version ->
                        context.getString(R.string.cf_launcher_panvk_details, version.label, version.releaseDate, version.mesaVersion)
                    } ?: context.getString(R.string.cf_launcher_system_vulkan)
                    DropdownMenuItem(
                        text = { Column { Text(option.label); Text(detail, fontSize = 10.sp, color = Color(0xFFAAA29A)) } },
                        trailingIcon = { if (option == selected) Icon(Icons.Default.Check, contentDescription = null) },
                        onClick = { expanded = false; if (option != selected) onSelect(option) },
                    )
                }
            }
        }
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
    var expanded by remember { mutableStateOf(false) }
    Column {
        Box(Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { expanded = true },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().height(40.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                shape = RoundedCornerShape(5.dp),
            ) {
                Icon(Icons.Default.Settings, contentDescription = null, tint = Color(0xFFC69A48), modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Resolution · ${selected.label}", Modifier.weight(1f), color = Color(0xFFC69A48), fontSize = 12.sp)
                Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = Color(0xFFC69A48), modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                VanillaRenderResolution.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text("${option.label} · ${option.size}") },
                        trailingIcon = { if (option == selected) Icon(Icons.Default.Check, contentDescription = null) },
                        onClick = { expanded = false; if (option != selected) onSelect(option) },
                    )
                }
            }
        }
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
