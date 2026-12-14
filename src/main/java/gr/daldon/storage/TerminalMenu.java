package gr.daldon.storage;

import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.Container;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.network.chat.Component;
import net.minecraftforge.network.PacketDistributor;
import static gr.daldon.storage.TerminalNetwork.*;

final class TerminalMenu extends AbstractContainerMenu {
    private final Inventory inventory;
    private final Vault vault;
    private final TerminalBlock.Endpoint endpoint;
    private final long linkRevision;
    private final SimpleContainer packing = new SimpleContainer(17);
    private long vaultAuthorization = Long.MIN_VALUE;
    private long endpointAuthorization = Long.MIN_VALUE;
    private static final Map<ServerPlayer, Long> NEXT_PIN_ATTEMPT = new WeakHashMap<>();
    private int lockState = -1;
    boolean clientLocked;
    boolean clientOwner;
    boolean clientPinSet;
    private long sentRevision = Long.MIN_VALUE;
    private boolean crafting;
    private static final int CRAFT_OUTPUT = 36 + Packing.OUTPUT + 1;
    final CraftingContainer grid = new TransientCraftingContainer(this, 3, 3);
    private final ResultContainer craftResult = new ResultContainer();
    private boolean craftScanScheduled;
    private List<ItemStack> inventorySnapshot = List.of();
    private List<Vault.Entry> stock = List.of();
    final List<Row> clientStock = new ArrayList<>();
    final List<Row> clientRecipes = new ArrayList<>();
    long clientRevision;
    int clientUsed;
    int clientCapacity;
    int clientChanges;

    TerminalMenu(int id, Inventory inventory, Vault vault) {
        this(id, inventory, vault, null);
    }

    TerminalMenu(int id, Inventory inventory, Vault vault, TerminalBlock.Endpoint endpoint) {
        super(Storage.MENU.get(), id);
        this.inventory = inventory;
        this.vault = vault;
        this.endpoint = endpoint;
        linkRevision = endpoint == null ? 0 : endpoint.linkRevision;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) addSlot(new Slot(inventory, col + row * 9 + 9, 21 + col * 18, 139 + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlot(new Slot(inventory, col, 21 + col * 18, 197));
        for (int i = 0; i < Packing.INPUT; i++) {
            addSlot(new Slot(packing, i, 211 + (i % 3) * 18, 48 + (i / 3) * 18));
        }
        addSlot(new Slot(packing, Packing.INPUT, 213, 155) {
            @Override public int getMaxStackSize() { return 1; }
            @Override public boolean mayPlace(ItemStack stack) { return Packing.acceptsBox(stack); }
        });
        addSlot(new Slot(packing, Packing.OUTPUT, 248, 155) {
            @Override public boolean mayPlace(ItemStack stack) { return false; }
        });

        addSlot(new ResultSlot(inventory.player, grid, craftResult, 0, 150, 94) {
            @Override public boolean isActive() { return gridActive(); }
            @Override public boolean mayPickup(Player player) { return gridActive(); }
        });
        for (int i = 0; i < 9; i++) {
            addSlot(new Slot(grid, i, 57 + 18 * (i % 3), 74 + 18 * (i / 3)) {
                @Override public boolean isActive() { return gridActive(); }
                @Override public boolean mayPickup(Player player) { return gridActive(); }
                @Override public boolean mayPlace(ItemStack stack) { return gridActive(); }
            });
        }
    }

    private boolean gridActive() {
        return crafting && !clientLocked;
    }

    void setClientCrafting(boolean enabled) {
        crafting = enabled;
    }

    @Override public void slotsChanged(Container container) {
        if (container != grid || !(inventory.player instanceof ServerPlayer player)) return;
        var level = player.level();
        ItemStack output = ItemStack.EMPTY;
        var match = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level);
        if (match.isPresent() && craftResult.setRecipeUsed(level, player, match.get())) {
            ItemStack item = match.get().assemble(grid, level.registryAccess());
            if (item.isItemEnabled(level.enabledFeatures())) output = item;
        }
        craftResult.setItem(0, output);
    }

    private boolean resultFits(ItemStack result) {
        int left = result.getCount();
        for (int i = 0; i < 36; i++) {
            ItemStack existing = slots.get(i).getItem();
            if (existing.isEmpty()) left -= result.getMaxStackSize();
            else if (ItemStack.isSameItemSameTags(existing, result) && existing.areCapsCompatible(result)) {
                left -= result.getMaxStackSize() - existing.getCount();
            }
            if (left <= 0) return true;
        }
        return false;
    }

