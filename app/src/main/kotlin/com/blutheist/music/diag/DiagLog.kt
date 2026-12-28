package com.blutheist.music.diag

/** DIAG (temporary, removed in the final version): an in-memory event list. Pure Kotlin. */
object DiagLog {
    private val lines = ArrayDeque<String>()
    private var last = ""
    private var repeats = 0

    private val secrets = Regex("(?i)(sp_dc|sp_key|cookie|authorization|bearer|[a-z_]*token|[a-z]*apisid[a-z0-9]*|password|apikey)([\"' ]*[:= ][\"' ]*(?:bearer +)?)[^\\s\"',;}]+")
    private val cookies = Regex("(?i)(cookie[\"']? *[:=]).*")
    private val emails = Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+")
    private val queries = Regex("(https?://[^\\s?\"']+)\\?[^\\s\"']+")

    fun clean(s: String): String = s.replace(cookies, "$1 ***").replace(queries, "$1?…").replace(secrets, "$1$2***").replace(emails, "***@***")

    @Synchronized fun log(tag: String, message: String) {
        val body = "$tag: ${clean(message).take(600)}"
        if (body == last) { repeats++; return }
        if (repeats > 0) lines.addLast("   (+$repeats repeats)")
        last = body
        repeats = 0
        lines.addLast("${java.time.LocalTime.now().toString().take(12)} $body")
        while (lines.size > 1200) lines.removeFirst()
    }

    @Synchronized fun dump(): String = lines.joinToString("\n") + if (repeats > 0) "\n   (+$repeats repeats)" else ""

    @Synchronized fun clear() { lines.clear(); last = ""; repeats = 0 }
}
