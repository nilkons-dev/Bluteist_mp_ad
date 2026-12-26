package com.blutheist.music.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.blutheist.music.AppContainer
import com.blutheist.music.BuildConfig
import com.blutheist.music.R
import com.blutheist.music.backend.AccountValidators
import com.blutheist.music.ui.OnboardingText
import com.blutheist.music.ui.components.EyeLogo
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.intro.LocalIntroTargets
import com.blutheist.music.ui.theme.LocalAppearance
import com.blutheist.music.ui.theme.LocalColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val EASE = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** ob-rise / ob-drop / ob-line-up, draw phase only. */
@Composable
private fun Modifier.enter(delay: Int, fromDp: Float = 10f, ms: Int = 600, line: Boolean = false): Modifier {
    val p = remember { Animatable(0f) }
    val reduce = LocalAppearance.current.reduceMotion
    LaunchedEffect(Unit) { if (reduce) p.snapTo(1f) else p.animateTo(1f, tween(ms, delay, EASE)) }
    return graphicsLayer {
        if (line) translationY = size.height * 1.08f * (1f - p.value)
        else { alpha = p.value; translationY = fromDp.dp.toPx() * (1f - p.value) }
    }
}

/**
 * OnboardingView.tsx, guest steps (accounts are off): ways in, guest name, resume.
 * The CoverWall drifts behind it.
 */
