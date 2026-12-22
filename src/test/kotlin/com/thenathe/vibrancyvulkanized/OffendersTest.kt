package com.thenathe.vibrancyvulkanized

import com.thenathe.vibrancyvulkanized.compat.Offenders
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OffendersTest {
    private var described = 0
    private val offenders = Offenders<String>("it is left out") { described++; it }

    @Test
    fun `whatever throws is left out and named once`() {
        var runs = 0

        repeat(3) {
            assertFalse(offenders.guard("broken") {
                runs++
                throw NoSuchMethodError("from another version")
            })
        }

        assertEquals(1, runs)
        assertEquals(1, described)
        assertTrue("broken" in offenders)
    }

    @Test
    fun `others go on`() {
        offenders.guard("broken") { throw IllegalStateException() }
        assertTrue(offenders.guard("fine") { })
        assertFalse("fine" in offenders)
    }

    @Test
    fun `clearing gives another chance`() {
        offenders.guard("broken") { throw IllegalStateException() }
        offenders.clear()
        assertTrue(offenders.guard("broken") { })
    }

    @Test
    fun `running out of memory isn't hidden`() {
        assertThrows(OutOfMemoryError::class.java) { offenders.guard("innocent") { throw OutOfMemoryError() } }
        assertFalse("innocent" in offenders)
    }
}
