package com.blutheist.music.ui.settings

/** The words of components/AboutBody.tsx, generated from the original; only the desktop words are changed for the phone. */
internal object AboutText {
    const val TAGLINE = "Beyond Music. Beyond Ordinary."
    const val INTRO =
        "Blutheist is a thoughtfully engineered music player built around the art of listening. Combining a refined dark interface with powerful audio features, it delivers a seamless environment where your music takes center stage. Every element is designed with purpose, bringing together performance, personalization, and simplicity to create a listening experience that feels entirely your own."
    val SECTIONS = listOf(
        "Your Music, Your Library" to
            "Take complete control of your music collection. Organize your tracks, curate personal playlists, save your favorites, and access your downloaded music through a unified library designed for effortless navigation and complete convenience.",
        "Precision in Every Sound" to
            "Experience your music with greater depth and control. Shape your sound using a powerful 10-band equalizer and immerse yourself in a dynamic audio visualizer that transforms real-time sound into a captivating visual experience.",
        "Lyrics in Perfect Sync" to
            "Stay connected to every moment of your music. Follow synchronized lyrics as each song plays, with adjustable timing controls that let you fine-tune the experience and keep every line perfectly aligned.",
        "Privacy Without Compromise" to
            "Your music belongs to you, and your experience should remain personal. Start listening without creating an account. Your music library and personal settings remain on your device, giving you a more private and independent listening environment.",
    )
    const val CLOSING = "Built with Purpose. Designed for Music. Defined by You."
    const val STAR = "M0-5.5C0-2.25 2.25 0 5.5 0C2.25 0 0 2.25 0 5.5C0 2.25-2.25 0-5.5 0C-2.25 0 0-2.25 0-5.5Z"

    /** Every visible word, for the settings search. */
    val SEARCH: String = (listOf(TAGLINE, INTRO, CLOSING) + SECTIONS.flatMap { listOf(it.first, it.second) }).joinToString(" ")
}
