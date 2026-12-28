package com.blutheist.music.replay

import java.text.Normalizer
import java.util.Locale

private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")

private fun norm(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace("&", " and ").replace(NOT_WORD, " ").trim()

/** `sameName` of views/ReplayView.tsx: the catalogue's artist and a credit line are the same name. */
fun sameName(a: String, b: String): Boolean = norm(a) == norm(b)
