package io.github.brainage04.minecraftmodconventions;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.enchantment.Enchantment;

/**
 * Checks that a weapon showcase or GameTest covers every enchantment exclusive to an item tag,
 * read from the game's own registries rather than a hard-coded list.
 *
 * <p>An enchantment is exclusive to {@code itemTag} when its resolved {@code supportedItems}
 * ({@link Enchantment#getSupportedItems()}, direct or named) are a nonempty subset of the items in
 * {@code itemTag}. Enchantments that also support items outside {@code itemTag} are excluded.
 */
public final class EnchantmentCoverage {
    private static final Comparator<ResourceKey<Enchantment>> BY_IDENTIFIER =
            Comparator.comparing(ResourceKey::identifier);

    private EnchantmentCoverage() {}

    /**
     * Returns every enchantment key in {@code registries} whose resolved {@code supportedItems}
     * are a nonempty subset of {@code itemTag}, ordered by identifier.
     */
    public static Set<ResourceKey<Enchantment>> exclusiveTo(
            HolderLookup.Provider registries, TagKey<Item> itemTag) {
        Objects.requireNonNull(registries, "registries");
        Objects.requireNonNull(itemTag, "itemTag");
        return exclusiveTo(
                registries.lookupOrThrow(Registries.ENCHANTMENT),
                registries.lookupOrThrow(Registries.ITEM),
                itemTag);
    }

    /**
     * Returns every enchantment key in {@code enchantments} whose resolved {@code supportedItems}
     * are a nonempty subset of {@code itemTag} in {@code items}, ordered by identifier.
     */
    public static Set<ResourceKey<Enchantment>> exclusiveTo(
            HolderLookup<Enchantment> enchantments,
            HolderLookup<Item> items,
            TagKey<Item> itemTag) {
        Objects.requireNonNull(enchantments, "enchantments");
        Objects.requireNonNull(items, "items");
        Objects.requireNonNull(itemTag, "itemTag");
        Optional<HolderSet.Named<Item>> targetTag = items.get(itemTag);
        if (targetTag.isEmpty() || !targetTag.get().isBound()) {
            return Set.of();
        }
        Set<Item> weaponItems = extractItems(targetTag.get());
        if (weaponItems.isEmpty()) {
            return Set.of();
        }
        Set<ResourceKey<Enchantment>> matches =
                enchantments
                        .listElements()
                        .filter(holder -> isExclusiveTo(holder.value(), items, weaponItems))
                        .map(Holder.Reference::key)
                        .sorted(BY_IDENTIFIER)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
        return Collections.unmodifiableSet(matches);
    }

    private static boolean isExclusiveTo(
            Enchantment enchantment, HolderLookup<Item> items, Set<Item> weaponItems) {
        Set<Item> supported = resolveSupportedItems(enchantment.getSupportedItems(), items);
        return !supported.isEmpty() && weaponItems.containsAll(supported);
    }

    private static Set<Item> resolveSupportedItems(
            HolderSet<Item> supportedItems, HolderLookup<Item> items) {
        // Enchantment.isSupportedItem checks membership in definition.supportedItems
        // (Enchantment.java:133-134 in 26.3), which may be a HolderSet.Named or a
        // HolderSet.Direct whose unwrapKey() is empty (HolderSet.java:95-97, 100-106).
        // Compare resolved Item values rather than HolderSet.Named.contains because
        // Holder.Direct.is(TagKey) always returns false (Holder.java:84-86).
        Optional<TagKey<Item>> tagKey = supportedItems.unwrapKey();
        if (tagKey.isPresent()) {
            Optional<HolderSet.Named<Item>> resolved = items.get(tagKey.get());
            if (resolved.isPresent() && resolved.get().isBound()) {
                return extractItems(resolved.get());
            }
        }
        if (supportedItems.isBound()) {
            return extractItems(supportedItems);
        }
        return Set.of();
    }

    private static Set<Item> extractItems(HolderSet<Item> holders) {
        Set<Item> resolved = new HashSet<>();
        for (Holder<Item> holder : holders) {
            resolved.add(holder.value());
        }
        return resolved;
    }

    /**
     * Fails with an {@link AssertionError} unless {@code shown} covers every enchantment in {@code
     * registries} exclusive to {@code itemTag}.
     */
    public static void requireCovered(
            String scenario,
            HolderLookup.Provider registries,
            TagKey<Item> itemTag,
            Collection<ResourceKey<Enchantment>> shown) {
        requireCovered(scenario, registries, itemTag, shown, Map.of());
    }

