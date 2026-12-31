package com.winlator.core

import org.junit.Assert.assertEquals
import org.junit.Test

class GameThreadPlacementTest {

    @Test
    fun snapdragon8EliteHasTwoFastCores() {
        val speeds = List(6) { 3_532_800L } + List(2) { 4_320_000L }
        assertEquals(0b1100_0000L, GameThreadPlacement.fastCoreMask(speeds))
    }

    @Test
    fun aSingleFastCoreOrEqualCoresAreLeftToTheScheduler() {
        assertEquals(0L, GameThreadPlacement.fastCoreMask(List(7) { 2_000_000L } + 3_300_000L))
        assertEquals(0L, GameThreadPlacement.fastCoreMask(List(8) { 2_000_000L }))
        assertEquals(0L, GameThreadPlacement.fastCoreMask(emptyList<Long>()))
    }
}
