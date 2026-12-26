package com.blutheist.music.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class OnboardingTextTest {
    @Test fun mapsErrors() {
        assertEquals("Couldn't connect right now. Check your connection and try again.", OnboardingText.friendlyError("[x] Request timed out"))
        assertEquals("Use at least 3 characters", OnboardingText.friendlyError("Use at least 3 characters"))
        assertEquals("Something went wrong. Please try again.", OnboardingText.friendlyError("boom"))
    }

    @Test fun usernameLine() {
        assertEquals("At least 3 characters", OnboardingText.usernameStatus("Username must be at least 3 characters.", false, false, null))
        assertEquals("Taken", OnboardingText.usernameStatus(null, false, true, false))
        assertEquals("", OnboardingText.usernameStatus(null, false, false, null))
    }
}
