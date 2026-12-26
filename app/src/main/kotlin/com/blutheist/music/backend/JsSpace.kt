package com.blutheist.music.backend

/** JavaScript whitespace, apart from [JsText] so that code with no library dependencies can use it. */
internal object JsSpace {
    /** ECMAScript WhiteSpace + LineTerminator (what `trim()` strips). Not Kotlin's isWhitespace: that differs at U+0085, U+001C–1F and U+FEFF. */
    fun isSpace(c: Char): Boolean = when (c) {
        '\t', '\n', '\u000B', '\u000C', '\r', ' ', ' ', ' ', ' ', ' ', ' ', ' ', '　', '﻿' -> true
        else -> c in ' '..' '
    }

    fun trim(s: String): String = s.trim(::isSpace)
}
