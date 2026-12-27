package com.minosuko.kitsunebox.core

import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TargetAutoSelectorTest {

    private lateinit var previousLocale: Locale

    @Before
    fun setUp() {
        previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
    }

    @After
    fun tearDown() {
        Locale.setDefault(previousLocale)
    }

    private fun status(vararg pairs: Pair<String, String>): ModuleLoadStatus {
        val body = pairs.joinToString("\n") { (k, v) -> "$k|$v" } + "\nCHECK_END|1"
        return ModuleLoadChecker.parseStatus(body)
    }

    private fun activeTs() = ModuleLoadChecker.parseStatus(
        "MOD_TS_DIR|1\nMOD_TS_PROP|1\nMOD_TS_NAME|AlwaysStrong\nTS_RUNNING|1\nTS_PROCESSES|TEESimulator\nOMK_RUNNING|0\nCHECK_END|1",
    )

    @Test
    fun onlyRunningEnabledTsIsActive() {
        assertEquals(
            TargetDecision.Active(ModuleFamily.TRICKY_STORE, TrickyStoreScanner.TS_TARGET),
            TargetAutoSelector.decide(activeTs()),
        )
    }

    @Test
    fun onlyRunningEnabledOmkIsActive() {
        val load = status(
            "MOD_OMK_DIR" to "1", "MOD_OMK_PROP" to "1", "MOD_OMK_NAME" to "CMK",
            "TS_RUNNING" to "0", "OMK_RUNNING" to "1", "OMK_PROCESSES" to "keymint",
        )
        assertEquals(
            TargetDecision.Active(ModuleFamily.OH_MY_KEYMINT, TrickyStoreScanner.OMK_TARGET),
            TargetAutoSelector.decide(load),
        )
    }

    @Test
    fun bothRunningIsConflict() {
        val load = status(
            "TS_INSTALLED" to "1", "TS_RUNNING" to "1",
            "OMK_INSTALLED" to "1", "OMK_RUNNING" to "1",
        )
        assertEquals(TargetDecision.Conflict, TargetAutoSelector.decide(load))
    }

    @Test
    fun enabledButNotRunningIsUncertain() {
        val load = status(
            "TS_INSTALLED" to "1", "TS_RUNNING" to "0",
            "OMK_INSTALLED" to "1", "OMK_RUNNING" to "0",
        )
        assertEquals(TargetDecision.Uncertain, TargetAutoSelector.decide(load))
    }

    @Test
    fun disabledWithResidualProcessIsUncertain() {
        val load = status(
            "TS_INSTALLED" to "1", "TS_DISABLED" to "1", "TS_RUNNING" to "1",
            "OMK_RUNNING" to "0",
        )
        assertEquals(TargetDecision.Uncertain, TargetAutoSelector.decide(load))
    }

    @Test
    fun noRootOrNotRunningIsUncertain() {
        assertEquals(TargetDecision.Uncertain, TargetAutoSelector.decide(ModuleLoadChecker.parseStatus("")))
        val load = status(
            "TS_INSTALLED" to "1", "TS_RUNNING" to "0",
            "OMK_RUNNING" to "0",
        )
        assertEquals(TargetDecision.Uncertain, TargetAutoSelector.decide(load))
    }

    @Test
    fun bothEnabledButOneRunningStillFollowsTheRunningOne() {
        val load = status(
            "TS_INSTALLED" to "1", "TS_RUNNING" to "1",
            "OMK_INSTALLED" to "1", "OMK_RUNNING" to "0",
        )
        assertEquals(
            TargetDecision.Active(ModuleFamily.TRICKY_STORE, TrickyStoreScanner.TS_TARGET),
            TargetAutoSelector.decide(load),
        )
        assertTrue(load.bothEnabled)
    }

    @Test
    fun notInstalledButRunningIsUncertain() {
        val load = status("TS_RUNNING" to "1", "OMK_RUNNING" to "0")
        assertEquals(TargetDecision.Uncertain, TargetAutoSelector.decide(load))
    }
}
