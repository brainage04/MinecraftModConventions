package io.github.brainage04.minecraftmodconventions;

import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.enchantment.Enchantment;

/**
 * Checks that a weapon showcase or GameTest covers every enchantment exclusive to an item tag,
 * read from the game's own enchantment registry rather than a hard-coded list.
 *
 * <p>An enchantment is treated as exclusive to {@code itemTag} when its {@code supportedItems}
 * holder set is that exact tag ({@link Enchantment#getSupportedItems()} unwraps to {@code itemTag},
 * matching vanilla's {@code Enchantments} definitions such as {@code ItemTags.MACE_ENCHANTABLE} and
 * {@code ItemTags.TRIDENT_ENCHANTABLE}).
 */
public final class EnchantmentCoverage {
    private static final Comparator<ResourceKey<Enchantment>> BY_IDENTIFIER =
            Comparator.comparing(ResourceKey::identifier);

    private EnchantmentCoverage() {}

    /**
     * Returns every enchantment key in {@code registries} whose {@code supportedItems} is exactly
     * {@code itemTag}, ordered by identifier.
     */
    public static Set<ResourceKey<Enchantment>> exclusiveTo(
            HolderLookup.Provider registries, TagKey<Item> itemTag) {
        Objects.requireNonNull(registries, "registries");
        Objects.requireNonNull(itemTag, "itemTag");
        return exclusiveTo(registries.lookupOrThrow(Registries.ENCHANTMENT), itemTag);
    }

    /**
     * Returns every enchantment key in {@code enchantments} whose {@code supportedItems} is
     * exactly {@code itemTag}, ordered by identifier.
     */
    public static Set<ResourceKey<Enchantment>> exclusiveTo(
            HolderLookup<Enchantment> enchantments, TagKey<Item> itemTag) {
        Objects.requireNonNull(enchantments, "enchantments");
        Objects.requireNonNull(itemTag, "itemTag");
        Optional<TagKey<Item>> wanted = Optional.of(itemTag);
        // Enchantment.getSupportedItems() returns the HolderSet<Item> from its definition
        // (Enchantment.java:121 in 26.3), and a tag-backed HolderSet.Named unwraps to its TagKey
        // (HolderSet.java:201-203), distinguishing weapon-exclusive tags from broader weapon tags.
        Set<ResourceKey<Enchantment>> matches =
                enchantments
                        .listElements()
                        .filter(
                                holder ->
                                        wanted.equals(
                                                holder.value().getSupportedItems().unwrapKey()))
                        .map(Holder.Reference::key)
                        .sorted(BY_IDENTIFIER)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
        return Collections.unmodifiableSet(matches);
    }

    /**
     * Fails with an {@link AssertionError} unless {@code shown} covers every enchantment in {@code
     * registries} whose {@code supportedItems} is exactly {@code itemTag}.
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
     * cover every enchantment in {@code registries} whose {@code supportedItems} is exactly {@code
     * itemTag}. Every exemption must name an enchantment required for {@code itemTag}, must not
     * already be in {@code shown}, and must carry a non-blank reason.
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
                    + ": no enchantments in the registry have supportedItems #"
                    + itemTag.location();
        }
        Set<ResourceKey<Enchantment>> shownSet = new TreeSet<>(BY_IDENTIFIER);
        for (ResourceKey<Enchantment> key : shown) {
            shownSet.add(Objects.requireNonNull(key, "shown enchantment key"));
        }
        for (Map.Entry<ResourceKey<Enchantment>, String> entry : exemptions.entrySet()) {
            ResourceKey<Enchantment> key =
                    Objects.requireNonNull(entry.getKey(), "exempt enchantment key");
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
