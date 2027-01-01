package dev.czcompanion

import dev.czcompanion.core.Keys
import org.junit.Assert.assertEquals
import org.junit.Test

class HoldKeyTest {
    @Test fun aHeldKeyIsAPressAndALaterRelease() {
        assertEquals("K 1 1\n", Keys.down(Keys.ESC))
        assertEquals("K 1 0\n", Keys.up(Keys.ESC))
        assertEquals(Keys.down(Keys.ESC) + Keys.up(Keys.ESC), Keys.tap(Keys.ESC))
    }
}