    @Override public boolean stillValid(Player player) {
        if (vault == null) return true;
        var pos = vault.getBlockPos();
        if (vault.isRemoved() || vault.disassembling || !vault.getLevel().hasChunkAt(pos)
            || vault.getLevel().getBlockEntity(pos) != vault) return false;
        if (endpoint != null) {
            return !endpoint.isRemoved() && endpoint.linkRevision == linkRevision && player.level() == endpoint.getLevel()
                && player.distanceToSqr(endpoint.getBlockPos().getCenter()) <= 64;
        }
        return player.level() == vault.getLevel() && player.distanceToSqr(pos.getCenter()) <= 81;
    }

    private boolean locked(ServerPlayer player) {
        return vault.lock.isSet() && !vault.lock.isOwner(player) && vaultAuthorization != vault.lock.revision()
            || endpoint != null && endpoint.lock.isSet() && !endpoint.lock.isOwner(player)
                && endpointAuthorization != endpoint.lock.revision();
    }

    private PinLock settings() { return endpoint == null ? vault.lock : endpoint.lock; }

    private void updatePin(ServerPlayer player, Action action) {
        int pin = action.row();
        if (pin < 0 || pin > 9999) return;
        if (locked(player)) {
            long tick = player.server.getTickCount();
            if (action.kind() != PIN || tick < NEXT_PIN_ATTEMPT.getOrDefault(player, 0L)) return;
            NEXT_PIN_ATTEMPT.put(player, tick + 60);
            if (vault.lock.matches(pin)) vaultAuthorization = vault.lock.revision();
            if (endpoint != null && endpoint.lock.matches(pin)) endpointAuthorization = endpoint.lock.revision();
            if (locked(player)) {
                player.displayClientMessage(Component.translatable("message.daldon_storage.pin_required"), true);
            }
        } else if (settings().isOwner(player)) {
            if (action.kind() == CLEAR_PIN) settings().clear();
            else settings().set(pin);
            if (endpoint == null) vault.setChanged();
            else endpoint.setChanged();
        }
    }

    @Override public void clicked(int index, int button, ClickType type, Player player) {
        if (player instanceof ServerPlayer serverPlayer && vault != null && (locked(serverPlayer) || !stillValid(player))) return;
        super.clicked(index, button, type, player);
    }

    @Override public void removed(Player player) {
        super.removed(player);
        if (!player.level().isClientSide) {
            clearContainer(player, packing);
            clearContainer(player, grid);
        }
    }

    @Override public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return slot.container != craftResult && super.canTakeItemForPickAll(stack, slot);
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        if (vault == null || !stillValid(player) || player.isSpectator() || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        if (player instanceof ServerPlayer serverPlayer && locked(serverPlayer)) return ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (index >= 36) {
            ItemStack entry = slot.getItem();
            if (entry.isEmpty() || !slot.isActive() || (index == CRAFT_OUTPUT && !resultFits(entry))) return ItemStack.EMPTY;
            ItemStack before = entry.copy();
            if (!moveItemStackTo(entry, 0, 36, false)) return ItemStack.EMPTY;
            if (index == CRAFT_OUTPUT) slot.onQuickCraft(entry, before);
            if (entry.isEmpty()) slot.set(ItemStack.EMPTY);
            else slot.setChanged();
            slot.onTake(player, entry);
            return before;
        }
        ItemStack item = slot.getItem();
        if (item.isEmpty()) return ItemStack.EMPTY;
        int moved = vault.insert(item, item.getCount());
        if (moved == 0) return ItemStack.EMPTY;
        ItemStack result = item.copyWithCount(moved);
        item.shrink(moved);
        slot.setChanged();
        return result;
    }

