package com.blutheist.music.backend

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.net.URLEncoder
import kotlin.math.floor

/** JavaScript string / number semantics the ported provider code relies on. */
internal object JsText {
    fun isSpace(c: Char): Boolean = JsSpace.isSpace(c)

    fun trim(s: String): String = JsSpace.trim(s)

    /** Body of a regex character class equal to JS `\\s` (Java's own `\\s` is ASCII-only). */
    const val JS_S = "\\t\\n\\u000B\\u000C\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"

    /** `Math.round`: halves toward +∞. */
    fun round(x: Double): Double = floor(x + 0.5)

    /** `encodeURIComponent`. */
    fun encodeUriComponent(s: String): String =
        URLEncoder.encode(s, "UTF-8").replace("+", "%20").replace("%21", "!").replace("%27", "'")
            .replace("%28", "(").replace("%29", ")").replace("%7E", "~")

    /** `new URLSearchParams(pairs).toString()` (application/x-www-form-urlencoded, insertion order). */
    fun query(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) -> URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8") }
}

/** `String(x ?? "")` for the primitives a provider sends. */
internal fun JsonElement?.jsString(): String = when (this) {
    null, is JsonNull -> ""
    is JsonPrimitive -> content
    else -> toString()
}

internal fun JsonObject.str(key: String): String = this[key].jsString()

/** `Number(x) || 0`. */
internal fun JsonElement?.jsNumberOrZero(): Double {
    val p = this as? JsonPrimitive ?: return 0.0
    val d = p.doubleOrNull ?: p.content.trim().toDoubleOrNull() ?: return 0.0
    return if (d.isNaN()) 0.0 else d
}
