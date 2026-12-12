package com.oasisreader.app

import android.view.KeyEvent
import com.oasisreader.app.ui.PageKeys
import org.junit.Assert.assertEquals
import org.junit.Test

class PageKeysTest {
    private fun dir(code: Int, setting: Boolean, ok: Boolean) =
        PageKeys.direction(code, false, PageKeys.usesVolume(setting, ok))

    @Test fun volumeOnAndPlayingPassesToSystem() {
        assertEquals(0, dir(KeyEvent.KEYCODE_VOLUME_DOWN, true, false))
        assertEquals(0, dir(KeyEvent.KEYCODE_VOLUME_UP, true, false))
    }

    @Test fun volumeOnAndNotPlayingTurnsPages() {
        assertEquals(1, dir(KeyEvent.KEYCODE_VOLUME_DOWN, true, true))
        assertEquals(-1, dir(KeyEvent.KEYCODE_VOLUME_UP, true, true))
    }

    @Test fun volumeOffIsAlwaysZero() {
        assertEquals(0, dir(KeyEvent.KEYCODE_VOLUME_DOWN, false, true))
        assertEquals(0, dir(KeyEvent.KEYCODE_VOLUME_UP, false, false))
    }

    @Test fun otherPageKeysStayWhilePlaying() {
        assertEquals(1, dir(KeyEvent.KEYCODE_DPAD_RIGHT, true, false))
        assertEquals(-1, dir(KeyEvent.KEYCODE_DPAD_LEFT, true, false))
        assertEquals(1, dir(KeyEvent.KEYCODE_PAGE_DOWN, true, false))
        assertEquals(-1, dir(KeyEvent.KEYCODE_PAGE_UP, true, false))
        assertEquals(1, dir(KeyEvent.KEYCODE_SPACE, true, false))
        assertEquals(-1, PageKeys.direction(KeyEvent.KEYCODE_SPACE, true, false))
    }
}
