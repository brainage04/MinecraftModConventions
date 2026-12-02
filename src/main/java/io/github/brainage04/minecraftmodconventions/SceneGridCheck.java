package io.github.brainage04.minecraftmodconventions;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.world.phys.Vec3;

/**
 * Checks that a set of horizontal scene positions lies on an evenly spaced rectangular grid within
 * a tolerance, with every column evenly spaced along X and every row evenly spaced along Z.
 */
public final class SceneGridCheck {
    /**
     * Adjacent grid lines must be more than twice the tolerance apart so each point belongs
     * unambiguously to one row and one column.
     */
    private static final double MIN_SPACING_TOLERANCE_MULTIPLIER = 2.0D;

    /** Summary of a passing grid check: its dimensions, fitted spacings and worst deviations. */
    public record GridMetrics(
            int rows,
            int columns,
            double columnSpacing,
            double rowSpacing,
            double maxErrorX,
            double maxErrorZ) {}

    private record Evaluation(GridMetrics metrics, String violation) {}

    private SceneGridCheck() {}

    /**
     * Infers the grid dimensions by clustering Z coordinates within {@code tolerance} and fails
     * with an {@link AssertionError} unless {@code positions} forms an evenly spaced grid.
     */
    public static GridMetrics requireRegularGrid(
            String scene, Collection<Vec3> positions, double tolerance) {
        Evaluation result = evaluateInferred(scene, positions, tolerance);
        if (result.violation() != null) {
            throw new AssertionError(result.violation());
        }
        return result.metrics();
    }

    /**
     * Fails with an {@link AssertionError} unless {@code positions} forms an evenly spaced {@code
     * expectedRows} by {@code expectedColumns} grid within {@code tolerance} on the XZ plane.
     */
    public static GridMetrics requireRegularGrid(
            String scene,
            Collection<Vec3> positions,
            int expectedRows,
            int expectedColumns,
            double tolerance) {
        Evaluation result =
                evaluateExplicit(scene, positions, expectedRows, expectedColumns, tolerance);
        if (result.violation() != null) {
            throw new AssertionError(result.violation());
        }
        return result.metrics();
    }

    /**
     * Returns {@code null} when {@code positions} forms an evenly spaced grid within {@code
     * tolerance}, or a diagnostic message explaining why it does not.
     */
    public static String gridViolation(String scene, Collection<Vec3> positions, double tolerance) {
        return evaluateInferred(scene, positions, tolerance).violation();
    }

    /**
     * Returns {@code null} when {@code positions} forms an evenly spaced {@code expectedRows} by
     * {@code expectedColumns} grid within {@code tolerance}, or a diagnostic message otherwise.
     */
    public static String gridViolation(
            String scene,
            Collection<Vec3> positions,
            int expectedRows,
            int expectedColumns,
            double tolerance) {
        return evaluateExplicit(scene, positions, expectedRows, expectedColumns, tolerance)
                .violation();
    }

    private static Evaluation evaluateInferred(
            String scene, Collection<Vec3> positions, double tolerance) {
        List<Vec3> points = validateInputs(scene, positions, tolerance);
        List<Vec3> byZ = new ArrayList<>(points);
        byZ.sort(Comparator.comparingDouble((Vec3 point) -> point.z).thenComparingDouble(p -> p.x));
        double clusterGap = MIN_SPACING_TOLERANCE_MULTIPLIER * tolerance;
        int rows = 1;
        double clusterStart = byZ.getFirst().z;
        for (int index = 1; index < byZ.size(); index++) {
            double z = byZ.get(index).z;
            if (z - clusterStart > clusterGap) {
                rows++;
                clusterStart = z;
            }
        }
        if (points.size() % rows != 0) {
            return new Evaluation(
                    null,
                    String.format(
                            Locale.ROOT,
                            "%s: %d positions clustered into %d Z rows, which does not form a"
                                    + " rectangular grid within %.4f blocks",
                            scene,
                            points.size(),
                            rows,
                            tolerance));
        }
        return evaluateExplicit(scene, points, rows, points.size() / rows, tolerance);
    }

