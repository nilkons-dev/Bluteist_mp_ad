package com.blutheist.music.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtmAuthTest {
    @Test fun signsWithTheSessionCookie() {
        // printf '1 abc https://music.youtube.com' | sha1sum
        assertEquals("SAPISIDHASH 1_fdd4a2889de4fd5c886eeae17a803a8c57f01113", YtmAuth.authorization("SID=x; SAPISID=abc", 1))
        assertEquals(YtmAuth.authorization("SAPISID=abc", 1), YtmAuth.authorization("__Secure-3PAPISID=abc; SAPISID=zzz", 1))
        assertNull(YtmAuth.authorization("SID=x", 1))
    }

    @Test fun session() {
        assertTrue(YtmAuth.hasSession("SAPISID=abc"))
        assertFalse(YtmAuth.hasSession("SAPISID="))
        assertFalse(YtmAuth.hasSession("SAPISID=abc\nX: y"))
        assertTrue(YtmAuth.isSignedOut("""{"params":[{"key":"logged_in","value":"0"}]}"""))
        assertFalse(YtmAuth.isSignedOut("""{"params":[{"key":"logged_in","value":"1"}]}"""))
    }
}
