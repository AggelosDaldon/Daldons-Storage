package gr.daldon.storage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.capabilities.*;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandler;

/** A capability-only part. All contents remain in the anchor vault. */
final class CratePart extends BlockEntity {
    private LazyOptional<IItemHandler> automation = LazyOptional.of(PartHandler::new);
    CratePart(BlockPos pos, BlockState state) { super(Storage.PART_ENTITY.get(), pos, state); }

    private IItemHandler target() {
        if (isRemoved() || level == null || level.isClientSide) return null;
        BlockState state = getBlockState();
        if (!state.is(Storage.BLOCK.get())) return null;
        BlockPos anchor = ContainerBlock.anchor(worldPosition, state);
        if (!level.hasChunkAt(anchor)) return null;
        if (!(level.getBlockEntity(anchor) instanceof Vault vault) || vault.isRemoved() || vault.disassembling) return null;
        BlockState origin = vault.getBlockState();
        if (!origin.is(Storage.BLOCK.get()) || origin.getValue(ContainerBlock.FACING) != state.getValue(ContainerBlock.FACING)
            || origin.getValue(ContainerBlock.PART) != ContainerBlock.firstPart(state.getValue(ContainerBlock.PART))) return null;
        return vault.getCapability(ForgeCapabilities.ITEM_HANDLER).orElse(null);
    }

    @Override public <T> LazyOptional<T> getCapability(Capability<T> cap, Direction side) {
        if (!isRemoved() && cap == ForgeCapabilities.ITEM_HANDLER) return automation.cast();
        return super.getCapability(cap, side);
    }
    @Override public void invalidateCaps() { super.invalidateCaps(); automation.invalidate(); }
    @Override public void reviveCaps() { super.reviveCaps(); automation = LazyOptional.of(PartHandler::new); }

    private final class PartHandler implements IItemHandler {
        @Override public int getSlots() { return 1; }
        @Override public ItemStack getStackInSlot(int slot) { return ItemStack.EMPTY; }
        @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) { var t = target(); return t == null ? stack : t.insertItem(slot, stack, simulate); }
        @Override public ItemStack extractItem(int slot, int count, boolean simulate) { return ItemStack.EMPTY; }
        @Override public int getSlotLimit(int slot) { return slot == 0 ? 64 : 0; }
        @Override public boolean isItemValid(int slot, ItemStack stack) { var t = target(); return t != null && t.isItemValid(slot, stack); }
    }
}
