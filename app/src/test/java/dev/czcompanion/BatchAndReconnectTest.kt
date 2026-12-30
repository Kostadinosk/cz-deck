package dev.czcompanion

import dev.czcompanion.core.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BatchAndReconnectTest {
    private val names = (1..25).map { "app$it" }

    @Test fun eachPressAddsTheNextTen() {
        val first = nextBatch(names, emptySet())
        assertEquals(names.take(10).toSet(), first)
        assertEquals(names.take(20).toSet(), nextBatch(names, first))
        assertEquals(names.toSet(), nextBatch(names, names.take(20).toSet()))
    }

    @Test fun choicesAlreadyMadeAreKeptAndNotCountedTwice() {
        val picked = setOf("app2", "other")
        assertEquals(picked + setOf("app1") + (3..11).map { "app$it" }, nextBatch(names, picked))
    }

    @Test fun retriesUntilOneAttemptWorks() = runBlocking {
        var tries = 0
        val result = retrying(listOf(0L, 0L, 0L)) { if (++tries < 3) error("down") else "up" }
        assertEquals("up", result)
        assertEquals(3, tries)
    }

    @Test fun givesUpAfterTheLastWait() = runBlocking {
        var tries = 0
        assertNull(retrying<String>(listOf(0L, 0L)) { tries++; error("down") })
        assertEquals(2, tries)
    }

    @Test fun stopsAtOnceForAnErrorThatRetryingCannotFix() = runBlocking {
        var tries = 0
        assertNull(retrying<String>(listOf(0L, 0L, 0L), hopeless = { it is SecurityException }) { tries++; throw SecurityException() })
        assertEquals(1, tries)
    }
}
