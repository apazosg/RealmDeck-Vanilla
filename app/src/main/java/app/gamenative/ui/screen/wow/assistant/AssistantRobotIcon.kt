package app.gamenative.ui.screen.wow.assistant

import android.content.Context
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.widget.ImageView
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import app.gamenative.R
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val ROBOT_ANIMATIONS = intArrayOf(
    R.drawable.wow_ai_assistant_robot_look_left,
    R.drawable.wow_ai_assistant_robot_look_right,
    R.drawable.wow_ai_assistant_robot_eyes_flash,
    R.drawable.wow_ai_assistant_robot_blink,
)

private const val ROBOT_IDLE = R.drawable.wow_ai_assistant_robot_idle
private const val ANIMATION_MIN_DELAY_MS = 7_000L
private const val ANIMATION_MAX_DELAY_MS = 16_000L

@Composable
internal fun AssistantRobotIcon(modifier: Modifier, description: String? = null, animated: Boolean = true) {
    val resources = LocalContext.current.resources
    var animation by remember(animated) { mutableStateOf<Int?>(null) }
    if (animated) {
        LaunchedEffect(Unit) {
            var bag = mutableListOf<Int>()
            var last: Int? = null
            while (true) {
                delay(Random.nextLong(ANIMATION_MIN_DELAY_MS, ANIMATION_MAX_DELAY_MS))
                if (bag.isEmpty()) {
                    bag = ROBOT_ANIMATIONS.toMutableList().also { it.shuffle() }
                    if (bag.first() == last) bag[0] = bag[1].also { bag[1] = bag[0] }
                }
                animation = bag.removeAt(0).also { last = it }
            }
        }
    }
    val resId = animation ?: ROBOT_IDLE
    var idle by remember(resources) { mutableStateOf<Drawable?>(null) }
    var decoded by remember(resources) { mutableStateOf<Pair<Int, Drawable>?>(null) }
    LaunchedEffect(resources, resId) {
        val drawable = (if (resId == ROBOT_IDLE) idle else null) ?: withContext(Dispatchers.IO) {
            ImageDecoder.decodeDrawable(ImageDecoder.createSource(resources, resId)) { decoder, _, _ ->
                // A hardware bitmap can synchronously wait for Android's Vulkan uploader.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        if (resId == ROBOT_IDLE) idle = drawable
        decoded = resId to drawable
    }
    Box(if (description == null) modifier else modifier.semantics {
        contentDescription = description
        role = Role.Image
    }) {
        AndroidView(
            factory = { context -> RobotIconView(context) },
            modifier = Modifier.matchParentSize(),
            onRelease = { it.show(null) {} },
            update = { view ->
                val image = decoded?.takeIf { it.first == resId }?.second ?: idle
                view.show(image) { if (animation == resId) animation = null }
            },
        )
    }
}

private class RobotIconView(context: Context) : ImageView(context) {
    init {
        scaleType = ScaleType.FIT_CENTER
    }

    fun show(drawable: Drawable?, finished: () -> Unit) {
        if (this.drawable === drawable) return
        (this.drawable as? AnimatedImageDrawable)?.let {
            it.clearAnimationCallbacks()
            it.stop()
        }
        setImageDrawable(drawable)
        if (drawable is AnimatedImageDrawable) {
            drawable.repeatCount = 0 // una sola pasada; onAnimationEnd devuelve al estático
            drawable.registerAnimationCallback(object : Animatable2.AnimationCallback() {
                override fun onAnimationEnd(drawable: Drawable) {
                    if (this@RobotIconView.drawable === drawable) finished()
                }
            })
            if (isShown) drawable.start()
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        val animation = drawable as? AnimatedImageDrawable ?: return
        if (isVisible) animation.start() else animation.stop()
    }
}
