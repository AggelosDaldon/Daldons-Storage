package gr.daldon.storage;

import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.Container;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.chat.Component;
import net.minecraftforge.network.PacketDistributor;
import static gr.daldon.storage.TerminalNetwork.*;

final class TerminalMenu extends RecipeBookMenu<CraftingContainer> {
    static final int CRAFT_SLOTS = 10;
    static final int INVENTORY_END = CRAFT_SLOTS + 36;
    private final CraftingContainer grid = new TransientCraftingContainer(this, 3, 3);
    private final ResultContainer result = new ResultContainer();
    private boolean packingMode;
    boolean showCraftSlots = true; // client presentation only; server retains native recipe placement
    private final Inventory inventory;
    private final Vault vault;
    private final TerminalBlock.Endpoint endpoint;
    java.util.function.Predicate<ServerPlayer> vehicleAccess;
    private final long linkRevision;
    private final SimpleContainer packing = new SimpleContainer(Packing.OUTPUT + 1);
    private ItemStack lastPackingBox;
    private int cachedBoxSlots = Packing.DEFAULT_SLOTS;
    private int packingPage; // client presentation only; server uses actual slot IDs

    int packingBoxSlots() {
        ItemStack input = packing.getItem(Packing.INPUT);
        if (input != lastPackingBox) {
            lastPackingBox = input;
            cachedBoxSlots = Packing.boxSlots(input);
        }
        return cachedBoxSlots;
    }

    int packingCapacity() { return Packing.stagingSlots(packingBoxSlots()); }

    int packingPageCount() {
        int count = packingCapacity();
        // Keep staged items reachable if the box is removed or replaced with a smaller one.
        for (int i = Packing.INPUT - 1; i >= count; i--) {
            if (!packing.getItem(i).isEmpty()) { count = i + 1; break; }
        }
        return Math.max(1, (count + Packing.PAGE_SIZE - 1) / Packing.PAGE_SIZE);
    }

