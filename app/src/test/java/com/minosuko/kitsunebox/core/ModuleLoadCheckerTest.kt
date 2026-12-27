package com.minosuko.kitsunebox.core

import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ModuleLoadCheckerTest {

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

    private fun output(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("\n") { (k, v) -> "$k|$v" } + "\nCHECK_END|1"

    @Test
    fun trickyStoreRunning() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "TS_INSTALLED" to "1", "TS_CONFIG" to "0", "TS_DISABLED" to "0", "TS_REMOVE" to "0",
                "TS_UPDATE" to "0", "TS_FLAG_UPDATE" to "0", "TS_RUNNING" to "1", "TS_VERSION" to "v1.2.0",
                "OMK_INSTALLED" to "0", "OMK_DISABLED" to "0", "OMK_REMOVE" to "0",
                "OMK_UPDATE" to "0", "OMK_FLAG_UPDATE" to "0", "OMK_RUNNING" to "0", "OMK_VERSION" to "",
            ),
            1234L,
        )
        assertTrue(status.tsInstalled)
        assertTrue(status.tsEnabled)
        assertTrue(status.tsRunning)
        assertEquals("v1.2.0", status.tsVersion)
        assertFalse(status.omkInstalled)
        assertFalse(status.conflict)
        assertEquals("Running", status.headline)
        assertTrue(status.detail.contains("Tricky Store"))
        assertEquals(1234L, status.checkedAt)
    }

    @Test
    fun bothRunningIsConflict() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "TS_INSTALLED" to "1", "TS_RUNNING" to "1", "TS_VERSION" to "1.0",
                "OMK_INSTALLED" to "1", "OMK_RUNNING" to "1", "OMK_VERSION" to "2.0",
            ),
        )
        assertTrue(status.conflict)
        assertEquals("Running conflict", status.headline)
        assertTrue(status.detail.contains("running at the same time"))
    }

    @Test
    fun omkRunningTakesOver() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "TS_INSTALLED" to "0", "TS_CONFIG" to "0", "TS_RUNNING" to "0",
                "OMK_INSTALLED" to "1", "OMK_RUNNING" to "1", "OMK_VERSION" to "2.3.1",
            ),
        )
        assertTrue(status.omkRunning)
        assertEquals("2.3.1", status.omkVersion)
        assertEquals("Running", status.headline)
        assertTrue(status.detail.contains("Oh My Keymint"))
    }

    @Test
    fun residualConfigAndDisabledStates() {
        val residual = ModuleLoadChecker.parseStatus(
            output(
                "TS_INSTALLED" to "0", "TS_CONFIG" to "1", "TS_RUNNING" to "0",
                "OMK_INSTALLED" to "0", "OMK_RUNNING" to "0",
            ),
        )
        assertFalse(residual.tsInstalled)
        assertTrue(residual.tsResidualConfig)

        val disabled = ModuleLoadChecker.parseStatus(
            output(
                "TS_INSTALLED" to "1", "TS_DISABLED" to "1", "TS_RUNNING" to "0",
                "OMK_INSTALLED" to "0", "OMK_RUNNING" to "0",
            ),
        )
        assertFalse(disabled.tsEnabled)
        assertEquals("Disabled", disabled.headline)
    }

    @Test
    fun pendingRebootFromUpdateDirOrFlagWithCleanParsing() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "TS_INSTALLED" to "1", "TS_UPDATE" to "1", "TS_RUNNING" to "0",
                "OMK_INSTALLED" to "1", "OMK_FLAG_UPDATE" to "1", "OMK_RUNNING" to "0",
            ).replace("\n", "\r\n"),
        )
        assertTrue(status.pendingReboot)
        assertEquals(listOf("Tricky Store", "Oh My Keymint"), status.pendingModules)
        assertEquals("Not running", status.headline)
        assertNull(status.tsVersion)
    }

    @Test
    fun notInstalledHeadline() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "TS_INSTALLED" to "0", "TS_RUNNING" to "0",
                "OMK_INSTALLED" to "0", "OMK_RUNNING" to "0",
            ),
        )
        assertEquals("Not installed", status.headline)
        assertFalse(status.tsResidualConfig)
    }

    @Test
    fun alwaysStrongUsesTrickyStoreIdAndTeeSimulatorProcess() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "MOD_TS_DIR" to "1", "MOD_TS_PROP" to "1",
                "MOD_TS_NAME" to "AlwaysStrong", "MOD_TS_VERSION" to "1.0.6.1 (10601)",
                "MOD_TS_DESC" to "TEE-Simulator-RS + PlayIntegrityFork",
                "TS_RUNNING" to "1", "TS_PROCESSES" to "TEESimulator",
                "OMK_RUNNING" to "0",
            ),
        )
        assertTrue(status.tsInstalled)
        assertTrue(status.tsEnabled)
        assertTrue(status.tsRunning)
        assertEquals(ModuleVariant.ALWAYS_STRONG, status.tsVariant)
        assertEquals(ModuleVariant.ALWAYS_STRONG, status.tsPrimary?.variant)
        assertEquals("AlwaysStrong", status.tsLabel)
        assertEquals("1.0.6.1 (10601)", status.tsVersion)
        assertEquals("Running", status.headline)
        assertTrue(status.detail.contains("AlwaysStrong"))
    }

    @Test
    fun teeSimulatorRsAndTeeSimulatorAreDistinguished() {
        val rs = ModuleLoadChecker.parseStatus(
            output(
                "MOD_TS_DIR" to "1", "MOD_TS_PROP" to "1",
                "MOD_TS_NAME" to "TEESimulator-RS", "TS_RUNNING" to "1", "TS_PROCESSES" to "TEESimulator",
                "OMK_RUNNING" to "0",
            ),
        )
        assertEquals(ModuleVariant.TEESIMULATOR_RS, rs.tsVariant)
        assertEquals("TEESimulator-RS", rs.tsLabel)

        val jingMatrix = ModuleLoadChecker.parseStatus(
            output(
                "MOD_TEE_DIR" to "1", "MOD_TEE_PROP" to "1",
                "MOD_TEE_NAME" to "TEESimulator", "TS_RUNNING" to "1", "TS_PROCESSES" to "teesim",
                "OMK_RUNNING" to "0",
            ),
        )
        assertEquals(ModuleVariant.TEESIMULATOR, jingMatrix.tsVariant)
        assertEquals("teesimulator", jingMatrix.tsPrimary?.id)
        assertTrue(jingMatrix.tsInstalled)
        assertEquals("Running", jingMatrix.headline)
    }

    @Test
    fun teesimModuleDirectoryIsRecognized() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "MOD_TES_DIR" to "1", "MOD_TES_PROP" to "1",
                "MOD_TES_NAME" to "TEESimulator", "TS_RUNNING" to "1", "TS_PROCESSES" to "teesim",
                "OMK_RUNNING" to "0",
            ),
        )
        assertEquals(ModuleVariant.TEESIMULATOR, status.tsVariant)
        assertEquals("teesim", status.tsPrimary?.id)
        assertTrue(status.tsInstalled)
        assertTrue(status.tsEnabled)
        assertTrue(status.tsRunning)
        assertEquals("Running", status.headline)
    }

    @Test
    fun trickyStoreOssVariantsAreRecognized() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "MOD_TS_DIR" to "1", "MOD_TS_PROP" to "1",
                "MOD_TS_NAME" to "TrickyStoreOSS", "MOD_TS_DESC" to "Tricky Store OSS keybox manager",
                "TS_RUNNING" to "1", "TS_PROCESSES" to "TrickyStoreOSS",
                "OMK_RUNNING" to "0",
            ),
        )
        assertEquals(ModuleVariant.TRICKY_STORE_OSS, status.tsVariant)
        assertEquals("TrickyStoreOSS", status.tsLabel)
    }

    @Test
    fun customMyKeymintUsesOmkIdAndKeymintDaemon() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "MOD_OMK_DIR" to "1", "MOD_OMK_PROP" to "1",
                "MOD_OMK_NAME" to "CustomMyKeymint", "MOD_OMK_VERSION" to "2.1.0",
                "MOD_OMK_DESC" to "Custom My Keymint based on OhMyKeymint",
                "TS_RUNNING" to "0", "OMK_RUNNING" to "1", "OMK_PROCESSES" to "keymint",
            ),
        )
        assertEquals(ModuleVariant.CUSTOM_MY_KEYMINT, status.omkVariant)
        assertEquals(ModuleVariant.CUSTOM_MY_KEYMINT, status.omkPrimary?.variant)
        assertEquals("CustomMyKeymint", status.omkLabel)
        assertEquals("CMK", status.omkShortLabel)
        assertEquals("Running", status.headline)
        assertTrue(status.detail.contains("CustomMyKeymint is taking over the keystore service"))

        val installedOnly = ModuleLoadChecker.parseStatus(
            output(
                "MOD_OMK_DIR" to "1", "MOD_OMK_PROP" to "1",
                "MOD_OMK_NAME" to "CustomMyKeymint", "TS_RUNNING" to "0", "OMK_RUNNING" to "0",
            ),
        )
        assertEquals("Not running", installedOnly.headline)
        assertTrue(installedOnly.detail.contains("CustomMyKeymint"))
        assertTrue(installedOnly.detail.contains("keymint daemon"))
    }

    @Test
    fun incompleteDirectoryWithoutModulePropIsReported() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "MOD_TS_DIR" to "1", "MOD_TS_PROP" to "0", "MOD_TS_UPDATEDIR" to "0", "MOD_TS_UPDATEPROP" to "0",
                "TS_RUNNING" to "0", "OMK_RUNNING" to "0",
            ),
        )
        assertTrue(status.tsInstalled)
        assertFalse(status.tsEnabled)
        assertTrue(status.tsIncomplete)
        assertEquals("Incomplete install", status.headline)
        assertTrue(status.detail.contains("module.prop"))
        assertEquals("Tricky Store", status.tsLabel)
    }

    @Test
    fun multipleTsModulesEnabledWarnsAndSuggestsKeepingOne() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "MOD_TS_DIR" to "1", "MOD_TS_PROP" to "1", "MOD_TS_NAME" to "Tricky Store",
                "MOD_TEE_DIR" to "1", "MOD_TEE_PROP" to "1", "MOD_TEE_NAME" to "TEESimulator-RS",
                "TS_RUNNING" to "1", "TS_PROCESSES" to "TrickyStore",
                "OMK_RUNNING" to "0",
            ),
        )
        assertTrue(status.tsMultipleInstalled)
        assertTrue(status.tsMultipleEnabled)
        assertEquals("Running", status.headline)
        assertTrue(status.detail.contains("2 enabled TS-family modules"))
        assertTrue(status.detail.contains("Keep only one"))
        assertEquals("Tricky Store", status.tsLabel)
        assertEquals("teesimulator", status.tsModules.last().id)
    }

    @Test
    fun runningWhileModuleDisabledGivesCleanupAdvice() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "MOD_TS_DIR" to "1", "MOD_TS_PROP" to "1", "MOD_TS_NAME" to "Tricky Store",
                "MOD_TS_DISABLED" to "1",
                "TS_RUNNING" to "1", "TS_PROCESSES" to "TrickyStore", "OMK_RUNNING" to "0",
            ),
        )
        assertTrue(status.tsRunningWhileDisabled)
        assertEquals("Running", status.headline)
        assertTrue(status.detail.contains("Reboot to clear any leftover process"))
    }

    @Test
    fun conflictDetailUsesActualVariantLabels() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "MOD_TS_DIR" to "1", "MOD_TS_PROP" to "1", "MOD_TS_NAME" to "AlwaysStrong",
                "MOD_OMK_DIR" to "1", "MOD_OMK_PROP" to "1", "MOD_OMK_NAME" to "CustomMyKeymint",
                "TS_RUNNING" to "1", "TS_PROCESSES" to "TEESimulator",
                "OMK_RUNNING" to "1", "OMK_PROCESSES" to "keymint",
            ),
        )
        assertTrue(status.conflict)
        assertEquals("Running conflict", status.headline)
        assertTrue(status.detail.contains("AlwaysStrong"))
        assertTrue(status.detail.contains("CustomMyKeymint"))
        assertTrue(status.detail.contains("running at the same time"))
    }

    @Test
    fun twoFamiliesEnabledButNotRunningSuggestsOnlyOneAndRestart() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "MOD_TS_DIR" to "1", "MOD_TS_PROP" to "1", "MOD_TS_NAME" to "AlwaysStrong",
                "MOD_OMK_DIR" to "1", "MOD_OMK_PROP" to "1", "MOD_OMK_NAME" to "CustomMyKeymint",
                "TS_RUNNING" to "0", "OMK_RUNNING" to "0",
            ),
        )
        assertEquals("Not running", status.headline)
        assertTrue(status.detail.contains("Both AlwaysStrong and CustomMyKeymint are enabled"))
        assertTrue(status.detail.contains("Keep only one and reboot"))
    }

    @Test
    fun pendingUpdateCanComeFromUpdateDirectoryWithActualName() {
        val status = ModuleLoadChecker.parseStatus(
            output(
                "MOD_TS_DIR" to "1", "MOD_TS_PROP" to "1", "MOD_TS_NAME" to "AlwaysStrong",
                "MOD_TS_UPDATEDIR" to "1", "MOD_TS_UPDATEPROP" to "1",
                "TS_RUNNING" to "0",
                "MOD_OMK_DIR" to "1", "MOD_OMK_PROP" to "1", "MOD_OMK_NAME" to "CustomMyKeymint",
                "MOD_OMK_UPDATE" to "1", "OMK_RUNNING" to "0",
            ),
        )
        assertTrue(status.pendingReboot)
        assertEquals(listOf("AlwaysStrong", "CustomMyKeymint"), status.pendingModules)
    }

    @Test
    fun splitVersionHandlesBuildAndPrefix() {
        assertEquals("v1.4.6" to "299-8154d0f-release", splitModuleVersion("1.4.6 (299-8154d0f-release)"))
        assertEquals("v1.4.6" to "299-8154d0f-release", splitModuleVersion("v1.4.6 (299-8154d0f-release)"))
        assertEquals("v2.0.3" to null, splitModuleVersion("2.0.3"))
        assertEquals("v2.0.3" to null, splitModuleVersion("v2.0.3"))
        assertEquals(null to null, splitModuleVersion(null))
        assertEquals(null to null, splitModuleVersion("   "))
    }
}
