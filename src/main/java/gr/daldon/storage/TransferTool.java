package gr.daldon.storage;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

final class TransferTool {
    static void use(ServerPlayer player, Vault target, ItemStack tool) {
        if (!target.lock.isOwner(player) || target.disassembling) {
            message(player, "Only the owner can transfer storage.");
            return;
        }
        CompoundTag selected = tool.getTagElement("TransferSource");
        if (player.isShiftKeyDown() || selected == null || !selected.hasUUID("Operator")
            || !player.getUUID().equals(selected.getUUID("Operator"))) {
            CompoundTag tag = TerminalBlock.Link.of(target).save();
            tag.putUUID("Operator", player.getUUID());
            tool.addTagElement("TransferSource", tag);
            tool.removeTagKey("TransferTarget");
            message(player, "Source selected. Right-click destination crate. Sneak-click to select a new source.");
            return;
        }
        TerminalBlock.Link link = TerminalBlock.Link.read(selected);
        Vault source = link == null ? null : link.resolve(player.server);
        if (source == null || !source.lock.isOwner(player) || source.disassembling || source == target) {
            message(player, "Invalid source or destination. Sneak-click a source again.");
            return;
        }
        TerminalBlock.Link destination = TerminalBlock.Link.of(target);
        CompoundTag confirmation = tool.getTagElement("TransferTarget");
        if (confirmation == null || !destination.equals(TerminalBlock.Link.read(confirmation))
            || confirmation.getLong("SourceRevision") != source.revision
            || confirmation.getLong("TargetRevision") != target.revision) {
            CompoundTag tag = destination.save();
            tag.putLong("SourceRevision", source.revision);
            tag.putLong("TargetRevision", target.revision);
            tool.addTagElement("TransferTarget", tag);
            long count = source.entries().stream().mapToLong(Vault.Entry::count).sum();
            message(player, "Transfer " + count + " items; destination free slots: " + (target.capacity()-target.used())
                + ". Right-click again to confirm partial or full transfer.");
            return;
        }
        long moved = source.transferTo(target);
        tool.removeTagKey("TransferSource");
        tool.removeTagKey("TransferTarget");
        message(player, "Moved " + moved + " items. Remaining in source: "
            + source.entries().stream().mapToLong(Vault.Entry::count).sum());
    }

    private static void message(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text), false);
    }
}
