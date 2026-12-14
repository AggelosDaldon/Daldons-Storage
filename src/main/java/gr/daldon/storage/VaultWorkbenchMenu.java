package gr.daldon.storage;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.StackedContents;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.inventory.MenuType;
import net.minecraftforge.network.PacketDistributor;
import static gr.daldon.storage.TerminalNetwork.*;

final class VaultWorkbenchMenu extends CraftingMenu {
    private final Inventory inventory;
    private final Vault vault;
    private final BooleanSupplier access;
    private final boolean remote;
    private long stockRevision = Long.MIN_VALUE;
    private final List<Row> incoming = new ArrayList<>();
    private List<Row> clientStock = List.of();

    VaultWorkbenchMenu(int id, Inventory inventory) {
        this(id, inventory, null, () -> true, false);
    }

    VaultWorkbenchMenu(int id, Inventory inventory, Vault vault, BooleanSupplier access, boolean remote) {
        super(id, inventory, inventory.player.level().isClientSide ? ContainerLevelAccess.NULL
            : ContainerLevelAccess.create(inventory.player.level(), inventory.player.blockPosition()));
        this.inventory = inventory;
        this.vault = vault;
        this.access = access;
        this.remote = remote;
    }

    @Override public MenuType<?> getType() {
        return Storage.WORKBENCH.get();
    }

    @Override public void fillCraftSlotsStackedContents(StackedContents contents) {
        super.fillCraftSlotsStackedContents(contents);
        for (Row row : clientStock) {
            // A 3×3 recipe can use no more than nine full stacks of a single item.
            int count = (int) Math.min(row.count(), 9L * row.item().getMaxStackSize());
            contents.accountStack(row.item().copyWithCount(count), count);
        }
    }

    void receive(Update update) {
        switch (update.kind()) {
            case RESET -> incoming.clear();
            case STOCK -> incoming.addAll(update.rows());
            case STOCK_COMPLETE -> {
                clientStock = List.copyOf(incoming);
                incoming.clear();
                inventory.setChanged();
            }
        }
    }

    @Override public boolean stillValid(Player player) {
        return access.getAsBoolean();
    }

    @Override public void clicked(int slot, int button, ClickType click, Player player) {
        if (stillValid(player)) super.clicked(slot, button, click, player);
    }

    @Override public void broadcastChanges() {
        super.broadcastChanges();
        if (!(inventory.player instanceof ServerPlayer player) || !stillValid(player)) return;
        if (remote && player.tickCount % 20 == 0) TerminalBlock.renew(vault);
        if (stockRevision == vault.revision) return;
        stockRevision = vault.revision;
        send(player, RESET, List.of());
        List<Row> batch = new ArrayList<>(24);
        for (Vault.Entry entry : vault.entries()) {
            batch.add(new Row(entry.item(), entry.count()));
            if (batch.size() == 24) {
                send(player, STOCK, List.copyOf(batch));
                batch.clear();
            }
        }
        if (!batch.isEmpty()) send(player, STOCK, batch);
        send(player, STOCK_COMPLETE, List.of());
    }

    private void send(ServerPlayer player, int kind, List<Row> rows) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
            new Update(containerId, kind, stockRevision, 0, 0, rows));
    }

    @Override public void handlePlacement(boolean maximum, Recipe<?> recipe, ServerPlayer player) {
        if (!stillValid(player)) return;
        CraftingContainer grid = (CraftingContainer) getSlot(1).container;
        if (grid.isEmpty() && !canCraftFromInventory(recipe) && VaultCrafting.fill(inventory, vault, recipe, grid)) return;
        super.handlePlacement(maximum, recipe, player);
    }

    private boolean canCraftFromInventory(Recipe<?> recipe) {
        var contents = new StackedContents();
        inventory.fillStackedContents(contents);
        return contents.canCraft(recipe, null);
    }
}
