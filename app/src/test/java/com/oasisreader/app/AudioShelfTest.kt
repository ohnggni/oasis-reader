package com.oasisreader.app

import com.oasisreader.app.audio.readFilterParam
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioShelfTest {
    @Test fun readFilterGoesToTheServer() {
        assertEquals("exclude_read", readFilterParam("listening"))
        assertEquals("only_read", readFilterParam("done"))
        assertNull(readFilterParam(""))
        assertNull(readFilterParam("other"))
    }
}
