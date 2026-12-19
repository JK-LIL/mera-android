package io.github.nanomuse.ui.chat

import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertEquals
import org.junit.Test

class NmBottomSlotCacheTest {
    @Test fun `an unchanged height keeps the same subcomposed slot`() {
        val cache = NmBottomSlotCache<Int, Any>()
        var created = 0

        val first = cache.getOrPut(120) {
            created += 1
            Any()
        }
        val again = cache.getOrPut(120) {
            created += 1
            Any()
        }

        assertSame(first, again)
        assertEquals(1, created)
    }

    @Test fun `a new footer height replaces the slot`() {
        val cache = NmBottomSlotCache<Int, Any>()
        val before = cache.getOrPut(120) { Any() }
        val after = cache.getOrPut(184) { Any() }

        assertNotSame(before, after)
        assertSame(after, cache.getOrPut(184) { Any() })
    }

    @Test fun `returning to a previous height still creates a fresh slot`() {
        val cache = NmBottomSlotCache<Int, Any>()
        val before = cache.getOrPut(120) { Any() }
        cache.getOrPut(184) { Any() }
        val returned = cache.getOrPut(120) { Any() }

        assertNotSame(before, returned)
    }
}
