package io.github.brainage04.minecraftmodconventions;

/**
 * The client settings every film holds for the whole take (R6), with no game state so the table is unit-tested without
 * a client. A setting is either {@linkplain #heldFromLaunch() held at the value the game loaded} from the options file
 * the recorder's plugin wrote before launch ({@code ClientGameTestOptions}), which stays the one place those numbers
 * live, or held at a value the profile fixes. {@link FilmProfileOptions} reads and writes each one on the client.
 *
 * <p>A value is one {@code long}, so a comparison every client tick allocates nothing: a boolean is 0 or 1, an int
 * is itself, a double is its bits ({@link #encode(double)}) and an enum is its ordinal. {@link #format} turns it back
 * into text for a failure message.
 */
enum FilmProfile {
    FOV("fov", ShowcaseStandard.DEFAULT_FOV,
            "every film frames the world with the same lens; 70 is the game's default"),
    FOV_EFFECT_SCALE("fovEffectScale", 0.0,
            "the framing never widens for sprinting, flying, a speed effect or a drawn bow"),
    BOB_VIEW("bobView", false, "the camera does not sway while the player walks"),
    DAMAGE_TILT_STRENGTH("damageTiltStrength", 1.0,
            "a hit tilts the camera as it does for a player; 1.0 is the game's default"),
    SCREEN_EFFECT_SCALE("screenEffectScale", 0.0, "nausea and a portal do not spin the picture"),
    DARKNESS_EFFECT_SCALE("darknessEffectScale", 0.0, "the darkness effect does not pulse the brightness"),
    CAMERA_TYPE("cameraType", labels("FIRST_PERSON", "THIRD_PERSON_BACK", "THIRD_PERSON_FRONT"), 0,
            "every film starts from the player's own eyes, the game's default"),
    NOTIFICATION_DISPLAY_TIME("notificationDisplayTime", 0.5,
            "advancement and recipe toasts leave quickly; 0.5 is the lowest value the option takes"),
    HIDE_GUI("hideGui", false, "the hud is shown"),
    SMART_CULL("smartCull", false, "chunk sections behind the view stay drawn, so a fast turn shows no pop-in"),
    AUTO_SUGGESTIONS("autoSuggestions", false, "a typed command shows no suggestion list over the chat line"),
    GAMMA("gamma", 0.5, "every film sees the same brightness; 0.5 is the game's default"),

    GUI_SCALE("guiScale", Kind.INT, "the overlay standard's one GUI scale for every recording"),
    RENDER_DISTANCE("renderDistance", Kind.INT, "every film shows the same distance"),
    SIMULATION_DISTANCE("simulationDistance", Kind.INT, "every film simulates the same distance"),
    PARTICLES("particles", labels("ALL", "DECREASED", "MINIMAL"), "every film shows the same particles"),
    CHUNK_SECTION_FADE_IN_TIME("chunkSectionFadeInTime", Kind.DOUBLE, "terrain appears at once, not fading in"),
    ENTITY_DISTANCE_SCALING("entityDistanceScaling", Kind.DOUBLE, "every film draws entities out to the same distance"),
    CLOUD_STATUS("cloudStatus", labels("OFF", "FAST", "FANCY"), "every film has the same sky"),
    BIOME_BLEND_RADIUS("biomeBlendRadius", Kind.INT, "every film blends biome colours the same way"),
    AMBIENT_OCCLUSION("ambientOcclusion", Kind.BOOLEAN, "every film lights block corners the same way"),
    ENTITY_SHADOWS("entityShadows", Kind.BOOLEAN, "every film draws entity shadows the same way"),
    WEATHER_RADIUS("weatherRadius", Kind.INT, "every film draws rain and snow out to the same distance"),
    ATTACK_INDICATOR("attackIndicator", labels("OFF", "CROSSHAIR", "HOTBAR"),
            "the attack cooldown shows on the hotbar, which draws in every camera perspective, not at the crosshair, "
                    + "which draws in first person only");

    /** How a setting's value is read and printed. */
    enum Kind {
        BOOLEAN, INT, DOUBLE, ENUM
    }

