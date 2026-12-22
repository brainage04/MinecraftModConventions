package io.github.brainage04.minecraftmodconventions;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.food.FoodConstants;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;

import java.util.List;
import java.util.stream.Stream;

/**
 * A player's gear and vitals for one picture. Null in an armour slot leaves it empty.
 */
public record GalleryKit(
        List<ItemStack> armour,
        ItemStack offhand,
        List<ItemStack> hotbar,
        int selectedSlot,
        List<ItemStack> backpack,
        Vitals vitals
) {
    private static final List<EquipmentSlot> ARMOUR_SLOTS =
            List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET);

    public GalleryKit {
        if (armour.size() != ARMOUR_SLOTS.size()) {
            throw new IllegalArgumentException("A kit has a helmet, chestplate, leggings and boots, not " + armour);
        }
        if (hotbar.size() > Inventory.getSelectionSize()) {
            throw new IllegalArgumentException("The hotbar has " + Inventory.getSelectionSize() + " slots: " + hotbar);
        }
    }

    public static GalleryKit wearing(ItemLike helmet, ItemLike chestplate, ItemLike leggings, ItemLike boots) {
        return wearing(stack(helmet), stack(chestplate), stack(leggings), stack(boots));
    }

    public static GalleryKit wearing(ItemStack helmet, ItemStack chestplate, ItemStack leggings, ItemStack boots) {
        return new GalleryKit(
                Stream.of(helmet, chestplate, leggings, boots)
                        .map(stack -> stack == null ? ItemStack.EMPTY : stack)
                        .toList(),
                ItemStack.EMPTY, List.of(), 0, List.of(), Vitals.FULL);
    }

    public GalleryKit offhand(ItemLike item) {
        return new GalleryKit(armour, stack(item), hotbar, selectedSlot, backpack, vitals);
    }

    public GalleryKit holding(ItemLike item) {
        return hotbar(stack(item));
    }

    public GalleryKit hotbar(ItemStack... stacks) {
        return new GalleryKit(armour, offhand, List.of(stacks), selectedSlot, backpack, vitals);
    }

    public GalleryKit selected(int slot) {
        return new GalleryKit(armour, offhand, hotbar, slot, backpack, vitals);
    }

    public GalleryKit backpack(ItemStack... stacks) {
        return new GalleryKit(armour, offhand, hotbar, selectedSlot, List.of(stacks), vitals);
    }

    public GalleryKit vitals(float health, int food, int level, float levelProgress, float absorption) {
        return new GalleryKit(armour, offhand, hotbar, selectedSlot, backpack,
                new Vitals(health, food, level, levelProgress, absorption));
    }

    public void equip(ServerPlayer player) {
        Inventory inventory = player.getInventory();
        inventory.clearContent();
        for (int slot = 0; slot < hotbar.size(); slot++) {
            inventory.setItem(slot, hotbar.get(slot).copy());
        }
        for (int slot = 0; slot < backpack.size(); slot++) {
            inventory.setItem(Inventory.getSelectionSize() + slot, backpack.get(slot).copy());
        }
        inventory.setSelectedSlot(selectedSlot);
        for (int index = 0; index < ARMOUR_SLOTS.size(); index++) {
            player.setItemSlot(ARMOUR_SLOTS.get(index), armour.get(index).copy());
        }
        player.setItemSlot(EquipmentSlot.OFFHAND, offhand.copy());
        vitals.apply(player);
    }

    private static ItemStack stack(ItemLike item) {
        return item == null ? ItemStack.EMPTY : new ItemStack(item);
    }

    public record Vitals(float health, int food, int level, float levelProgress, float absorption) {
        public static final Vitals FULL = new Vitals(20.0F, FoodConstants.MAX_FOOD, 0, 0.0F, 0.0F);

        public void apply(ServerPlayer player) {
            player.removeAllEffects();
            player.setHealth(health);
            // LivingEntity.setAbsorptionAmount clamps to the attribute.
            player.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(absorption);
            player.setAbsorptionAmount(absorption);
            player.getFoodData().setFoodLevel(food);
            player.getFoodData().setSaturation(0.0F);
            player.setExperienceLevels(level);
            player.setExperiencePoints(Math.round(levelProgress * player.getXpNeededForNextLevel()));
        }
    }
}