    void handle(Action action) {
        if (!(inventory.player instanceof ServerPlayer player)) return;
        if (action.kind() == PIN || action.kind() == CLEAR_PIN) {
            updatePin(player, action);
            broadcastChanges();
            return;
        }
        if (locked(player)) return;
        if (action.kind() == PACK) {
            Packing.Result result = Packing.plan(packing);
            if (result != null) {
                for (int i = 0; i < Packing.INPUT; i++) packing.getItem(i).shrink(result.moved().get(i));
                packing.removeItem(Packing.INPUT, 1);
                packing.setItem(Packing.OUTPUT, result.box());
            } else {
                player.displayClientMessage(Component.translatable("message.daldon_storage.pack_failed"), true);
            }
        } else if (action.kind() == CRAFT_MODE || action.kind() == LEAVE_CRAFT) {
            boolean requested = action.kind() == CRAFT_MODE;
            if (crafting == requested) return;
            crafting = requested;
            if (!crafting) {
                clearContainer(player, grid);
                craftResult.clearContent();
            }
            craftScanScheduled = false;
            inventorySnapshot = List.of();
        } else if (action.kind() == CLEAR_GRID && crafting) {
            clearContainer(player, grid);
            craftResult.clearContent();
        } else if (action.kind() == CRAFT && crafting && action.recipe() != null) {
            if (grid.isEmpty()) {
                VaultCrafting.fill(inventory, vault, action.recipe(), grid);
                inventorySnapshot = List.of();
            } else {
                player.displayClientMessage(Component.translatable("message.daldon_storage.clear_grid"), true);
            }
        } else if (action.kind() == DEPOSIT) {
            ItemStack carried = getCarried();
            carried.shrink(vault.insert(carried, carried.getCount()));
            if (carried.isEmpty()) setCarried(ItemStack.EMPTY);
        } else if (action.revision() == sentRevision && sentRevision == vault.revision
            && action.row() >= 0 && action.row() < stock.size()) {
            Vault.Entry entry = stock.get(action.row());
            if (action.kind() == TAKE_INVENTORY) {
                ItemStack moved = entry.item().copyWithCount((int) Math.min(entry.count(), entry.item().getMaxStackSize()));
                int before = moved.getCount();
                moveItemStackTo(moved, 0, 36, false);
                vault.extract(entry.item(), before - moved.getCount());
            } else if ((action.kind() == TAKE || action.kind() == TAKE_HALF) && getCarried().isEmpty()) {
                int size = (int) Math.min(entry.count(), entry.item().getMaxStackSize());
                if (action.kind() == TAKE_HALF) size = (size + 1) / 2;
                int moved = vault.extract(entry.item(), size);
                if (moved > 0) setCarried(entry.item().copyWithCount(moved));
            }
        }
        broadcastChanges();
    }

    @Override public void broadcastChanges() {
        super.broadcastChanges();
        if (vault == null || !(inventory.player instanceof ServerPlayer player) || !stillValid(player)) return;
        if (endpoint != null && player.server.getTickCount() % 20 == 0) TerminalBlock.renew(vault);
        boolean locked = locked(player);
        int state = (locked ? 1 : 0) | (settings().isOwner(player) ? 2 : 0) | (settings().isSet() ? 4 : 0);
        if (state != lockState) {
            lockState = state;
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new Update(containerId, LOCK, 0, state, 0, List.of()));
            sentRevision = Long.MIN_VALUE;
            inventorySnapshot = List.of();
        }
        if (locked) return;
        boolean changed = sentRevision != vault.revision;
        if (changed) {
            sentRevision = vault.revision;
            stock = List.copyOf(vault.entries());
            send(player, RESET, List.of());
            List<Row> batch = new ArrayList<>(24);
            for (Vault.Entry entry : stock) {
                batch.add(new Row(entry.item(), entry.count(), null));
                if (batch.size() == 24) {
                    send(player, STOCK, batch);
                    batch = new ArrayList<>(24);
                }
            }
            if (!batch.isEmpty()) send(player, STOCK, batch);
        }
        if (!crafting) return;
        if (changed) inventorySnapshot = List.of();
        // Rate-limit recipe scans during rapid inventory transfers.
        long now = player.level().getGameTime();
        if (now < nextCraftScan && craftScanScheduled) return;
        var items = inventory.items;
        boolean dirty = inventorySnapshot.size() != items.size();
        for (int i = 0; !dirty && i < items.size(); i++) dirty = !ItemStack.matches(items.get(i), inventorySnapshot.get(i));
        if (!dirty) return;
        craftScanScheduled = true;
        nextCraftScan = now + 5;
        inventorySnapshot = items.stream().map(ItemStack::copy).toList();
        send(player, RECIPES_RESET, List.of());
        List<Row> recipes = VaultCrafting.available(inventory, vault);
        for (int i = 0; i < recipes.size(); i += 24) {
            send(player, RECIPES, recipes.subList(i, Math.min(i + 24, recipes.size())));
        }
    }

    private long nextCraftScan;

    private void send(ServerPlayer player, int kind, List<Row> rows) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
            new Update(containerId, kind, sentRevision, vault.used(), vault.capacity(), rows));
    }

    void receive(Update msg) {
        if (msg.kind() == LOCK) {
            clientLocked = (msg.used() & 1) != 0;
            clientOwner = (msg.used() & 2) != 0;
            clientPinSet = (msg.used() & 4) != 0;
            if (clientLocked) {
                clientStock.clear();
                clientRecipes.clear();
                clientCapacity = clientUsed = 0;
            }
            clientChanges++;
            return;
        }
        clientRevision = msg.revision();
        clientUsed = msg.used();
        clientCapacity = msg.capacity();
        switch (msg.kind()) {
            case RESET -> clientStock.clear();
            case STOCK -> clientStock.addAll(msg.rows());
            case RECIPES_RESET -> clientRecipes.clear();
            case RECIPES -> clientRecipes.addAll(msg.rows());
        }
        clientChanges++;
    }
}
