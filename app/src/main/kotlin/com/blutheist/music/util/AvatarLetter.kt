package com.blutheist.music.util

import com.blutheist.music.backend.JsSpace

/** Port of lib/avatar.ts `avatarFor`: the colour and initial shown for a profile. */
object AvatarLetter {
    private val COLORS = longArrayOf(
        0xFFD97757, 0xFFE0A458, 0xFFD4C95A, 0xFF8FC74F, 0xFF5FC9A2,
        0xFF59A5D8, 0xFF8F9BF4, 0xFFC58AF9, 0xFFE17BB0, 0xFFE06C75,
    )

    /** ARGB colour (FNV-1a of the account name, so an account keeps its colour) and the letter. */
    fun of(account: Boolean, username: String?, shown: String?): Pair<Long, String> {
        val name = username?.let(JsSpace::trim).orEmpty()
        val seed = if (account && name.isNotEmpty()) name.lowercase() else "guest"
        var h = 0x811c9dc5.toInt()
        for (c in seed) h = (h xor c.code) * 0x01000193
        val color = COLORS[(h.toLong() and 0xffffffffL).rem(COLORS.size).toInt()]
        val letter = if (shown.isNullOrEmpty()) "G" else String(Character.toChars(shown.codePointAt(0))).uppercase()
        return color to letter
    }
}
