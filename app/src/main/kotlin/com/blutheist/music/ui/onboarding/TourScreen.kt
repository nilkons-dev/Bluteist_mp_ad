package com.blutheist.music.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.blutheist.music.R
import com.blutheist.music.ui.TourMath
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import kotlinx.coroutines.launch

/** Size of the screen in the design preview; every number below is in these units. */
private const val DESIGN_W = 290f
private const val DESIGN_H = 600f

private val SLIDE = CubicBezierEasing(0.3f, 0.7f, 0.1f, 1f)
private val GLIDE = CubicBezierEasing(0.65f, 0f, 0.25f, 1f)
private val RISE = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
private val EASE = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
private val EASE_OUT = CubicBezierEasing(0f, 0f, 0.58f, 1f)

private fun <T> motion(reduce: Boolean, ms: Int, easing: Easing, delay: Int = 0): FiniteAnimationSpec<T> =
    if (reduce) snap() else tween(ms, delay, easing)

private class Slide(val dark: Int, val light: Int, val head: String, val tail: String, val body: String)

private val SLIDES = listOf(
    Slide(
        R.drawable.tour_dark_1, R.drawable.tour_light_1, "Ad-free music,", "even offline.",
        "Enjoy uninterrupted listening, and download your favourite songs to play without an internet connection.",
    ),
    Slide(
        R.drawable.tour_dark_2, R.drawable.tour_light_2, "Import your", "playlists.",
        "Bring over your playlists from Spotify and YouTube Music, and keep them playing while you use other apps.",
    ),
    Slide(
        R.drawable.tour_dark_3, R.drawable.tour_light_3, "Listen with", "your friends.",
        "Enjoy music together in Rooms, and use Replay to look back at the songs you have played the most.",
    ),
)

/**
 * Feature tour shown once, right after the first-run sign-in screen.
 * [onExit] runs when the closing circle starts: the caller must then draw the app underneath,
 * because the circle is a hole in this screen. [onDone] runs when the tour can be removed.
 */
@Composable
fun TourScreen(onExit: () -> Unit, onDone: () -> Unit) {
    val colors = LocalColors.current
    val light = colors.base.red > 0.5f
    val reduce = LocalAppearance.current.reduceMotion
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState { SLIDES.size }
    val page = pager.targetPage
    val last = page == SLIDES.lastIndex
    fun go(i: Int) {
        scope.launch {
            if (reduce) pager.scrollToPage(i) else pager.animateScrollToPage(i, animationSpec = tween(450, easing = SLIDE))
        }
    }
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { started = true }
    var leaving by remember { mutableStateOf(false) }
    val exit = remember { Animatable(0f) }
    val finished by rememberUpdatedState(onDone)
    LaunchedEffect(leaving) {
        if (!leaving) return@LaunchedEffect
        // two frames for the app underneath to lay out before the hole opens
        withFrameNanos { }
        withFrameNanos { }
        exit.animateTo(1f, tween(700, easing = EASE))
        finished()
    }
    fun finish() {
        if (leaving) return
        if (reduce) {
            onDone()
        } else {
            leaving = true
            onExit()
        }
    }
    BackHandler(page > 0 && !leaving) { go(page - 1) }

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .graphicsLayer { compositingStrategy = if (leaving) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
            .drawWithContent {
                drawContent()
                val radius = TourMath.exitRadius(exit.value, size.width, size.height)
                if (radius > 0f) {
                    val centre = Offset(size.width * TourMath.EXIT_X, size.height * TourMath.EXIT_Y)
                    drawCircle(Color.Black, radius, centre, blendMode = BlendMode.Clear)
                }
            }
            .background(if (light) Color(0xFFF7F5F1) else Color.Black),
    ) {
        // Scale the design to the screen, so it looks the same on every phone.
        val system = LocalDensity.current
        val unit = minOf(constraints.maxWidth / DESIGN_W, constraints.maxHeight / DESIGN_H)
        val design = remember(unit, system.fontScale) { Density(unit, system.fontScale.coerceAtMost(1.1f)) }
        val inset = WindowInsets.navigationBars.getBottom(system)
        CompositionLocalProvider(LocalDensity provides design) {
            // Keeps the controls above the gesture bar without moving them more than needed.
            val lift = (inset / unit + 8f - 20f).coerceAtLeast(0f).dp
            // All pages stay composed, so no image is decoded during a swipe.
            HorizontalPager(
                pager,
                Modifier.fillMaxSize(),
                beyondViewportPageCount = SLIDES.lastIndex,
                flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = tween(450, easing = SLIDE)),
            ) { i ->
                val slide = SLIDES[i]
                Box(Modifier.fillMaxSize()) {
                    AsyncImage(
                        if (light) slide.light else slide.dark, null,
                        Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                    )
                    SlideText(
                        slide, light, on = started && page == i, reduce = reduce,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = lift),
                    )
                }
            }
            TourNav(
                page, light, reduce,
                real = system,
                onPage = ::go,
                onNext = { if (last) finish() else go(page + 1) },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = lift)
                    .padding(start = 22.dp, end = 22.dp, bottom = 20.dp),
            )
        }
        // nothing is tappable while the circle opens
        if (leaving) {
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
                },
            )
        }
    }
}

