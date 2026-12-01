package com.oasisreader.app

import com.oasisreader.app.data.RemoteAddress
import com.oasisreader.app.ui.LevelMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/** 뒤로 올 땐 그대로, 다시 들어갈 땐 새로 (119). */
class LevelMemoryTest {
    private class Step { var seen = false }

    private val memory = LevelMemory { Step() }

    @Test fun backFindsTheStepAsLeft() {
        val root = memory.at(listOf("r")).also { it.seen = true }
        val a = memory.at(listOf("r", "a")).also { it.seen = true }
        memory.at(listOf("r", "a", "b"))
        assertSame(a, memory.at(listOf("r", "a")))
        assertSame(root, memory.at(listOf("r")))
        assertEquals(1, memory.size)
    }

    @Test fun enteredAgainStartsAnew() {
        memory.at(listOf("r"))
        val a = memory.at(listOf("r", "a"))
        memory.at(listOf("r"))
        assertNotSame(a, memory.at(listOf("r", "a")))
    }

    @Test fun jumpingBackSeveralSteps() {
        val root = memory.at(listOf("r"))
        memory.at(listOf("r", "a"))
        memory.at(listOf("r", "a", "b"))
        assertSame(root, memory.at(listOf("r")))
    }

    @Test fun otherWayKeepsOnlyTheSharedSteps() {
        val root = memory.at(listOf("r"))
        val a = memory.at(listOf("r", "a"))
        memory.at(listOf("r", "x", "y"))
        assertEquals(3, memory.size)
        assertSame(root, memory.at(listOf("r")))
        assertNotSame(a, memory.at(listOf("r", "a")))
    }

    @Test fun sameAddressAtTwoDepthsIsTwoSteps() {
        val first = memory.at(listOf("r"))
        assertNotSame(first, memory.at(listOf("r", "r")))
        assertSame(first, memory.at(listOf("r")))
    }

    @Test fun askingAgainChangesNothing() {
        val b = memory.at(listOf("r", "a", "b"))
        assertSame(b, memory.at(listOf("r", "a", "b")))
        assertEquals(3, memory.size)
    }

    @Test fun fileServerFolderSteps() {
        assertEquals(listOf("/"), RemoteAddress.steps("/"))
        assertEquals(listOf("/", "/a", "/a/b 1"), RemoteAddress.steps("/a/b 1"))
        assertEquals(listOf("/", "/a"), RemoteAddress.steps("a/"))
    }
}
