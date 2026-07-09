package org.telegram.messenger.forkgram;

public enum VoiceTranscriptionRoute {
    BUILT_IN,
    EXTERNAL,
    BLOCKED,
    DEFAULT;

    public static VoiceTranscriptionRoute select(boolean secret, boolean builtIn,
            boolean selected, boolean available, boolean consent) {
        if (secret) {
            return builtIn ? BUILT_IN : BLOCKED;
        }
        if (!selected) {
            return builtIn ? BUILT_IN : DEFAULT;
        }
        if (available && consent) {
            return EXTERNAL;
        }
        return !consent && builtIn ? BUILT_IN : BLOCKED;
    }
}
