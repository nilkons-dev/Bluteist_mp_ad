package com.blutheist.music.util

/** `runCatching` for callers that do not need the result: runs [block] and ignores anything it throws. */
inline fun runQuietly(block: () -> Unit) {
    try {
        block()
    } catch (e: Throwable) {
        com.blutheist.music.diag.DiagLog.log("quiet", "$e at ${e.stackTrace.firstOrNull()}") // DIAG
        // ignored on purpose, exactly like a discarded runCatching
    }
}