    int packingPage() { return packingPage; }
    void setPackingPage(int page) { packingPage = Math.max(0, Math.min(page, packingPageCount() - 1)); }
    private long vaultAuthorization = Long.MIN_VALUE;
    private long endpointAuthorization = Long.MIN_VALUE;
    private static final Map<ServerPlayer, Long> NEXT_PIN_ATTEMPT = new WeakHashMap<>();
    private int lockState = -1;
    boolean clientLocked;
    boolean clientOwner;
    boolean clientPinSet;
    private long sentRevision = Long.MIN_VALUE;
    private List<Vault.Entry> stock = List.of();
    final List<Row> clientStock = new ArrayList<>();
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
        addSlot(new ResultSlot(inventory.player, grid, result, 0, 274, 79) {
            @Override public boolean isActive() { return showCraftSlots && !packingMode && !clientLocked; }
            @Override public boolean mayPickup(Player player) { return isActive(); }
        });
        for (int i = 0; i < 9; i++) {
            addSlot(new Slot(grid, i, 212 + (i % 3) * 18, 61 + (i / 3) * 18) {
                @Override public boolean isActive() { return showCraftSlots && !packingMode && !clientLocked; }
                @Override public boolean mayPlace(ItemStack stack) { return isActive(); }
                @Override public boolean mayPickup(Player player) { return isActive(); }
            });
        }
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) addSlot(new Slot(inventory, col + row * 9 + 9, 180 + col * 18, 145 + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlot(new Slot(inventory, col, 180 + col * 18, 203));
        for (int i = 0; i < Packing.INPUT; i++) {
            int stageIndex = i;
            int local = i % Packing.PAGE_SIZE;
            addSlot(new PackingSlot(i, 207 + (local % 5) * 18, 48 + (local / 5) * 18) {
                @Override public boolean isActive() {
                    return super.isActive() && (stageIndex < packingCapacity() || hasItem())
                        && (vault != null || stageIndex / Packing.PAGE_SIZE == packingPage);
                }
                @Override public boolean mayPlace(ItemStack stack) {
                    return super.mayPlace(stack) && stageIndex < packingCapacity();
                }
            });
        }
        addSlot(new PackingSlot(Packing.INPUT, 210, 105) {
            @Override public int getMaxStackSize() { return 1; }
            @Override public boolean mayPlace(ItemStack stack) { return super.mayPlace(stack) && Packing.acceptsBox(stack); }
        });
        addSlot(new PackingSlot(Packing.OUTPUT, 282, 105) {
            @Override public boolean mayPlace(ItemStack stack) { return false; }
        });
    }

    private class PackingSlot extends Slot {
        PackingSlot(int index, int x, int y) { super(packing, index, x, y); }

        @Override public boolean isActive() { return packingMode && !clientLocked; }
        @Override public boolean mayPlace(ItemStack stack) { return isActive(); }
        @Override public boolean mayPickup(Player player) { return isActive(); }
    }

    void setPackingMode(boolean value) {
        packingMode = value;
        if (value) setPackingPage(0);
    }

    boolean hasCraftIngredients() { return !grid.isEmpty(); }

    @Override public void slotsChanged(Container container) {
        if (container != grid || !(inventory.player instanceof ServerPlayer player)) return;
        var level = player.level();
        ItemStack output = ItemStack.EMPTY;
        var match = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level);
        if (match.isPresent() && result.setRecipeUsed(level, player, match.get())) {
            ItemStack item = match.get().assemble(grid, level.registryAccess());
            if (item.isItemEnabled(level.enabledFeatures())) output = item;
        }
        result.setItem(0, output);
        setRemoteSlot(0, output);
        player.connection.send(new ClientboundContainerSetSlotPacket(containerId, incrementStateId(), 0, output));
    }

    @Override public void fillCraftSlotsStackedContents(StackedContents contents) {
        grid.fillStackedContents(contents);
        for (Row row : clientStock) {
            int amount = (int) Math.min(row.count(), 9L * row.item().getMaxStackSize());
            contents.accountStack(row.item().copyWithCount(amount), amount);
        }
    }

    @Override public void clearCraftingContent() {
        grid.clearContent();
        result.clearContent();
    }

    @Override public boolean recipeMatches(Recipe<? super CraftingContainer> recipe) {
        return recipe.matches(grid, inventory.player.level());
    }

    @Override public int getResultSlotIndex() { return 0; }
    @Override public int getGridWidth() { return 3; }
    @Override public int getGridHeight() { return 3; }
    @Override public int getSize() { return CRAFT_SLOTS; }
    @Override public RecipeBookType getRecipeBookType() { return RecipeBookType.CRAFTING; }
    @Override public boolean shouldMoveToInventory(int slot) { return slot != 0; }

    @Override public void handlePlacement(boolean maximum, Recipe<?> recipe, ServerPlayer player) {
        if (vault == null || packingMode || !stillValid(player) || locked(player)) return;
        if (VaultCrafting.fill(inventory, vault, recipe, grid, maximum)) return;
        super.handlePlacement(maximum, recipe, player);
    }

    @Override public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return slot.container != result && super.canTakeItemForPickAll(stack, slot);
    }

    private boolean resultFits(ItemStack stack) {
        int left = stack.getCount();
        for (int i = CRAFT_SLOTS; i < INVENTORY_END; i++) {
            ItemStack existing = getSlot(i).getItem();
            if (existing.isEmpty()) left -= stack.getMaxStackSize();
            else if (ItemStack.isSameItemSameTags(existing, stack) && existing.areCapsCompatible(stack)) {
                left -= stack.getMaxStackSize() - existing.getCount();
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
        if (vehicleAccess != null) return player instanceof ServerPlayer server && vehicleAccess.test(server);
        if (endpoint != null) {
            return (!enderEndpoint() || player instanceof ServerPlayer server && vault.ender && vault.lock.isOwner(server))
                && !endpoint.isRemoved() && endpoint.linkRevision == linkRevision && player.level() == endpoint.getLevel()
                && player.distanceToSqr(endpoint.getBlockPos().getCenter()) <= 64;
        }
        return player.level() == vault.getLevel() && player.distanceToSqr(pos.getCenter()) <= 81;
    }

    private boolean locked(ServerPlayer player) {
        return vault.lock.isSet() && !vault.lock.isOwner(player) && vaultAuthorization != vault.lock.revision()
            || endpoint != null && !enderEndpoint() && endpoint.lock.isSet() && !endpoint.lock.isOwner(player)
                && endpointAuthorization != endpoint.lock.revision();
    }

    boolean allowsCrafting(ServerPlayer player) {
        return vault != null && inventory.player == player && !player.isSpectator()
            && stillValid(player) && !locked(player);
    }

    Vault craftingVault() { return vault; }

    void renewCraftingLink() {
        if (endpoint != null || vehicleAccess != null) TerminalBlock.renew(vault);
    }

    private void openCrafting(ServerPlayer player) {
        if (!allowsCrafting(player)) return;
        player.openMenu(new net.minecraft.world.SimpleMenuProvider(
            (id, inv, p) -> new LinkedCraftingMenu(id, inv, this),
            Component.translatable("container.crafting")));
        if (player.containerMenu instanceof LinkedCraftingMenu crafting) crafting.broadcastChanges();
    }

    void reopenStorage(ServerPlayer player) {
        if (!allowsCrafting(player)) return;
        net.minecraftforge.network.NetworkHooks.openScreen(player, new net.minecraft.world.SimpleMenuProvider(
            (id, inv, p) -> {
                TerminalMenu next = new TerminalMenu(id, inv, vault, endpoint);
                next.vaultAuthorization = vaultAuthorization;
                next.endpointAuthorization = endpointAuthorization;
                next.vehicleAccess = vehicleAccess;
                return next;
            }, Component.translatable(endpoint == null ? "menu.daldon_storage.crate" : "block.daldon_storage.terminal")), buf -> {});
    }

    private boolean enderEndpoint() {
        return endpoint != null && endpoint.getBlockState().is(Storage.ENDER_TERMINAL.get());
    }

    private PinLock settings() { return endpoint == null || enderEndpoint() ? vault.lock : endpoint.lock; }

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
            if (endpoint == null || enderEndpoint()) vault.setChanged();
            else endpoint.setChanged();
        }
    }

    @Override public void clicked(int index, int button, ClickType type, Player player) {
        if (player instanceof ServerPlayer serverPlayer && vault != null && (locked(serverPlayer) || !stillValid(player))) return;
        if (index >= 0 && index < slots.size() && !slots.get(index).isActive()) return;
        super.clicked(index, button, type, player);
    }

    @Override public void removed(Player player) {
        super.removed(player);
        if (!player.level().isClientSide) {
            clearContainer(player, packing);
            clearContainer(player, grid);
        }
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        if (vault == null || !stillValid(player) || player.isSpectator() || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        if (player instanceof ServerPlayer serverPlayer && locked(serverPlayer)) return ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (!slot.isActive()) return ItemStack.EMPTY;
        if (index < CRAFT_SLOTS || index >= INVENTORY_END) {
            ItemStack entry = slot.getItem();
            if (entry.isEmpty() || index == 0 && !resultFits(entry)) return ItemStack.EMPTY;
            ItemStack before = entry.copy();
            if (!moveItemStackTo(entry, CRAFT_SLOTS, INVENTORY_END, false)) return ItemStack.EMPTY;
            if (index == 0) slot.onQuickCraft(entry, before);
            if (entry.isEmpty()) slot.set(ItemStack.EMPTY);
            else slot.setChanged();
            slot.onTake(player, entry);
            return before;
        }
        ItemStack item = slot.getItem();
        if (item.isEmpty()) return ItemStack.EMPTY;
        if (packingMode) {
            ItemStack before = item.copy();
            int first = INVENTORY_END;
            int input = first + Packing.INPUT;
            if (Packing.acceptsBox(item) && !slots.get(input).hasItem()) {
                if (!moveItemStackTo(item, input, input + 1, false)) return ItemStack.EMPTY;
            } else if (!moveItemStackTo(item, first, input, false)) return ItemStack.EMPTY;
            if (item.isEmpty()) slot.set(ItemStack.EMPTY);
            else slot.setChanged();
            return before;
        }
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
        if (action.kind() == OPEN_CRAFTING) {
            setPackingMode(false);
            return;
        }
        if (action.kind() == PACK && packingMode) {
            Packing.Result result = Packing.plan(packing);
            if (result != null) {
                for (int i = 0; i < Packing.INPUT; i++) packing.getItem(i).shrink(result.moved().get(i));
                packing.removeItem(Packing.INPUT, 1);
                packing.setItem(Packing.OUTPUT, result.box());
            } else {
                player.displayClientMessage(Component.translatable("message.daldon_storage.pack_failed"), true);
            }
        } else if (action.kind() == UNPACK && packingMode) {
            if (packing.getItem(Packing.OUTPUT).isEmpty()) {
                ItemStack box = Packing.unpack(packing.getItem(Packing.INPUT), vault);
                if (!box.isEmpty()) {
                    packing.removeItem(Packing.INPUT, 1);
                    packing.setItem(Packing.OUTPUT, box);
                } else player.displayClientMessage(Component.literal("Nothing to unpack, unsupported box, or storage is full."), true);
            }
        } else if (action.kind() == PACKING_MODE) {
            setPackingMode(action.row() != 0);
        } else if (action.kind() == CLEAR_GRID && !packingMode) {
            clearContainer(player, grid);
            result.clearContent();
        } else if (action.kind() == DEPOSIT) {
            ItemStack carried = getCarried();
            carried.shrink(vault.insert(carried, carried.getCount()));
            if (carried.isEmpty()) setCarried(ItemStack.EMPTY);
        } else if (action.revision() == sentRevision && sentRevision == vault.revision
            && action.row() >= 0 && action.row() < stock.size()) {
            Vault.Entry entry = stock.get(action.row());
            if (action.kind() == TAKE_PACK && packingMode) {
                ItemStack moved = entry.item().copyWithCount((int) Math.min(entry.count(), entry.item().getMaxStackSize()));
                int before = moved.getCount();
                moveItemStackTo(moved, INVENTORY_END, INVENTORY_END + Packing.INPUT, false);
                vault.extract(entry.item(), before - moved.getCount());
            } else if (action.kind() == TAKE_INVENTORY) {
                ItemStack moved = entry.item().copyWithCount((int) Math.min(entry.count(), entry.item().getMaxStackSize()));
                int before = moved.getCount();
                moveItemStackTo(moved, CRAFT_SLOTS, INVENTORY_END, false);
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
        if ((endpoint != null || vehicleAccess != null) && player.server.getTickCount() % 20 == 0) TerminalBlock.renew(vault);
        boolean locked = locked(player);
        int state = (locked ? 1 : 0) | (settings().isOwner(player) ? 2 : 0) | (settings().isSet() ? 4 : 0);
        if (state != lockState) {
            lockState = state;
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new Update(containerId, LOCK, 0, state, 0, List.of()));
            sentRevision = Long.MIN_VALUE;
        }
        if (locked) return;
        boolean changed = sentRevision != vault.revision;
        if (changed) {
            sentRevision = vault.revision;
            stock = List.copyOf(vault.entries());
            send(player, RESET, List.of());
            List<Row> batch = new ArrayList<>(24);
            for (Vault.Entry entry : stock) {
                batch.add(new Row(entry.item(), entry.count()));
                if (batch.size() == 24) {
                    send(player, STOCK, batch);
                    batch = new ArrayList<>(24);
                }
            }
            if (!batch.isEmpty()) send(player, STOCK, batch);
            send(player, STOCK_COMPLETE, List.of());
        }
    }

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
            case STOCK_COMPLETE -> inventory.setChanged();
        }
        clientChanges++;
    }
}
