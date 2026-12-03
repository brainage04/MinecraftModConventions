package io.github.brainage04.minecraftmodconventions;

public final class GameTestRecorderEnvironment {
    public static final String ENABLED_PROPERTY = "minecraftmodconventions.clientGameTest";
    public static final String DISABLE_UNSECURE_CHAT_TOAST_PROPERTY =
            "minecraftmodconventions.clientGameTestRecorder.disableUnsecureChatToast";
    public static final String DISABLE_RECIPE_TOASTS_PROPERTY =
            "minecraftmodconventions.clientGameTestRecorder.disableRecipeToasts";
    public static final String DISABLE_ADVANCEMENT_TOASTS_PROPERTY =
            "minecraftmodconventions.clientGameTestRecorder.disableAdvancementToasts";
    public static final String DISABLE_ADVANCEMENT_CHAT_MESSAGES_PROPERTY =
            "minecraftmodconventions.clientGameTestRecorder.disableAdvancementChatMessages";

    /**
     * Set to {@code true} by the {@code film} switch ({@code clientGameTestRecorder { film = true
     * }} or {@code -Pfilm=true}) for a run of a film that is not recorded, a rehearsal, so the
     * runtime rules judge it as they judge a recording.
     */
    public static final String FILM_PROPERTY =
            "minecraftmodconventions.clientGameTestRecorder.film";

    public static final String RECORDING_NAME_ENV = "CLIENT_GAMETEST_RECORDING_NAME";
    public static final String RECORDING_PROFILE_ENV = "CLIENT_GAMETEST_RECORDING_PROFILE";
    public static final String RECORDING_TRACE_ENV = "CLIENT_GAMETEST_RECORDING_TRACE";
    public static final String START_SIGNAL_ENV = "CLIENT_GAMETEST_RECORDING_START_SIGNAL";
    public static final String READY_SIGNAL_ENV = "CLIENT_GAMETEST_RECORDING_READY_SIGNAL";
    public static final String STOP_SIGNAL_ENV = "CLIENT_GAMETEST_RECORDING_STOP_SIGNAL";
    public static final String COMPLETE_SIGNAL_ENV = "CLIENT_GAMETEST_RECORDING_COMPLETE_SIGNAL";
    public static final String BOUNDARIES_ENV = "CLIENT_GAMETEST_RECORDING_BOUNDARIES";

    public static final String TEST_PROFILE_ENV = "CLIENT_GAMETEST_PROFILE";
    public static final String TEST_ONLY_ENV = "CLIENT_GAMETEST_ONLY";
    public static final String TEST_SUITE_ENV = "CLIENT_GAMETEST_SUITE";

    private GameTestRecorderEnvironment() {}

    public static boolean isEnabled() {
        return Boolean.getBoolean(ENABLED_PROPERTY);
    }

    /**
     * Whether this run is a film: a recording, or a run whose build declared it a film. Any other
     * client GameTest, one that only uses the helpers, is a plain test and no rule judges it.
     */
    public static boolean isFilm() {
        return ClientGameTestRecordingSession.isEnabled() || Boolean.getBoolean(FILM_PROPERTY);
    }

    public static boolean disableUnsecureChatToast() {
        return disabledDuringRecording(DISABLE_UNSECURE_CHAT_TOAST_PROPERTY);
    }

    public static boolean disableRecipeToasts() {
        return disabledDuringRecording(DISABLE_RECIPE_TOASTS_PROPERTY);
    }

    public static boolean disableAdvancementToasts() {
        return disabledDuringRecording(DISABLE_ADVANCEMENT_TOASTS_PROPERTY);
    }

    public static boolean disableAdvancementChatMessages() {
        return disabledDuringRecording(DISABLE_ADVANCEMENT_CHAT_MESSAGES_PROPERTY);
    }

    private static boolean disabledDuringRecording(final String property) {
        return isEnabled() && Boolean.parseBoolean(System.getProperty(property, "true"));
    }
}
