package gr.daldon.storage;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

final class TerminalNetwork {
    static final int DEPOSIT = 0, TAKE = 1, TAKE_HALF = 2, TAKE_INVENTORY = 3, PACKING_MODE = 4, PACK = 5, PIN = 6, CLEAR_PIN = 7, CLEAR_GRID = 8, UNPACK = 9, TAKE_PACK = 10, OPEN_CRAFTING = 11, BACK_STORAGE = 12;
    static final int RESET = 0, STOCK = 1, LOCK = 2, STOCK_COMPLETE = 3, CRAFT_RESET = 4, CRAFT_STOCK = 5, CRAFT_COMPLETE = 6;
    private static final String VERSION = "7";
    static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(Storage.id("terminal"),
        () -> VERSION, VERSION::equals, VERSION::equals);

    record Action(int menu, int kind, long revision, int row) {
        void encode(FriendlyByteBuf buf) {
            buf.writeVarInt(menu).writeByte(kind);
            buf.writeVarLong(revision);
            buf.writeVarInt(row);
        }

        static Action decode(FriendlyByteBuf buf) {
            int menu = buf.readVarInt();
            int kind = buf.readUnsignedByte();
            long revision = buf.readVarLong();
            int row = buf.readVarInt();
            return new Action(menu, kind, revision, row);
        }
    }

    record Row(ItemStack item, long count) {}

    record Update(int menu, int kind, long revision, int used, int capacity, List<Row> rows) {
        void encode(FriendlyByteBuf buf) {
            buf.writeVarInt(menu).writeByte(kind);
            buf.writeVarLong(revision);
            buf.writeVarInt(used);
            buf.writeVarInt(capacity);
            buf.writeVarInt(rows.size());
            for (Row row : rows) {
                buf.writeNbt(row.item().save(new net.minecraft.nbt.CompoundTag()));
                buf.writeVarLong(row.count());
            }
        }

        static Update decode(FriendlyByteBuf buf) {
            int menu = buf.readVarInt();
            int kind = buf.readUnsignedByte();
            long revision = buf.readVarLong();
            int used = buf.readVarInt();
            int capacity = buf.readVarInt();
            int size = buf.readVarInt();
            if (size < 0 || size > 24) throw new IllegalArgumentException("Invalid update row count");
            List<Row> rows = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                var tag = buf.readNbt();
                ItemStack item = tag == null ? ItemStack.EMPTY : ItemStack.of(tag);
                rows.add(new Row(item, buf.readVarLong()));
            }
            return new Update(menu, kind, revision, used, capacity, rows);
        }
    }

    static void register() {
        CHANNEL.messageBuilder(Action.class, 0, NetworkDirection.PLAY_TO_SERVER)
            .encoder(Action::encode).decoder(Action::decode).consumerMainThread((msg, context) -> {
                ServerPlayer player = context.get().getSender();
                if (player == null || player.isSpectator() || player.containerMenu.containerId != msg.menu()) return;
                if (player.containerMenu instanceof TerminalMenu menu && menu.stillValid(player)) menu.handle(msg);
                else if (msg.kind() == BACK_STORAGE && player.containerMenu instanceof LinkedCraftingMenu crafting
                    && crafting.stillValid(player)) crafting.back(player);
            }).add();
        CHANNEL.messageBuilder(Update.class, 1, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Update::encode).decoder(Update::decode).consumerMainThread((msg, context) ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> TerminalClient.update(msg))).add();
    }
}
