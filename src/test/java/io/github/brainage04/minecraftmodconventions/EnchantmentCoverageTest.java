package io.github.brainage04.minecraftmodconventions;

import com.mojang.serialization.Lifecycle;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.VanillaPackResources;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.CloseableResourceManager;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EnchantmentCoverageTest {
    private static final int DEFAULT_WEIGHT = 2;
    private static final int DEFAULT_MAX_LEVEL = 3;
    private static final int DEFAULT_MIN_COST = 10;
    private static final int DEFAULT_MAX_COST = 50;
    private static final int DEFAULT_ANVIL_COST = 4;

    @BeforeAll
    static void bootstrapTheGameRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void exclusiveToSelectsEnchantmentsExclusiveToItemTag() {
        HolderLookup.Provider registries = sampleRegistries();

        Set<ResourceKey<Enchantment>> mace =
                EnchantmentCoverage.exclusiveTo(registries, ItemTags.MACE_ENCHANTABLE);
        assertEquals(
                Set.of(Enchantments.BREACH, Enchantments.DENSITY, Enchantments.WIND_BURST), mace);

        Set<ResourceKey<Enchantment>> trident =
                EnchantmentCoverage.exclusiveTo(registries, ItemTags.TRIDENT_ENCHANTABLE);
        assertEquals(
                Set.of(
                        Enchantments.CHANNELING,
                        Enchantments.IMPALING,
                        Enchantments.LOYALTY,
                        Enchantments.RIPTIDE),
                trident);
    }

    @Test
    void exclusiveToMatchesDirectMaceSetAndCustomTagWhileExcludingSharedSets() {
        TagKey<Item> customMaceTag =
                TagKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("test", "only_mace"));
        MappedRegistry<Item> items = new MappedRegistry<>(Registries.ITEM, Lifecycle.stable());
        Holder<Item> mace = registerItem(items, Items.MACE);
        Holder<Item> diamondSword = registerItem(items, Items.DIAMOND_SWORD);
        items.bindTags(
                Map.of(
                        ItemTags.MACE_ENCHANTABLE, List.of(mace),
                        customMaceTag, List.of(mace),
                        ItemTags.WEAPON_ENCHANTABLE, List.of(mace, diamondSword)));
        items.freeze();

        MappedRegistry<Enchantment> enchantments =
                new MappedRegistry<>(Registries.ENCHANTMENT, Lifecycle.stable());
        registerEnchantment(enchantments, Enchantments.DENSITY, HolderSet.direct(List.of(mace)));
        registerEnchantment(
                enchantments,
                Enchantments.BREACH,
                HolderSet.direct(List.of(Holder.direct(Items.MACE))));
        registerEnchantment(
                enchantments, Enchantments.WIND_BURST, items.getOrThrow(customMaceTag));
        registerEnchantment(
                enchantments,
                Enchantments.SMITE,
                items.getOrThrow(ItemTags.WEAPON_ENCHANTABLE));
        registerEnchantment(
                enchantments,
                Enchantments.SHARPNESS,
                HolderSet.direct(List.of(mace, diamondSword)));
        registerEnchantment(enchantments, Enchantments.UNBREAKING, HolderSet.empty());
        TagKey<Item> unknownTag =
                TagKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("test", "unknown"));
        registerEnchantment(
                enchantments, Enchantments.IMPALING, HolderSet.emptyNamed(items, unknownTag));
        enchantments.freeze();
        HolderLookup.Provider registries =
                HolderLookup.Provider.create(
                        Stream.<HolderLookup.RegistryLookup<?>>of(items, enchantments));

        Set<ResourceKey<Enchantment>> matched =
                EnchantmentCoverage.exclusiveTo(registries, ItemTags.MACE_ENCHANTABLE);
        assertEquals(
                List.of(Enchantments.BREACH, Enchantments.DENSITY, Enchantments.WIND_BURST),
                List.copyOf(matched));
        assertEquals(Set.of(), EnchantmentCoverage.exclusiveTo(registries, unknownTag));
    }

    @Test
    void vanillaRegistryMaceAndTridentExclusiveSetsMatchExpected() {
        HolderLookup.Provider vanilla = loadVanillaRegistries();

        Set<ResourceKey<Enchantment>> mace =
                EnchantmentCoverage.exclusiveTo(vanilla, ItemTags.MACE_ENCHANTABLE);
        assertEquals(
                Set.of(Enchantments.BREACH, Enchantments.DENSITY, Enchantments.WIND_BURST), mace);

        Set<ResourceKey<Enchantment>> trident =
                EnchantmentCoverage.exclusiveTo(vanilla, ItemTags.TRIDENT_ENCHANTABLE);
        assertEquals(
                Set.of(
                        Enchantments.CHANNELING,
                        Enchantments.IMPALING,
                        Enchantments.LOYALTY,
                        Enchantments.RIPTIDE),
                trident);

        Set<ResourceKey<Enchantment>> swords =
                EnchantmentCoverage.exclusiveTo(vanilla, ItemTags.SWORDS);
        assertEquals(Set.of(Enchantments.SWEEPING_EDGE), swords);
    }

    @Test
    void requireCoveredPassesWhenEveryExclusiveEnchantmentIsShown() {
        HolderLookup.Provider registries = sampleRegistries();
        EnchantmentCoverage.requireCovered(
                "showcase.mace",
                registries,
                ItemTags.MACE_ENCHANTABLE,
                List.of(Enchantments.DENSITY, Enchantments.BREACH, Enchantments.WIND_BURST));
    }

    @Test
    void requireCoveredFailsNamingMissingEnchantments() {
        HolderLookup.Provider registries = sampleRegistries();
        AssertionError error =
                assertThrows(
                        AssertionError.class,
                        () ->
                                EnchantmentCoverage.requireCovered(
                                        "showcase.trident",
                                        registries,
                                        ItemTags.TRIDENT_ENCHANTABLE,
                                        List.of(Enchantments.IMPALING, Enchantments.CHANNELING)));

        assertTrue(error.getMessage().contains("showcase.trident"), error.getMessage());
        assertTrue(error.getMessage().contains("minecraft:loyalty"), error.getMessage());
        assertTrue(error.getMessage().contains("minecraft:riptide"), error.getMessage());
    }

    @Test
    void requireCoveredAcceptsNamedReasonedExemptions() {
        HolderLookup.Provider registries = sampleRegistries();
        EnchantmentCoverage.requireCovered(
                "showcase.trident",
                registries,
                ItemTags.TRIDENT_ENCHANTABLE,
                List.of(Enchantments.IMPALING, Enchantments.CHANNELING, Enchantments.LOYALTY),
                Map.of(Enchantments.RIPTIDE, "Vanilla rule reason"));
    }

    @Test
    void coverageViolationRejectsBlankExemptionReason() {
        String violation =
                EnchantmentCoverage.coverageViolation(
                        "showcase.mace",
                        ItemTags.MACE_ENCHANTABLE,
                        Set.of(Enchantments.DENSITY, Enchantments.BREACH),
                        List.of(Enchantments.DENSITY),
                        Map.of(Enchantments.BREACH, "   "));

        assertNotNull(violation);
        assertTrue(violation.contains("non-blank reason"), violation);
    }

    @Test
    void coverageViolationChecksExemptionsInDeterministicIdentifierOrder() {
        Map<ResourceKey<Enchantment>, String> windBurstFirst = new LinkedHashMap<>();
        windBurstFirst.put(Enchantments.WIND_BURST, "   ");
        windBurstFirst.put(Enchantments.BREACH, "");

        Map<ResourceKey<Enchantment>, String> breachFirst = new LinkedHashMap<>();
        breachFirst.put(Enchantments.BREACH, "");
        breachFirst.put(Enchantments.WIND_BURST, "   ");

        Set<ResourceKey<Enchantment>> required =
                Set.of(Enchantments.BREACH, Enchantments.DENSITY, Enchantments.WIND_BURST);
        String firstViolation =
                EnchantmentCoverage.coverageViolation(
                        "showcase.mace",
                        ItemTags.MACE_ENCHANTABLE,
                        required,
                        List.of(Enchantments.DENSITY),
                        windBurstFirst);
        String secondViolation =
                EnchantmentCoverage.coverageViolation(
                        "showcase.mace",
                        ItemTags.MACE_ENCHANTABLE,
                        required,
                        List.of(Enchantments.DENSITY),
                        breachFirst);

        assertNotNull(firstViolation);
        assertEquals(firstViolation, secondViolation);
        assertTrue(firstViolation.contains("minecraft:breach"), firstViolation);
    }

    @Test
    void coverageViolationRejectsExemptionForNonExclusiveOrAlreadyShownEnchantment() {
        String unknown =
                EnchantmentCoverage.coverageViolation(
                        "showcase.mace",
                        ItemTags.MACE_ENCHANTABLE,
                        Set.of(Enchantments.DENSITY),
                        List.of(Enchantments.DENSITY),
                        Map.of(Enchantments.LOYALTY, "Wrong weapon"));
        assertNotNull(unknown);
        assertTrue(unknown.contains("not exclusive"), unknown);

        String duplicate =
                EnchantmentCoverage.coverageViolation(
                        "showcase.mace",
                        ItemTags.MACE_ENCHANTABLE,
                        Set.of(Enchantments.DENSITY),
                        List.of(Enchantments.DENSITY),
                        Map.of(Enchantments.DENSITY, "Already shown"));
        assertNotNull(duplicate);
        assertTrue(duplicate.contains("both shown and exempt"), duplicate);
    }

    @Test
    void coverageViolationFailsWhenTagHasNoExclusiveEnchantments() {
        TagKey<Item> unused =
                TagKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("test", "empty"));
        String violation =
                EnchantmentCoverage.coverageViolation(
                        "showcase.empty", unused, Set.of(), List.of(), Map.of());
        assertNotNull(violation);
        assertTrue(violation.contains("no enchantments"), violation);

        assertNull(
                EnchantmentCoverage.coverageViolation(
                        "showcase.mace",
                        ItemTags.MACE_ENCHANTABLE,
                        Set.of(Enchantments.DENSITY),
                        List.of(Enchantments.DENSITY),
                        Map.of()));
    }

    /**
     * Vanilla's enchantments from {@link Enchantments#bootstrap} (through the game's own world
     * registry builder) and vanilla's item tags from its data pack, bound to a private copy of the
     * item registry.
     */
    private static HolderLookup.Provider loadVanillaRegistries() {
        // In this project's unit-test JVM the built-in registries are still unfrozen (measured 3 Dec
        // 2026), and MappedRegistry.prepareTagReload refuses an unfrozen registry, so the tags are
        // bound to a frozen copy instead of the shared built-in registry.
        VanillaPackResources vanillaPack = ServerPacksSource.createVanillaPackSource();
        Map<TagKey<Item>, List<Holder<Item>>> builtInTags;
        try (CloseableResourceManager resources =
                new MultiPackResourceManager(
                        PackType.SERVER_DATA, List.of(vanillaPack.fullResources()))) {
            builtInTags =
                    TagLoader.loadTagsForRegistry(
                            resources,
                            Registries.ITEM,
                            (id, required) -> BuiltInRegistries.ITEM.get(id).map(holder -> holder));
        }
        MappedRegistry<Item> items = new MappedRegistry<>(Registries.ITEM, Lifecycle.stable());
        BuiltInRegistries.ITEM.forEach(item -> registerItem(items, item));
        Map<TagKey<Item>, List<Holder<Item>>> tags = new LinkedHashMap<>();
        builtInTags.forEach(
                (tag, members) ->
                        tags.put(
                                tag,
                                members.stream()
                                        .<Holder<Item>>map(
                                                member ->
                                                        items.getOrThrow(
                                                                member.unwrapKey().orElseThrow()))
                                        .toList()));
        items.bindTags(tags);
        items.freeze();
        HolderLookup.RegistryLookup<Enchantment> enchantments =
                VanillaRegistries.createWorldLookup().lookupOrThrow(Registries.ENCHANTMENT);
        return HolderLookup.Provider.create(
                Stream.<HolderLookup.RegistryLookup<?>>of(items, enchantments));
    }

    private static HolderLookup.Provider sampleRegistries() {
        MappedRegistry<Item> items = new MappedRegistry<>(Registries.ITEM, Lifecycle.stable());
        Holder<Item> mace = registerItem(items, Items.MACE);
        Holder<Item> trident = registerItem(items, Items.TRIDENT);
        Holder<Item> diamondSword = registerItem(items, Items.DIAMOND_SWORD);
        items.bindTags(
                Map.of(
                        ItemTags.MACE_ENCHANTABLE,
                        List.of(mace),
                        ItemTags.TRIDENT_ENCHANTABLE,
                        List.of(trident),
                        ItemTags.WEAPON_ENCHANTABLE,
                        List.of(mace, diamondSword),
                        ItemTags.DURABILITY_ENCHANTABLE,
                        List.of(mace, trident, diamondSword)));
        items.freeze();

        MappedRegistry<Enchantment> registry =
                new MappedRegistry<>(Registries.ENCHANTMENT, Lifecycle.stable());
        HolderSet.Named<Item> maceTag = items.getOrThrow(ItemTags.MACE_ENCHANTABLE);
        HolderSet.Named<Item> tridentTag = items.getOrThrow(ItemTags.TRIDENT_ENCHANTABLE);
        registerEnchantment(registry, Enchantments.DENSITY, maceTag);
        registerEnchantment(registry, Enchantments.BREACH, maceTag);
        registerEnchantment(registry, Enchantments.WIND_BURST, maceTag);
        registerEnchantment(registry, Enchantments.LOYALTY, tridentTag);
        registerEnchantment(registry, Enchantments.IMPALING, tridentTag);
        registerEnchantment(registry, Enchantments.RIPTIDE, tridentTag);
        registerEnchantment(registry, Enchantments.CHANNELING, tridentTag);
        registerEnchantment(
                registry,
                Enchantments.UNBREAKING,
                items.getOrThrow(ItemTags.DURABILITY_ENCHANTABLE));
        registerEnchantment(
                registry, Enchantments.SMITE, items.getOrThrow(ItemTags.WEAPON_ENCHANTABLE));
        registry.freeze();
        return HolderLookup.Provider.create(
                Stream.<HolderLookup.RegistryLookup<?>>of(items, registry));
    }

    private static Holder<Item> registerItem(MappedRegistry<Item> items, Item item) {
        return items.register(
                item.builtInRegistryHolder().key(), item, RegistrationInfo.BUILT_IN);
    }

    private static void registerEnchantment(
            MappedRegistry<Enchantment> registry,
            ResourceKey<Enchantment> key,
            HolderSet<Item> supportedItems) {
        Enchantment enchantment =
                new Enchantment(
                        Component.literal(key.identifier().getPath()),
                        Enchantment.definition(
                                supportedItems,
                                DEFAULT_WEIGHT,
                                DEFAULT_MAX_LEVEL,
                                Enchantment.constantCost(DEFAULT_MIN_COST),
                                Enchantment.constantCost(DEFAULT_MAX_COST),
                                DEFAULT_ANVIL_COST,
                                EquipmentSlotGroup.MAINHAND),
                        HolderSet.empty(),
                        DataComponentMap.EMPTY);
        registry.register(key, enchantment, RegistrationInfo.BUILT_IN);
    }
}
