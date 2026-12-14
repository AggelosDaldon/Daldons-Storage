package gr.daldon.storage;

import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.IItemHandler;

/** A single virtual, insert-only port; the vault owns the actual inventory. */
final class VaultItemHandler implements IItemHandler {
    private final Vault vault;

    VaultItemHandler(Vault vault) { this.vault = vault; }

    @Override public int getSlots() { return 1; }

    @Override public ItemStack getStackInSlot(int slot) { return ItemStack.EMPTY; }

    @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        if (!isItemValid(slot, stack)) return stack;
        int requested = Math.min(stack.getCount(), stack.getMaxStackSize());
        int inserted = simulate ? vault.insertionAmount(stack, requested) : vault.insert(stack, requested);
        return inserted <= 0 ? stack : stack.copyWithCount(stack.getCount() - inserted);
    }

    @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
        return ItemStack.EMPTY;
    }

    @Override public int getSlotLimit(int slot) { return slot == 0 ? 64 : 0; }

    @Override public boolean isItemValid(int slot, ItemStack stack) {
        return slot == 0 && !stack.isEmpty() && !vault.isRemoved() && !vault.disassembling
            && !(stack.getItem() instanceof CrateKit && stack.getTagElement("StoredVault") != null);
    }
}
