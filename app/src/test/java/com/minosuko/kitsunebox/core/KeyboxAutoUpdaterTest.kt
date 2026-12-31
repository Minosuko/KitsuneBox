package com.minosuko.kitsunebox.core

import com.minosuko.kitsunebox.data.KeyboxRepository
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboxAutoUpdaterTest {

    @Test
    fun orderedSourcesExpandsRkpAndIncludesCdiLeaf() {
        assertEquals(
            listOf(
                KeyboxRepository.EVOKER_ID,
                KeyboxRepository.KOWX712_ID,
                KeyboxRepository.CDI_ID,
            ),
            KeyboxAutoUpdater.orderedSources(KeyboxRepository.RKP_ID, KeyboxRepository.CDI_ID),
        )
        assertEquals(
            listOf(
                KeyboxRepository.CDI_ID,
                KeyboxRepository.EVOKER_ID,
                KeyboxRepository.KOWX712_ID,
            ),
            KeyboxAutoUpdater.orderedSources(KeyboxRepository.CDI_ID, KeyboxRepository.RKP_ID),
        )
    }

    @Test
    fun orderedSourcesDeduplicatesPrimaryAndFallback() {
        assertEquals(
            listOf(KeyboxRepository.CDI_ID, KeyboxRepository.EVOKER_ID),
            KeyboxAutoUpdater.orderedSources(KeyboxRepository.CDI_ID, KeyboxRepository.EVOKER_ID),
        )
        assertEquals(
            listOf(KeyboxRepository.CDI_ID),
            KeyboxAutoUpdater.orderedSources(KeyboxRepository.CDI_ID, KeyboxRepository.CDI_ID),
        )
    }
}
