package com.oasisreader.app

import com.oasisreader.app.ui.fitInside
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioCoverFitTest {
    @Test fun squareFillsTheWidth() {
        val (w, h) = fitInside(1f, 280f, 320f)
        assertEquals(280f, w, 0.01f); assertEquals(280f, h, 0.01f)
    }

    @Test fun tallPictureIsHeldByTheHeight() {
        val (w, h) = fitInside(0.5f, 280f, 300f)
        assertEquals(150f, w, 0.01f); assertEquals(300f, h, 0.01f)
    }

    @Test fun widePictureIsHeldByTheWidth() {
        val (w, h) = fitInside(2f, 280f, 300f)
        assertEquals(280f, w, 0.01f); assertEquals(140f, h, 0.01f)
    }

    @Test fun unknownShapeIsSquare() {
        assertEquals(100f to 100f, fitInside(0f, 100f, 200f))
        assertEquals(100f to 100f, fitInside(Float.NaN, 100f, 200f))
    }
}
