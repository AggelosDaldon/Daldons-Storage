package gr.daldon.storage;

import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.IItemHandler;

final class VaultItemHandler implements IItemHandler {
    private final Vault vault;

    VaultItemHandler(Vault vault) { this.vault = vault; }

    @Override public int getSlots() { return vault.lock.isSet() ? 0 : vault.capacity(); }

    @Override public ItemStack getStackInSlot(int slot) {
        if (slot < 0 || slot >= getSlots()) return ItemStack.EMPTY;
        return vault.virtualStack(slot);
    }

    @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        if (!isItemValid(slot, stack)) return stack;
        ItemStack existing = getStackInSlot(slot);
        if (!existing.isEmpty() && (!ItemStack.isSameItemSameTags(existing, stack) || !existing.areCapsCompatible(stack))) return stack;
        int localRoom = stack.getMaxStackSize() - existing.getCount();
        int request = Math.min(localRoom, stack.getCount());
        int inserted = simulate ? vault.insertionAmount(stack, request) : vault.insert(stack, request);
        return inserted <= 0 ? stack : stack.copyWithCount(stack.getCount() - inserted);
    }

    @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
        ItemStack existing = getStackInSlot(slot);
        if (existing.isEmpty() || amount <= 0) return ItemStack.EMPTY;
        int count = Math.min(amount, existing.getCount());
        if (!simulate) count = vault.extract(existing, count);
        return existing.copyWithCount(count);
    }

    @Override public int getSlotLimit(int slot) { return slot >= 0 && slot < getSlots() ? 64 : 0; }

    @Override public boolean isItemValid(int slot, ItemStack stack) {
        return !stack.isEmpty() && slot >= 0 && slot < getSlots();
    }
}
