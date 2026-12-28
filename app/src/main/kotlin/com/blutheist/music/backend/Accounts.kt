package com.blutheist.music.backend

import android.util.Log
import com.blutheist.music.data.DataFiles
import com.blutheist.music.data.SecretBox
import com.blutheist.music.data.SessionInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** Account validation rules (src/lib/account-validators.ts) — shared by the sign-in screens (live feedback) and [Accounts]. */
object AccountValidators {
    const val USERNAME_MIN = 3
    const val USERNAME_MAX = 20
    const val PASSWORD_MIN = 8
    const val DISPLAY_NAME_MAX = 30
    private val USERNAME_RE = Regex("^[a-zA-Z0-9_@]+$")

    private fun jsSpace(c: Char) = c in "\u0009\u000A\u000B\u000C\u000D\u0020\u00A0\u1680\u2028\u2029\u202F\u205F\u3000\uFEFF" || c in '\u2000'..'\u200A'

    /** Canonical form stored in the database and used for lookups. */
    fun normalizeUsername(u: String): String = u.trim { jsSpace(it) }.lowercase(Locale.ROOT)

    fun usernameTypable(u: String): String = u.replace(Regex("[^a-zA-Z0-9_@]"), "").take(USERNAME_MAX)

    fun usernameProblem(username: String): String? {
        val clean = normalizeUsername(username)
        if (clean.length < USERNAME_MIN) return "Username must be at least $USERNAME_MIN characters."
        if (clean.length > USERNAME_MAX) return "Username must be at most $USERNAME_MAX characters."
        if (!USERNAME_RE.matches(clean)) return "Use letters, numbers, _ and @ only."
        return null
    }

    fun passwordProblem(password: String): String? = if (password.length < PASSWORD_MIN) "Password must be at least $PASSWORD_MIN characters." else null

    /** Line breaks, tabs and other control characters become spaces, runs of spaces one, then trimmed. */
    fun normalizeDisplayName(name: String): String {
        val noCtl = name.replace(Regex("[\\u0000-\\u001f\\u007f-\\u009f]"), " ")
        val sb = StringBuilder()
        var prevSpace = false
        for (c in noCtl) {
            if (jsSpace(c)) { if (!prevSpace) sb.append(' '); prevSpace = true } else { sb.append(c); prevSpace = false }
        }
        return sb.toString().trim { jsSpace(it) }
    }

    fun displayNameProblem(name: String): String? {
        val clean = normalizeDisplayName(name)
        if (clean.isEmpty()) return "Enter a display name."
        if (clean.codePointCount(0, clean.length) > DISPLAY_NAME_MAX) return "Display names can be up to $DISPLAY_NAME_MAX characters."
        return null
    }

    /** `supabase.ts` `syntheticEmail` (config.ts): a namespace that never collides with real addresses. */
    fun syntheticEmail(username: String): String = "${username.lowercase(Locale.ROOT).replace("@", "--")}@users.bytune.local"
}

/** The profile marker kept on this device (guest or signed-in); the `profile` store. */
@Serializable
data class LocalProfile(
    val mode: String,
    val userId: String? = null,
    val username: String? = null,
    /** Google sign-ins start with an auto username until the listener picks one. */
    val pendingUsername: Boolean? = null,
    val displayName: String? = null,
    /** Saved here while the server couldn't take it: sent at the next sync. */
    val displayNamePending: Boolean? = null,
    val suggestedDisplayName: String? = null,
    val deviceId: String = "",
    val createdAt: Long = 0,
)

/**
 * Accounts (electron/supabase.ts): username + password, Google (PKCE through the browser, back over `blutheist://oauth/callback`),
 * and guest. Session tokens are sealed with the Android Keystore into the local `auth` store. The wire protocol is [Supabase].
 * The app runs guest-only while `BuildConfig.ACCOUNTS_ENABLED` is false (as the original does); every call that needs the
 * server then fails with "Accounts aren't available in this build."
 */
