package io.github.brainage04.minecraftmodconventions;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Lifecycle;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.HolderSet;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.item.Item;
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
    void exclusiveToSelectsOnlyEnchantmentsBackedByThatExactItemTag() {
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
    void exclusiveToIgnoresDirectHolderSetsAndSharedWeaponTags() {
        MappedRegistry<Enchantment> registry =
                new MappedRegistry<>(Registries.ENCHANTMENT, Lifecycle.stable());
        register(registry, Enchantments.DENSITY, new TagHolderSet(ItemTags.MACE_ENCHANTABLE));
        register(registry, Enchantments.SMITE, new TagHolderSet(ItemTags.WEAPON_ENCHANTABLE));
        register(registry, Enchantments.UNBREAKING, HolderSet.<Item>direct(List.of()));
        registry.freeze();
        HolderLookup.Provider registries =
                HolderLookup.Provider.create(Stream.<HolderLookup.RegistryLookup<?>>of(registry));

        assertEquals(
                Set.of(Enchantments.DENSITY),
                EnchantmentCoverage.exclusiveTo(registries, ItemTags.MACE_ENCHANTABLE));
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

    private static HolderLookup.Provider sampleRegistries() {
        MappedRegistry<Enchantment> registry =
                new MappedRegistry<>(Registries.ENCHANTMENT, Lifecycle.stable());
        register(registry, Enchantments.DENSITY, new TagHolderSet(ItemTags.MACE_ENCHANTABLE));
        register(registry, Enchantments.BREACH, new TagHolderSet(ItemTags.MACE_ENCHANTABLE));
        register(registry, Enchantments.WIND_BURST, new TagHolderSet(ItemTags.MACE_ENCHANTABLE));
        register(registry, Enchantments.LOYALTY, new TagHolderSet(ItemTags.TRIDENT_ENCHANTABLE));
        register(registry, Enchantments.IMPALING, new TagHolderSet(ItemTags.TRIDENT_ENCHANTABLE));
        register(registry, Enchantments.RIPTIDE, new TagHolderSet(ItemTags.TRIDENT_ENCHANTABLE));
        register(registry, Enchantments.CHANNELING, new TagHolderSet(ItemTags.TRIDENT_ENCHANTABLE));
        register(registry, Enchantments.UNBREAKING, new TagHolderSet(ItemTags.DURABILITY_ENCHANTABLE));
        register(registry, Enchantments.SMITE, new TagHolderSet(ItemTags.WEAPON_ENCHANTABLE));
        registry.freeze();
        return HolderLookup.Provider.create(Stream.<HolderLookup.RegistryLookup<?>>of(registry));
    }

    private static void register(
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

    private static final class TagHolderSet implements HolderSet<Item> {
        private final TagKey<Item> key;

        private TagHolderSet(TagKey<Item> key) {
            this.key = key;
        }

        @Override
        public Stream<Holder<Item>> stream() {
            return Stream.empty();
        }

        @Override
        public int size() {
            return 0;
        }

        @Override
        public boolean isBound() {
            return true;
        }

        @Override
        public Either<TagKey<Item>, List<Holder<Item>>> unwrap() {
            return Either.left(key);
        }

        @Override
        public Optional<Holder<Item>> getRandomElement(RandomSource random) {
            return Optional.empty();
        }

        @Override
        public Holder<Item> get(int index) {
            throw new IndexOutOfBoundsException(index);
        }

        @Override
        public boolean contains(Holder<Item> value) {
            return value.is(key);
        }

        @Override
        public boolean canSerializeIn(HolderOwner<Item> owner) {
            return true;
        }

        @Override
        public Optional<TagKey<Item>> unwrapKey() {
            return Optional.of(key);
        }

        @Override
        public Iterator<Holder<Item>> iterator() {
            return List.<Holder<Item>>of().iterator();
        }
    }
}
