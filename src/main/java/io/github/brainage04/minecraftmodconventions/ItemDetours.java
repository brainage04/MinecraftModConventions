package io.github.brainage04.minecraftmodconventions;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** R21: an item that a scene lays down is not picked up again unchanged, and no stack is picked up for nothing. */
final class ItemDetours {
    /** One slot before or after a click. {@code kind} is the item with its components, or null while the slot is empty. */
    record Held(Object container, int index, Object kind, String name, int count) {
        boolean sameSlot(Held other) {
            return container == other.container && index == other.index;
        }

        /** How many more of this slot's item it holds than {@code other} does. */
        int moreThan(Held other) {
            return kind == null ? 0 : count - (kind.equals(other.kind) ? other.count : 0);
        }
    }

    record Change(Held before, Held after) {
        int taken() {
            return before.moreThan(after);
        }

        int laid() {
            return after.moreThan(before);
        }
    }

    private record Place(Object container, int index) {
        static Place of(Held slot) {
            return new Place(slot.container(), slot.index());
        }
    }

    private record Laid(Object kind, int count) {
    }

    private final Map<Place, Laid> laid = new HashMap<>();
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
     * @param taken every slot that lost items to the click, first the clicked one
     * @param grown every slot that got items
     * @param result whether the clicked slot only gives items, as a crafting result does
     * @param gathered whether the click added to the stack that the cursor already held, as a double click does
     * @param carrying whether the cursor holds a stack after the click
     */
    String click(List<Change> taken, List<Change> grown, boolean result, boolean gathered, boolean carrying) {
        String fault = null;
        for (Change change : taken) {
            if (takesLaid(change) && fault == null) {
                fault = fault(change.before(), "is laid down and picked up again unchanged in the same scene");
            }
        }
        for (Change change : grown) {
            Held slot = change.after();
            boolean own = origin != null && origin.container() == slot.container() && origin.kind().equals(slot.kind());
            if (own && !used && origin.sameSlot(slot) && fault == null) {
                fault = fault(slot, "is picked up and put back without being used");
            }
            if (!own || !origin.sameSlot(slot)) {
                lay(change);
            }
            used = true;
        }
        if (!taken.isEmpty() && !gathered) {
            origin = result ? null : taken.getFirst().before();
            used = false;
        } else if (!taken.isEmpty()) {
            used = true;
        }
        if (!carrying) {
            origin = null;
        }
        return fault;
    }

    /** Takes the slot's older items first, so that only the ones the scene laid there count. */
    private boolean takesLaid(Change change) {
        Held before = change.before();
        Laid there = laid.remove(Place.of(before));
        if (there == null || !there.kind().equals(before.kind())) {
            return false;
        }
        int left = Math.min(there.count(), before.count() - change.taken());
        if (left > 0) {
            laid.put(Place.of(before), new Laid(there.kind(), left));
        }
        return left < Math.min(there.count(), before.count());
    }

    private void lay(Change change) {
        Laid more = new Laid(change.after().kind(), change.laid());
        laid.merge(Place.of(change.after()), more, (there, added) ->
                there.kind().equals(added.kind()) ? new Laid(added.kind(), there.count() + added.count()) : added);
    }

    private String fault(Held slot, String what) {
        return allowed.contains(slot.name()) ? null : slot.name() + " " + what + ". Take it straight to where it is needed,"
                + " or allow it with ClientGameTestStages.allowItemDetour(context, \"" + slot.name() + "\", \"<reason>\")";
    }

    /** Closing a screen lays what the cursor carries into the inventory. */
    void closedCarrying(List<Change> grown) {
        grown.forEach(this::lay);
        origin = null;
    }
}
