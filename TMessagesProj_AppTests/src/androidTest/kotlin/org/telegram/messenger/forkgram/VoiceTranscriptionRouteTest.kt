package org.telegram.messenger.forkgram

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTranscriptionRouteTest {
    @Test
    fun routeTruthTable() {
        val values = listOf(false, true)
        for (secret in values)
            for (builtIn in values)
                for (selected in values)
                    for (available in values)
                        for (consent in values) {
                            val expected = when {
                                secret -> if (builtIn) VoiceTranscriptionRoute.BUILT_IN else VoiceTranscriptionRoute.BLOCKED
                                !selected -> if (builtIn) VoiceTranscriptionRoute.BUILT_IN else VoiceTranscriptionRoute.DEFAULT
                                available && consent -> VoiceTranscriptionRoute.EXTERNAL
                                !consent && builtIn -> VoiceTranscriptionRoute.BUILT_IN
                                else -> VoiceTranscriptionRoute.BLOCKED
                            }
                            assertEquals(
                                "secret=$secret builtIn=$builtIn selected=$selected available=$available consent=$consent",
                                expected,
                                VoiceTranscriptionRoute.select(secret, builtIn, selected, available, consent),
                            )
                        }
    }
}