    /** Every setting, in table order. {@code values()} copies its array, so the per-tick path reads this one. */
    static final FilmProfile[] ALL = values();
    static final int COUNT = ALL.length;

    private static final long SENT_TO_SERVER = 1L << RENDER_DISTANCE.ordinal() | 1L << PARTICLES.ordinal();

    private final String id;
    private final Kind kind;
    private final boolean heldFromLaunch;
    private final long value;
    private final String[] labels;
    private final String reason;

    FilmProfile(String id, boolean value, String reason) {
        this(id, Kind.BOOLEAN, false, value ? 1 : 0, none(), reason);
    }

    FilmProfile(String id, int value, String reason) {
        this(id, Kind.INT, false, value, none(), reason);
    }

    FilmProfile(String id, double value, String reason) {
        this(id, Kind.DOUBLE, false, Double.doubleToLongBits(value), none(), reason);
    }

    FilmProfile(String id, String[] labels, int ordinal, String reason) {
        this(id, Kind.ENUM, false, ordinal, labels, reason);
    }

    FilmProfile(String id, Kind kind, String reason) {
        this(id, kind, true, 0, none(), reason);
    }

    FilmProfile(String id, String[] labels, String reason) {
        this(id, Kind.ENUM, true, 0, labels, reason);
    }

    FilmProfile(String id, Kind kind, boolean heldFromLaunch, long value, String[] labels, String reason) {
        this.id = id;
        this.kind = kind;
        this.heldFromLaunch = heldFromLaunch;
        this.value = value;
        this.labels = labels;
        this.reason = reason;
    }

    private static String[] none() {
        return new String[0];
    }

    private static String[] labels(String... labels) {
        return labels;
    }

    /** The name a film opts out by, and a failure message names. */
    String id() {
        return id;
    }

    Kind kind() {
        return kind;
    }

    /** Whether the held value is the one the game loaded at launch, not one this table fixes. */
    boolean heldFromLaunch() {
        return heldFromLaunch;
    }

    /** The value the profile fixes. Meaningless for a setting {@linkplain #heldFromLaunch() held from launch}. */
    long value() {
        return value;
    }

    /** Why the film holds this setting, in one line. */
    String reason() {
        return reason;
    }

    /** The names of an enum setting's values, in ordinal order; empty for any other kind. */
    String[] labels() {
        return labels.clone();
    }

    /** The setting called {@code id}, or an {@link IllegalArgumentException} that lists every name. */
    static FilmProfile byId(String id) {
        for (FilmProfile setting : ALL) {
            if (setting.id.equals(id)) {
                return setting;
            }
        }
        throw new IllegalArgumentException("Unknown film setting \"" + id + "\". The film profile holds: " + ids());
    }

    /**
     * Whether {@code mask}, one bit per {@link #ordinal()}, holds a setting the client tells the server. Of the profile's
     * settings only the render distance and the particle status are in the client information that
     * {@code Options.buildPlayerInformation} builds, so a put-back of either has to be broadcast to take effect there.
     */
    static boolean sentToServer(long mask) {
        return (mask & SENT_TO_SERVER) != 0;
    }

    /** The setting a film opts out of: {@code id} must be a name of the profile and {@code reason} must say why. */
    static FilmProfile forOptOut(String id, String reason) {
        FilmProfile setting = byId(id);
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Opting out of " + id + " needs a reason");
        }
        return setting;
    }

    /** Every name, comma separated, in table order. */
    static String ids() {
        StringBuilder names = new StringBuilder();
        for (FilmProfile setting : ALL) {
            names.append(names.isEmpty() ? "" : ", ").append(setting.id);
        }
        return names.toString();
    }

    static long encode(boolean value) {
        return value ? 1 : 0;
    }

    static long encode(double value) {
        return Double.doubleToLongBits(value);
    }

    /** {@code value} as the text a failure message shows. */
    String format(long value) {
        return switch (kind) {
            case BOOLEAN -> value == 0 ? "false" : "true";
            case INT -> Long.toString(value);
            case DOUBLE -> Double.toString(Double.longBitsToDouble(value));
            case ENUM -> value >= 0 && value < labels.length ? labels[(int) value] : Long.toString(value);
        };
    }
}
