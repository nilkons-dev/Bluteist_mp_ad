package com.blutheist.music.ui

/** Phone width of a card in a shelf row (mobile.css): (100vw - 40px) / 3.25, kept within 96..140. */
fun shelfCardWidth(screenWidthDp: Float): Float = ((screenWidthDp - 40f) / 3.25f).coerceIn(96f, 140f)