    private static Evaluation evaluateExplicit(
            String scene,
            Collection<Vec3> positions,
            int expectedRows,
            int expectedColumns,
            double tolerance) {
        List<Vec3> points = validateInputs(scene, positions, tolerance);
        if (expectedRows < 1 || expectedColumns < 1) {
            throw new IllegalArgumentException(
                    "expectedRows and expectedColumns must be at least 1: "
                            + expectedRows
                            + "x"
                            + expectedColumns);
        }
        int expectedCount = Math.multiplyExact(expectedRows, expectedColumns);
        if (points.size() != expectedCount) {
            return new Evaluation(
                    null,
                    String.format(
                            Locale.ROOT,
                            "%s: expected %d positions for a %dx%d grid, found %d",
                            scene,
                            expectedCount,
                            expectedRows,
                            expectedColumns,
                            points.size()));
        }
        List<Vec3> sortedByZ = new ArrayList<>(points);
        sortedByZ.sort(
                Comparator.comparingDouble((Vec3 point) -> point.z)
                        .thenComparingDouble(point -> point.x));
        Vec3[][] grid = new Vec3[expectedRows][expectedColumns];
        for (int row = 0; row < expectedRows; row++) {
            List<Vec3> slice =
                    new ArrayList<>(
                            sortedByZ.subList(
                                    row * expectedColumns, (row + 1) * expectedColumns));
            slice.sort(Comparator.comparingDouble(point -> point.x));
            for (int col = 0; col < expectedColumns; col++) {
                grid[row][col] = slice.get(col);
            }
        }
        double columnSpacing = fitColumnSpacing(grid, expectedRows, expectedColumns);
        double rowSpacing = fitRowSpacing(grid, expectedRows, expectedColumns);
        double minSpacing = MIN_SPACING_TOLERANCE_MULTIPLIER * tolerance;
        if (expectedColumns > 1 && columnSpacing <= minSpacing) {
            return new Evaluation(
                    null,
                    String.format(
                            Locale.ROOT,
                            "%s: fitted column spacing %.4f is not greater than %.4f (2 * tolerance)",
                            scene,
                            columnSpacing,
                            minSpacing));
        }
        if (expectedRows > 1 && rowSpacing <= minSpacing) {
            return new Evaluation(
                    null,
                    String.format(
                            Locale.ROOT,
                            "%s: fitted row spacing %.4f is not greater than %.4f (2 * tolerance)",
                            scene,
                            rowSpacing,
                            minSpacing));
        }
        double originX = optimalOriginX(grid, expectedRows, expectedColumns, columnSpacing);
        double originZ = optimalOriginZ(grid, expectedRows, expectedColumns, rowSpacing);

        double maxErrorX = 0.0D;
        double maxErrorZ = 0.0D;
        int worstRow = 0;
        int worstCol = 0;
        double worstError = 0.0D;
        for (int row = 0; row < expectedRows; row++) {
            for (int col = 0; col < expectedColumns; col++) {
                Vec3 point = grid[row][col];
                double expectedX = originX + col * columnSpacing;
                double expectedZ = originZ + row * rowSpacing;
                double errorX = Math.abs(point.x - expectedX);
                double errorZ = Math.abs(point.z - expectedZ);
                if (errorX > maxErrorX) {
                    maxErrorX = errorX;
                }
                if (errorZ > maxErrorZ) {
                    maxErrorZ = errorZ;
                }
                double cellError = Math.max(errorX, errorZ);
                if (cellError > worstError) {
                    worstError = cellError;
                    worstRow = row;
                    worstCol = col;
                }
            }
        }
        if (maxErrorX > tolerance || maxErrorZ > tolerance) {
            Vec3 worst = grid[worstRow][worstCol];
            double expectedX = originX + worstCol * columnSpacing;
            double expectedZ = originZ + worstRow * rowSpacing;
            return new Evaluation(
                    null,
                    String.format(
                            Locale.ROOT,
                            "%s: positions do not form an evenly spaced %dx%d grid within %.4f"
                                    + " blocks (colSpacing=%.3f, rowSpacing=%.3f): cell (%d,%d)"
                                    + " at (%.3f, %.3f) expected (%.3f, %.3f), maxError=(%.4f,"
                                    + " %.4f)",
                            scene,
                            expectedRows,
                            expectedColumns,
                            tolerance,
                            columnSpacing,
                            rowSpacing,
                            worstRow,
                            worstCol,
                            worst.x,
                            worst.z,
                            expectedX,
                            expectedZ,
                            maxErrorX,
                            maxErrorZ));
        }
        return new Evaluation(
                new GridMetrics(
                        expectedRows,
                        expectedColumns,
                        columnSpacing,
                        rowSpacing,
                        maxErrorX,
                        maxErrorZ),
                null);
    }

