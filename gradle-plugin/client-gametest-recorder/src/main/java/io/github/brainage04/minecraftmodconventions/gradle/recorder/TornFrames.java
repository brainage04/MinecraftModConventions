package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

final class TornFrames {
    static final int WIDTH = 480;
    static final int ROWS = 270;
    static final int SAME = 6;
    static final int CHANGED = 20;
    static final int MIN_PIXELS = 24;
    static final int RATIO = 4;
    static final int MIN_ROWS = 8;
    static final double AGREE = 0.85;
    static final double OWN_SHARE = 0.02;
    static final int PREVIOUS = 255;
    static final int NEXT = 128;
    static final int OWN = 64;

    private static final byte LABEL_NONE = 0;
    private static final byte LABEL_PREVIOUS = 1;
    private static final byte LABEL_NEXT = 2;
    private static final byte LABEL_MIXED = 3;

    private TornFrames() {
    }

    static List<String> maskCommand(String video) {
        String shift = "trim=start_frame=%d,setpts=PTS-STARTPTS";
        // blend pairs inputs by timestamp. setpts=N/(30*TB) rounds in 1/1000 or 1/16000 timebases and mispairs frames.
        String graph = "[0:v]format=gray,scale=" + WIDTH + ":" + ROWS + ":flags=area,settb=1/30,setpts=N,split=3[f0][f1][f2];"
                + "[f1]" + shift.formatted(1) + ",split[m1][m2];[f2]" + shift.formatted(2) + "[n];"
                + "[m1][f0]blend=all_mode=difference:shortest=1[to_previous];"
                + "[m2][n]blend=all_mode=difference:shortest=1[to_next];"
                + "[to_previous][to_next]lut2=c0='if(lt(x," + SAME + ")*gt(y," + CHANGED + ")," + PREVIOUS + ","
                + "if(lt(y," + SAME + ")*gt(x," + CHANGED + ")," + NEXT + ","
                + "if(gt(x," + CHANGED + ")*gt(y," + CHANGED + ")," + OWN + ",0)))'";
        return List.of("ffmpeg", "-v", "error", "-i", video, "-filter_complex", graph, "-fps_mode", "passthrough",
                "-f", "rawvideo", "-pix_fmt", "gray", "-");
    }

    static List<Integer> find(InputStream masks) throws IOException {
        List<Integer> torn = new ArrayList<>();
        int frame = 1;
        byte[] mask;
        while ((mask = masks.readNBytes(WIDTH * ROWS)).length == WIDTH * ROWS) {
            if (tearRow(mask) >= 0) {
                torn.add(frame);
            }
            frame++;
        }
        return torn;
    }

    static int tearRow(byte[] mask) {
        int own = 0;
        int marked = 0;
        int[] rows = new int[ROWS];
        byte[] labels = new byte[ROWS];
        int labelled = 0;
        for (int y = 0; y < ROWS; y++) {
            int previous = 0;
            int next = 0;
            for (int x = 0; x < WIDTH; x++) {
                int value = mask[y * WIDTH + x] & 0xFF;
                if (value == PREVIOUS) {
                    previous++;
                } else if (value == NEXT) {
                    next++;
                } else if (value == OWN) {
                    own++;
                }
            }
            marked += previous + next;
            byte label = label(previous, next);
            if (label != LABEL_NONE) {
                rows[labelled] = y;
                labels[labelled] = label;
                labelled++;
            }
        }
        marked += own;
        if (own > OWN_SHARE * marked) {
            return -1;
        }
        int[] previousAbove = new int[labelled + 1];
        int[] nextAbove = new int[labelled + 1];
        for (int i = 0; i < labelled; i++) {
            previousAbove[i + 1] = previousAbove[i] + (labels[i] == LABEL_PREVIOUS ? 1 : 0);
            nextAbove[i + 1] = nextAbove[i] + (labels[i] == LABEL_NEXT ? 1 : 0);
        }
        int best = -1;
        int bestAgreeing = -1;
        for (int split = MIN_ROWS; split <= labelled - MIN_ROWS; split++) {
            int below = labelled - split;
            int nextBelow = nextAbove[labelled] - nextAbove[split];
            if (previousAbove[split] >= AGREE * split && nextBelow >= AGREE * below
                    && previousAbove[split] + nextBelow > bestAgreeing) {
                best = rows[split];
                bestAgreeing = previousAbove[split] + nextBelow;
            }
        }
        return best;
    }

    private static byte label(int previous, int next) {
        if (previous + next < MIN_PIXELS) {
            return LABEL_NONE;
        }
        if (previous >= RATIO * next) {
            return LABEL_PREVIOUS;
        }
        if (next >= RATIO * previous) {
            return LABEL_NEXT;
        }
        return LABEL_MIXED;
    }

    static String repairFilter(String input, String output, List<Integer> torn) {
        List<int[]> runs = new ArrayList<>();
        for (int frame : torn) {
            if (!runs.isEmpty() && runs.getLast()[1] == frame - 1) {
                runs.getLast()[1] = frame;
            } else {
                runs.add(new int[] {frame, frame});
            }
        }
        if (runs.isEmpty()) {
            return "[" + input + "]null[" + output + "]";
        }
        StringBuilder filter = new StringBuilder("[" + input + "]split=" + (runs.size() + 1) + "[repair0]");
        for (int i = 1; i <= runs.size(); i++) {
            filter.append("[source").append(i).append(']');
        }
        for (int i = 0; i < runs.size(); i++) {
            int[] run = runs.get(i);
            int replacement = run[0] > 0 ? run[0] - 1 : run[1] + 1;
            filter.append(";[repair").append(i).append("][source").append(i + 1).append("]freezeframes=first=")
                    .append(run[0]).append(":last=").append(run[1]).append(":replace=").append(replacement)
                    .append('[').append(i == runs.size() - 1 ? output : "repair" + (i + 1)).append(']');
        }
        return filter.toString();
    }
}