/** Dots, Skip and the Next button. */
@Composable
private fun TourNav(
    page: Int,
    light: Boolean,
    reduce: Boolean,
    real: Density,
    onPage: (Int) -> Unit,
    onNext: () -> Unit,
    modifier: Modifier,
) {
    val last = page == SLIDES.lastIndex
    Row(modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(SLIDES.size) { i ->
                val on = i == page
                val width by animateDpAsState(if (on) 22.dp else 7.dp, motion(reduce, 450, EASE), label = "dot")
                val colour by animateColorAsState(
                    when {
                        on -> if (light) Color(0xFF4A4D53) else Color(0xFF9A9FA7)
                        light -> Color.Black.copy(alpha = 0.18f)
                        else -> Color.White.copy(alpha = 0.33f)
                    },
                    motion(reduce, 450, EASE), label = "dotColour",
                )
                // the touch area is taller than the dot
                Box(
                    Modifier.width(width).height(40.dp)
                        .clickable(null, null, role = Role.Button) { onPage(i) }
                        .semantics { contentDescription = "Page ${i + 1}" },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.fillMaxWidth().height(7.dp).background(colour, CircleShape))
                }
            }
        }
        Spacer(Modifier.width(16.dp))
        if (!last) {
            Box(
                Modifier.size(40.dp).clickable(null, null, role = Role.Button) { onPage(SLIDES.lastIndex) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Skip", color = if (light) Color(0xFF101114) else Color.White,
                    fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        // real dp, not preview units: the button has the size of the menu bar's pill on every phone
        CompositionLocalProvider(LocalDensity provides real) { NextButton(page, light, reduce, onNext) }
    }
}

/**
 * A flat capsule in the colours and height of the menu bar's selected tab (`ui/shell/BottomNav.kt`).
 * Its arrow circle sits on the left on the first page and on the right after it.
 */
@Composable
private fun NextButton(page: Int, light: Boolean, reduce: Boolean, onClick: () -> Unit) {
    val last = page == SLIDES.lastIndex
    val fill = if (light) Color(0xFF111113) else Color.White
    val ink = if (light) Color(0xFFFAF7F0) else Color.Black
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val width by animateDpAsState(if (last) 148.dp else 112.dp, motion(reduce, 500, SLIDE), label = "width")
    val moved = animateFloatAsState(if (page > 0) 1f else 0f, motion(reduce, 550, GLIDE), label = "arrow")
    val press = animateFloatAsState(if (pressed) 0.96f else 1f, motion(reduce, 150, EASE), label = "press")

    Box(
        Modifier
            .graphicsLayer {
                scaleX = press.value
                scaleY = press.value
            }
            .width(width).height(46.dp)
            .background(fill, CircleShape)
            .clickable(source, null, role = Role.Button, onClick = onClick),
    ) {
        Box(
            Modifier.matchParentSize().graphicsLayer { translationX = (19.dp - 38.dp * moved.value).toPx() },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (last) "Let’s Listen" else "Next",
                color = ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
            )
        }
        val arrow = remember {
            Path().apply {
                moveTo(5f, 12f)
                lineTo(19f, 12f)
                moveTo(13f, 6f)
                lineTo(19f, 12f)
                lineTo(13f, 18f)
            }
        }
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .padding(start = 4.dp)
                .graphicsLayer { translationX = (width - 46.dp).toPx() * moved.value }
                .size(38.dp)
                .background(ink, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(18.dp)) {
                scale(size.width / 24f, Offset.Zero) {
                    drawPath(arrow, fill, style = Stroke(2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
    }
}

/** Text of a page fades in and rises 8 units when its page is chosen. */
@Composable
private fun Modifier.rise(on: Boolean, delay: Int, reduce: Boolean): Modifier {
    val wait = if (on) delay else 0
    val alpha = animateFloatAsState(if (on) 1f else 0f, motion(reduce, 260, EASE_OUT, wait), label = "fade")
    val drop = animateFloatAsState(if (on) 0f else 1f, motion(reduce, 340, RISE, wait), label = "rise")
    return graphicsLayer {
        this.alpha = alpha.value
        translationY = 8.dp.toPx() * drop.value
    }
}

/** Title and body of one page, in the bottom 322 units. */
@Composable
private fun SlideText(slide: Slide, light: Boolean, on: Boolean, reduce: Boolean, modifier: Modifier) {
    val head = TextStyle(fontSize = 28.sp, lineHeight = 32.2.sp, letterSpacing = (-0.6).sp, fontWeight = FontWeight.ExtraBold)
    val ash = Brush.horizontalGradient(
        if (light) listOf(Color(0xFF55585F), Color(0xFF3F4248)) else listOf(Color(0xFFA3A8B0), Color(0xFF7C8189)),
    )
    Column(modifier.fillMaxWidth().height(322.dp).padding(start = 22.dp, end = 22.dp, top = 88.dp)) {
        Column(Modifier.rise(on, 50, reduce)) {
            Text(slide.head, style = head.copy(color = if (light) Color(0xFF101114) else Color.White))
            Text(slide.tail, style = head.copy(brush = ash))
        }
        Text(
            slide.body, Modifier.padding(top = 10.dp).rise(on, 100, reduce),
            color = if (light) Color(0xFF34353A) else Color(0xFFECEEF2), fontSize = 13.sp, lineHeight = 20.8.sp,
        )
    }
}
