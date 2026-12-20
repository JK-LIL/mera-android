package io.github.nanomuse.ui.avatar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The work-forepaw asset's one-shot read, safe injection and original-art fallback. */
class MeraForepawsTest {
    @Test fun `the forepaw asset is a separated self-executing statement`() {
        assertEquals("mera-avatar-forepaws.js", MERA_FOREPAWS_SCRIPT_ASSET)
        val script = "(function () { window.__paw = 1; })();"
        val injected = meraForepawsInjection(script)
        assertEquals(";\n$script\n;", injected)
        assertTrue(injected.startsWith(";\n"))
        assertTrue(injected.endsWith("\n;"))
        val next = "window.meraAvatarSetState('working');"
        assertTrue((injected + next).contains("})();\n;window.meraAvatarSetState"))
    }

    @Test fun `a completed asset read is cached and never repeated`() {
        val store = MeraForepawsScriptStore()
        assertEquals(MeraForepawsScriptState.Loading, store.peek())
        var reads = 0
        val first = store.get {
            reads++
            "(function () {})();"
        }
        assertTrue(first.loaded)
        assertEquals("(function () {})();", first.script)
        assertEquals(1, reads)
        val second = store.get {
            reads++
            "different script"
        }
        assertEquals(first, second)
        assertEquals(1, reads)
        assertEquals(first, store.peek())
    }

    @Test fun `an unreadable blank or missing asset completes once as the original art`() {
        val readers = listOf<() -> String?>(
            { error("missing asset") },
            { null },
            { "  \n\t " },
        )
        for (read in readers) {
            val store = MeraForepawsScriptStore()
            var reads = 0
            val state = store.get {
                reads++
                read()
            }
            assertTrue(state.loaded)
            assertNull(state.script)
            assertEquals(1, reads)
            store.get {
                reads++
                "late script"
            }
            assertEquals(1, reads)
        }
    }
}