class Accounts(
    private val files: DataFiles,
    private val secrets: SecretBox,
    /** null in a build without Blutheist's Supabase project. */
    private val client: Supabase?,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val oauthRedirect: String = OAUTH_REDIRECT,
) {
    companion object {
        const val OAUTH_REDIRECT = "blutheist://oauth/callback"
        private const val TAG = "Accounts"
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    }

    @Volatile private var carriedName: String? = null
    private var autoRefresh: Job? = null

    init {
        client?.onSession = { s -> scope.launch { persistSession(s) } }
    }

    private fun sb(): Supabase = client ?: throw IllegalStateException("Accounts aren't available in this build.")
    private val currentSession get() = client?.session

    /** Restore a sealed session (if any) at boot. */
    suspend fun initAuth() {
        val c = client ?: return
        val sealed = ((files.read("auth") as? JsonObject)?.get("sealed") as? JsonPrimitive)?.contentOrNull ?: return
        val raw = secrets.open(sealed)
        if (raw.isEmpty()) return
        try {
            val stored = AuthSession.fromJson(json.parseToJsonElement(raw) as JsonObject, now()) ?: return
            c.restore(stored)
            startAutoRefresh()
        } catch (e: Exception) {
            Log.w(TAG, "unreadable stored session: ${e.message}")
        }
    }

    /** supabase-js `autoRefreshToken`: renew the access token a couple of minutes before it expires. */
    private fun startAutoRefresh() {
        val c = client ?: return
        autoRefresh?.cancel()
        autoRefresh = scope.launch {
            while (true) {
                val exp = c.session?.expiresAt ?: 0L
                val wait = if (exp > 0) (exp * 1000 - now() - 120_000).coerceAtLeast(30_000) else 600_000
                delay(wait)
                if (c.session == null) break
                try { c.refresh() } catch (_: Exception) { /* offline: try again next round */ }
            }
        }
    }

    private suspend fun persistSession(s: AuthSession?) {
        try {
            if (s == null) files.write("auth", null)
            else files.write("auth", buildJsonObject { put("sealed", secrets.seal(s.toJson().toString())) })
        } catch (e: Exception) { Log.w(TAG, "session not saved: ${e.message}") }
    }

    /* ---------------- local profile ---------------- */

    fun readProfile(): LocalProfile? = try {
        files.read("profile")?.takeIf { it is JsonObject }?.let { json.decodeFromJsonElement(LocalProfile.serializer(), it) }
    } catch (_: Exception) { null }

    private fun newDeviceId(): String = "dev_${java.lang.Long.toString(now(), 36)}_${java.lang.Long.toString((Math.random() * 2.8e12).toLong() + 1, 36).padStart(8, '0').take(8)}"

    private suspend fun writeProfile(change: (LocalProfile) -> LocalProfile): LocalProfile {
        val existing = readProfile()
        val base = existing ?: LocalProfile(mode = "guest", deviceId = newDeviceId(), createdAt = now())
        val next = change(base).let { if (it.deviceId.isEmpty()) it.copy(deviceId = newDeviceId()) else it }
        files.write("profile", json.encodeToJsonElement(LocalProfile.serializer(), next))
        return next
    }

    fun sessionInfo(): SessionInfo {
        val profile = readProfile() ?: return SessionInfo(suggestedDisplayName = carriedName)
        if (profile.mode == "guest") return SessionInfo(mode = "guest", displayName = profile.displayName)
        return SessionInfo(
            mode = "account",
            userId = currentSession?.userId?.takeIf { it.isNotEmpty() } ?: profile.userId,
            username = profile.username,
            displayName = profile.displayName,
            needsUsername = profile.pendingUsername == true,
            suggestedDisplayName = if (profile.pendingUsername == true) profile.suggestedDisplayName else null,
        )
    }

    /** The profile for an account just signed in: its display name is the account's own, and a guest's carried name is used up. */
    private suspend fun accountProfile(userId: String, patch: (LocalProfile) -> LocalProfile): LocalProfile {
        carriedName = null
        val same = readProfile()?.userId == userId
        return writeProfile { p ->
            val cleared = if (same) p else p.copy(displayName = null, displayNamePending = null, suggestedDisplayName = null)
            patch(cleared).copy(mode = "account", userId = userId)
        }
    }

    /**
     * The user id cloud operations may act as: a LIVE verified session whose user matches the profile marker. The profile
     * fallback of [sessionInfo] is display-only — a stale or expired token must never authorize another identity's rows.
     */
    fun authenticatedUserId(): String? {
        val s = currentSession ?: return null
        if (s.userId.isEmpty() || s.accessToken.isEmpty()) return null
        if (s.expiresAt > 0 && s.expiresAt * 1000 <= now()) return null
        val profile = readProfile()
        if (profile?.mode != "account") return null
        return if (profile.userId == s.userId) s.userId else null
    }

    /* ---------------- display name ---------------- */

    private fun nameError(message: String): Exception =
        if (Regex("schema cache|could not find the table|does not exist", RegexOption.IGNORE_CASE).containsMatchIn(message)) IllegalStateException("Display names aren't set up on Blutheist's server yet.")
        else IllegalStateException(message)

    private suspend fun fetchDisplayName(userId: String): String? = try {
        (sb().maybeSingle("display_names", "name", mapOf("user_id" to userId))?.get("name") as? JsonPrimitive)?.takeIf { it.isString }?.content
    } catch (e: SupabaseException) { throw nameError(e.message ?: "") }

    private suspend fun pushDisplayName(userId: String, name: String) {
        try { sb().upsertRow("display_names", buildJsonObject { put("user_id", userId); put("name", name) }) }
        catch (e: SupabaseException) { throw nameError(e.message ?: "") }
    }

    /** Writes only while the profile is still this account's: an answer after a sign-out mustn't sign it back in. */
    private suspend fun patchAccount(userId: String, patch: (LocalProfile) -> LocalProfile) {
        val p = readProfile()
        if (p?.mode == "account" && p.userId == userId) writeProfile { patch(it).copy(mode = "account") }
    }

    /** A new account's name: to the server, or (it can't take it now) kept here and sent at the next sync. */
    private suspend fun claimDisplayName(userId: String, name: String) {
        var pending = false
        try { pushDisplayName(userId, name) } catch (e: Exception) { pending = true; Log.w(TAG, "display name not saved on the server yet: ${e.message}") }
        patchAccount(userId) { it.copy(displayName = name, displayNamePending = if (pending) true else null, suggestedDisplayName = null) }
    }

    /** Settings: an account's name goes to the server first (every device and room gets it there); a guest's stays here. */
    suspend fun setDisplayName(raw: String): SessionInfo {
        val name = AccountValidators.normalizeDisplayName(raw)
        AccountValidators.displayNameProblem(name)?.let { throw IllegalArgumentException(it) }
        val profile = readProfile()
        if (profile?.mode == "guest") { writeProfile { it.copy(mode = "guest", displayName = name) }; return sessionInfo() }
        val userId = authenticatedUserId()
        if (profile?.mode != "account" || userId == null) throw IllegalStateException("Sign in again to change your display name.")
        pushDisplayName(userId, name)
        patchAccount(userId) { it.copy(displayName = name, displayNamePending = null) }
        return sessionInfo()
    }

    /** Puts this device's copy of the account's name in step with the server's. True when the name shown here changed. */
    suspend fun syncDisplayName(): Boolean {
        val profile = readProfile()
        val userId = authenticatedUserId()
        if (profile?.mode != "account" || userId == null) return false
        return try {
            if (profile.displayNamePending == true && profile.displayName != null) {
                pushDisplayName(userId, profile.displayName)
                patchAccount(userId) { it.copy(displayNamePending = null) }
                false
            } else {
                val remote = fetchDisplayName(userId)
                if (remote == profile.displayName) false
                else { patchAccount(userId) { it.copy(displayName = remote) }; true }
            }
        } catch (e: Exception) { Log.w(TAG, "display name sync failed: ${e.message}"); false }
    }

    /* ---------------- username + password ---------------- */

    fun validateUsername(username: String): String? = AccountValidators.usernameProblem(username)

    /** Is the name free? Hits the `profiles` table's UNIQUE backing index. */
    suspend fun usernameAvailable(username: String): Boolean =
        sb().maybeSingle("profiles", "username", mapOf("username" to AccountValidators.normalizeUsername(username))) == null

    /** For renaming / first-time claim by a signed-in user: free unless it belongs to someone ELSE. */
    suspend fun usernameAvailableToUser(username: String, userId: String?): Boolean {
        val row = sb().maybeSingle("profiles", "id", mapOf("username" to AccountValidators.normalizeUsername(username)))
        return row == null || (userId != null && (row["id"] as? JsonPrimitive)?.contentOrNull == userId)
    }

    suspend fun signUp(username: String, password: String, displayName: String): SessionInfo {
        val clean = AccountValidators.normalizeUsername(username)
        val name = AccountValidators.normalizeDisplayName(displayName)
        (AccountValidators.usernameProblem(clean) ?: AccountValidators.passwordProblem(password) ?: AccountValidators.displayNameProblem(name))?.let { throw IllegalArgumentException(it) }
        if (!usernameAvailable(clean)) throw IllegalStateException("That username is already taken.")
        val r = try { sb().signUp(AccountValidators.syntheticEmail(clean), password) } catch (e: SupabaseException) { throw IllegalStateException(e.message) }
        val userId = r.userId ?: throw IllegalStateException("Sign-up failed — no user returned.")
        // Claim the username; the UNIQUE constraint makes double-claims impossible.
        try { sb().insert("profiles", buildJsonObject { put("id", userId); put("username", clean) }) } catch (e: SupabaseException) { throw IllegalStateException(e.message) }
        if (r.session == null) {
            // Project requires email confirmation — impossible for a synthetic address.
            throw IllegalStateException("Account created but email confirmation is enabled in Supabase. Disable 'Confirm email' in Authentication → Sign In / Providers.")
        }
        startAutoRefresh()
        val profile = accountProfile(userId) { it.copy(username = clean) }
        claimDisplayName(userId, name)
        return SessionInfo(mode = profile.mode, userId = userId, username = clean, displayName = name, isNewAccount = true)
    }

    suspend fun signIn(username: String, password: String): SessionInfo {
        val clean = AccountValidators.normalizeUsername(username)
        if (clean.isEmpty() || password.isEmpty()) throw IllegalArgumentException("Enter your username and password.")
        val s = try { sb().signInPassword(AccountValidators.syntheticEmail(clean), password) } catch (e: SupabaseException) { throw IllegalStateException("Wrong username or password.") }
        startAutoRefresh()
        val profile = accountProfile(s.userId) { it.copy(username = clean) }
        return SessionInfo(mode = profile.mode, userId = s.userId, username = profile.username ?: clean, isNewAccount = false)
    }

    /* ---------------- Google (PKCE through the browser) ---------------- */

    private class PendingOAuth(val verifier: String, val result: CompletableDeferred<SessionInfo>)
    private var pending: PendingOAuth? = null
    /** Valid callbacks that arrived while no flow was waiting (a very fast redirect can beat the registration). */
    private val earlyCallbacks = ArrayList<String>()

    /**
     * Starts Google sign-in: [openBrowser] gets the address to open; the answer arrives through [handleOAuthCallback]
     * (the `blutheist://oauth/callback` deep link). Gives up after 5 minutes.
     */
    suspend fun signInGoogle(openBrowser: (String) -> Unit): SessionInfo {
        val start = sb().startGoogle(oauthRedirect)
        val result = CompletableDeferred<SessionInfo>()
        val mine = PendingOAuth(start.verifier, result)
        synchronized(this) { pending = mine }
        val early = synchronized(this) { val last = earlyCallbacks.lastOrNull(); earlyCallbacks.clear(); last }
        if (early != null) {
            // A callback landed while this was starting — complete that sign-in instead of opening a second tab.
            scope.launch { try { handleOAuthCallback(early) } catch (e: Exception) { Log.w(TAG, "oauth callback: ${e.message}") } }
        } else {
            try { openBrowser(start.url) } catch (e: Exception) {
                synchronized(this) { if (pending === mine) pending = null }
                throw IllegalStateException(e.message ?: "Could not open the sign-in browser.")
            }
        }
        val info = withTimeoutOrNull(5 * 60 * 1000L) { result.await() }
        if (info == null) {
            synchronized(this) { if (pending === mine) pending = null }
            throw IllegalStateException("Google sign-in timed out. Please try again.")
        }
        return info
    }

    private fun queryOf(u: URI): Map<String, String> =
        (u.rawQuery ?: "").split('&').filter { it.isNotEmpty() }.associate {
            val i = it.indexOf('=')
            val k = URLDecoder.decode(if (i < 0) it else it.substring(0, i), "UTF-8")
            val v = if (i < 0) "" else URLDecoder.decode(it.substring(i + 1), "UTF-8")
            k to v
        }

    /** Deep-link entry point: the app hands over the callback URL. Only the exact registered redirect is accepted. */
    suspend fun handleOAuthCallback(url: String) {
        val parsed = try { URI(url) } catch (_: Exception) { return } // malformed input — ignore
        val redirect = URI(oauthRedirect)
        val q = try { queryOf(parsed) } catch (_: Exception) { return }
        val code = q["code"]
        if (parsed.scheme != redirect.scheme || parsed.host != redirect.host ||
            (parsed.path ?: "").trimEnd('/') != (redirect.path ?: "").trimEnd('/') ||
            parsed.rawUserInfo != null || (parsed.rawFragment?.isNotEmpty() == true) ||
            code == null || code.length > 512) return
        // The PKCE verifier belongs to the live request: a repeated callback or a cold launch cannot resume that flow,
        // but a VALID one is parked for a sign-in that is still starting up.
        val p = synchronized(this) {
            val cur = pending
            if (cur == null) { earlyCallbacks.add(url); if (earlyCallbacks.size > 3) earlyCallbacks.removeAt(0) } else pending = null
            cur
        } ?: return
        if (code.isEmpty()) {
            val err = IllegalStateException((q["error_description"] ?: "Google sign-in didn't complete.").take(300))
            p.result.completeExceptionally(err)
            throw err
        }
        try {
            p.result.complete(finishGoogleSignIn(code, p.verifier))
        } catch (e: Exception) {
            p.result.completeExceptionally(if (e is IllegalStateException) e else IllegalStateException("Google sign-in didn't complete."))
            throw e
        }
    }

    private fun base36(n: Int): String { val a = "abcdefghijklmnopqrstuvwxyz0123456789"; return (1..n).map { a[(Math.random() * a.length).toInt()] }.joinToString("") }

    private suspend fun finishGoogleSignIn(code: String, verifier: String): SessionInfo {
        val s = try { sb().exchangeCode(code, verifier) } catch (e: SupabaseException) { throw IllegalStateException(e.message) }
        startAutoRefresh()
        val userId = s.userId
        // Google users get their Google name (or email stem) as a default username if no profile row exists yet.
        fun meta(k: String) = (s.userMetadata[k] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
        var username = (meta("user_name") ?: meta("name") ?: "").replace(Regex("[^a-zA-Z0-9]"), "").lowercase(Locale.ROOT).take(20)
        if (username.length < 3) username = "user" + userId.take(8).replace(Regex("[^a-z0-9]"), "")
        val existing = try { sb().maybeSingle("profiles", "username", mapOf("id" to userId)) } catch (_: Exception) { null }
        if (existing == null) {
            var finalName = username
            var i = 0
            while (i < 5 && !usernameAvailable(finalName)) { finalName = username + base36(4); i++ }
            try { sb().insert("profiles", buildJsonObject { put("id", userId); put("username", finalName) }) } catch (e: SupabaseException) { Log.w(TAG, "profile insert failed: ${e.message}") }
            username = finalName
            // The display name offered with the username choice: the guest's own, else the name on the Google account.
            val fromGoogle = AccountValidators.normalizeDisplayName(
                AccountValidators.normalizeDisplayName(meta("full_name") ?: meta("name") ?: "").let { n -> n.codePoints().limit(AccountValidators.DISPLAY_NAME_MAX.toLong()).toArray().let { String(it, 0, it.size) } })
            val suggested = carriedName ?: fromGoogle.ifEmpty { null }
            // Fresh Google user — let them choose a real username once.
            val profile = accountProfile(userId) { it.copy(username = username, pendingUsername = true, suggestedDisplayName = suggested) }
            return SessionInfo(mode = profile.mode, userId = userId, username = username, needsUsername = true, isNewAccount = true)
        }
        username = (existing["username"] as? JsonPrimitive)?.contentOrNull ?: username
        val profile = accountProfile(userId) { it.copy(username = username) }
        return SessionInfo(mode = profile.mode, userId = userId, username = username, isNewAccount = false)
    }

    /** One-time username choice for Google sign-ups (Settings renames through here too). */
    suspend fun setUsername(username: String, displayName: String? = null): SessionInfo {
        val clean = AccountValidators.normalizeUsername(username)
        val name = displayName?.let { AccountValidators.normalizeDisplayName(it) }
        (AccountValidators.usernameProblem(clean) ?: name?.let { AccountValidators.displayNameProblem(it) })?.let { throw IllegalArgumentException(it) }
        val profile = readProfile()
        val userId = sessionInfo().userId ?: profile?.userId
        if (profile?.mode != "account" || userId == null) throw IllegalStateException("Sign in with Google first.")
        if (!usernameAvailableToUser(clean, userId)) throw IllegalStateException("That username is already in use.")
        try { sb().update("profiles", mapOf("id" to userId), buildJsonObject { put("username", clean) }) } catch (e: SupabaseException) { throw IllegalStateException(e.message) }
        val next = writeProfile { it.copy(mode = "account", username = clean, pendingUsername = false) }
        if (name != null) claimDisplayName(userId, name)
        return SessionInfo(mode = next.mode, userId = userId, username = clean)
    }

    /** Offline-safe escape from the pick-username screen: keep the auto name (and the display name, if one was given). */
    suspend fun skipUsernameClaim(displayName: String? = null): SessionInfo {
        val profile = readProfile()
        if (profile?.mode == "account" && profile.pendingUsername == true) {
            writeProfile { it.copy(mode = "account", pendingUsername = false, suggestedDisplayName = null) }
            val name = AccountValidators.normalizeDisplayName(displayName ?: "")
            if (profile.userId != null && AccountValidators.displayNameProblem(name) == null) claimDisplayName(profile.userId, name)
        }
        return sessionInfo()
    }

    /* ---------------- guest + sign-out ---------------- */

    /** A guest's display name is optional: given, it's checked; left out, a guest keeps the one they had. */
    suspend fun continueAsGuest(displayName: String? = null): SessionInfo {
        val given = AccountValidators.normalizeDisplayName(displayName ?: "")
        if (given.isNotEmpty()) AccountValidators.displayNameProblem(given)?.let { throw IllegalArgumentException(it) }
        // An account session must not survive a switch to guest: drop the live session and its sealed copy.
        autoRefresh?.cancel()
        client?.session = null
        files.write("auth", null)
        val was = readProfile()
        val kept = if (was?.mode == "guest") was.displayName else carriedName
        val profile = writeProfile { it.copy(mode = "guest", userId = null, username = null, pendingUsername = null, displayName = given.ifEmpty { kept }, displayNamePending = null, suggestedDisplayName = null) }
        carriedName = null
        return SessionInfo(mode = profile.mode, displayName = profile.displayName)
    }

    /** Wipe the guest marker so onboarding shows ("Sign in instead"). The guest's name is offered at sign-up. */
    suspend fun clearGuestProfile() {
        val profile = readProfile()
        if (profile?.mode == "guest") {
            carriedName = profile.displayName
            files.write("profile", null)
        }
    }

    suspend fun signOut(): SessionInfo {
        autoRefresh?.cancel()
        try { client?.signOut() } catch (_: Exception) { /* offline — clear locally anyway */ }
        // The local session mirror and sealed copy are cleared unconditionally: an offline sign-out can never leave an authorizing session behind.
        client?.session = null
        persistSession(null)
        // Signing out returns to onboarding; data stays on disk.
        files.write("profile", null)
        return SessionInfo()
    }
}
