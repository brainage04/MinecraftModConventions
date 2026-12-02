package io.github.brainage04.minecraftmodconventions;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Collectors;
import net.minecraft.world.phys.Vec3;

/**
 * Checks that a set of horizontal scene positions lies on an evenly spaced rectangular grid within
 * a tolerance, with every column evenly spaced along X and every row evenly spaced along Z.
 */
public final class SceneGridCheck {
    /**
     * Adjacent grid lines must be more than twice the tolerance apart so sorting by Z and then X
     * assigns each point unambiguously to one row and one column for any given grid shape.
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

    private record AxisFit(double spacing, double origin) {}

    private SceneGridCheck() {}

    /**
     * Infers the grid dimensions by checking every rectangular factorization of {@code positions}
     * and fails with an {@link AssertionError} unless exactly one shape forms an evenly spaced grid
     * within {@code tolerance}.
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
     * Returns {@code null} when {@code positions} forms an evenly spaced grid with a unique
     * rectangular shape within {@code tolerance}, or a diagnostic message explaining why it does
     * not.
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
        int pointCount = points.size();
        // Greedy Z clustering merges adjacent rows when row spacing is between 2 * tolerance and
        // 4 * tolerance. Test every rectangular divisor directly against the exact minimax fit
        // instead, and reject if more than one shape fits.
        List<Evaluation> matches = new ArrayList<>();
        for (int rows = 1; rows <= pointCount; rows++) {
            if (pointCount % rows != 0) {
                continue;
            }
            Evaluation candidate =
                    evaluateExplicitValidated(scene, points, rows, pointCount / rows, tolerance);
            if (candidate.violation() == null) {
                matches.add(candidate);
            }
        }
        if (matches.size() == 1) {
            return matches.getFirst();
        }
        if (matches.size() > 1) {
            String shapes =
                    matches.stream()
                            .map(match -> match.metrics().rows() + "x" + match.metrics().columns())
                            .collect(Collectors.joining(", "));
            return new Evaluation(
                    null,
                    String.format(
                            Locale.ROOT,
                            "%s: %d positions match multiple grid shapes (%s) within %.4f blocks;"
                                    + " specify rows and columns explicitly",
                            scene,
                            pointCount,
                            shapes,
                            tolerance));
        }
        int clusteredRows = countZClusters(points, tolerance);
        if (pointCount % clusteredRows == 0) {
            return evaluateExplicitValidated(
                    scene, points, clusteredRows, pointCount / clusteredRows, tolerance);
        }
        return new Evaluation(
                null,
                String.format(
                        Locale.ROOT,
                        "%s: %d positions clustered into %d Z rows and match no rectangular grid"
                                + " within %.4f blocks",
                        scene,
                        pointCount,
                        clusteredRows,
                        tolerance));
    }

    private static int countZClusters(List<Vec3> points, double tolerance) {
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
        return rows;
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
        return evaluateExplicitValidated(scene, points, expectedRows, expectedColumns, tolerance);
    }

    private static Evaluation evaluateExplicitValidated(
            String scene,
            List<Vec3> points,
            int expectedRows,
            int expectedColumns,
            double tolerance) {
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
        double[] colMin = new double[expectedColumns];
        double[] colMax = new double[expectedColumns];
        for (int col = 0; col < expectedColumns; col++) {
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;
            for (int row = 0; row < expectedRows; row++) {
                double x = grid[row][col].x;
                if (x < min) {
                    min = x;
                }
                if (x > max) {
                    max = x;
                }
            }
            colMin[col] = min;
            colMax[col] = max;
        }
        double[] rowMin = new double[expectedRows];
        double[] rowMax = new double[expectedRows];
        for (int row = 0; row < expectedRows; row++) {
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;
            for (int col = 0; col < expectedColumns; col++) {
                double z = grid[row][col].z;
                if (z < min) {
                    min = z;
                }
                if (z > max) {
                    max = z;
                }
            }
            rowMin[row] = min;
            rowMax[row] = max;
        }
        double minSpacing = MIN_SPACING_TOLERANCE_MULTIPLIER * tolerance;
        AxisFit columnFit = fitAxis(colMin, colMax, tolerance, minSpacing);
        AxisFit rowFit = fitAxis(rowMin, rowMax, tolerance, minSpacing);
        double columnSpacing = columnFit.spacing();
        double rowSpacing = rowFit.spacing();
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
        double originX = columnFit.origin();
        double originZ = rowFit.origin();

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

    private static AxisFit fitAxis(
            double[] lo, double[] hi, double tolerance, double minSpacing) {
        int count = lo.length;
        if (count <= 1) {
            return new AxisFit(0.0D, (lo[0] + hi[0]) / 2.0D);
        }
        // Acceptance uses max error (L-infinity), whereas least squares minimizes L2 error and can
        // reject valid jittered layouts. For fixed spacing s, min_o max_i |v_i - (o + i * s)| is
        // E(s) = (max_i(hi[i] - i * s) - min_i(lo[i] - i * s)) / 2, a convex piecewise-linear
        // function whose unconstrained minimum occurs at a pairwise breakpoint of the upper or lower
        // envelope. Intersecting the exact feasibility bounds for E(s) <= tolerance also catches
        // valid spacings above minSpacing when the unconstrained minimum lies at or below it.
        double toleranceBand = MIN_SPACING_TOLERANCE_MULTIPLIER * tolerance;
        boolean intraWithinTolerance = true;
        for (int index = 0; index < count; index++) {
            if (hi[index] - lo[index] > toleranceBand) {
                intraWithinTolerance = false;
                break;
            }
        }
        double feasibleLow = Double.NEGATIVE_INFINITY;
        double feasibleHigh = Double.POSITIVE_INFINITY;
        double bestError = Double.POSITIVE_INFINITY;
        double minBestSpacing = Double.POSITIVE_INFINITY;
        double maxBestSpacing = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            for (int j = i + 1; j < count; j++) {
                double span = (double) (j - i);
                double lower = (hi[j] - lo[i] - toleranceBand) / span;
                double upper = (lo[j] - hi[i] + toleranceBand) / span;
                if (lower > feasibleLow) {
                    feasibleLow = lower;
                }
                if (upper < feasibleHigh) {
                    feasibleHigh = upper;
                }
                double hiSlope = (hi[j] - hi[i]) / span;
                double hiError = evaluateAxisError(lo, hi, hiSlope);
                if (hiError < bestError) {
                    bestError = hiError;
                    minBestSpacing = hiSlope;
                    maxBestSpacing = hiSlope;
                } else if (hiError == bestError) {
                    minBestSpacing = Math.min(minBestSpacing, hiSlope);
                    maxBestSpacing = Math.max(maxBestSpacing, hiSlope);
                }
                double loSlope = (lo[j] - lo[i]) / span;
                double loError = evaluateAxisError(lo, hi, loSlope);
                if (loError < bestError) {
                    bestError = loError;
                    minBestSpacing = loSlope;
                    maxBestSpacing = loSlope;
                } else if (loError == bestError) {
                    minBestSpacing = Math.min(minBestSpacing, loSlope);
                    maxBestSpacing = Math.max(maxBestSpacing, loSlope);
                }
            }
        }
        double bestSpacing;
        if (minBestSpacing <= minSpacing && maxBestSpacing > minSpacing) {
            bestSpacing = (minSpacing + maxBestSpacing) / 2.0D;
            if (bestSpacing <= minSpacing) {
                bestSpacing = maxBestSpacing;
            }
        } else {
            bestSpacing = (minBestSpacing + maxBestSpacing) / 2.0D;
        }
        boolean feasible =
                intraWithinTolerance
                        && feasibleLow <= feasibleHigh
                        && feasibleHigh > minSpacing;
        double chosenSpacing;
        if (feasible) {
            if (bestSpacing > minSpacing && evaluateAxisError(lo, hi, bestSpacing) <= tolerance) {
                chosenSpacing = bestSpacing;
            } else if (feasibleLow > minSpacing) {
                chosenSpacing = (feasibleLow + feasibleHigh) / 2.0D;
            } else {
                chosenSpacing = (minSpacing + feasibleHigh) / 2.0D;
                if (chosenSpacing <= minSpacing) {
                    chosenSpacing = feasibleHigh;
                }
            }
        } else {
            chosenSpacing = bestSpacing;
        }
        return new AxisFit(chosenSpacing, optimalOrigin(lo, hi, chosenSpacing));
    }

    private static double evaluateAxisError(double[] lo, double[] hi, double spacing) {
        double minResidual = Double.POSITIVE_INFINITY;
        double maxResidual = Double.NEGATIVE_INFINITY;
        for (int index = 0; index < lo.length; index++) {
            double offset = index * spacing;
            double lowResidual = lo[index] - offset;
            double highResidual = hi[index] - offset;
            if (lowResidual < minResidual) {
                minResidual = lowResidual;
            }
            if (highResidual > maxResidual) {
                maxResidual = highResidual;
            }
        }
        return (maxResidual - minResidual) / 2.0D;
    }

    private static double optimalOrigin(double[] lo, double[] hi, double spacing) {
        double minResidual = Double.POSITIVE_INFINITY;
        double maxResidual = Double.NEGATIVE_INFINITY;
        for (int index = 0; index < lo.length; index++) {
            double offset = index * spacing;
            double lowResidual = lo[index] - offset;
            double highResidual = hi[index] - offset;
            if (lowResidual < minResidual) {
                minResidual = lowResidual;
            }
            if (highResidual > maxResidual) {
                maxResidual = highResidual;
            }
        }
        return (minResidual + maxResidual) / 2.0D;
    }
}
