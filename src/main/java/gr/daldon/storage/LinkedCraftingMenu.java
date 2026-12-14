package gr.daldon.storage;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraftforge.network.PacketDistributor;
import static gr.daldon.storage.TerminalNetwork.*;

/**
 * Server-only extension of the real vanilla CraftingMenu.
 * The menu type remains minecraft:crafting, so vanilla constructs its own
 * CraftingMenu and CraftingScreen on the client (not a custom screen).
 */
final class LinkedCraftingMenu extends CraftingMenu {
    private final TerminalMenu source;
    private final Inventory inventory;
    private long sentRevision = Long.MIN_VALUE;

    LinkedCraftingMenu(int id, Inventory inventory, TerminalMenu source) {
        super(id, inventory, ContainerLevelAccess.create(inventory.player.level(), inventory.player.blockPosition()));
        this.source = source;
        this.inventory = inventory;
    }

    @Override public boolean stillValid(Player player) {
        return player instanceof ServerPlayer server && source.allowsCrafting(server);
    }

    @Override public void clicked(int index, int button, ClickType type, Player player) {
        if (stillValid(player)) super.clicked(index, button, type, player);
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        return stillValid(player) ? super.quickMoveStack(player, index) : ItemStack.EMPTY;
    }

    @Override public void handlePlacement(boolean maximum, Recipe<?> recipe, ServerPlayer player) {
        if (!stillValid(player)) return;
        if (getSlot(1).container instanceof CraftingContainer grid
            && VaultCrafting.fill(inventory, source.craftingVault(), recipe, grid, maximum)) {
            broadcastChanges();
            return;
        }
        super.handlePlacement(maximum, recipe, player);
    }

    void back(ServerPlayer player) { source.reopenStorage(player); }

    @Override public void broadcastChanges() {
        super.broadcastChanges();
        if (!(inventory.player instanceof ServerPlayer player) || player.containerMenu != this || !stillValid(player)) return;
        if (player.server.getTickCount() % 20 == 0) source.renewCraftingLink();
        Vault vault = source.craftingVault();
        if (vault.revision == sentRevision) return;
        sentRevision = vault.revision;
        send(player, CRAFT_RESET, List.of());
        List<Row> batch = new ArrayList<>(24);
        for (Vault.Entry entry : vault.entries()) {
            batch.add(new Row(entry.item(), entry.count()));
            if (batch.size() == 24) {
                send(player, CRAFT_STOCK, batch);
                batch = new ArrayList<>(24);
            }
        }
        if (!batch.isEmpty()) send(player, CRAFT_STOCK, batch);
        send(player, CRAFT_COMPLETE, List.of());
    }

    private void send(ServerPlayer player, int kind, List<Row> rows) {
        Vault vault = source.craftingVault();
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
            new Update(containerId, kind, sentRevision, vault.used(), vault.capacity(), rows));
    }
}
