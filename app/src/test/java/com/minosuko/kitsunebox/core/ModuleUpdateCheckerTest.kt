package com.minosuko.kitsunebox.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleUpdateCheckerTest {

    @Test
    fun parsesMarkersOnTheirOwnLines() {
        val body = """
            PROP_START|/data/adb/modules/foo/module.prop
            id=foo
            name=Foo
            version=1.2
            PROP_DISABLED|0
            PROP_REMOVE|0
            PROP_ACTION|/data/adb/modules/foo/action.sh
            PROP_WEBUI|1
            PROP_WEBUI_DIR|/data/adb/modules/foo/webroot
            PROP_END
            SCAN_END
        """.trimIndent()

        val modules = ModuleUpdateChecker.parseModules(body)

        assertEquals(1, modules.size)
        val module = modules.single()
        assertEquals("foo", module.id)
        assertEquals("Foo", module.name)
        assertEquals("1.2", module.version)
        assertTrue(module.enabled)
        assertFalse(module.pendingRemove)
        assertTrue(module.hasWebUi)
        assertEquals("/data/adb/modules/foo/webroot", module.webUiDir)
        assertTrue(module.hasAction)
    }

    @Test
    fun gluedMarkerAfterPropWithoutTrailingNewlineIsSplit() {
        // module.prop without a trailing newline used to glue the next scan marker onto the last
        // prop line; the parser must split it apart so no raw marker reaches the UI.
        val body = """
            PROP_START|/data/adb/modules/bar/module.prop
            id=bar
            name=BarPROP_DISABLED|0
            PROP_END
            SCAN_END
        """.trimIndent()

        val modules = ModuleUpdateChecker.parseModules(body)

        assertEquals(1, modules.size)
        val module = modules.single()
        assertEquals("bar", module.id)
        assertEquals("Bar", module.name)
        assertFalse(module.name.contains("PROP_DISABLED"))
        assertTrue(module.enabled)
    }

    @Test
    fun gluedDisabledMarkerIsStillApplied() {
        val body = """
            PROP_START|/data/adb/modules/baz/module.prop
            id=baz
            name=BazPROP_DISABLED|1
            PROP_END
            SCAN_END
        """.trimIndent()

        val modules = ModuleUpdateChecker.parseModules(body)

        assertEquals(1, modules.size)
        val module = modules.single()
        assertEquals("Baz", module.name)
        assertFalse(module.enabled)
    }

    @Test
    fun markerLinesAreNotSplitWhenAlreadyAlone() {
        val body = """
            PROP_START|/data/adb/modules/qux/module.prop
            id=qux
            name=Qux
            PROP_DISABLED|1
            PROP_REMOVE|1
            PROP_END
            SCAN_END
        """.trimIndent()

        val modules = ModuleUpdateChecker.parseModules(body)

        assertEquals(1, modules.size)
        val module = modules.single()
        assertEquals("Qux", module.name)
        assertFalse(module.enabled)
        assertTrue(module.pendingRemove)
    }
}
