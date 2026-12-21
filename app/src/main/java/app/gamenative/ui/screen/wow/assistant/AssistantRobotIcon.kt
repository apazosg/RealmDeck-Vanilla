package app.gamenative.ui.screen.wow.assistant

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import app.gamenative.R

@Composable
internal fun AssistantRobotIcon(modifier: Modifier = Modifier, description: String? = null) {
    Image(
        painter = painterResource(R.drawable.wow_ai_assistant_robot_idle),
        contentDescription = description,
        modifier = modifier,
    )
}
