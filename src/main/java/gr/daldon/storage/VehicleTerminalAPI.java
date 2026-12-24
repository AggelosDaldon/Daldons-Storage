package gr.daldon.storage;

import java.util.function.Predicate;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkHooks;

/** First-party mobile remote terminal bridge; add to Storage 0.7.0 together with TerminalMenu.patch. */
public final class VehicleTerminalAPI {
    private VehicleTerminalAPI() {}
    public static boolean isConnector(ItemStack stack) { return stack.is(Storage.CONNECTOR.get()); }
    public static CompoundTag capture(ServerPlayer player, ItemStack stack) {
        if (player.isSpectator() || !isConnector(stack)) return null;
        CompoundTag signal = stack.getTagElement("Signal");
        TerminalBlock.Link link = TerminalBlock.Link.read(signal);
        if (link == null || !signal.hasUUID("Operator") || !player.getUUID().equals(signal.getUUID("Operator"))
            || link.resolve(player.server) == null) return null;
        return link.save();
    }
    public static boolean open(ServerPlayer player, CompoundTag signal, Predicate<ServerPlayer> access) {
        if (player.isSpectator() || !access.test(player)) return false;
        TerminalBlock.Link link = TerminalBlock.Link.read(signal);
        Vault vault = link == null ? null : link.resolve(player.server);
        if (vault == null || vault.disassembling) return false;
        TerminalBlock.renew(vault);
        NetworkHooks.openScreen(player, new SimpleMenuProvider((id, inv, p) -> {
            TerminalMenu menu = new TerminalMenu(id, inv, vault);
            menu.vehicleAccess = access;
            return menu;
        }, Component.translatable("block.daldon_storage.terminal")), buf -> {});
        return true;
    }
}
