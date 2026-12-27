package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.Locale;
import java.util.function.IntSupplier;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public final class FilmMeasurements {
    private static final Pattern NUMBER = Pattern.compile(
            "\\p{Nd}|\\b(?:II|III|IV|V|VI|VII|VIII|IX|X|(?i:two|three|four|five|six|seven|eight|nine|ten|eleven|twelve"
                    + "|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|sixty"
                    + "|seventy|eighty|ninety|hundred|twice|thrice))\\b");
    private static Clicks clicks;

    private FilmMeasurements() {}

    static void requireUnmeasured(String text) {
        if (text != null && NUMBER.matcher(text).find()) {
            throw new IllegalArgumentException("Use FilmMeasurements for a measured caption: " + text);
        }
    }

    public static void showNamedStep(ClientGameTestContext context, String id, String title, String subtitle,
                                     String detail, String exactName, String reason) {
        String text = ClientGameTestRecordingHud.captionOf(title, subtitle, detail);
        if (reason == null || reason.isBlank() || exactName == null || !NUMBER.matcher(exactName).find()
                || !exactName.codePoints().anyMatch(Character::isLetter) || !text.contains(exactName)
                || NUMBER.matcher(text.replace(exactName, " ")).find()) {
            throw new IllegalArgumentException("Give the exact numbered name and a reason for its use: " + text);
        }
        MinecraftModConventions.LOGGER.info("[CLIENT_GAMETEST_RECORDER] {} | {}: {}", id, exactName, reason);
        context.runOnClient(_ -> ClientGameTestRecordingHud.measuredStep(id, title, subtitle, detail));
        ClientGameTestStages.holdStartOfScenario(context);
    }

    public static void showValue(ClientGameTestContext context, String id, String title, String label,
                                 int expected, IntSupplier readActual) {
        showValue(context, id, title, label, "", expected, readActual);
    }

    /** Also shows {@code detail}, a line without a number, below the value. */
    public static void showValue(ClientGameTestContext context, String id, String title, String label, String detail,
                                 int expected, IntSupplier readActual) {
        showValue(context, id, title, label, null, detail, expected, readActual);
    }

    /**
     * Shows one value of a counter that runs from 0 to {@code largest}, in a stage with a live caption. The caption panel is
     * as wide as {@code largest} needs from the first value on.
     */
    public static void showCounter(final ClientGameTestContext context, final String id, final String title,
                                   final String label, final int expected, final int largest,
                                   final IntSupplier readActual) {
        if (expected < 0 || expected > largest) {
            throw new IllegalArgumentException(label + ": " + expected + " is not between 0 and the largest value " + largest);
        }
        showValue(context, id, title, label, label + ": " + largest, "", expected, readActual);
    }

    private static void showValue(final ClientGameTestContext context, final String id, final String title,
                                  final String label, final @Nullable String largestLine, final String detail,
                                  final int expected, final IntSupplier readActual) {
        requireUnmeasured(ClientGameTestRecordingHud.captionOf(title, label, detail));
        context.runOnClient(_ -> {
            int actual = readActual.getAsInt();
            if (actual != expected) {
                throw new AssertionError(label + ": " + actual + ", expected " + expected);
            }
            ClientGameTestRecordingHud.measuredStep(id, title, label + ": " + actual, largestLine, detail);
        });
        ClientGameTestStages.holdStartOfScenario(context);
    }

    static final class Clicks {
        final boolean attack;
        final int rate;
        final int count;
        final int gap;
        private int presses;
        private int previous;
        private boolean seen;

        Clicks(boolean attack, int rate, int count) {
            if (rate <= 0 || SharedConstants.TICKS_PER_SECOND % rate != 0 || count < rate) {
                throw new IllegalArgumentException("Use a whole tick interval and at least one second of clicks");
            }
            this.attack = attack;
            this.rate = rate;
            this.count = count;
            gap = SharedConstants.TICKS_PER_SECOND / rate;
            if (gap < 2) {
                throw new IllegalArgumentException("Each click needs a pressed tick and a released tick");
            }
        }

        String caption() {
            return count + (attack ? " left" : " right") + " clicks at " + rate + " CPS";
        }

        void press(int tick) {
            if (presses > 0 && tick - previous != gap) {
                throw new AssertionError(caption() + ": expected " + gap + " ticks between presses, saw " + (tick - previous));
            }
            previous = tick;
            presses++;
        }

        void counter(int shown) {
            if (shown > rate || presses >= rate && shown != rate) {
                throw new AssertionError(caption() + ": counter shows " + shown);
            }
            seen |= presses >= rate;
        }

        void finish(boolean recorded) {
            if (presses != count || recorded && !seen) {
                throw new AssertionError(caption() + ": saw " + presses + " presses, counter confirmed: " + seen);
            }
        }
    }

    static void press(boolean attack) {
        if (clicks != null && clicks.attack == attack) {
            clicks.press(RuntimeChecks.clientTicks());
        }
    }

    static void counter(int attack, int use) {
        if (clicks != null) {
            clicks.counter(clicks.attack ? attack : use);
        }
    }

    public static void click(ClientGameTestContext context, String id, String title, int button, int rate, int count) {
        requireUnmeasured(title);
        if (button != InputConstants.MOUSE_BUTTON_LEFT && button != InputConstants.MOUSE_BUTTON_RIGHT) {
            throw new IllegalArgumentException("The CPS counter shows only left and right clicks");
        }
        Clicks plan = new Clicks(button == InputConstants.MOUSE_BUTTON_LEFT, rate, count);
        for (int ticks = 0; context.computeOnClient(client -> InputOverlay.currentClicks(client, plan.attack)) > 0; ticks++) {
            // InputOverlay.shownTime counts a click for one tick more.
            if (ticks > SharedConstants.TICKS_PER_SECOND) {
                throw new AssertionError("The preceding clicks did not leave the CPS counter after one second");
            }
            context.waitTick();
        }
        context.runOnClient(_ -> {
            ClientGameTestRecordingHud.measuredStep(id, title, plan.caption(), "");
            clicks = plan;
        });
        ClientGameTestStages.holdStartOfScenario(context);
        try {
            ClientGameTestStages.pressCadence(context, options -> plan.attack ? options.keyAttack : options.keyUse, plan.gap);
            for (int i = 0; i < count; i++) {
                context.getInput().holdMouse(button);
                try {
                    context.waitTick();
                } finally {
                    context.getInput().releaseMouse(button);
                }
                if (i + 1 < count) {
                    context.waitTicks(plan.gap - 1);
                }
            }
            context.runOnClient(_ -> plan.finish(ClientGameTestRecordingSession.isEnabled()));
        } finally {
            context.runOnClient(_ -> clicks = null);
        }
    }

    public enum Quantity { SPEED, DAMAGE, TIME }

    private record Sample(int tick, Vec3 position, LivingEntity target, float health) {
        static Sample start(Minecraft client, Quantity quantity) {
            LivingEntity target = null;
            if (quantity == Quantity.DAMAGE) {
                if (!(client.crosshairPickEntity instanceof LivingEntity entity)) {
                    throw new AssertionError("Aim at the damage target before measuring");
                }
                target = entity;
            }
            return new Sample(RuntimeChecks.clientTicks(), client.player.position(), target, target == null ? 0 : target.getHealth());
        }

        String result(Minecraft client, Quantity quantity, double expected) {
            int ticks = RuntimeChecks.clientTicks() - tick;
            if (ticks <= 0) {
                throw new AssertionError("A measurement needs at least one game tick");
            }
            double seconds = (double) ticks / SharedConstants.TICKS_PER_SECOND;
            double actual = switch (quantity) {
                case SPEED -> client.player.position().subtract(position).horizontalDistance() / seconds;
                case DAMAGE -> health - target.getHealth();
                case TIME -> seconds;
            };
            return checked(quantity, expected, actual);
        }
    }

    static String checked(Quantity quantity, double expected, double actual) {
        String format = switch (quantity) {
            case SPEED -> "Average horizontal speed: %.2f blocks/s";
            case DAMAGE -> "Health lost: %.2f HP";
            case TIME -> "Elapsed: %.2f seconds";
        };
        String result = String.format(Locale.ROOT, format, actual);
        if (!Double.isFinite(actual) || !result.equals(String.format(Locale.ROOT, format, expected))) {
            throw new AssertionError(result + ", expected " + expected);
        }
        return result;
    }

    public static void measure(ClientGameTestContext context, String id, String title, Quantity quantity,
                               double expected, Runnable action) {
        requireUnmeasured(title);
        context.runOnClient(_ -> ClientGameTestRecordingHud.measuredStep(id, title, "", ""));
        ClientGameTestStages.holdStartOfScenario(context);
        Sample start = context.computeOnClient(client -> Sample.start(client, quantity));
        action.run();
        context.runOnClient(client -> ClientGameTestRecordingHud.measuredStep(
                id, title, "", start.result(client, quantity, expected)));
        context.waitTick();
    }
}
