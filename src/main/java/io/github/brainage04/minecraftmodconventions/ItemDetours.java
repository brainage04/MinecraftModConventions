package io.github.brainage04.minecraftmodconventions;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** R21: an item that a scene lays down is not picked up again unchanged, and no stack is picked up for nothing. */
final class ItemDetours {
    /** One slot before or after a click. {@code kind} is the item with its components, or null while the slot is empty. */
    record Held(Object container, int index, Object kind, String name, int count) {
        boolean sameSlot(Held other) {
            return container == other.container && index == other.index;
        }
    }

    private record Laid(Object container, Object kind) {
    }

    private final List<Laid> laid = new ArrayList<>();
    private final Set<String> allowed = new HashSet<>();
    private Held origin;
    private boolean used;

    void beginStage() {
        laid.clear();
        allowed.clear();
        origin = null;
    }

    void allow(String item) {
        allowed.add(item);
    }

    /**
     * @param before the clicked slot before the click, or null for a drag
     * @param after the clicked slot after it
     * @param grown every slot that got items, as it is after the click
     * @param result whether the clicked slot only gives items, as a crafting result does
     * @param carrying whether the cursor holds a stack after the click
     */
    String click(Held before, Held after, List<Held> grown, boolean result, boolean carrying) {
        String fault = null;
        boolean taken = before != null && before.kind() != null
                && (!before.kind().equals(after.kind()) || after.count() < before.count());
        if (taken && !result && laid.contains(new Laid(before.container(), before.kind()))) {
            fault = fault(before, "is laid down and picked up again unchanged in the same scene");
        }
        for (Held slot : grown) {
            boolean own = origin != null && origin.container() == slot.container() && origin.kind().equals(slot.kind());
            if (own && !used && origin.sameSlot(slot) && fault == null) {
                fault = fault(slot, "is picked up and put back without being used");
            }
            if (!own || !used && !origin.sameSlot(slot)) {
                laid.add(new Laid(slot.container(), slot.kind()));
            }
            used = true;
        }
        if (taken) {
            origin = result ? null : before;
            used = false;
        }
        if (!carrying) {
            origin = null;
        }
        return fault;
    }

    private String fault(Held slot, String what) {
        return allowed.contains(slot.name()) ? null : slot.name() + " " + what + ". Take it straight to where it is needed,"
                + " or allow it with ClientGameTestStages.allowItemDetour(context, \"" + slot.name() + "\", \"<reason>\")";
    }

    /** Closing a screen lays what the cursor carries into the inventory. */
    void closedCarrying(Object inventory, Object kind) {
        laid.add(new Laid(inventory, kind));
        origin = null;
    }
}
