package gr.daldon.storage;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

final class TerminalNetwork {
    static final int DEPOSIT = 0, TAKE = 1, TAKE_HALF = 2, TAKE_INVENTORY = 3, CRAFT_MODE = 4, CRAFT = 5, LEAVE_CRAFT = 6, PACK = 7, PIN = 8, CLEAR_PIN = 9, CLEAR_GRID = 10;
    static final int RESET = 0, STOCK = 1, RECIPES_RESET = 2, RECIPES = 3, LOCK = 4;
    private static final String VERSION = "2";
    static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(Storage.id("terminal"),
        () -> VERSION, VERSION::equals, VERSION::equals);

    record Action(int menu, int kind, long revision, int row, ResourceLocation recipe) {
        void encode(FriendlyByteBuf buf) {
            buf.writeVarInt(menu).writeByte(kind);
            buf.writeVarLong(revision);
            buf.writeVarInt(row);
            if (kind == CRAFT) buf.writeResourceLocation(recipe);
        }

        static Action decode(FriendlyByteBuf buf) {
            int menu = buf.readVarInt();
            int kind = buf.readUnsignedByte();
            long revision = buf.readVarLong();
            int row = buf.readVarInt();
            return new Action(menu, kind, revision, row, kind == CRAFT ? buf.readResourceLocation() : null);
        }
    }

    record Row(ItemStack item, long count, ResourceLocation recipe) {}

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
                if (kind == RECIPES) buf.writeResourceLocation(row.recipe());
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
                rows.add(new Row(item, buf.readVarLong(), kind == RECIPES ? buf.readResourceLocation() : null));
            }
            return new Update(menu, kind, revision, used, capacity, rows);
        }
    }

    static void register() {
        CHANNEL.messageBuilder(Action.class, 0, NetworkDirection.PLAY_TO_SERVER)
            .encoder(Action::encode).decoder(Action::decode).consumerMainThread((msg, context) -> {
                ServerPlayer player = context.get().getSender();
                if (player != null && !player.isSpectator() && player.containerMenu instanceof TerminalMenu menu
                    && menu.containerId == msg.menu() && menu.stillValid(player)) menu.handle(msg);
            }).add();
        CHANNEL.messageBuilder(Update.class, 1, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(Update::encode).decoder(Update::decode).consumerMainThread((msg, context) ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> TerminalClient.update(msg))).add();
    }
}
