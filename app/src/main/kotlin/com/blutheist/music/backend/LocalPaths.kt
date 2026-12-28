package com.blutheist.music.backend

/** Ported from electron/local-paths.ts. */
object LocalPaths {
    private fun norm(s: String?): String = (s ?: "").replace('\\', '/').trimEnd('/').lowercase()

    /**
     * True when [child] is [root] itself or lives anywhere inside it. Back- and forward-slash roots compare equal and
     * matching is case-insensitive like the track ids, so a folder can never claim the same file twice.
     */
    fun isUnderPath(child: String?, root: String?): Boolean {
        val c = norm(child); val r = norm(root)
        if (c.isEmpty() || r.isEmpty()) return false
        return c == r || c.startsWith("$r/")
    }
}
