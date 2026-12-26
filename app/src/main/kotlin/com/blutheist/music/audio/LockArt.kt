package com.blutheist.music.audio

/**
 * Port of lib/lockArt.ts (with `resolveLocalArt` from lib/localArt.ts): the cover address the lock-screen card can load
 * for a song, or "" when there is none. A local cover resolves to its file in the art folder, where the original used
 * the loopback server; like that address, it is dropped while offline.
 */
object LockArt {
    private val LOCALART = Regex("^localart://([a-f0-9]{16}\\.(?:jpg|png))$", RegexOption.IGNORE_CASE)

    /** [src] is the already upgraded artwork URL; [localUri] gives the address of an extracted cover, or null when it is gone. */
    fun address(src: String, offline: Boolean, localUri: (String) -> String?): String {
        if (src.isEmpty()) return ""
        val local = LOCALART.matchEntire(src.trim())?.let { localUri(it.groupValues[1].lowercase()) }
        val out = local ?: src
        if (out.startsWith("localart:", ignoreCase = true)) return ""
        val web = out.startsWith("http:", ignoreCase = true) || out.startsWith("https:", ignoreCase = true)
        if (offline && (web || local != null)) return ""
        return if (web || local != null || out.startsWith("data:", ignoreCase = true)) out else ""
    }
}
