package org.telegram.messenger.forkgram

enum class VoiceTranscriptionRoute {
    BUILT_IN,
    EXTERNAL,
    BLOCKED,
    DEFAULT;

    companion object {
        @JvmStatic
        fun select(
            secret: Boolean,
            builtIn: Boolean,
            selected: Boolean,
            available: Boolean,
            consent: Boolean,
        ): VoiceTranscriptionRoute {
            if (secret) return if (builtIn) BUILT_IN else BLOCKED
            if (!selected) return if (builtIn) BUILT_IN else DEFAULT
            if (available && consent) return EXTERNAL
            return if (!consent && builtIn) BUILT_IN else BLOCKED
        }
    }
}