    /**
     * Fails with an {@link AssertionError} unless {@code shown} and {@code exemptions} together
     * cover every enchantment in {@code registries} exclusive to {@code itemTag}. Every exemption
     * must name an enchantment required for {@code itemTag}, must not already be in {@code shown},
     * and must carry a non-blank reason.
     */
    public static void requireCovered(
            String scenario,
            HolderLookup.Provider registries,
            TagKey<Item> itemTag,
            Collection<ResourceKey<Enchantment>> shown,
            Map<ResourceKey<Enchantment>, String> exemptions) {
        Set<ResourceKey<Enchantment>> required = exclusiveTo(registries, itemTag);
        String violation = coverageViolation(scenario, itemTag, required, shown, exemptions);
        if (violation != null) {
            throw new AssertionError(violation);
        }
    }

    /**
     * Checks {@code shown} and {@code exemptions} against {@code required}, returning {@code null}
     * when every required enchantment is covered or a diagnostic message otherwise.
     */
    public static String coverageViolation(
            String scenario,
            TagKey<Item> itemTag,
            Set<ResourceKey<Enchantment>> required,
            Collection<ResourceKey<Enchantment>> shown,
            Map<ResourceKey<Enchantment>, String> exemptions) {
        Objects.requireNonNull(scenario, "scenario");
        Objects.requireNonNull(itemTag, "itemTag");
        Objects.requireNonNull(required, "required");
        Objects.requireNonNull(shown, "shown");
        Objects.requireNonNull(exemptions, "exemptions");
        if (scenario.isBlank()) {
            throw new IllegalArgumentException("scenario must not be blank");
        }
        Set<ResourceKey<Enchantment>> orderedRequired = new TreeSet<>(BY_IDENTIFIER);
        for (ResourceKey<Enchantment> key : required) {
            orderedRequired.add(Objects.requireNonNull(key, "required enchantment key"));
        }
        if (orderedRequired.isEmpty()) {
            return scenario
                    + ": no enchantments in the registry are exclusive to #"
                    + itemTag.location();
        }
        Set<ResourceKey<Enchantment>> shownSet = new TreeSet<>(BY_IDENTIFIER);
        for (ResourceKey<Enchantment> key : shown) {
            shownSet.add(Objects.requireNonNull(key, "shown enchantment key"));
        }
        List<Map.Entry<ResourceKey<Enchantment>, String>> orderedExemptions =
                new ArrayList<>(exemptions.size());
        for (Map.Entry<ResourceKey<Enchantment>, String> entry : exemptions.entrySet()) {
            Objects.requireNonNull(entry.getKey(), "exempt enchantment key");
            orderedExemptions.add(entry);
        }
        orderedExemptions.sort(Map.Entry.comparingByKey(BY_IDENTIFIER));
        for (Map.Entry<ResourceKey<Enchantment>, String> entry : orderedExemptions) {
            ResourceKey<Enchantment> key = entry.getKey();
            String reason = entry.getValue();
            if (reason == null || reason.isBlank()) {
                return scenario
                        + ": exemption for "
                        + key.identifier()
                        + " under #"
                        + itemTag.location()
                        + " must state a non-blank reason";
            }
            if (!orderedRequired.contains(key)) {
                return scenario
                        + ": exemption for "
                        + key.identifier()
                        + " is not exclusive to #"
                        + itemTag.location()
                        + " (required: "
                        + formatKeys(orderedRequired)
                        + ")";
            }
            if (shownSet.contains(key)) {
                return scenario
                        + ": "
                        + key.identifier()
                        + " is listed as both shown and exempt under #"
                        + itemTag.location();
            }
        }
        Set<ResourceKey<Enchantment>> missing = new TreeSet<>(BY_IDENTIFIER);
        for (ResourceKey<Enchantment> key : orderedRequired) {
            if (!shownSet.contains(key) && !exemptions.containsKey(key)) {
                missing.add(key);
            }
        }
        if (!missing.isEmpty()) {
            StringBuilder message = new StringBuilder();
            message.append(scenario)
                    .append(": missing enchantments exclusive to #")
                    .append(itemTag.location())
                    .append(": ")
                    .append(formatKeys(missing))
                    .append(" (shown: ")
                    .append(formatKeys(shownSet));
            if (!exemptions.isEmpty()) {
                Set<ResourceKey<Enchantment>> exemptKeys = new TreeSet<>(BY_IDENTIFIER);
                exemptKeys.addAll(exemptions.keySet());
                message.append(", exempt: ").append(formatKeys(exemptKeys));
            }
            message.append(')');
            return message.toString();
        }
        return null;
    }

    private static String formatKeys(Set<ResourceKey<Enchantment>> keys) {
        if (keys.isEmpty()) {
            return "none";
        }
        return keys.stream().map(key -> key.identifier().toString()).collect(Collectors.joining(", "));
    }
}
