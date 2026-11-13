package app.gamenative.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.gamenative.R

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ControllerNavigationLegend(modifier: Modifier = Modifier) {
    if (!ControllerNavigation.isController) return

    FlowRow(
        modifier = modifier.fillMaxWidth().background(Color(0xCC101419)).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Canvas(Modifier.size(24.dp)) {
                val unit = size.minDimension / 3f
                val cross = Path().apply {
                    moveTo(unit, 0f)
                    lineTo(unit * 2, 0f)
                    lineTo(unit * 2, unit)
                    lineTo(unit * 3, unit)
                    lineTo(unit * 3, unit * 2)
                    lineTo(unit * 2, unit * 2)
                    lineTo(unit * 2, unit * 3)
                    lineTo(unit, unit * 3)
                    lineTo(unit, unit * 2)
                    lineTo(0f, unit * 2)
                    lineTo(0f, unit)
                    lineTo(unit, unit)
                    close()
                }
                drawPath(cross, Color(0xFF313740))
                drawPath(cross, Color.White, style = Stroke(1.dp.toPx()))
                drawRect(Color.White, topLeft = Offset(unit * 1.35f, unit * 1.35f), size = Size(unit * 0.3f, unit * 0.3f))
            }
            Text(stringResource(R.string.controller_legend_navigate), color = Color.White, fontSize = 12.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(24.dp).background(Color(0xFF275D38), CircleShape).border(1.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
                Text("A", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Text(stringResource(R.string.controller_legend_select), color = Color.White, fontSize = 12.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(24.dp).background(Color(0xFF9C3535), CircleShape).border(1.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
                Text("B", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Text(stringResource(R.string.controller_legend_back), color = Color.White, fontSize = 12.sp)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ControllerDialogActions(confirmButton: @Composable () -> Unit, dismissButton: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxWidth()) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            dismissButton()
            confirmButton()
        }
        ControllerNavigationLegend()
    }
}
