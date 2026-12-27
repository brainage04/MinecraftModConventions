package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.brainage04.minecraftmodconventions.ClientGameTestRecordingHud.HudLine;
import java.util.List;
import java.util.function.ToIntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

final class OverlayStillnessTest {
    private static final ToIntFunction<String> WIDTH = text -> 6 * text.length();
    private static final String WIDEST = "TPS 99.9, mspt 9999.9, max 9999.9";
    private static final List<String> READINGS = List.of("TPS 20.0, mspt 9.8, max 12.4", "TPS 6.0, mspt 23.7, max 445.0",
            "TPS 20.0, mspt 101.2, max 1034.5");

    @BeforeEach
    @AfterEach
    void clear() {
        OverlayStillness.reset();
        RecordingFaults.clear();
    }

    @Test
    void numbersInTheirOwnColumnsMoveNoLabel() {
        for (String reading : READINGS) {
            show(FixedNumbers.placed(reading, WIDEST, WIDTH), WIDTH.applyAsInt(WIDEST));
        }
        assertNull(RecordingFaults.take(RecordingFaults.Rule.R15));
    }

    @Test
    void thePanelOfTheFilmThomasSawFailsForItsBox() {
        for (String reading : READINGS) {
            show(FixedNumbers.parts(reading, WIDTH), WIDTH.applyAsInt(reading));
        }
        String fault = RecordingFaults.take(RecordingFaults.Rule.R15);
        assertNotNull(fault);
        assertTrue(fault.contains("the box of the panel"), fault);
    }

    @Test
    void aLabelPushedByALongerNumberFailsInABoxOfOneWidth() {
        show(FixedNumbers.parts("9 | 0 CPS", WIDTH), 100);
        show(FixedNumbers.parts("10 | 0 CPS", WIDTH), 100);
        assertEquals("R15 FAIL \"|\" in the panel moved 6 pixels while only the numbers changed",
                RecordingFaults.take(RecordingFaults.Rule.R15));
    }

    @Test
    void aCounterKeepsTheWidthOfItsLongestNumber() {
        List<String> widest = List.of();
        for (String caption : List.of("Mined 9 of 9 blocks", "Mined 10 of 9 blocks", "Mined 8 of 12 blocks")) {
            widest = FixedNumbers.widest(widest, List.of(caption), WIDTH);
            OverlayStillness.Frame frame =
                    new OverlayStillness.Frame("panel", widest, 0, 0, WIDTH.applyAsInt(widest.getFirst()), 20);
            frame.line(FixedNumbers.placed(caption, widest.getFirst(), WIDTH), 4, 4);
            OverlayStillness.drawn(frame);
        }
        assertEquals(List.of("Mined 10 of 12 blocks"), widest);
        assertEquals(List.of("Placed 3 blocks"), FixedNumbers.widest(widest, List.of("Placed 3 blocks"), WIDTH));
        assertNull(RecordingFaults.take(RecordingFaults.Rule.R15));
    }

    @Test
    void aCounterHasRoomForItsLargestValueFromTheFirstFrame() {
        for (final List<String> layout : List.of(
                List.of("Blocks mined: 1000"), List.of("Blocks mined:", "1000"), List.of("Blocks", "mined: 1000"))) {
            final int lineWidth = layout.stream().mapToInt(WIDTH).max().orElseThrow();
            for (final String count : List.of("9", "10", "1000")) {
                final List<HudLine> lines = ClientGameTestRecordingHud.wrapped(
                        List.of(new HudLine("Blocks mined: " + count, 0, true, "Blocks mined: 1000")), lineWidth, WIDTH);
                assertEquals(layout, lines.stream().map(HudLine::widest).toList());
                assertEquals(layout.stream().map(line -> line.replace("1000", count)).toList(),
                        lines.stream().map(HudLine::text).toList());
            }
        }
    }

