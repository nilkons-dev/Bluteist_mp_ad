package com.blutheist.music.ui.onboarding

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blutheist.music.AppContainer
import com.blutheist.music.backend.AccountValidators
import com.blutheist.music.ui.OnboardingText
import com.blutheist.music.ui.icons.LucideIcon
import com.blutheist.music.ui.theme.LocalColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One account call at a time; a failure becomes the step's error line. */
@Composable
private fun rememberRunner(onError: (String?) -> Unit): Pair<Boolean, (suspend () -> Unit) -> Unit> {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    return busy to { block ->
        if (!busy) {
            busy = true; onError(null)
            scope.launch {
                try { block() }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { onError(OnboardingText.friendlyError(e.message ?: e.toString())) }
                busy = false
            }
        }
    }
}

@Composable
private fun google(container: AppContainer): suspend () -> Boolean {
    val context = LocalContext.current
    return { container.flows.signInGoogle { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it))) }.needsUsername }
}

@Composable
internal fun AccountWays(container: AppContainer, modifier: Modifier, go: (String, Boolean) -> Unit, onError: (String?) -> Unit) {
    val (busy, run) = rememberRunner(onError)
    val signInGoogle = google(container)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Way("Cloud", "Create an account", "Keeps your library in sync on every device", !busy) { go("signup", false) }
        Way("Cloud", "Continue with Google", if (busy) "Finish in your browser" else "Sign in or sign up through your browser", !busy) {
            run { if (signInGoogle()) go("pickusername", false) }
        }
        Way("KeyRound", "Sign in", "With your Blutheist username and password", !busy) { go("signin", false) }
    }
}

@Composable
private fun Way(icon: String, title: String, note: String, enabled: Boolean, onClick: () -> Unit) {
    val c = LocalColors.current
    Row(Modifier.fillMaxWidth().height(64.dp).clickable(null, null, enabled, onClick = onClick), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.padding(top = 12.dp).size(40.dp).background(c.inkHi.copy(alpha = 0.08f), RoundedCornerShape(10.dp)).padding(11.dp)) { LucideIcon(icon, 18.dp, c.inkHi) }
        Column(Modifier.padding(top = 13.dp)) {
            Text(title, color = c.inkHi, fontSize = 15.sp)
            Text(note, color = c.inkHi.copy(alpha = 0.5f), fontSize = 13.sp)
        }
    }
}

@Composable
private fun Field(label: String, value: String, enabled: Boolean, status: String = "", password: Boolean = false, onChange: (String) -> Unit) {
    val c = LocalColors.current
    var show by remember { mutableStateOf(false) }
    Column(Modifier.padding(bottom = 10.dp).fillMaxWidth().background(c.inkHi.copy(alpha = 0.08f), RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row {
            Text(label, Modifier.weight(1f), color = c.inkDim, fontSize = 12.sp)
            Text(status, color = c.inkDim, fontSize = 12.sp)
        }
        Row {
            BasicTextField(
                value, onChange, Modifier.weight(1f), enabled = enabled, singleLine = true,
                textStyle = TextStyle(color = c.inkHi, fontSize = 16.sp), cursorBrush = SolidColor(c.inkHi),
                visualTransformation = if (password && !show) PasswordVisualTransformation() else VisualTransformation.None,
            )
            if (password) Box(Modifier.clickable(null, null) { show = !show }) { LucideIcon(if (show) "EyeOff" else "Eye", 16.dp, c.inkDim) }
        }
    }
}

/** signup / signin (UsernamePasswordForm) and pickusername (PickUsernameContent). */
@Composable
internal fun AccountStep(container: AppContainer, step: String, go: (String, Boolean) -> Unit, onError: (String?) -> Unit) {
    val c = LocalColors.current
    val info by container.session.info.collectAsState()
    val signup = step == "signup"
    val pick = step == "pickusername"
    var name by remember { mutableStateOf(info.suggestedDisplayName ?: info.displayName.orEmpty()) }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf(false) }
    var free by remember { mutableStateOf<Boolean?>(null) }
    val (busy, run) = rememberRunner(onError)
    val signInGoogle = google(container)
    val format = if ((signup || pick) && user.isNotEmpty()) AccountValidators.usernameProblem(user) else null
    // 450ms debounce; a newer keystroke cancels the older check
    LaunchedEffect(user, step) {
        checked = false; free = null
        checking = (signup || pick) && format == null && user.length >= AccountValidators.USERNAME_MIN
        if (checking) {
            delay(450)
            free = try { container.accounts.usernameAvailable(user) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            checking = false; checked = true
        }
    }
    val nameProblem = if (signup || pick) AccountValidators.displayNameProblem(name) else null
    val named = user.length >= AccountValidators.USERNAME_MIN
    val ready = !busy && named && (
        if (step == "signin") pass.isNotEmpty()
        else free != false || !checked
    ) && format == null && nameProblem == null && (!signup || (pass.isNotEmpty() && confirm.isNotEmpty()))

    if (!pick) Text("Back", Modifier.clickable(null, null, enabled = !busy) { go("choose", true) }.padding(vertical = 8.dp), color = c.inkDim, fontSize = 14.sp)
    Title(
        if (pick) "Choose a username" else if (signup) "Create your account" else "Sign in",
        if (pick) "It's how you sign in. You can change it later." else if (signup) "No email needed, but a lost password can't be reset." else "",
        Modifier,
    )
    if (signup || pick) Field("Display name", name, !busy) { name = it }
    Field("Username", user, !busy, if (signup || pick) OnboardingText.usernameStatus(format, checking, checked, free) else "") { user = AccountValidators.usernameTypable(it) }
    if (!pick) Field("Password", pass, !busy, password = true) { pass = it }
    if (signup) Field("Confirm password", confirm, !busy, password = true) { confirm = it }
    val label = when {
        pick -> if (busy) "Saving…" else "Continue"
        signup -> if (busy) "Creating account…" else "Create account"
        else -> if (busy) "Signing in…" else "Sign in"
    }
    Pill(label, ready, Modifier.padding(top = 14.dp)) {
        val problem = if (signup) AccountValidators.passwordProblem(pass) ?: (if (pass != confirm) "Passwords don't match." else null) else null
        if (problem != null) onError(problem)
        else run {
            when {
                pick -> container.flows.setUsername(user, name)
                signup -> if (container.flows.signUp(user, pass, name).needsUsername) go("pickusername", false)
                else -> if (container.flows.signIn(user, pass).needsUsername) go("pickusername", false)
            }
        }
    }
    if (pick) {
        Text("Skip for now", Modifier.clickable(null, null, enabled = !busy) { run { container.flows.skipUsername(name) } }.padding(14.dp), color = c.inkDim, fontSize = 14.sp)
    } else {
        Pill("Continue with Google", !busy, Modifier.padding(top = 8.dp)) { run { if (signInGoogle()) go("pickusername", false) } }
        Text(
            if (signup) "Already have an account? Sign in" else "New to Blutheist? Create an account",
            Modifier.clickable(null, null, enabled = !busy) { go(if (signup) "signin" else "signup", false) }.padding(vertical = 14.dp),
            color = c.inkDim, fontSize = 14.sp,
        )
    }
}