@Composable
fun OnboardingScreen(container: AppContainer, resume: Boolean) {
    val c = LocalColors.current
    val scope = rememberCoroutineScope()
    val info by container.session.info.collectAsState()
    var screen by remember { mutableStateOf(if (resume) "resume" else if (BuildConfig.ACCOUNTS_ENABLED && info.needsUsername) "pickusername" else "choose") }
    var back by remember { mutableStateOf(false) }
    var stepped by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    // back steps count down
    var turn by remember { mutableStateOf(0) }
    val wall = remember { WallState() }
    fun go(s: String, isBack: Boolean = false) { back = isBack; screen = s; turn += if (isBack) -1 else 1; stepped = true; error = null }
    fun enter(n: String?) {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try { container.flows.continueGuest(n) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = OnboardingText.friendlyError(e.message ?: e.toString()); busy = false }
        }
    }
    BackHandler((screen == "guestname" || screen == "signup" || screen == "signin") && !busy) { go("choose", true) }

    val targets = LocalIntroTargets.current
    val height = LocalConfiguration.current.screenHeightDp
    Box(Modifier.fillMaxSize().background(c.base).wallDrag(wall)) {
    CoverWall(wall, turn)
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(top = 10.dp)
            .verticalScroll(rememberScrollState()).heightIn(min = (height - 60).dp)
            .padding(start = 22.dp, end = 22.dp, bottom = 28.dp),
    ) {
        Row(
            Modifier.padding(top = 4.dp).graphicsLayer { alpha = if (targets?.hidden == true) 0f else 1f },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val reduce = LocalAppearance.current.reduceMotion
            EyeLogo(32.dp, { reduce }, Modifier.onGloballyPositioned { targets?.mark = it.boundsInRoot() })
            Image(
                painterResource(R.drawable.blutheist_wordmark), "Blutheist",
                Modifier.height(20.dp).onGloballyPositioned { targets?.word = it.boundsInRoot() },
                colorFilter = if (c.base.red > 0.5f) ColorFilter.tint(c.inkHi) else null,
            )
        }
        Spacer(Modifier.weight(1f).heightIn(min = 24.dp))
        key(screen) {
            val base = if (stepped) 0 else 380
            val from = if (back) -10f else 10f
            fun d(i: Int) = base + i * 55
            Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                when (screen) {
                    "choose" -> {
                        val hero = (LocalConfiguration.current.screenWidthDp * 0.106f).coerceIn(34f, 46f).sp
                        val style = TextStyle(fontSize = hero, lineHeight = 1.04.em, fontWeight = FontWeight.Bold, color = c.inkHi)
                        Box(Modifier.clip(RoundedCornerShape(0.dp))) { Text("Stream what's new.", Modifier.enter(base, ms = 1100, line = true), style = style) }
                        Box(Modifier.clip(RoundedCornerShape(0.dp))) { Text("Play what's yours.", Modifier.enter(base + 90, ms = 1100, line = true), style = style.copy(color = c.inkHi.copy(alpha = 0.42f))) }
                        Text("One library for both. Free and open source.", Modifier.padding(top = 16.dp).enter(d(1), from), color = c.inkHi.copy(alpha = 0.62f), fontSize = 16.sp)
                        if (BuildConfig.ACCOUNTS_ENABLED) AccountWays(container, Modifier.padding(top = 32.dp).enter(d(2), from), ::go) { error = it }
                        Row(
                            Modifier.padding(top = if (BuildConfig.ACCOUNTS_ENABLED) 4.dp else 32.dp).enter(d(2), from).fillMaxWidth().height(64.dp).clip(RoundedCornerShape(16.dp))
                                .clickable(null, null) { go("guestname") },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(Modifier.size(40.dp).background(c.inkHi, RoundedCornerShape(10.dp)), Alignment.Center) { LucideIcon("HardDrive", 18.dp, c.onPrimary) }
                            Column(Modifier.weight(1f)) {
                                Text("Continue as guest", color = c.inkHi, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp)
                                Text("Everything stays on this device", color = c.inkHi.copy(alpha = 0.5f), fontSize = 13.sp, lineHeight = 18.sp)
                            }
                            LucideIcon("ArrowRight", 16.dp, c.inkHi.copy(alpha = 0.3f))
                        }
                    }
                    "guestname" -> {
                        LaunchedEffect(Unit) { if (name.isEmpty()) name = info.suggestedDisplayName ?: info.displayName.orEmpty() }
                        val problem = AccountValidators.displayNameProblem(name)
                        Row(
                            Modifier.enter(d(0), from).clip(CircleShape).clickable(null, null, enabled = !busy) { go("choose", true) }.padding(end = 12.dp).height(32.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) { LucideIcon("ArrowLeft", 16.dp, c.inkDim); Text("Back", color = c.inkDim, fontSize = 14.sp) }
                        Title("What should we call you?", "Everything stays on this device. It isn't backed up.", Modifier.padding(top = 16.dp).enter(d(1), from))
                        val tooLong = AccountValidators.normalizeDisplayName(name).let { it.codePointCount(0, it.length) } > AccountValidators.DISPLAY_NAME_MAX
                        Column(Modifier.enter(d(2), from).fillMaxWidth().background(c.inkHi.copy(alpha = 0.08f), RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Row {
                                Text("Display name", Modifier.weight(1f), color = c.inkDim, fontSize = 12.sp)
                                if (tooLong) Text("Up to ${AccountValidators.DISPLAY_NAME_MAX} characters", color = Color(0xFFFFB86B), fontSize = 12.sp)
                            }
                            BasicTextField(
                                name, { name = it }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true,
                                textStyle = TextStyle(color = c.inkHi, fontSize = 16.sp), cursorBrush = SolidColor(c.inkHi),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { if (problem == null) enter(name) }),
                                decorationBox = { field -> Box { if (name.isEmpty()) Text("Shown around Blutheist", color = c.inkDim, fontSize = 16.sp); field() } },
                            )
                        }
                        Pill(if (busy) "Starting…" else "Continue", !busy && problem == null, Modifier.padding(top = 24.dp).enter(d(3), from)) { enter(name) }
                        Text(
                            "Skip for now", Modifier.align(Alignment.CenterHorizontally).enter(d(4), from).clickable(null, null, enabled = !busy) { enter(null) }.padding(14.dp),
                            c.inkDim, 14.sp,
                        )
                    }
                    "signup", "signin", "pickusername" -> AccountStep(container, screen, ::go) { error = it }
                    "restoring" -> Title("Restoring your library", "Your playlists, likes and history are coming back from your account.", Modifier.enter(d(0), from))
                    else -> {
                        Title("Your guest library is still here", "We found it on this device, from an earlier install.", Modifier.enter(d(0), from))
                        Pill(if (busy) "Starting…" else "Continue as guest", !busy, Modifier.enter(d(1), from)) { enter(null) }
                    }
                }
                error?.let {
                    Text(it, Modifier.padding(top = 16.dp).enter(0, 0f, 200).fillMaxWidth().background(Color(0x1AE5484D), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 10.dp), color = Color(0xFFFF9B9E), fontSize = 13.sp)
                }
            }
        }
    }
}

}

@Composable
internal fun Title(title: String, lede: String, modifier: Modifier) {
    val c = LocalColors.current
    Column(modifier.padding(bottom = 28.dp)) {
        Text(title, color = c.inkHi, fontSize = 30.sp, lineHeight = 1.08.em, fontWeight = FontWeight.Bold)
        Text(lede, Modifier.padding(top = 12.dp), color = c.inkHi.copy(alpha = 0.62f), fontSize = 15.sp, lineHeight = 1.55.em)
    }
}

/** .ob-btn-primary */
@Composable
internal fun Pill(label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalColors.current
    Box(
        modifier.fillMaxWidth().height(48.dp).graphicsLayer { if (!enabled) this.alpha = 0.45f }.clip(CircleShape)
            .background(c.inkHi).clickable(null, null, enabled, onClick = onClick),
        Alignment.Center,
    ) { Text(label, color = c.onPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}
