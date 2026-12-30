package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class RuntimeChecks {
    static final long GUARD_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(5);

    static final String OUTSIDE_ANY_STAGE = "";

    static final int MAX_PENDING_PRESSES = 64;

    private static volatile StageChecks checks = new StageChecks();

    private static volatile boolean active;
    private static volatile int clientTick;
    private static volatile int serverTick = StageChecks.NO_SERVER_TICK;
    private static volatile int clientSeenServerTick = StageChecks.NO_SERVER_TICK;
    private static volatile long guardTimeoutNanos = GUARD_TIMEOUT_NANOS;
    private static volatile boolean explicitSeen;
    private static volatile boolean captionSpanOpen;
    private static volatile long captionSpanStartMillis;
    private static volatile UUID filmingPlayer;
    private static volatile AssertionError failureAtWorldClear;
    private static final StageChecks.Kind[] pendingKinds = new StageChecks.Kind[MAX_PENDING_PRESSES];
    private static final int[] pendingPresses = new int[MAX_PENDING_PRESSES];
    private static final int[] pendingSerials = new int[MAX_PENDING_PRESSES];
    private static final int[] pendingPayloads = new int[MAX_PENDING_PRESSES];
    private static final int[] pendingTicks = new int[MAX_PENDING_PRESSES];
    private static int pendingCount;
    private static final long[] observedSettings = new long[FilmProfile.COUNT];
    private static volatile int attackPacketsThisTick;
    private static volatile int useGroupsThisTick;
    private static volatile int pickPacketsThisTick;
    private static final int[] carriedItemSendsThisTick = new int[Inventory.SELECTION_SIZE];
    private static final int[] carriedItemSendsLeft = new int[Inventory.SELECTION_SIZE];
    private static final int[] nextHotbarConsumeTicks = new int[Inventory.SELECTION_SIZE];
    private static boolean useClickOpen;
    private static int useClickRequests;
    private static boolean profileHeld;
    private static boolean registered;

    enum Role {
        ATTACK, USE, MOVE, HOTBAR, DROP, SWAP, PICK, OTHER
    }

    private static final CraftingClicks CRAFTING_CLICKS = new CraftingClicks();
    // MouseHandler.isRightPressed keeps its value while a screen is open (MouseHandler.onButton in 26.3), so it stays
    // true after the right click that opened a crafting table.
    private static boolean rightButtonDown;

    private RuntimeChecks() {
    }

    static synchronized void initialize() {
        if (!registered) {
            ClientTickEvents.START_CLIENT_TICK.register(_ -> startClientTick());
            ClientTickEvents.END_CLIENT_TICK.register(_ -> endClientTick());
            ServerTickEvents.START_SERVER_TICK.register(server -> serverTickStarted(server.getTickCount()));
            ServerLifecycleEvents.SERVER_STOPPED.register(_ -> serverStopped());
            registered = true;
        }
    }

    static void beginFilm() {
        checks = new StageChecks();
        RiddenModelCheck.allowPartsInGround(Set.of());
        RecordingFaults.clear();
        FilmChunks.forgetFilm();
        HiddenChanges.beginFilm();
        explicitSeen = false;
        captionSpanOpen = false;
        failureAtWorldClear = null;
        pendingCount = 0;
        attackPacketsThisTick = 0;
        useGroupsThisTick = 0;
        pickPacketsThisTick = 0;
        Arrays.fill(carriedItemSendsThisTick, 0);
        Arrays.fill(nextHotbarConsumeTicks, 0);
        useClickOpen = false;
        profileHeld = false;
        clientSeenServerTick = serverTick;
        active = true;
    }

    static void endFilm() {
        if (!active) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client == null) {
            endFilm(null, null);
        } else {
            FilmProfileOptions.read(client, observedSettings);
            endFilm(observedSettings, mask -> putBack(client, mask));
        }
    }

    static void endFilm(long[] current, LongConsumer restore) {
        if (!active) {
            return;
        }
        try {
            if (current != null) {
                restore.accept(checks.finishProfile(current));
            }
            AssertionError found = failureAtWorldClear;
            failureAtWorldClear = null;
            closeCaptionSpan();
            if (found != null) {
                throw found;
            }
            if (checks.isOpen()) {
                String id = checks.stage();
                String failure = "R2 FAIL stage " + id + ": the film ended before its end marker";
                RecordingEvents.ruleCheck(id, "R2", failure);
                String drift = checks.abandon();
                if (drift != null) {
                    RecordingEvents.ruleCheck(id, "R6", drift);
                    failure += "\n" + drift;
                }
                throw new AssertionError(failure);
            }
            String drift = checks.outsideProfileFailure();
            if (drift != null) {
                RecordingEvents.ruleCheck(OUTSIDE_ANY_STAGE, "R6", drift);
                throw new AssertionError(drift);
            }
        } finally {
            active = false;
            profileHeld = false;
            FilmChunks.forgetFilm();
        }
    }

    public static void worldCleared() {
        if (!active || !captionSpanOpen) {
            return;
        }
        try {
            closeCaptionSpan();
        } catch (AssertionError failure) {
            failureAtWorldClear = failure;
        }
    }

    static void setFilmingPlayer(UUID player) {
        filmingPlayer = player;
    }

    static void reset() {
        active = false;
        checks = new StageChecks();
        clientTick = 0;
        serverTick = StageChecks.NO_SERVER_TICK;
        clientSeenServerTick = StageChecks.NO_SERVER_TICK;
        guardTimeoutNanos = GUARD_TIMEOUT_NANOS;
        explicitSeen = false;
        captionSpanOpen = false;
        filmingPlayer = null;
        failureAtWorldClear = null;
        pendingCount = 0;
        attackPacketsThisTick = 0;
        useGroupsThisTick = 0;
        pickPacketsThisTick = 0;
        Arrays.fill(carriedItemSendsThisTick, 0);
        Arrays.fill(nextHotbarConsumeTicks, 0);
        useClickOpen = false;
        profileHeld = false;
        RecordingFaults.clear();
        HiddenChanges.beginFilm();
        CRAFTING_CLICKS.reset();
        RiddenModelCheck.beginStage();
    }

    static void setGuardTimeoutNanos(long nanos) {
        guardTimeoutNanos = nanos;
    }

    static int clientTicks() {
        return clientTick;
    }

    static int pairedServerTick() {
        return clientSeenServerTick;
    }

    static boolean isFilmingPlayer(UUID player) {
        return player.equals(filmingPlayer);
    }

    static boolean isStageOpen() {
        return active && checks.isOpen();
    }

    static int stageTicks() {
        return active ? checks.ticksSinceStart(clientTicks()) : Integer.MAX_VALUE;
    }

    static boolean isFilmActive() {
        return active;
    }

    static void serverTickStarted(int tick) {
        serverTick = tick;
    }

    static void serverStopped() {
        serverTick = StageChecks.NO_SERVER_TICK;
    }

    static void startClientTick() {
        int tick = clientTick + 1;
        clientTick = tick;
        attackPacketsThisTick = 0;
        useGroupsThisTick = 0;
        pickPacketsThisTick = 0;
        Arrays.fill(carriedItemSendsThisTick, 0);
        if (!active) {
            pendingCount = 0;
            return;
        }
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client == null ? null : client.player;
        if (player != null) {
            filmingPlayer = player.getUUID();
        }
        if (client != null) {
            FilmProfileOptions.read(client, observedSettings);
            putBack(client, observeSettings(observedSettings));
        }
        StageChecks current = checks;
        // Escape and the options menus pause an unpublished integrated server, not the client's menu input.
        boolean paused = client != null && client.isPaused();
        if (current.isOpen() && !paused && serverTick != StageChecks.NO_SERVER_TICK) {
            long deadline = System.nanoTime() + guardTimeoutNanos;
            while (serverTick == clientSeenServerTick) {
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException(String.format(Locale.ROOT,
                            "R1 FAIL stage %s: the server did not start tick %d within %d ms of the client tick",
                            current.stage(), clientSeenServerTick + 1,
                            TimeUnit.NANOSECONDS.toMillis(guardTimeoutNanos)));
                }
                Thread.onSpinWait();
            }
        }
        if (current.isOpen() && client != null && client.level != null) {
            RiddenModelCheck.measure(client);
            FilmChunks.checkPresent(client);
            CRAFTING_CLICKS.moved(client.gui.screen() != null && rightButtonDown,
                    client.mouseHandler.getScaledXPos(client.getWindow()),
                    client.mouseHandler.getScaledYPos(client.getWindow()));
        }
        HiddenChanges.collect();
        int server = serverTick;
        clientSeenServerTick = server;
        current.pairTick(tick, server, paused);
    }

    static void holdProfile(Minecraft client) {
        if (!active || profileHeld) {
            return;
        }
        FilmProfileOptions.read(client, observedSettings);
        putBack(client, holdSettings(observedSettings));
    }

    static long holdSettings(long[] launch) {
        if (!active || profileHeld) {
            return 0;
        }
        profileHeld = true;
        return checks.beginProfile(launch);
    }

    static long observeSettings(long[] current) {
        return active ? checks.checkProfile(current) : 0;
    }

    private static void putBack(Minecraft client, long mask) {
        for (long rest = mask; rest != 0; rest &= rest - 1) {
            int setting = Long.numberOfTrailingZeros(rest);
            FilmProfileOptions.write(client, FilmProfile.ALL[setting], checks.heldProfileValue(setting));
        }
        if (FilmProfile.sentToServer(mask)) {
            client.options.broadcastOptions();
        }
    }

    static void allowSetting(FilmProfile setting, String reason, boolean forTake) {
        if (!active) {
            return;
        }
        checks.allowSetting(setting, forTake);
        RecordingEvents.settingOptOut(forTake ? null : checks.stage(), setting.id(), reason);
    }

    static void allowHiddenChange(String name, String reason, boolean forTake) {
        if (!active) {
            return;
        }
        if (!forTake && !checks.isOpen()) {
            throw new IllegalStateException("No stage is open to allow the change \"" + name + "\" in");
        }
        HiddenChanges.allow(name, forTake);
        RecordingEvents.settingOptOut(forTake ? null : checks.stage(), "R20 " + name, reason);
    }

    static void allowClosingTurn(String shown, String reason) {
        if (!active) {
            return;
        }
        if (!checks.isOpen()) {
            throw new IllegalStateException("No stage is open to allow a closing turn in");
        }
        ClosingTurn.allow();
        RecordingEvents.settingOptOut(checks.stage(), "R22 " + shown, reason);
    }

    static void allowInstantText(String text, String reason) {
        if (!active) {
            return;
        }
        if (!checks.isOpen()) {
            throw new IllegalStateException("No stage is open to allow \"" + text + "\" at once in");
        }
        TextEntry.allow();
        RecordingEvents.settingOptOut(checks.stage(), "R26 " + text, reason);
    }

    /** The film's checks read the move and its reason from the event log. */
    static void allowMove(FilmMove move, String reason) {
        if (!active) {
            return;
        }
        if (!checks.isOpen()) {
            throw new IllegalStateException("No stage is open to name the reason for a move in");
        }
        RecordingEvents.settingOptOut(checks.stage(), move.id(), reason);
    }

    static void allowItemDetour(String item, String reason) {
        if (!active) {
            return;
        }
        if (!checks.isOpen()) {
            throw new IllegalStateException("No stage is open to allow a detour of " + item + " in");
        }
        ItemWatch.allow(item);
        RecordingEvents.settingOptOut(checks.stage(), "R21 " + item, reason);
    }

    static void allowPartsInGround(Set<String> parts, String reason) {
        if (active) {
            RiddenModelCheck.allowPartsInGround(parts);
            RecordingEvents.settingOptOut(null, "R9 " + String.join(" ", new TreeSet<>(parts)), reason);
        }
    }

    static void allowArrivingChunks(String reason) {
        if (active) {
            FilmChunks.allowArrivals();
            RecordingEvents.settingOptOut(null, "R13 arriving chunks", reason);
        }
    }

    static void open(String id, StageOptions options) {
        if (!active) {
            return;
        }
        explicitSeen = true;
        if (captionSpanOpen) {
            captionSpanOpen = false;
            String span = checks.stage();
            String drift = checks.abandon();
            if (drift != null) {
                RecordingEvents.ruleCheck(span, "R6", drift);
                throw new AssertionError(drift);
            }
        }
        beginPictureRules();
        clientSeenServerTick = serverTick;
        String failure = checks.open(id, options, clientTick);
        if (failure != null) {
            throw new AssertionError(failure);
        }
    }

    static void close(String id) {
        if (!active) {
            return;
        }
        HiddenChanges.collect();
        StageChecks.Verdict verdict = checks.close(id, clientTick);
        String overlap = ClientGameTestRecordingHud.takeOverlap();
        RecordingEvents.ruleCheck(id, "R1", verdict.r1());
        RecordingEvents.ruleCheck(id, "R2", verdict.r2());
        RecordingEvents.ruleCheck(id, "R4", verdict.r4());
        RecordingEvents.ruleCheck(id, "R6", verdict.r6());
        RecordingEvents.ruleCheck(id, "R7", overlap);
        RecordingFaults.note(RecordingFaults.Rule.R9, RiddenModelCheck.stageFault());
        RecordingFaults.note(RecordingFaults.Rule.R22, ClosingTurn.fault());
        System.out.println(verdictLine(id, verdict, overlap));
        StringJoiner failures = new StringJoiner("\n");
        if (!verdict.ok()) {
            failures.add(verdict.failures());
        }
        if (overlap != null) {
            failures.add(overlap);
        }
        for (RecordingFaults.Rule rule : RecordingFaults.RULES) {
            String fault = RecordingFaults.take(rule);
            RecordingEvents.ruleCheck(id, rule.name(), fault);
            if (fault != null) {
                failures.add(fault);
            }
        }
        if (failures.length() > 0) {
            throw new AssertionError(failures.toString());
        }
    }

    private static void beginPictureRules() {
        ClientGameTestRecordingHud.takeOverlap();
        RecordingFaults.beginStage();
        CRAFTING_CLICKS.reset();
        RiddenModelCheck.beginStage();
        FilmChunks.beginStage();
        OverlayStillness.reset();
        HiddenChanges.beginStage();
        ItemWatch.beginStage();
        ClosingTurn.beginStage();
        TextEntry.beginStage();
    }

    public static void containerClicked(AbstractContainerMenu menu, int slotIndex, int button, ContainerInput input) {
        if (!isStageOpen()) {
            return;
        }
        Slot slot = slotIndex >= 0 && slotIndex < menu.slots.size() ? menu.getSlot(slotIndex) : null;
        if (input == ContainerInput.QUICK_CRAFT) {
            int phase = AbstractContainerMenu.getQuickcraftHeader(button);
            if (phase == AbstractContainerMenu.QUICKCRAFT_HEADER_CONTINUE && slot != null
                    && slot.container instanceof CraftingContainer grid) {
                CRAFTING_CLICKS.draggedOver(gridSlot(grid, slot.getContainerSlot()));
            } else if (phase == AbstractContainerMenu.QUICKCRAFT_HEADER_END) {
                RecordingFaults.note(RecordingFaults.Rule.R10, CRAFTING_CLICKS.dragEnded(filledSlots(menu)));
            }
            return;
        }
        ItemStack carried = menu.getCarried();
        if (slot == null || !(slot.container instanceof CraftingContainer grid) || carried.isEmpty()) {
            return;
        }
        if (slot.hasItem() && !ItemStack.isSameItemSameComponents(slot.getItem(), carried)) {
            CRAFTING_CLICKS.swapped(gridSlot(grid, slot.getContainerSlot()));
        } else {
            RecordingFaults.note(RecordingFaults.Rule.R10, CRAFTING_CLICKS.place(input, button, carried.getItem(),
                    gridSlot(grid, slot.getContainerSlot()), filledSlots(menu)));
        }
    }

    private static int filledSlots(AbstractContainerMenu menu) {
        int filled = 0;
        for (Slot slot : menu.slots) {
            if (slot.container instanceof CraftingContainer grid && slot.hasItem()) {
                filled |= CraftingPlan.bit(gridSlot(grid, slot.getContainerSlot()));
            }
        }
        return filled;
    }

    /** The slot's number, 1 to 9, in a crafting table's grid. The inventory's grid is its top left corner. */
    private static int gridSlot(CraftingContainer grid, int cell) {
        return cell / grid.getWidth() * CraftingPlan.WIDTH + cell % grid.getWidth() + 1;
    }

    static String verdictLine(String id, StageChecks.Verdict verdict) {
        return verdictLine(id, verdict, null);
    }

    static String verdictLine(String id, StageChecks.Verdict verdict, String overlap) {
        String line = String.format(Locale.ROOT, "[RUNTIME_CHECKS] stage=%s R1=%s R2=%s R4=%s R6=%s R7=%s presses=%d", id,
                verdict.r1() == null ? "pass" : "FAIL", verdict.r2() == null ? "pass" : "FAIL",
                verdict.r4() == null ? "pass" : "FAIL", verdict.r6() == null ? "pass" : "FAIL",
                overlap == null ? "pass" : "FAIL", verdict.presses());
        for (RecordingFaults.Rule rule : RecordingFaults.RULES) {
            line += " " + rule + (RecordingFaults.isNoted(rule) ? "=FAIL" : "=pass");
        }
        return line;
    }

    static void caption(String id, String text) {
        if (!active) {
            return;
        }
        if (!explicitSeen && !text.equals(checks.currentCaption())) {
            closeCaptionSpan();
            beginPictureRules();
            clientSeenServerTick = serverTick;
            checks.open(id, StageOptions.DEFAULT, clientTick);
            captionSpanOpen = true;
            captionSpanStartMillis = (GameCapture.timeUs() / 1000L);
            RecordingEvents.spanStart(captionSpanStartMillis, id);
        }
        String failure = checks.caption(text, clientTick);
        if (failure != null) {
            throw new AssertionError(failure);
        }
    }

    static void typedCommand(final String command) {
        checks.typedCommand(command);
    }

    static String stageOpenedByCaption() {
        return active && explicitSeen ? checks.stageOpenedByCaption(clientTick) : null;
    }

    private static void closeCaptionSpan() {
        if (captionSpanOpen) {
            captionSpanOpen = false;
            String id = checks.stage();
            RecordingEvents.span(captionSpanStartMillis, id);
            close(id);
        }
    }

    static void cadence(String key, StageChecks.Kind kind, int gapTicks) {
        if (active) {
            checks.cadence(key, kind, gapTicks);
        }
    }

    static void press(StageChecks.Kind kind, String key, int payload) {
        if (active) {
            checks.press(kind, key, true, payload);
        }
    }

    static void mouseButton(int button, int action) {
        if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
            rightButtonDown = action != InputConstants.RELEASE;
        }
    }

    static void key(String name, int action) {
        if (!active || action != InputConstants.PRESS || !checks.isOpen()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.player == null || client.gui == null) {
            return;
        }
        Options options = client.options;
        KeyMapping mapping = mappingOf(options, name);
        if (mapping == null) {
            return;
        }
        int slot = hotbarSlot(options, name);
        Role role = roleOf(options, name, slot);
        StageChecks.Kind kind = expectedKind(role, client.gui.screen() != null, mapping.isDown(),
                client.player.isUsingItem());
        if (kind == null) {
            return;
        }
        switch (kind) {
            case ATTACK -> attackPressed(name);
            case USE -> usePressed(name);
            case PICK -> pickPressed(name);
            case HOTBAR -> hotbarPressed(name, slot);
            default -> press(kind, name, payloadOf(kind, options, name, slot));
        }
    }

    static void attackPressed(String name) {
        candidatePressed(StageChecks.Kind.ATTACK, name, StageChecks.NO_PAYLOAD);
    }

    static void usePressed(String name) {
        candidatePressed(StageChecks.Kind.USE, name, StageChecks.NO_PAYLOAD);
    }

    static void pickPressed(String name) {
        candidatePressed(StageChecks.Kind.PICK, name, StageChecks.NO_PAYLOAD);
    }

    static void hotbarPressed(String name, int slot) {
        candidatePressed(StageChecks.Kind.HOTBAR, name, slot);
    }

    private static int consumeTick(StageChecks.Kind kind, int slot) {
        int next = clientTick + 1;
        if (kind != StageChecks.Kind.HOTBAR || slot < 0 || slot >= nextHotbarConsumeTicks.length) {
            return next;
        }
        int consume = Math.max(next, nextHotbarConsumeTicks[slot]);
        nextHotbarConsumeTicks[slot] = consume + 1;
        return consume;
    }

    private static void candidatePressed(StageChecks.Kind kind, String name, int payload) {
        if (!active) {
            return;
        }
        StageChecks current = checks;
        int press = current.press(kind, name, true, payload);
        if (press != StageChecks.NO_PRESS && pendingCount < MAX_PENDING_PRESSES) {
            pendingKinds[pendingCount] = kind;
            pendingPresses[pendingCount] = press;
            pendingSerials[pendingCount] = current.stageSerial();
            pendingPayloads[pendingCount] = payload;
            pendingTicks[pendingCount] = consumeTick(kind, payload);
            pendingCount++;
        }
    }

    public static void attackPacketSent() {
        if (active) {
            attackPacketsThisTick++;
        }
    }

    static void endClientTick() {
        Minecraft client = Minecraft.getInstance();
        if (client != null && client.gui != null && client.gui.screen() != null) {
            clicksReleased();
        }
        StageChecks current = checks;
        int attacksLeft = attackPacketsThisTick;
        int usesLeft = useGroupsThisTick;
        int picksLeft = pickPacketsThisTick;
        System.arraycopy(carriedItemSendsThisTick, 0, carriedItemSendsLeft, 0, carriedItemSendsThisTick.length);
        int tick = clientTick;
        int kept = 0;
        for (int pending = 0; pending < pendingCount; pending++) {
            StageChecks.Kind kind = pendingKinds[pending];
            boolean sent;
            if (kind == StageChecks.Kind.ATTACK) {
                sent = attacksLeft-- > 0;
            } else if (kind == StageChecks.Kind.USE) {
                sent = usesLeft-- > 0;
            } else if (kind == StageChecks.Kind.PICK) {
                sent = picksLeft-- > 0;
            } else {
                int slot = pendingPayloads[pending];
                int consume = pendingTicks[pending];
                sent = consume <= tick && slot >= 0 && slot < carriedItemSendsLeft.length && carriedItemSendsLeft[slot]-- > 0;
                if (!sent && tick <= consume) {
                    pendingKinds[kept] = kind;
                    pendingPresses[kept] = pendingPresses[pending];
                    pendingSerials[kept] = pendingSerials[pending];
                    pendingPayloads[kept] = slot;
                    pendingTicks[kept] = consume;
                    kept++;
                    continue;
                }
            }
            if (!sent) {
                current.skipPress(pendingPresses[pending], pendingSerials[pending]);
            }
        }
        pendingCount = kept;
    }

    static void clicksReleased() {
        StageChecks current = checks;
        int kept = 0;
        for (int pending = 0; pending < pendingCount; pending++) {
            if (pendingTicks[pending] > clientTick) {
                current.skipPress(pendingPresses[pending], pendingSerials[pending]);
            } else {
                pendingKinds[kept] = pendingKinds[pending];
                pendingPresses[kept] = pendingPresses[pending];
                pendingSerials[kept] = pendingSerials[pending];
                pendingPayloads[kept] = pendingPayloads[pending];
                pendingTicks[kept] = pendingTicks[pending];
                kept++;
            }
        }
        pendingCount = kept;
        Arrays.fill(nextHotbarConsumeTicks, 0);
    }

    public static void pickPacketSent() {
        if (active) {
            pickPacketsThisTick++;
        }
    }

    public static void carriedItemSent(int slot) {
        if (active) {
            if (slot >= 0 && slot < carriedItemSendsThisTick.length) {
                carriedItemSendsThisTick[slot]++;
            }
            checks.carriedItemSent(slot);
        }
    }

    public static void useClickStarted() {
        useClickOpen = true;
        useClickRequests = 0;
    }

    public static void useRequestSent() {
        if (useClickOpen) {
            useClickRequests++;
        }
    }

    public static void useClickEnded() {
        if (useClickOpen) {
            useClickOpen = false;
            if (active) {
                if (useClickRequests > 0) {
                    useGroupsThisTick++;
                }
                checks.useRequests(useClickRequests);
            }
        }
    }

    private static int payloadOf(StageChecks.Kind kind, Options options, String name, int hotbarSlot) {
        return switch (kind) {
            case HOTBAR -> hotbarSlot;
            case MOVE -> inputBitOf(options, name);
            default -> StageChecks.NO_PAYLOAD;
        };
    }

    private static int inputBitOf(Options options, String name) {
        if (name.equals(options.keyUp.saveString())) {
            return StageChecks.INPUT_FORWARD;
        }
        if (name.equals(options.keyDown.saveString())) {
            return StageChecks.INPUT_BACKWARD;
        }
        if (name.equals(options.keyLeft.saveString())) {
            return StageChecks.INPUT_LEFT;
        }
        if (name.equals(options.keyRight.saveString())) {
            return StageChecks.INPUT_RIGHT;
        }
        if (name.equals(options.keyJump.saveString())) {
            return StageChecks.INPUT_JUMP;
        }
        if (name.equals(options.keyShift.saveString())) {
            return StageChecks.INPUT_SHIFT;
        }
        return name.equals(options.keySprint.saveString()) ? StageChecks.INPUT_SPRINT : StageChecks.NO_PAYLOAD;
    }

    static StageChecks.Kind expectedKind(Role role, boolean screenOpen, boolean keyAlreadyDown, boolean usingItem) {
        if (screenOpen) {
            return null;
        }
        return switch (role) {
            case ATTACK -> usingItem ? null : StageChecks.Kind.ATTACK;
            case USE -> usingItem ? null : StageChecks.Kind.USE;
            case PICK -> usingItem ? null : StageChecks.Kind.PICK;
            case MOVE -> keyAlreadyDown ? null : StageChecks.Kind.MOVE;
            case HOTBAR -> StageChecks.Kind.HOTBAR;
            case DROP -> StageChecks.Kind.DROP;
            case SWAP -> StageChecks.Kind.SWAP;
            case OTHER -> null;
        };
    }

    private static Role roleOf(Options options, String name, int hotbarSlot) {
        if (hotbarSlot >= 0) {
            return Role.HOTBAR;
        }
        if (name.equals(options.keyAttack.saveString())) {
            return Role.ATTACK;
        }
        if (name.equals(options.keyUse.saveString())) {
            return Role.USE;
        }
        if (name.equals(options.keyDrop.saveString())) {
            return Role.DROP;
        }
        if (name.equals(options.keyPickItem.saveString())) {
            return Role.PICK;
        }
        return name.equals(options.keySwapOffhand.saveString()) ? Role.SWAP : Role.MOVE;
    }

    private static KeyMapping mappingOf(Options options, String name) {
        if (name.equals(options.keyAttack.saveString())) {
            return options.keyAttack;
        }
        if (name.equals(options.keyUse.saveString())) {
            return options.keyUse;
        }
        if (name.equals(options.keyPickItem.saveString())) {
            return options.keyPickItem;
        }
        if (name.equals(options.keyUp.saveString())) {
            return options.keyUp;
        }
        if (name.equals(options.keyDown.saveString())) {
            return options.keyDown;
        }
        if (name.equals(options.keyLeft.saveString())) {
            return options.keyLeft;
        }
        if (name.equals(options.keyRight.saveString())) {
            return options.keyRight;
        }
        if (name.equals(options.keyJump.saveString())) {
            return options.keyJump;
        }
        if (name.equals(options.keyShift.saveString())) {
            return options.keyShift;
        }
        if (name.equals(options.keySprint.saveString())) {
            return options.keySprint;
        }
        if (name.equals(options.keyDrop.saveString())) {
            return options.keyDrop;
        }
        if (name.equals(options.keySwapOffhand.saveString())) {
            return options.keySwapOffhand;
        }
        int slot = hotbarSlot(options, name);
        return slot < 0 ? null : options.keyHotbarSlots[slot];
    }

    private static int hotbarSlot(Options options, String name) {
        for (int slot = 0; slot < options.keyHotbarSlots.length; slot++) {
            if (name.equals(options.keyHotbarSlots[slot].saveString())) {
                return slot;
            }
        }
        return -1;
    }

    public static void advancementAwarded(UUID player, net.minecraft.resources.Identifier id) {
        if (active && player.equals(filmingPlayer)) {
            RecordingEvents.award(id.toString());
        }
    }

    public static void inputPacketArrived(UUID player, int inputBits) {
        arrival(player, StageChecks.Kind.MOVE, inputBits);
    }

    public static void carriedItemPacketArrived(UUID player, int slot) {
        arrival(player, StageChecks.Kind.HOTBAR, slot);
    }

    public static void punchPacketArrived(UUID player) {
        arrival(player, StageChecks.Kind.ATTACK, StageChecks.NO_PAYLOAD);
    }

    public static void dropPacketArrived(UUID player) {
        arrival(player, StageChecks.Kind.DROP, StageChecks.NO_PAYLOAD);
    }

    public static void swapPacketArrived(UUID player) {
        arrival(player, StageChecks.Kind.SWAP, StageChecks.NO_PAYLOAD);
    }

    public static int inputBitsOf(Input input) {
        return (input.forward() ? StageChecks.INPUT_FORWARD : 0) | (input.backward() ? StageChecks.INPUT_BACKWARD : 0)
                | (input.left() ? StageChecks.INPUT_LEFT : 0) | (input.right() ? StageChecks.INPUT_RIGHT : 0)
                | (input.jump() ? StageChecks.INPUT_JUMP : 0) | (input.shift() ? StageChecks.INPUT_SHIFT : 0)
                | (input.sprint() ? StageChecks.INPUT_SPRINT : 0);
    }

    static StageChecks.Kind kindOf(Options options, String name) {
        if (name.equals(options.keyAttack.saveString())) {
            return StageChecks.Kind.ATTACK;
        }
        return name.equals(options.keyUse.saveString()) ? StageChecks.Kind.USE : null;
    }

    static StageChecks.Kind kindOf(Options options, KeyMapping key) {
        StageChecks.Kind kind = kindOf(options, key.saveString());
        if (kind == null) {
            throw new IllegalArgumentException("A press cadence is for the attack or use key, not " + key.saveString());
        }
        return kind;
    }

    public static void pickPacketArrived(UUID player) {
        arrival(player, StageChecks.Kind.PICK, StageChecks.NO_PAYLOAD);
    }

    public static void usePacketArrived(UUID player) {
        arrival(player, StageChecks.Kind.USE, StageChecks.NO_PAYLOAD);
    }

    private static void arrival(UUID player, StageChecks.Kind kind, int payload) {
        if (active && player.equals(filmingPlayer)) {
            checks.arrival(kind, serverTick, payload);
        }
    }
}
