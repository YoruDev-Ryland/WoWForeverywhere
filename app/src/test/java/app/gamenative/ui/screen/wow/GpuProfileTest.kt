package app.gamenative.ui.screen.wow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuProfileTest {

    @Test
    fun questThreeAndThreeSAreDetected() {
        assertTrue(isMetaQuest3("Oculus", "Quest 3", "SXR2230P"))
        assertTrue(isMetaQuest3("Oculus", "Quest 3S", "SXR2230P"))
        assertTrue(isMetaQuest3("oculus", "Eureka", "SXR2230P"))
    }

    @Test
    fun otherDevicesAreNot() {
        assertFalse(isMetaQuest3("Oculus", "Quest 2", "SXR2130"))
        assertFalse(isMetaQuest3("AYN", "Odin2", "SM8550"))
        assertFalse(isMetaQuest3("samsung", "SM-S911B", "SM8550"))
    }

    @Test
    fun questUsesTheHeadsetsOwnDriverAndLighterDefaults() {
        assertEquals("System", GpuProfile.QUEST.driver)
        assertEquals("1280x720", GpuProfile.QUEST.screenSize)
        assertEquals(
            "version=System,adrenotoolsTurnip=1,resourceType=buffer,bcnEmulation=auto,quality=high,maxDeviceMemory=1536",
            graphicsDriverConfig(GpuProfile.QUEST),
        )
    }

    @Test
    fun otherDevicesKeepTheirGraphicsConfig() {
        assertEquals(
            "version=Turnip-WoW-scheduler-test,adrenotoolsTurnip=1,resourceType=buffer,bcnEmulation=auto,quality=high",
            graphicsDriverConfig(GpuProfile.ADRENO_740),
        )
    }

    @Test
    fun everyAdreno8xxGetsTheAdreno8xxProfile() {
        // Snapdragon 8s Gen 4 (SM8735, Adreno 825), issue #5.
        assertTrue(isAdreno8xx("Adreno (TM) 825", "SM8735", "qcom"))
        assertTrue(isAdreno8xx("", "SM8735", "qcom"))
        // Snapdragon 8 Elite and 8 Elite Gen 5, as before.
        assertTrue(isAdreno8xx("Adreno (TM) 830", "", "qcom"))
        assertTrue(isAdreno8xx("", "SM8850", "qcom"))
        // Snapdragon 8 Gen 5 (SM8845, Adreno 829), found by upstream.
        assertTrue(isAdreno8xx("", "SM8845", "qcom"))
        assertTrue(isAdreno8xx("", "", "sun"))
    }

    @Test
    fun onlyTheSnapdragon8EliteIsDetectedAsOne() {
        // AYN Odin 3 Portal: Adreno 830, but its chip calls itself CQ8725S.
        assertTrue(isSnapdragon8Elite("Adreno (TM) 830", "CQ8725S"))
        assertTrue(isSnapdragon8Elite("Adreno (TM) 830", "SM8750"))
        assertTrue(isSnapdragon8Elite("", "CQ8725S"))
        assertTrue(isSnapdragon8Elite("", "SM8750-AB"))
        // 8s Gen 4, 8 Gen 5, 8 Elite Gen 5, and the Adreno 850.
        assertFalse(isSnapdragon8Elite("Adreno (TM) 825", "SM8735"))
        assertFalse(isSnapdragon8Elite("Adreno (TM) 829", "SM8845"))
        assertFalse(isSnapdragon8Elite("Adreno (TM) 840", "SM8850"))
        assertFalse(isSnapdragon8Elite("Adreno (TM) 850", ""))
        assertFalse(isSnapdragon8Elite("", "SM8850"))
        assertFalse(isSnapdragon8Elite("Adreno (TM) 740", "SM8550"))
        assertFalse(isSnapdragon8Elite("", ""))
    }

    @Test
    fun onlyThe8EliteProfileChangesDxvkAndThreads() {
        val others = listOf(GpuProfile.ADRENO_740, GpuProfile.ADRENO_750, GpuProfile.ADRENO_8XX, GpuProfile.QUEST, GpuProfile.ADRENO_722, GpuProfile.ADRENO_85X)
        for (gpu in others) {
            assertEquals(DXVK_VERSION, gpu.dxvk)
            assertEquals("", gpu.driverEnv)
            assertEquals("", gpu.env)
            assertFalse(gpu.mainThreadOnFastCores)
        }
        assertEquals(ADRENO_830_DRIVER, GpuProfile.ADRENO_830.driver)
        assertEquals(DXVK_8_ELITE_VERSION, GpuProfile.ADRENO_830.dxvk)
        assertEquals("noconform", GpuProfile.ADRENO_830.tuDebug)
        assertTrue(GpuProfile.ADRENO_830.mainThreadOnFastCores)
        assertEquals(GpuProfile.ADRENO_8XX.screenSize, GpuProfile.ADRENO_830.screenSize)
    }

    @Test
    fun missing8EliteComponentsFallBackToTheUsualOnes() {
        val gpu = GpuProfile.ADRENO_830
        assertEquals(gpu, gpu.withInstalled({ true }, { true }))

        val noDxvk = gpu.withInstalled({ true }, { false })
        assertEquals(gpu.copy(dxvk = DXVK_VERSION, env = ""), noDxvk)

        val noDriver = gpu.withInstalled({ false }, { true })
        assertEquals(ADRENO_8XX_DRIVER, noDriver.driver)
        assertEquals(GpuProfile.ADRENO_8XX.tuDebug, noDriver.tuDebug)
        assertEquals("", noDriver.driverEnv)
        assertEquals(gpu.dxvk, noDriver.dxvk)
        assertEquals(gpu.env, noDriver.env)

        assertEquals(GpuProfile.ADRENO_740, GpuProfile.ADRENO_740.withInstalled({ false }, { false }))
    }

    @Test
    fun pickingAnotherDriverOnlyDropsThe8EliteDriversSettings() {
        val picked = GpuProfile.ADRENO_830.withDriver("System")
        assertEquals(GpuProfile.ADRENO_8XX.tuDebug, picked.tuDebug)
        assertEquals("", picked.driverEnv)
        assertEquals(GpuProfile.ADRENO_830.env, picked.env)
        assertEquals(GpuProfile.ADRENO_830, GpuProfile.ADRENO_830.withDriver(ADRENO_830_DRIVER))
        // Every other device keeps its own flags, whichever driver is picked.
        assertEquals(GpuProfile.ADRENO_740.copy(driver = ADRENO_8XX_DRIVER), GpuProfile.ADRENO_740.withDriver(ADRENO_8XX_DRIVER))
    }

    @Test
    fun adreno850AndNewerGetTheirOwnProfile() {
        // RedMagic 12 Pro, #76 and #78.
        assertTrue(isAdreno85x("Adreno (TM) 850"))
        assertTrue(isAdreno85x("Adreno (TM) 860"))
        assertFalse(isAdreno85x("Adreno (TM) 840"))
        assertFalse(isAdreno85x("Adreno (TM) 830"))
        assertFalse(isAdreno85x("Adreno (TM) 8500"))
        assertFalse(isAdreno85x(""))
    }

    @Test
    fun adreno7xxIsNot8xx() {
        assertFalse(isAdreno8xx("Adreno (TM) 740", "SM8550", "kalama"))
        assertFalse(isAdreno8xx("Adreno (TM) 750", "SM8650", "pineapple"))
        assertFalse(isAdreno8xx("Adreno (TM) 735", "SM7675", "qcom"))
    }

    @Test
    fun onlyTheAdreno722GetsTheDeviceDriverProfile() {
        // Retroid Pocket Duo, issue #65.
        assertTrue(isAdreno722("Adreno (TM) 722"))
        assertFalse(isAdreno722("Adreno (TM) 720"))
        assertFalse(isAdreno722("Adreno (TM) 740"))
        assertFalse(isAdreno722("Adreno (TM) 7220"))
        assertFalse(isAdreno722(""))
    }

    @Test
    fun socketPathFitsOnBuiltInStorageButNotAnAdoptedSdCard() {
        // #70: the Retroid Pocket Nova with the app on an SD card set up as internal storage.
        assertTrue(fitsSocketPath(xSocketPath(java.io.File("/data/user/0/app.wowforeverywhere/files/imagefs"))))
        assertFalse(fitsSocketPath(xSocketPath(java.io.File("/mnt/expand/daa02580-9885-4bde-b4ce-6073d0fc0351/user/0/app.wowforeverywhere/files/imagefs"))))
    }
}
