package com.blutheist.music.util

import com.blutheist.music.backend.JsSpace

/**
 * Port of lib/avatars.ts (pure part): the ten built-in profile pictures and the text that records a choice.
 * A choice is "b:" + a built-in id, or "c:" + a small data: image of the person's own. Anything else is not a choice.
 */
object AvatarChoices {
    data class BuiltIn(val id: String, val name: String)

    val ALL: List<BuiltIn> = listOf(
        BuiltIn("01_leaping_cat", "Leaping Cat"), BuiltIn("02_big_ears", "Big Ears"), BuiltIn("03_sleepy_cat", "Sleepy Cat"),
        BuiltIn("04_hypno_cat", "Hypno Cat"), BuiltIn("05_curious_cat", "Curious Cat"), BuiltIn("06_long_legs", "Long Legs"),
        BuiltIn("07_sly_cat", "Sly Cat"), BuiltIn("08_peeping_cat", "Peeping Cat"), BuiltIn("09_grumpy_cat", "Grumpy Cat"),
        BuiltIn("10_shy_cat", "Shy Cat"),
    )

    private const val CUSTOM_MAX = 400_000
    private const val CUSTOM_PREFIX = "c:data:image/"

    fun isChoice(v: String?): Boolean {
        if (v == null) return false
        if (v.startsWith("b:")) return ALL.any { it.id == v.substring(2) }
        return v.startsWith(CUSTOM_PREFIX) && v.length <= CUSTOM_MAX
    }

    fun builtIn(id: String) = "b:$id"
    fun custom(dataUrl: String) = "c:$dataUrl"

    /** The built-in picture's id a choice stands for; null for a custom one or a non-choice. */
    fun builtInId(choice: String?): String? = if (isChoice(choice) && choice!!.startsWith("b:")) choice.substring(2) else null

    /** The data: URL of a custom picture; null for a built-in one or a non-choice. */
    fun customDataUrl(choice: String?): String? = if (isChoice(choice) && choice!!.startsWith("c:")) choice.substring(2) else null

    /** One of the ten, at random ([rand] in 0..1 is a parameter so a test can steer it). */
    fun random(rand: () -> Double = Math::random): String {
        val i = minOf(ALL.size - 1, maxOf(0, Math.floor(rand() * ALL.size).toInt()))
        return builtIn(ALL[i].id)
    }

    /** Whose picture it is: an account by its username, a guest as "guest"; null while no one is signed in. */
    fun key(mode: String?, username: String?): String? {
        if (mode == "account") {
            val u = username?.let(JsSpace::trim).orEmpty()
            return if (u.isNotEmpty()) "a:${u.lowercase()}" else null
        }
        return if (mode == "guest") "guest" else null
    }
}
