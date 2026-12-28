package com.blutheist.music.ui

/** OnboardingView.tsx `friendlyError`: raw engine errors to short messages. */
object OnboardingText {
    private fun has(s: String, p: String) = Regex(p, RegexOption.IGNORE_CASE).containsMatchIn(s)

    fun friendlyError(raw: String): String {
        val m = raw.replaceFirst(Regex("^\\[.*?]\\s*"), "")
        return when {
            has(m, "failed to fetch|fetch failed|networkerror|network error|timeout|timed out") -> "Couldn't connect right now. Check your connection and try again."
            has(m, "invalid login credentials|wrong username or password") -> "That username or password doesn't match."
            has(m, "already registered|already exists|duplicate|username is already taken") -> "That username is already in use."
            has(m, "username_format|violates check constraint") -> "That username isn't accepted yet. Try letters and numbers."
            has(m, "email confirmation is enabled") -> "Sign-up is temporarily unavailable. Please try again later."
            has(m, "at least \\d+ characters|letters, numbers") -> m
            else -> "Something went wrong. Please try again."
        }
    }

    /** `usernameStatus`: the text on the field's top line. [available] is null when it couldn't be checked. */
    fun usernameStatus(formatProblem: String?, checking: Boolean, checked: Boolean, available: Boolean?): String {
        if (formatProblem != null) {
            val n = Regex("at (least|most) (\\d+)").find(formatProblem) ?: return "Letters, numbers, _ and @ only"
            val (kind, count) = n.destructured
            return "${if (kind == "least") "At least" else "Up to"} $count characters"
        }
        return when {
            checking -> "Checking"
            !checked -> ""
            available == true -> "Available"
            available == false -> "Taken"
            else -> "Couldn't check, you can still continue"
        }
    }
}
