package com.blutheist.music.util

import kotlinx.coroutines.CoroutineExceptionHandler

/**
 * The safety net of the app's long-lived scopes: background work that fails is logged and the app carries on. Without
 * it, one unexpected exception in any coroutine of these scopes ends the process.
 */
val LogFailures = CoroutineExceptionHandler { _, error ->
    runQuietly { android.util.Log.e("Blutheist", "background task failed", error) }
}
