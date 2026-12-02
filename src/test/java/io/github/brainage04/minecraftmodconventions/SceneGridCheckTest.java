package io.github.brainage04.minecraftmodconventions;

import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SceneGridCheckTest {
    private static final double GRID_TOLERANCE = 0.05D;
    private static final double ASYMMETRIC_TOLERANCE = 0.051D;
    private static final double DELTA = 1.0E-6D;
    private static final double FLOOR_Y = 64.0D;

    @Test
    void exactTwoByFourGridPassesRegardlessOfInputOrder() {
        List<Vec3> positions =
                List.of(
                        new Vec3(6.5D, FLOOR_Y, -14.5D),
                        new Vec3(-5.5D, FLOOR_Y, -10.5D),
                        new Vec3(2.5D, FLOOR_Y, -10.5D),
                        new Vec3(-1.5D, FLOOR_Y, -14.5D),
                        new Vec3(-5.5D, FLOOR_Y, -14.5D),
                        new Vec3(6.5D, FLOOR_Y, -10.5D),
                        new Vec3(2.5D, FLOOR_Y, -14.5D),
                        new Vec3(-1.5D, FLOOR_Y, -10.5D));

        SceneGridCheck.GridMetrics metrics =
                SceneGridCheck.requireRegularGrid("showcase.effects", positions, 2, 4, GRID_TOLERANCE);

        assertEquals(2, metrics.rows());
        assertEquals(4, metrics.columns());
        assertEquals(4.0D, metrics.columnSpacing(), DELTA);
        assertEquals(4.0D, metrics.rowSpacing(), DELTA);
        assertEquals(0.0D, metrics.maxErrorX(), DELTA);
        assertEquals(0.0D, metrics.maxErrorZ(), DELTA);

        SceneGridCheck.GridMetrics inferred =
                SceneGridCheck.requireRegularGrid("showcase.effects", positions, GRID_TOLERANCE);
        assertEquals(metrics, inferred);
    }

    @Test
    void smallJitterWithinToleranceStillPasses() {
        List<Vec3> positions =
                List.of(
                        new Vec3(-5.47D, FLOOR_Y, -10.52D),
                        new Vec3(-1.53D, FLOOR_Y, -10.48D),
                        new Vec3(2.52D, FLOOR_Y, -10.51D),
                        new Vec3(6.48D, FLOOR_Y, -10.49D),
                        new Vec3(-5.52D, FLOOR_Y, -14.48D),
                        new Vec3(-1.48D, FLOOR_Y, -14.52D),
                        new Vec3(2.49D, FLOOR_Y, -14.49D),
                        new Vec3(6.51D, FLOOR_Y, -14.51D));

        assertNull(SceneGridCheck.gridViolation("showcase.effects", positions, 2, 4, GRID_TOLERANCE));
        assertNull(SceneGridCheck.gridViolation("showcase.effects", positions, GRID_TOLERANCE));
    }

    @Test
    void staggeredOrUnevenlySpacedSetupsFail() {
        List<Vec3> uneven =
                List.of(
                        new Vec3(-4.5D, FLOOR_Y, -7.5D),
                        new Vec3(-1.5D, FLOOR_Y, -7.5D),
                        new Vec3(1.5D, FLOOR_Y, -7.5D),
                        new Vec3(4.5D, FLOOR_Y, -7.5D),
                        new Vec3(-6.5D, FLOOR_Y, -12.5D),
                        new Vec3(0.85D, FLOOR_Y, -12.5D),
                        new Vec3(6.5D, FLOOR_Y, -12.5D),
                        new Vec3(-1.5D, FLOOR_Y, -17.5D));

        AssertionError explicitError =
                assertThrows(
                        AssertionError.class,
                        () ->
                                SceneGridCheck.requireRegularGrid(
                                        "showcase.effects", uneven, 2, 4, GRID_TOLERANCE));
        assertTrue(explicitError.getMessage().contains("showcase.effects"), explicitError.getMessage());

        String inferredViolation =
                SceneGridCheck.gridViolation("showcase.effects", uneven, GRID_TOLERANCE);
        assertNotNull(inferredViolation);
    }

    @Test
    void oneTargetShiftedPastToleranceFails() {
        List<Vec3> shifted =
                List.of(
                        new Vec3(-5.5D, FLOOR_Y, -10.5D),
                        new Vec3(-1.5D, FLOOR_Y, -10.5D),
                        new Vec3(2.5D, FLOOR_Y, -10.5D),
                        new Vec3(6.5D, FLOOR_Y, -10.5D),
                        new Vec3(-5.5D, FLOOR_Y, -14.5D),
                        new Vec3(-1.35D, FLOOR_Y, -14.5D),
                        new Vec3(2.5D, FLOOR_Y, -14.5D),
                        new Vec3(6.5D, FLOOR_Y, -14.5D));

        String violation =
                SceneGridCheck.gridViolation("showcase.effects", shifted, 2, 4, GRID_TOLERANCE);
        assertNotNull(violation);
        assertTrue(violation.contains("evenly spaced 2x4 grid"), violation);
    }

    @Test
    void unevenColumnSpacingFailsEvenWhenRowsMatch() {
        List<Vec3> stretched =
                List.of(
                        new Vec3(-6.0D, FLOOR_Y, -10.5D),
                        new Vec3(-2.0D, FLOOR_Y, -10.5D),
                        new Vec3(1.0D, FLOOR_Y, -10.5D),
                        new Vec3(6.0D, FLOOR_Y, -10.5D),
                        new Vec3(-6.0D, FLOOR_Y, -14.5D),
                        new Vec3(-2.0D, FLOOR_Y, -14.5D),
                        new Vec3(1.0D, FLOOR_Y, -14.5D),
                        new Vec3(6.0D, FLOOR_Y, -14.5D));

        String violation =
                SceneGridCheck.gridViolation("showcase.effects", stretched, 2, 4, GRID_TOLERANCE);
        assertNotNull(violation);
    }

    @Test
    void unevenRowSpacingFailsEvenWhenColumnsMatch() {
        List<Vec3> stretchedRows =
                List.of(
                        new Vec3(-1.5D, FLOOR_Y, 0.0D),
                        new Vec3(1.5D, FLOOR_Y, 0.0D),
                        new Vec3(-1.5D, FLOOR_Y, 3.0D),
                        new Vec3(1.5D, FLOOR_Y, 3.0D),
                        new Vec3(-1.5D, FLOOR_Y, 8.0D),
                        new Vec3(1.5D, FLOOR_Y, 8.0D));

        assertNotNull(
                SceneGridCheck.gridViolation(
                        "showcase.rows", stretchedRows, 3, 2, GRID_TOLERANCE));
        assertNotNull(
                SceneGridCheck.gridViolation("showcase.rows", stretchedRows, GRID_TOLERANCE));
    }

    @Test
    void asymmetricJitterWithinTolerancePassesSingleAndTwoRowGrids() {
        List<Vec3> gptSingleRow =
                List.of(
                        new Vec3(0.05D, FLOOR_Y, 0.0D),
                        new Vec3(4.05D, FLOOR_Y, 0.0D),
                        new Vec3(7.95D, FLOOR_Y, 0.0D),
                        new Vec3(12.05D, FLOOR_Y, 0.0D));
        SceneGridCheck.GridMetrics gptRowMetrics =
                SceneGridCheck.requireRegularGrid(
                        "showcase.asymmetric_single", gptSingleRow, 1, 4, ASYMMETRIC_TOLERANCE);
        assertEquals(4.0D, gptRowMetrics.columnSpacing(), DELTA);
        assertEquals(
                gptRowMetrics,
                SceneGridCheck.requireRegularGrid(
                        "showcase.asymmetric_single", gptSingleRow, ASYMMETRIC_TOLERANCE));

        List<Vec3> gptTwoRows =
                List.of(
                        new Vec3(0.05D, FLOOR_Y, -10.5D),
                        new Vec3(4.05D, FLOOR_Y, -10.5D),
                        new Vec3(7.95D, FLOOR_Y, -10.5D),
                        new Vec3(12.05D, FLOOR_Y, -10.5D),
                        new Vec3(0.05D, FLOOR_Y, -14.5D),
                        new Vec3(4.05D, FLOOR_Y, -14.5D),
                        new Vec3(7.95D, FLOOR_Y, -14.5D),
                        new Vec3(12.05D, FLOOR_Y, -14.5D));
        assertNull(
                SceneGridCheck.gridViolation(
                        "showcase.asymmetric_two_rows", gptTwoRows, 2, 4, ASYMMETRIC_TOLERANCE));
        assertNull(
                SceneGridCheck.gridViolation(
                        "showcase.asymmetric_two_rows", gptTwoRows, ASYMMETRIC_TOLERANCE));

        List<Vec3> symmetricOutlierSingleRow =
                List.of(
                        new Vec3(-4.455D, FLOOR_Y, -39.5D),
                        new Vec3(-1.545D, FLOOR_Y, -39.5D),
                        new Vec3(1.545D, FLOOR_Y, -39.5D),
                        new Vec3(4.455D, FLOOR_Y, -39.5D));
        SceneGridCheck.GridMetrics outlierMetrics =
                SceneGridCheck.requireRegularGrid(
                        "showcase.minimax_single",
                        symmetricOutlierSingleRow,
                        1,
                        4,
                        GRID_TOLERANCE);
        assertEquals(3.0D, outlierMetrics.columnSpacing(), DELTA);
        assertEquals(
                outlierMetrics,
                SceneGridCheck.requireRegularGrid(
                        "showcase.minimax_single", symmetricOutlierSingleRow, GRID_TOLERANCE));

        List<Vec3> symmetricOutlierTwoRows =
                List.of(
                        new Vec3(-4.455D, FLOOR_Y, -10.5D),
                        new Vec3(-1.545D, FLOOR_Y, -10.5D),
                        new Vec3(1.545D, FLOOR_Y, -10.5D),
                        new Vec3(4.455D, FLOOR_Y, -10.5D),
                        new Vec3(-4.455D, FLOOR_Y, -14.5D),
                        new Vec3(-1.545D, FLOOR_Y, -14.5D),
                        new Vec3(1.545D, FLOOR_Y, -14.5D),
                        new Vec3(4.455D, FLOOR_Y, -14.5D));
        assertNull(
                SceneGridCheck.gridViolation(
                        "showcase.minimax_two_rows",
                        symmetricOutlierTwoRows,
                        2,
                        4,
                        GRID_TOLERANCE));
        assertNull(
                SceneGridCheck.gridViolation(
                        "showcase.minimax_two_rows", symmetricOutlierTwoRows, GRID_TOLERANCE));
    }

    @Test
    void inferredGridDoesNotMergeCloseRowsAboveMinSpacing() {
        List<Vec3> closeRows =
                List.of(
                        new Vec3(0.0D, FLOOR_Y, 0.04D),
                        new Vec3(3.0D, FLOOR_Y, 0.08D),
                        new Vec3(0.0D, FLOOR_Y, 0.105D),
                        new Vec3(3.0D, FLOOR_Y, 0.185D),
                        new Vec3(0.0D, FLOOR_Y, 0.22D),
                        new Vec3(3.0D, FLOOR_Y, 0.285D));

        SceneGridCheck.GridMetrics explicit =
                SceneGridCheck.requireRegularGrid(
                        "showcase.close_rows", closeRows, 3, 2, GRID_TOLERANCE);
        SceneGridCheck.GridMetrics inferred =
                SceneGridCheck.requireRegularGrid(
                        "showcase.close_rows", closeRows, GRID_TOLERANCE);

        assertEquals(3, inferred.rows());
        assertEquals(2, inferred.columns());
        assertEquals(explicit, inferred);
    }

    @Test
    void inferredGridFailsWhenSeveralShapesFit() {
        List<Vec3> diagonalPair =
                List.of(new Vec3(0.0D, FLOOR_Y, 0.0D), new Vec3(0.08D, FLOOR_Y, 0.08D));

        String violation =
                SceneGridCheck.gridViolation("showcase.pair", diagonalPair, GRID_TOLERANCE);

        assertNotNull(violation);
        assertTrue(violation.contains("multiple grid shapes (1x2, 2x1)"), violation);
    }

    @Test
    void singleRowAndSingleColumnGridsPass() {
        List<Vec3> singleRow =
                List.of(
                        new Vec3(-4.5D, FLOOR_Y, -39.5D),
                        new Vec3(-1.5D, FLOOR_Y, -39.5D),
                        new Vec3(1.5D, FLOOR_Y, -39.5D),
                        new Vec3(4.5D, FLOOR_Y, -39.5D));
        SceneGridCheck.GridMetrics rowMetrics =
                SceneGridCheck.requireRegularGrid("showcase.hunger", singleRow, 1, 4, GRID_TOLERANCE);
        assertEquals(3.0D, rowMetrics.columnSpacing(), DELTA);
        assertEquals(0.0D, rowMetrics.rowSpacing(), DELTA);
        assertEquals(
                rowMetrics,
                SceneGridCheck.requireRegularGrid("showcase.hunger", singleRow, GRID_TOLERANCE));

        List<Vec3> singleCol =
                List.of(
                        new Vec3(0.5D, FLOOR_Y, 0.5D),
                        new Vec3(0.5D, FLOOR_Y, 4.5D),
                        new Vec3(0.5D, FLOOR_Y, 8.5D));
        SceneGridCheck.GridMetrics colMetrics =
                SceneGridCheck.requireRegularGrid("showcase.column", singleCol, 3, 1, GRID_TOLERANCE);
        assertEquals(0.0D, colMetrics.columnSpacing(), DELTA);
        assertEquals(4.0D, colMetrics.rowSpacing(), DELTA);
        assertEquals(
                colMetrics,
                SceneGridCheck.requireRegularGrid("showcase.column", singleCol, GRID_TOLERANCE));
    }

    @Test
    void wrongDimensionOrCollapsedPointsFail() {
        List<Vec3> singleRow =
                List.of(
                        new Vec3(-4.5D, FLOOR_Y, -39.5D),
                        new Vec3(-1.5D, FLOOR_Y, -39.5D),
                        new Vec3(1.5D, FLOOR_Y, -39.5D),
                        new Vec3(4.5D, FLOOR_Y, -39.5D));
        assertNotNull(SceneGridCheck.gridViolation("showcase.hunger", singleRow, 2, 2, GRID_TOLERANCE));

        List<Vec3> duplicates =
                List.of(new Vec3(0.5D, FLOOR_Y, 0.5D), new Vec3(0.5D, FLOOR_Y, 0.5D));
        assertNotNull(SceneGridCheck.gridViolation("showcase.dup", duplicates, 1, 2, GRID_TOLERANCE));
    }
}
