package com.blutheist.music.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.blutheist.music.ui.MorphMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Things measured in both players. SHEET is the full player itself, CARD the mini player's card. */
enum class MorphKey { SHEET, CARD, COVER, TITLE, ARTIST, HEART, PREV, PLAY, NEXT, MORE, SEEK, ELAPSED, TOTAL }

/**
 * The one value that drives mini player <-> full player: 0 is the mini card, 1 the full screen. Read [progress] only in
 * layout, layer or draw blocks, so a frame never recomposes.
 */
@Stable
class PlayerMorph(private val scope: CoroutineScope, open: Boolean) {
    private val anim = Animatable(if (open) 1f else 0f)
    private var held by mutableStateOf<Float?>(null) // while a finger has it
    private var goal = anim.value
    var still = false // reduced motion

    val progress: Float get() = (held ?: anim.value).coerceIn(0f, 1f)

    /** The full player has to be composed. */
    val active: Boolean by derivedStateOf { held != null || anim.isRunning || anim.value > 0f }

    /** Window rectangles in px. */
    val mini = mutableStateMapOf<MorphKey, Rect>()
    val full = mutableStateMapOf<MorphKey, Rect>()

    fun drag(p: Float) {
        held = p
    }

    /** The finger let go; [velocity] in progress per second. */
    fun release(open: Boolean, velocity: Float) {
        goal = if (open) 1f else 0f
        run(velocity)
    }

    /** Taps, Back and buttons change the UI state; the morph follows it. */
    fun follow(open: Boolean) {
        val next = if (open) 1f else 0f
        if (held != null || goal == next) return
        goal = next
        run(anim.velocity)
    }

    private fun run(velocity: Float) {
        val to = goal
        scope.launch {
            val from = held
            if (from != null) {
                anim.snapTo(from)
                held = null
            }
            anim.animateTo(to, if (still) snap() else spring(1f, MorphMath.STIFFNESS, 0.001f), velocity)
        }
    }

    /** The mini card, or a strip at the bottom when it was never on screen. */
    fun card(screen: Size, density: Density): Rect = mini[MorphKey.CARD] ?: with(density) {
        Rect(8.dp.toPx(), screen.height - 176.dp.toPx(), screen.width - 8.dp.toPx(), screen.height - 90.dp.toPx())
    }
}

val LocalPlayerMorph = staticCompositionLocalOf<PlayerMorph> { error("no PlayerMorph") }

fun Modifier.miniAnchor(morph: PlayerMorph, key: MorphKey): Modifier =
    onGloballyPositioned { morph.mini[key] = Rect(it.positionInWindow(), it.size.toSize()) }

fun Modifier.fullAnchor(morph: PlayerMorph, key: MorphKey): Modifier =
    onGloballyPositioned { morph.full[key] = Rect(it.positionInWindow(), it.size.toSize()) }

/**
 * The full player's copy of an element the mini card also has: it is the only one drawn during the morph, and it travels
 * from the mini one's centre to its own place. [from] is its size at p = 0, [fade] its opacity.
 */
fun Modifier.shared(morph: PlayerMorph, key: MorphKey, from: Float = 1f, fade: ((Float) -> Float)? = null): Modifier =
    fullAnchor(morph, key).graphicsLayer {
        val p = morph.progress
        if (p >= 1f) return@graphicsLayer
        val a = morph.mini[key]
        val b = morph.full[key]
        if (a == null || b == null) { // not measured yet: nothing to travel from
            alpha = MorphMath.step(p, 0.78f, 0.22f)
            return@graphicsLayer
        }
        translationX = (a.center.x - b.center.x) * (1f - p)
        translationY = (a.center.y - b.center.y) * (1f - p)
        val k = MorphMath.lerp(from, 1f, p)
        scaleX = k
        scaleY = k
        if (fade != null) alpha = fade(p)
    }

/** [shared] for the title and artist lines, which go left before they go to the centre. */
fun Modifier.sharedText(morph: PlayerMorph, key: MorphKey, from: Float): Modifier =
    fullAnchor(morph, key).graphicsLayer {
        val p = morph.progress
        if (p >= 1f) return@graphicsLayer
        val a = morph.mini[key]
        val b = morph.full[key]
        val sheet = morph.full[MorphKey.SHEET]
        if (a == null || b == null || sheet == null) {
            alpha = MorphMath.step(p, 0.78f, 0.22f)
            return@graphicsLayer
        }
        val k = MorphMath.lerp(from, 1f, p)
        val width = b.width * k
        val left = MorphMath.textLeft(a.left, sheet.left + 30.dp.toPx(), b.center.x, width, p)
        transformOrigin = TransformOrigin(0f, 0.5f)
        translationX = left - b.left
        translationY = (a.center.y - b.center.y) * (1f - p)
        scaleX = k
        scaleY = k
    }

/** Fades in (and rises 14 dp unless [rise] is off) between [from] and [from] + [span]. */
fun Modifier.reveal(morph: PlayerMorph, from: Float = 0.78f, span: Float = 0.22f, rise: Boolean = true): Modifier = graphicsLayer {
    val f = MorphMath.step(morph.progress, from, span)
    alpha = f
    if (rise) translationY = (1f - f) * 14.dp.toPx()
}

/** A rounded rectangle anywhere inside the layer; the card's outline while it grows. */
class CardShape(private val rect: Rect, private val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(rect, CornerRadius(radius, radius)))
}
