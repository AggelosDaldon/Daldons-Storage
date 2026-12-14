package gr.daldon.storage;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.common.capabilities.ForgeCapabilities;

final class Packing {
    private static final String CARDBOARD_NAMESPACE = "daldons_cardboard_boxes";
    static final int PAGE_SIZE = 15;
    // Keep network slot IDs stable on client and server; expose only the needed pages.
    static final int INPUT = 540, OUTPUT = INPUT + 1;
    static final int DEFAULT_SLOTS = 27;

    static int boxSlots(ItemStack stack) {
        if (stack.isEmpty()) return DEFAULT_SLOTS;
        if (isShulker(stack)) return 27;
        int cardboardSlots = cardboardSlots(stack);
        if (cardboardSlots > 0) return cardboardSlots;
        var handler = stack.getCapability(ForgeCapabilities.ITEM_HANDLER).resolve().orElse(null);
        return handler == null ? 0 : Math.max(0, handler.getSlots());
    }

    static int stagingSlots(int boxSlots) {
        return Math.max(0, Math.min(INPUT, boxSlots));
    }
    record Result(ItemStack box, List<Integer> moved) {}

    static boolean acceptsBox(ItemStack stack) {
        return isShulker(stack) || isCardboard(stack) || stack.getCapability(ForgeCapabilities.ITEM_HANDLER).isPresent();
    }

    private static boolean isShulker(ItemStack stack) {
        return stack.getItem() instanceof BlockItem block && block.getBlock() instanceof ShulkerBoxBlock;
    }

    private static boolean isCardboard(ItemStack stack) { return cardboardSlots(stack) > 0; }

    private static int cardboardSlots(ItemStack stack) {
        if (!(stack.getItem() instanceof BlockItem)) return 0;
        return cardboardSlots(ForgeRegistries.ITEMS.getKey(stack.getItem()));
    }

    // Matches the Cardboard Boxes registry and its 27/108-slot BlockEntity formats.
    static int cardboardSlots(ResourceLocation id) {
        if (id == null || !CARDBOARD_NAMESPACE.equals(id.getNamespace())) return 0;
        String path = id.getPath();
        if ("cardboard_box".equals(path)) return 27;
        if ("crate".equals(path)) return 108;
        for (DyeColor color : DyeColor.values()) {
            if ((color.getName() + "_cardboard_box").equals(path)) return 27;
            if ((color.getName() + "_crate").equals(path)) return 108;
        }
        return 0;
    }

    static Result plan(SimpleContainer packing) {
        ItemStack input = packing.getItem(INPUT);
        if (input.isEmpty() || !packing.getItem(OUTPUT).isEmpty()) return null;
        ItemStack box = input.copyWithCount(1);
        List<Integer> moved = new ArrayList<>(INPUT);
        boolean cardboard = isCardboard(box);
        if (isShulker(box) || cardboard) {
            BlockEntityType<?> type = cardboard
                ? ForgeRegistries.BLOCK_ENTITY_TYPES.getValue(new ResourceLocation(CARDBOARD_NAMESPACE, "cardboard_box"))
                : BlockEntityType.SHULKER_BOX;
            if (type == null) return null;
            var slots = NonNullList.withSize(boxSlots(box), ItemStack.EMPTY);
            CompoundTag tag = BlockItem.getBlockEntityData(box);
            if (tag == null) tag = new CompoundTag();
            else tag = tag.copy();
            // A generated-loot box has a deferred inventory and cannot be repacked safely.
            if (tag.contains("LootTable")) return null;
            ContainerHelper.loadAllItems(tag, slots);
            for (int i = 0; i < INPUT; i++) moved.add(insertInventory(slots, packing.getItem(i), cardboard));
            ContainerHelper.saveAllItems(tag, slots);
            BlockItem.setBlockEntityData(box, type, tag);
        } else {
            var handler = box.getCapability(ForgeCapabilities.ITEM_HANDLER).resolve().orElse(null);
            if (handler == null) return null;
            moved.addAll(packIntoHandler(packing, handler));
            ItemStack restored = ItemStack.of(box.save(new CompoundTag()));
            var restoredHandler = restored.getCapability(ForgeCapabilities.ITEM_HANDLER).resolve().orElse(null);
            if (restoredHandler == null || restoredHandler.getSlots() != handler.getSlots()) return null;
            for (int i = 0; i < handler.getSlots(); i++) {
                if (!ItemStack.matches(handler.getStackInSlot(i), restoredHandler.getStackInSlot(i))) return null;
            }
        }
        return moved.stream().anyMatch(count -> count > 0) ? new Result(box, moved) : null;
    }