    private static List<Vec3> validateInputs(
            String scene, Collection<Vec3> positions, double tolerance) {
        Objects.requireNonNull(scene, "scene");
        Objects.requireNonNull(positions, "positions");
        if (scene.isBlank()) {
            throw new IllegalArgumentException("scene must not be blank");
        }
        if (positions.isEmpty()) {
            throw new IllegalArgumentException("positions must not be empty");
        }
        if (tolerance < 0.0D || !Double.isFinite(tolerance)) {
            throw new IllegalArgumentException("tolerance must be finite and non-negative: " + tolerance);
        }
        List<Vec3> copy = new ArrayList<>(positions.size());
        for (Vec3 point : positions) {
            Objects.requireNonNull(point, "position");
            if (!Double.isFinite(point.x)
                    || !Double.isFinite(point.y)
                    || !Double.isFinite(point.z)) {
                throw new IllegalArgumentException("position coordinates must be finite: " + point);
            }
            copy.add(point);
        }
        return copy;
    }

    private static double fitColumnSpacing(Vec3[][] grid, int rows, int columns) {
        if (columns <= 1) {
            return 0.0D;
        }
        double meanCol = (columns - 1) / 2.0D;
        double meanX = 0.0D;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < columns; col++) {
                meanX += grid[row][col].x;
            }
        }
        meanX /= (double) (rows * columns);
        double numerator = 0.0D;
        double denominator = 0.0D;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < columns; col++) {
                double dc = col - meanCol;
                numerator += dc * (grid[row][col].x - meanX);
                denominator += dc * dc;
            }
        }
        return numerator / denominator;
    }

    private static double fitRowSpacing(Vec3[][] grid, int rows, int columns) {
        if (rows <= 1) {
            return 0.0D;
        }
        double meanRow = (rows - 1) / 2.0D;
        double meanZ = 0.0D;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < columns; col++) {
                meanZ += grid[row][col].z;
            }
        }
        meanZ /= (double) (rows * columns);
        double numerator = 0.0D;
        double denominator = 0.0D;
        for (int row = 0; row < rows; row++) {
            double dr = row - meanRow;
            for (int col = 0; col < columns; col++) {
                numerator += dr * (grid[row][col].z - meanZ);
                denominator += dr * dr;
            }
        }
        return numerator / denominator;
    }

    private static double optimalOriginX(
            Vec3[][] grid, int rows, int columns, double columnSpacing) {
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < columns; col++) {
                double residual = grid[row][col].x - col * columnSpacing;
                if (residual < min) {
                    min = residual;
                }
                if (residual > max) {
                    max = residual;
                }
            }
        }
        return (min + max) / 2.0D;
    }

    private static double optimalOriginZ(Vec3[][] grid, int rows, int columns, double rowSpacing) {
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < columns; col++) {
                double residual = grid[row][col].z - row * rowSpacing;
                if (residual < min) {
                    min = residual;
                }
                if (residual > max) {
                    max = residual;
                }
            }
        }
        return (min + max) / 2.0D;
    }
}
