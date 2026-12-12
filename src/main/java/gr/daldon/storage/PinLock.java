package gr.daldon.storage;

import java.nio.ByteBuffer;
import java.security.*;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

final class PinLock {
    private UUID owner;
    private byte[] digest = new byte[0];
    private long revision;

    void claim(UUID id) { if (owner == null) owner = id; }
    boolean isOwner(ServerPlayer player) { return player.getUUID().equals(owner); }
    boolean isSet() { return digest.length == 32; }
    long revision() { return revision; }

    void set(int pin) {
        digest = hash(pin);
        revision++;
    }

    void clear() {
        digest = new byte[0];
        revision++;
    }

    boolean matches(int pin) {
        return isSet() && MessageDigest.isEqual(digest, hash(pin));
    }

    private byte[] hash(int pin) {
        if (owner == null) return new byte[0];
        try {
            return MessageDigest.getInstance("SHA-256").digest(ByteBuffer.allocate(20)
                .putLong(owner.getMostSignificantBits()).putLong(owner.getLeastSignificantBits()).putInt(pin).array());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        if (owner != null) tag.putUUID("Owner", owner);
        if (isSet()) tag.putByteArray("Pin", digest);
        return tag;
    }

    void load(CompoundTag tag) {
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        digest = tag.getByteArray("Pin");
        revision++;
    }
}