    @Test
    void onlyACounterWithoutALargestValueMayGrow() {
        for (final String lineAtMost : List.of("Blocks mined: 10", "Blocks mined: 9")) {
            final int lineWidth = WIDTH.applyAsInt(lineAtMost);
            showGrowth(false, lineWidth);
            assertNull(RecordingFaults.take(RecordingFaults.Rule.R15), lineAtMost);
            showGrowth(true, lineWidth);
            final String fault = RecordingFaults.take(RecordingFaults.Rule.R15);
            assertNotNull(fault, lineAtMost);
            assertTrue(fault.contains("the box of the panel"), fault);
        }
    }

    private static void showGrowth(final boolean hasLargest, final int lineWidth) {
        for (final String count : List.of("Blocks mined: 9", "Blocks mined: 10")) {
            final List<HudLine> lines = ClientGameTestRecordingHud.wrapped(
                    List.of(new HudLine(count, 0, true, hasLargest ? count : null)), lineWidth, WIDTH);
            final List<String> widest = lines.stream().map(HudLine::widest).toList();
            final OverlayStillness.Frame frame = new OverlayStillness.Frame("panel",
                    ClientGameTestRecordingHud.mayGrow(lines, widest), 0, 0,
                    widest.stream().mapToInt(WIDTH).max().orElseThrow(), ClientGameTestRecordingHud.panelHeight(lines.size()));
            lines.forEach(line -> frame.wrappedLine(FixedNumbers.parts(line.text(), WIDTH), 4, 4));
            OverlayStillness.drawn(frame);
        }
    }

    @Test
    void aCoordinateThatCrossesZeroIsStillOnlyANumber() {
        show(FixedNumbers.parts("X: 9", WIDTH), 24);
        show(FixedNumbers.parts("X: -10", WIDTH), 24);
        assertNull(RecordingFaults.take(RecordingFaults.Rule.R15));
        show(FixedNumbers.parts("X: 9", WIDTH), 36);
        assertNotNull(RecordingFaults.take(RecordingFaults.Rule.R15));
        assertEquals(List.of("5", "-", "10"),
                FixedNumbers.parts("5-10", WIDTH).stream().map(FixedNumbers.Part::text).toList());
    }

    @Test
    void otherWordsMayTakeAnotherPlace() {
        show(FixedNumbers.parts("TPS - (paused)", WIDTH), 84);
        show(FixedNumbers.parts("TPS 20.0", WIDTH), 48);
        assertNull(RecordingFaults.take(RecordingFaults.Rule.R15));
        show(FixedNumbers.parts("Stone Bricks", WIDTH), 100);
        final OverlayStillness.Frame twoRows = new OverlayStillness.Frame("panel", "", 0, 0, 100, 31);
        twoRows.line(FixedNumbers.parts("Stone", WIDTH), 4, 4);
        twoRows.line(FixedNumbers.parts("Bricks", WIDTH), 4, 15);
        OverlayStillness.drawn(twoRows);
        show(FixedNumbers.parts("1", WIDTH), 100);
        show(FixedNumbers.parts("#", WIDTH), 100);
        for (final List<String> labels : List.of(List.of("Blocks", "mined"), List.of("Blocks mined"))) {
            final OverlayStillness.Frame frame = new OverlayStillness.Frame("panel", "", 0, 0, 100, 20);
            labels.forEach(label -> frame.wrappedLine(FixedNumbers.parts(label, WIDTH), 4, 4));
            OverlayStillness.drawn(frame);
        }
        assertNull(RecordingFaults.take(RecordingFaults.Rule.R15));
    }

    @Test
    void numbersAreRightAlignedInTheirColumns() {
        List<FixedNumbers.Part> parts = FixedNumbers.placed("7 | 12 CPS", "99 | 99 CPS", WIDTH);
        assertEquals(List.of("7", " | ", "12", " CPS"), parts.stream().map(FixedNumbers.Part::text).toList());
        assertEquals(List.of(6, 12, 30, 42), parts.stream().map(FixedNumbers.Part::x).toList());
        assertThrows(IllegalArgumentException.class, () -> FixedNumbers.placed("7 | 12 CPS", "99 CPS", WIDTH));
    }

    private static void show(List<FixedNumbers.Part> parts, int width) {
        OverlayStillness.Frame frame = new OverlayStillness.Frame("panel", "", 0, 0, width, 20);
        frame.line(parts, 4, 4);
        OverlayStillness.drawn(frame);
    }
}
