package gr.daldon.storage;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraftforge.common.capabilities.*;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandler;
import net.minecraft.nbt.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

final class Vault extends BlockEntity {
    record Entry(ItemStack item, long count) {}
    private record Key(net.minecraft.world.item.Item item, CompoundTag tag, CompoundTag capabilities) {
        static Key of(ItemStack stack) {
            CompoundTag saved = stack.save(new CompoundTag());
            return new Key(stack.getItem(), stack.getTag(), saved.contains("ForgeCaps") ? saved.getCompound("ForgeCaps") : null);
        }
    }

    private final Map<Key, Entry> entries = new LinkedHashMap<>();
    final PinLock lock = new PinLock();
    UUID identity = UUID.randomUUID();
    private int upgrades;
    private int used;
    private List<Entry> slotEntries = List.of();
    private int[] slotEnds = new int[0];
    private long indexRevision = Long.MIN_VALUE;
    private LazyOptional<IItemHandler> automation = LazyOptional.of(() -> new VaultItemHandler(this));
    long revision;
    boolean disassembling;
    boolean ender;

    Vault(BlockPos pos, BlockState state) { super(Storage.ENTITY.get(), pos, state); }

    int capacity() { return 270 + upgrades * 54; }
    int used() { return used; }
    int upgradeCount() { return upgrades; }
    Collection<Entry> entries() { return entries.values(); }
    @Override public <T> LazyOptional<T> getCapability(Capability<T> capability, Direction side) {
        if (!isRemoved() && capability == ForgeCapabilities.ITEM_HANDLER) return automation.cast();
        return super.getCapability(capability, side);
    }

    @Override public void invalidateCaps() {
        super.invalidateCaps();
        automation.invalidate();
    }

    @Override public void reviveCaps() {
        super.reviveCaps();
        automation = LazyOptional.of(() -> new VaultItemHandler(this));
    }

    ItemStack virtualStack(int slot) {
        if (slot < 0 || slot >= used) return ItemStack.EMPTY;
        if (indexRevision != revision) {
            slotEntries = List.copyOf(entries.values());
            slotEnds = new int[slotEntries.size()];
            int end = 0;
            for (int i = 0; i < slotEntries.size(); i++) {
                Entry row = slotEntries.get(i);
                end += slots(row.count(), row.item().getMaxStackSize());
                slotEnds[i] = end;
            }
            indexRevision = revision;
        }
        int index = Arrays.binarySearch(slotEnds, slot + 1);
        if (index < 0) index = -index - 1;
        Entry row = slotEntries.get(index);
        int start = index == 0 ? 0 : slotEnds[index - 1];
        int max = row.item().getMaxStackSize();
        int count = (int) Math.min(max, row.count() - (long) (slot - start) * max);
        return row.item().copyWithCount(count);
    }

    boolean upgrade() {
        if (upgrades >= (Integer.MAX_VALUE - 270) / 54) return false;
        upgrades++;
        changed();
        return true;
    }

    private static int slots(long count, int max) {
        return (int) ((count + max - 1) / max);
    }

    int insertionAmount(ItemStack stack, int requested) {
        if (stack.isEmpty() || requested <= 0
            || stack.getItem() instanceof CrateKit && stack.getTagElement("StoredVault") != null) return 0;
        Key key = Key.of(stack);
        Entry entry = entries.get(key);
        long old = entry == null ? 0 : entry.count();
        int max = stack.getMaxStackSize();
        int oldSlots = slots(old, max);
        long free = ((long) capacity() - used + oldSlots) * max - old;
        return (int) Math.min(requested, Math.max(0, free));
    }

    int insert(ItemStack stack, int requested) {
        int amount = insertionAmount(stack, requested);
        if (amount > 0) {
            Key key = Key.of(stack);
            Entry entry = entries.get(key);
            long old = entry == null ? 0 : entry.count();
            update(key, stack, old, old + amount);
        }
        return amount;
    }

    int extract(ItemStack stack, int requested) {
        if (stack.isEmpty() || requested <= 0) return 0;
        Key key = Key.of(stack);
        Entry entry = entries.get(key);
        if (entry == null) return 0;
        int amount = (int) Math.min(requested, entry.count());
        update(key, entry.item(), entry.count(), entry.count() - amount);
        return amount;
    }

    private void update(Key key, ItemStack stack, long old, long count) {
        int max = stack.getMaxStackSize();
        used += slots(count, max) - slots(old, max);
        if (count == 0) entries.remove(key);
        else {
            ItemStack sample = stack.copyWithCount(1);
            entries.put(Key.of(sample), new Entry(sample, count));
        }
        changed();
    }

    long transferTo(Vault target) {
        if (target == this || disassembling || target.disassembling || isRemoved() || target.isRemoved()) return 0;
        long moved = 0;
        for (Entry entry : List.copyOf(entries.values())) {
            long remaining = entry.count();
            while (remaining > 0) {
                int request = (int)Math.min(Integer.MAX_VALUE, remaining);
                int accepted = target.insert(entry.item(), request);
                if (accepted == 0) break;
                extract(entry.item(), accepted);
                moved += accepted;
                remaining -= accepted;
                if (accepted < request) break;
            }
        }
        return moved;
    }

    private void changed() {
        revision++;
        setChanged();
    }

    @Override protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putBoolean("Ender", ender);
        tag.putInt("Upgrades", upgrades);
        tag.putUUID("Identity", identity);
        tag.put("Lock", lock.save());
        ListTag list = new ListTag();
        for (Entry entry : entries.values()) {
            CompoundTag row = new CompoundTag();
            row.put("Item", entry.item().save(new CompoundTag()));
            row.putLong("Amount", entry.count());
            list.add(row);
        }
        tag.put("Items", list);
    }

    @Override public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.hasUUID("Identity")) identity = tag.getUUID("Identity");
        lock.load(tag.getCompound("Lock"));
        ender = tag.getBoolean("Ender");
        upgrades = Math.max(0, Math.min((Integer.MAX_VALUE - 270) / 54, tag.getInt("Upgrades")));
        used = 0;
        entries.clear();
        ListTag list = tag.getList("Items", Tag.TAG_COMPOUND);
        for (int index = 0; index < list.size(); index++) {
            CompoundTag row = list.getCompound(index);
            ItemStack item = ItemStack.of(row.getCompound("Item"));
            if (item.isEmpty()) continue;
            Key key = Key.of(item);
            long count = Math.min(row.getLong("Amount"), ((long) capacity() - used) * item.getMaxStackSize());
            if (count <= 0 || entries.containsKey(key)) continue;
            entries.put(key, new Entry(item, count));
            used += slots(count, item.getMaxStackSize());
        }
        revision++;
    }
}
