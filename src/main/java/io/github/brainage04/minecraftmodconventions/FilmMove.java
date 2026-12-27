package io.github.brainage04.minecraftmodconventions;

/** What a scene does only for a reason that its code names. {@code scripts/film_checks.py} looks for these ids. */
enum FilmMove {
    WALK("R24 walk"),
    TURN("R24 turn"),
    NEW_START("R25 start");

    private final String id;

    FilmMove(String id) {
        this.id = id;
    }

    String id() {
        return id;
    }
}
