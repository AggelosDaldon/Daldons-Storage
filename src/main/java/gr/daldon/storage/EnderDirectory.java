package gr.daldon.storage;

import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.server.level.ServerPlayer;

final class EnderDirectory extends SavedData {
    private final Map<UUID, TerminalBlock.Link> links = new HashMap<>();

    static EnderDirectory get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(EnderDirectory::load, EnderDirectory::new, "daldon_ender_directory");
    }

    static EnderDirectory load(CompoundTag tag) {
        EnderDirectory data = new EnderDirectory();
        for (String key : tag.getAllKeys()) {
            try {
                TerminalBlock.Link link = TerminalBlock.Link.read(tag.getCompound(key));
                if (link != null) data.links.put(UUID.fromString(key), link);
            } catch (IllegalArgumentException ignored) {}
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag) {
        links.forEach((id, link) -> tag.put(id.toString(), link.save()));
        return tag;
    }

    boolean install(ServerPlayer player, Vault vault) {
        if (!vault.lock.isOwner(player)) return false;
        TerminalBlock.Link previous = links.get(player.getUUID());
        if (previous != null && !previous.equals(TerminalBlock.Link.of(vault))) {
            Vault existing = previous.resolve(player.server);
            if (existing != null && existing.ender && existing.lock.isOwner(player)) return false;
        }
        if (vault.ender && previous != null && previous.equals(TerminalBlock.Link.of(vault))) return false;
        vault.ender = true;
        vault.setChanged();
        links.put(player.getUUID(), TerminalBlock.Link.of(vault));
        setDirty();
        return true;
    }

    Vault resolve(ServerPlayer player) {
        TerminalBlock.Link link = links.get(player.getUUID());
        if (link == null) return null;
        Vault vault = link.resolve(player.server);
        return vault != null && vault.ender && !vault.disassembling && vault.lock.isOwner(player) ? vault : null;
    }

    void remove(Vault vault) {
        if (links.values().removeIf(link -> link.equals(TerminalBlock.Link.of(vault)))) setDirty();
    }
}
