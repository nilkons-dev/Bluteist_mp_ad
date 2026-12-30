package com.blutheist.music

import com.blutheist.music.backend.AccountValidators
import com.blutheist.music.data.SessionInfo
import kotlinx.coroutines.CancellationException

/**
 * The sign-in / sign-out / reset sequences of electron/main.ts (`signIn`, `auth:continueGuest`, `auth:signOut`, `app:resetData`),
 * step for step. Every one runs inside the data-transition queue, so no store write can slip between the steps. Where the
 * original reloaded its window, every store re-reads its file ([AppContainer.rehydrate]).
 */
class AccountFlows(private val c: AppContainer) {
    val accounts get() = c.accounts

    suspend fun signUp(username: String, password: String, displayName: String?): SessionInfo =
        signIn { c.accounts.signUp(username, password, displayName.orEmpty()) }

    suspend fun signIn(username: String, password: String): SessionInfo = signIn { c.accounts.signIn(username, password) }

    suspend fun signInGoogle(openBrowser: (String) -> Unit): SessionInfo = signIn { c.accounts.signInGoogle(openBrowser) }

    /**
     * Guest data migrates ONLY into an account being created here (`isNewAccount`): signing into an existing account brings
     * that account's own cloud copy forward and never mixes the previous guest session into it.
     */
    private suspend fun signIn(authenticate: suspend () -> SessionInfo): SessionInfo = c.transition.serialize {
        c.writer.flushAll()
        // A room belongs to the account in it: leave while that account can still say so.
        try { c.rooms.leaveRoom() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        val previous = c.transition.currentOwner()
        val info = authenticate()
        val migrateGuest = previous == "guest" && info.isNewAccount
        c.transition.changeOwner(info.userId ?: "guest", migrateGuest)
        if (previous != info.userId) {
            c.sync.resetSyncState(info.userId)
            c.stats.reloadStore()
        }
        // Spotify is kept per owner; a guest's goes along with their library.
        if (migrateGuest && info.userId != null) c.spotify.moveGuest(info.userId)
        // The account's display name comes from the server (or one saved here while it couldn't take it goes up).
        c.accounts.syncDisplayName()
        try { c.sync.syncNowExclusive() } catch (e: CancellationException) { throw e } catch (e: Exception) { c.sync.noteSyncFailure(e) }
        c.rehydrate()
        c.reloadSpotify()
        c.refreshSession()
        info
    }

    suspend fun setUsername(username: String, displayName: String?): SessionInfo = claim { c.accounts.setUsername(username, displayName) }

    suspend fun skipUsername(displayName: String?): SessionInfo = claim { c.accounts.skipUsernameClaim(displayName) }

    private suspend fun claim(step: suspend () -> SessionInfo): SessionInfo = c.transition.serialize {
        val info = step()
        try { c.sync.syncNowExclusive() } catch (e: CancellationException) { throw e } catch (e: Exception) { c.sync.noteSyncFailure(e) }
        c.rehydrate()
        c.refreshSession()
        info
    }

    suspend fun continueGuest(displayName: String?): SessionInfo = c.transition.serialize {
        // Checked before anything switches: a name that can't be kept stops the whole step.
        val name = AccountValidators.normalizeDisplayName(displayName.orEmpty())
        val problem = if (name.isNotEmpty()) AccountValidators.displayNameProblem(name) else null
        if (problem != null) throw IllegalArgumentException(problem)
        c.transition.changeOwner("guest", false)
        c.sync.resetSyncState()
        c.stats.reloadStore()
        val info = c.accounts.continueAsGuest(name.ifEmpty { null })
        c.rehydrate()
        c.reloadSpotify()
        c.refreshSession()
        info
    }

    suspend fun signOut(): SessionInfo = c.transition.serialize {
        c.writer.flushAll()
        try { c.sync.syncNowExclusive() } catch (e: CancellationException) { throw e } catch (e: Exception) { c.sync.noteSyncFailure(e) }
        try { c.rooms.leaveRoom() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        val info = c.accounts.signOut()
        c.transition.changeOwner("guest", false)
        c.sync.resetSyncState()
        c.stats.reloadStore()
        c.rehydrate()
        c.reloadSpotify()
        c.refreshSession()
        info
    }

    /** Settings → reset all data. Downloaded audio is the user's own and stays. */
    suspend fun resetData() = c.transition.serialize {
        c.dataResetActive = true
        try { resetDataSteps() } finally { c.dataResetActive = false }
    }

    private suspend fun resetDataSteps() {
        try { c.rooms.leaveRoom() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        c.transition.invalidateResetDocuments()
        c.sync.resetSyncState()
        c.accounts.signOut()
        c.stats.resetStats()
        c.downloads.reset()
        c.localLibrary.reset()
        c.spotify.forgetAll()
        c.ytMusic.disconnect()
        c.writer.discardAll()
        c.files.resetAll(listOf(c.localArt.dir))
        c.downloadedFiles.noteLibrary(null)
        c.rehydrate()
        c.reloadSpotify()
        c.reloadYtMusic()
        c.refreshSession()
    }
}
