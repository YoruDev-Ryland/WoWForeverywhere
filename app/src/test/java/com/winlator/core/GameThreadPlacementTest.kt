package com.winlator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    private fun isWow(vararg args: String) = GameThreadPlacement.isProgram(args.joinToString("\u0000", postfix = "\u0000\u0000"), "Wow-arm64.exe")

    private val wine = "/data/data/app.wowforeverywhere/files/imagefs_shared/proton/lib/wine/aarch64-unix/wine"
    private val game = "G:\\_forever_\\Wow-arm64.exe"

    @Test
    fun theGameIsFoundWithAndWithoutBrowserLogin() {
        assertTrue(isWow(wine, game, "-d3d11"))
        assertTrue(isWow(wine, game, "-launcherlogin", "-uid", "wowf", "-d3d11"))
        assertTrue(isWow(wine, "G:\\_forever_\\Wow-ARM64.exe"))
    }

    /** They all start before the game and have its path among their arguments. */
    @Test
    fun theProgramsThatStartTheGameAreNotTheGame() {
        val desktop = "/desktop=shell,1920x1080"
        assertFalse(isWow(wine, "start.exe", "/exec", "explorer", desktop, game, "-d3d11"))
        assertFalse(isWow(wine, "C:\\windows\\system32\\explorer.exe", desktop, game, "-d3d11"))
        assertFalse(isWow(wine, "C:\\wow-session\\wow-session-bridge.exe", "C:\\wow-session\\request.txt", game, "-launcherlogin"))
        assertFalse(isWow(wine, "G:\\_forever_\\Not-Wow-arm64.exe"))
        assertFalse(isWow("app.wowforeverywhere"))
        assertFalse(isWow(""))
        assertFalse(GameThreadPlacement.isProgram("", "Wow-arm64.exe"))
    }
}
