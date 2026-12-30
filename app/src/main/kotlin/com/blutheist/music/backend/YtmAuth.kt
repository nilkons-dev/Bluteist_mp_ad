package com.blutheist.music.backend

import java.security.MessageDigest

/** What a signed-in YouTube Music web request carries, made from the session's cookie header. */
object YtmAuth {
    const val ORIGIN = "https://music.youtube.com"
    private val LOGGED_OUT = Regex("\"key\"\\s*:\\s*\"logged_in\"\\s*,\\s*\"value\"\\s*:\\s*\"0\"")

    fun cookies(header: String): Map<String, String> =
        header.split(';').mapNotNull { part ->
            val name = part.substringBefore('=').trim()
            if (name.isEmpty() || '=' !in part) null else name to part.substringAfter('=').trim()
        }.toMap()

    private fun sapisid(header: String): String? = cookies(header).let { it["__Secure-3PAPISID"] ?: it["SAPISID"] }?.takeIf { it.isNotEmpty() }

    /** A cookie header that can sign requests, and is safe to send as one. */
    fun hasSession(header: String): Boolean = sapisid(header) != null && header.all { it.code in 32..126 }

    /** `SAPISIDHASH <time>_<sha1("time sapisid origin")>`, or null without a session. */
    fun authorization(header: String, timeSec: Long): String? {
        val id = sapisid(header) ?: return null
        val hash = MessageDigest.getInstance("SHA-1").digest("$timeSec $id $ORIGIN".toByteArray(Charsets.UTF_8))
        return "SAPISIDHASH ${timeSec}_" + hash.joinToString("") { "%02x".format(it) }
    }

    /** YouTube answers an expired session with a normal page marked as signed out. */
    fun isSignedOut(response: String): Boolean = LOGGED_OUT.containsMatchIn(response)
}
