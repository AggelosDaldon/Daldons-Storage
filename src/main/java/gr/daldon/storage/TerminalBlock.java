package gr.daldon.storage;

import java.util.Comparator;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.network.NetworkHooks;

final class TerminalBlock extends BaseEntityBlock {
    private static final TicketType<BlockPos> ACCESS_TICKET = TicketType.create("daldon_storage_terminal",
        Comparator.comparingLong(BlockPos::asLong), 80);

    record Link(ResourceKey<Level> dimension, BlockPos pos, UUID identity) {
        static Link of(Vault vault) { return new Link(vault.getLevel().dimension(), vault.getBlockPos(), vault.identity); }
        CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putString("Dimension", dimension.location().toString());
            tag.putLong("Pos", pos.asLong());
            tag.putUUID("Identity", identity);
            return tag;
        }
        static Link read(CompoundTag tag) {
            if (tag == null || !tag.hasUUID("Identity")) return null;
            ResourceLocation id = ResourceLocation.tryParse(tag.getString("Dimension"));
            return id == null ? null : new Link(ResourceKey.create(Registries.DIMENSION, id),
                BlockPos.of(tag.getLong("Pos")), tag.getUUID("Identity"));
        }

        Vault resolve(MinecraftServer server) {
            ServerLevel level = server.getLevel(dimension);
            if (level == null || !level.getWorldBorder().isWithinBounds(pos)) return null;
            // A connector only records coordinates from an actual server-side vault.
            level.getChunk(pos);
            return level.getBlockEntity(pos) instanceof Vault vault && identity.equals(vault.identity) ? vault : null;
        }
    }

    static final class Endpoint extends BlockEntity {
        final PinLock lock = new PinLock();
        Link link;
        long linkRevision;

        Endpoint(BlockPos pos, BlockState state) { super(Storage.TERMINAL_ENTITY.get(), pos, state); }

        void bind(Link target) {
            link = target;
            linkRevision++;
            setChanged();
        }

        @Override public void load(CompoundTag tag) {
            super.load(tag);
            link = Link.read(tag.getCompound("Link"));
            lock.load(tag.getCompound("Lock"));
        }

        @Override protected void saveAdditional(CompoundTag tag) {
            super.saveAdditional(tag);
            if (link != null) tag.put("Link", link.save());
            tag.put("Lock", lock.save());
        }
    }

    TerminalBlock() {
        super(BlockBehaviour.Properties.copy(Blocks.BARREL).noOcclusion().strength(2, 1200).pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK));
        registerDefaultState(stateDefinition.any().setValue(ContainerBlock.FACING, Direction.NORTH));
    }

    @Override public net.minecraft.world.phys.shapes.VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos,
            net.minecraft.world.phys.shapes.CollisionContext context) {
        return switch (state.getValue(ContainerBlock.FACING)) {
            case NORTH -> Block.box(2, 3, 14, 14, 12, 16);
            case SOUTH -> Block.box(2, 3, 0, 14, 12, 2);
            case EAST -> Block.box(0, 3, 2, 2, 12, 14);
            case WEST -> Block.box(14, 3, 2, 16, 12, 14);
            default -> Block.box(2, 3, 14, 14, 12, 16);
        };
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new Endpoint(pos, state); }
    @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(ContainerBlock.FACING); }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) { Direction face = context.getClickedFace();
        if (!face.getAxis().isHorizontal()) return null;
        return defaultBlockState().setValue(ContainerBlock.FACING, face); }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                                     net.minecraft.world.entity.LivingEntity entity, net.minecraft.world.item.ItemStack stack) {
        if (!level.isClientSide && entity instanceof Player player && level.getBlockEntity(pos) instanceof Endpoint endpoint) {
            endpoint.lock.claim(player.getUUID());
            endpoint.setChanged();
        }
    }

    @Override public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                            InteractionHand hand, BlockHitResult hit) {
        if (!(player instanceof ServerPlayer serverPlayer)) return InteractionResult.sidedSuccess(level.isClientSide);
        if (!(level.getBlockEntity(pos) instanceof Endpoint endpoint)) return InteractionResult.PASS;
        var held = player.getItemInHand(hand);
        boolean ender = state.is(Storage.ENDER_TERMINAL.get());
        if (!ender && held.is(Storage.CONNECTOR.get())) {
            if (!endpoint.lock.isOwner(serverPlayer)) {
                player.displayClientMessage(Component.translatable("message.daldon_storage.owner"), true);
            } else {
                Link signal = Link.read(held.getTagElement("Signal"));
                // Signals are bound to the player who captured them, even if the connector is shared.
                CompoundTag data = held.getTagElement("Signal");
                if (signal == null || !data.hasUUID("Operator") || !player.getUUID().equals(data.getUUID("Operator"))
                    || signal.resolve(serverPlayer.server) == null) {
                    player.displayClientMessage(Component.translatable("message.daldon_storage.no_signal"), true);
                } else {
                    endpoint.bind(signal);
                    player.displayClientMessage(Component.translatable("message.daldon_storage.connected"), true);
                }
            }
            return InteractionResult.CONSUME;
        }
        Vault vault = ender ? EnderDirectory.get(serverPlayer.server).resolve(serverPlayer)
            : endpoint.link == null ? null : endpoint.link.resolve(serverPlayer.server);
        if (vault == null) {
            player.displayClientMessage(Component.translatable("message.daldon_storage.no_signal"), true);
            return InteractionResult.CONSUME;
        }
        renew(vault);
        NetworkHooks.openScreen(serverPlayer, new SimpleMenuProvider(
            (id, inventory, p) -> new TerminalMenu(id, inventory, vault, endpoint),
            Component.translatable(ender ? "block.daldon_storage.ender_terminal" : "block.daldon_storage.terminal")), buf -> {});
        return InteractionResult.CONSUME;
    }

    static void renew(Vault vault) {
        if (vault.getLevel() instanceof ServerLevel level) {
            BlockPos pos = vault.getBlockPos();
            level.getChunkSource().addRegionTicket(ACCESS_TICKET, new ChunkPos(pos), 2, pos);
        }
    }

    @Override public void onBlockExploded(BlockState state, Level level, BlockPos pos, Explosion explosion) {}
}
