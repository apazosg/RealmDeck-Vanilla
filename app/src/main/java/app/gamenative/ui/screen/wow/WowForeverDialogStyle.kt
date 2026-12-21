package app.gamenative.ui.screen.wow

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

internal object WowForeverDialogStyle {
    val background = Color(0xFF171B1F)
    val panel = Color(0xD9161A1D)
    val gold = Color(0xFFC79C6E)
    val border = Color(0xFFC69A48)
    val ink = Color(0xFF171B1F)
    val muted = Color(0xFFE9DCC6)
    val shape = RoundedCornerShape(5.dp)

    fun Modifier.frameBorder(): Modifier = border(1.dp, border, shape)

}
