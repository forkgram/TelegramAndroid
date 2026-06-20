package org.telegram.messenger.forkgram

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.SharedConfig

class TabletModeTest {
    @Test
    fun configurationChangeRemembersEffectiveLayout() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val rawTablet = AndroidUtilities::class.java.getDeclaredField("isTablet").apply {
                isAccessible = true
            }
            val previousTablet = AndroidUtilities::class.java.getDeclaredField("wasTablet").apply {
                isAccessible = true
            }
            val originalRawTablet = rawTablet.get(null)
            val originalPreviousTablet = previousTablet.get(null)
            val originalForceDisable = SharedConfig.forceDisableTabletMode
            val originalDefaultFontSize = SharedConfig.fontSizeIsDefault
            try {
                SharedConfig.fontSizeIsDefault = false
                for (forceDisable in listOf(false, true)) {
                    SharedConfig.forceDisableTabletMode = forceDisable
                    for (beforeRaw in listOf(false, true)) {
                        for (afterRaw in listOf(false, true)) {
                            rawTablet.set(null, beforeRaw)
                            AndroidUtilities.resetWasTabletFlag()
                            AndroidUtilities.resetTabletFlag()
                            rawTablet.set(null, afterRaw)
                            AndroidUtilities.resetTabletFlag()
                            rawTablet.set(null, afterRaw)
                            assertEquals(beforeRaw && !forceDisable, AndroidUtilities.getWasTablet())
                            assertEquals(afterRaw && !forceDisable, AndroidUtilities.isTablet())
                        }
                    }
                }
            } finally {
                rawTablet.set(null, originalRawTablet)
                previousTablet.set(null, originalPreviousTablet)
                SharedConfig.forceDisableTabletMode = originalForceDisable
                SharedConfig.fontSizeIsDefault = originalDefaultFontSize
            }
        }
    }
}