    static List<Integer> packIntoHandler(SimpleContainer packing, net.minecraftforge.items.IItemHandler handler) {
        List<Integer> moved = new ArrayList<>(INPUT);
        for (int i = 0; i < INPUT; i++) {
            ItemStack original = packing.getItem(i);
            if (original.isEmpty() || original.getItem() instanceof CrateKit || acceptsBox(original)) {
                moved.add(0);
                continue;
            }
            ItemStack remainder = original.copy();
            // Fill compatible partial stacks before blank slots.
            for (int pass = 0; pass < 2; pass++) {
                for (int j = 0; j < handler.getSlots() && !remainder.isEmpty(); j++) {
                    if (handler.getStackInSlot(j).isEmpty() == (pass == 1)) {
                        remainder = handler.insertItem(j, remainder, false);
                    }
                }
            }
            moved.add(original.getCount() - remainder.getCount());
        }

        return moved;
    }

    // Only formats whose serialized inventory is understood are unpacked. Never strip unknown capability data.
    static ItemStack unpack(ItemStack input, Vault vault) {
        if (input.isEmpty() || (!isShulker(input) && !isCardboard(input))) return ItemStack.EMPTY;
        ItemStack box = input.copyWithCount(1);
        boolean cardboard = isCardboard(box);
        BlockEntityType<?> type = cardboard
            ? ForgeRegistries.BLOCK_ENTITY_TYPES.getValue(new ResourceLocation(CARDBOARD_NAMESPACE, "cardboard_box"))
            : BlockEntityType.SHULKER_BOX;
        CompoundTag tag = BlockItem.getBlockEntityData(box);
        if (type == null || tag == null || tag.contains("LootTable")) return ItemStack.EMPTY;
        tag = tag.copy();
        var contents = NonNullList.withSize(boxSlots(box), ItemStack.EMPTY);
        ContainerHelper.loadAllItems(tag, contents);
        boolean moved = false;
        for (ItemStack stack : contents) {
            if (stack.isEmpty()) continue;
            int inserted = vault.insert(stack, stack.getCount());
            if (inserted > 0) { stack.shrink(inserted); moved = true; }
        }
        if (!moved) return ItemStack.EMPTY;
        ContainerHelper.saveAllItems(tag, contents);
        BlockItem.setBlockEntityData(box, type, tag);
        return box;
    }

    private static int insertInventory(NonNullList<ItemStack> slots, ItemStack item, boolean cardboard) {
        if (item.isEmpty() || item.getItem() instanceof CrateKit || isCardboard(item)) return 0;
        if (!cardboard && (!item.getItem().canFitInsideContainerItems() || acceptsBox(item))) return 0;
        int left = item.getCount();
        for (int pass = 0; pass < 2; pass++) {
            for (int j = 0; j < slots.size() && left > 0; j++) {
                ItemStack existing = slots.get(j);
                if (pass == 0 && !existing.isEmpty() && ItemStack.isSameItemSameTags(item, existing)
                    && item.areCapsCompatible(existing)) {
                    int moved = Math.min(left, Math.max(0, item.getMaxStackSize() - existing.getCount()));
                    existing.grow(moved);
                    left -= moved;
                } else if (pass == 1 && existing.isEmpty()) {
                    int moved = Math.min(left, item.getMaxStackSize());
                    slots.set(j, item.copyWithCount(moved));
                    left -= moved;
                }
            }
        }
        return item.getCount() - left;
    }
}
