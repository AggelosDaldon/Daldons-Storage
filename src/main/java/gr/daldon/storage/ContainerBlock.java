package gr.daldon.storage;

import net.minecraft.core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.network.NetworkHooks;
import org.jetbrains.annotations.Nullable;

final class ContainerBlock extends Block implements EntityBlock {
    static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    static final IntegerProperty PART = IntegerProperty.create("part", 0, 37);
    static final IntegerProperty WOOD = IntegerProperty.create("wood", 0, CrateKit.WOODS.size() - 1);
    static final IntegerProperty PAINT = IntegerProperty.create("paint", 0, 16);
    static final int FIRST_PART = 8;
    static final int COMPACT_PART = 26;
    static final int END_PART = 38;

    static int firstPart(int part) { return part < FIRST_PART ? 0 : part < COMPACT_PART ? FIRST_PART : COMPACT_PART; }
    private static int endPart(int part) { return part < FIRST_PART ? FIRST_PART : part < COMPACT_PART ? COMPACT_PART : END_PART; }

    ContainerBlock() {
        super(BlockBehaviour.Properties.copy(Blocks.BARREL).strength(50, 1200).pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK));
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(PART, 0).setValue(WOOD, 0).setValue(PAINT, 0));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PART, WOOD, PAINT);
    }

    private static BlockPos partPos(BlockPos anchor, Direction facing, int part) {
        if (part < FIRST_PART) return anchor.relative(facing.getCounterClockWise(), part % 4).above(part / 4);
        if (part >= COMPACT_PART) {
            int cell = part - COMPACT_PART;
            return anchor.relative(facing.getCounterClockWise(), cell % 2)
                .above(cell / 2 % 2).relative(facing.getOpposite(), cell / 4);
        }
        int cell = part - FIRST_PART;
        return anchor.relative(facing.getCounterClockWise(), cell % 3)
            .above(cell / 3 % 2).relative(facing.getOpposite(), cell / 6);
    }

    static InteractionResult place(UseOnContext context, int wood) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        if (player == null) return InteractionResult.FAIL;
        Direction facing = context.getHorizontalDirection().getOpposite();
        // The clicked cell is the lower cell beneath the monitor.
        BlockPos target = context.getClickedPos().relative(context.getClickedFace());
        BlockPos anchor = target.relative(facing.getClockWise());
        CompoundTag itemTag = context.getItemInHand().getTag();
        int paint = itemTag == null ? 0 : Math.max(0, Math.min(16, itemTag.getInt("Paint")));
        BlockState base = Storage.BLOCK.get().defaultBlockState().setValue(FACING, facing)
            .setValue(WOOD, wood).setValue(PAINT, paint);
        for (int i = COMPACT_PART; i < END_PART; i++) {
            BlockPos pos = partPos(anchor, facing, i);
            if (!level.hasChunkAt(pos) || level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || !player.mayUseItemAt(pos, context.getClickedFace(), context.getItemInHand())
                || !level.mayInteract(player, pos) || !level.getBlockState(pos).isAir()
                || !level.isUnobstructed(base, pos, net.minecraft.world.phys.shapes.CollisionContext.empty())) {
                if (!level.isClientSide) player.displayClientMessage(Component.translatable("message.daldon_storage.clearance"), true);
                return InteractionResult.FAIL;
            }
        }
        if (!level.isClientSide) {
            for (int i = COMPACT_PART; i < END_PART; i++) {
                level.setBlock(partPos(anchor, facing, i), base.setValue(PART, i), Block.UPDATE_ALL);
            }
            if (level.getBlockEntity(anchor) instanceof Vault vault) {
                CompoundTag data = context.getItemInHand().getTagElement("StoredVault");
                if (data != null) {
                    vault.load(data);
                    vault.identity = java.util.UUID.randomUUID();
                }
                vault.lock.claim(player.getUUID());
                vault.setChanged();
            }
            if (!player.getAbilities().instabuild || context.getItemInHand().getTagElement("StoredVault") != null) {
                context.getItemInHand().shrink(1);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    static BlockPos anchor(BlockPos pos, BlockState state) {
        int part = state.getValue(PART);
        Direction facing = state.getValue(FACING);
        BlockPos offset = partPos(BlockPos.ZERO, facing, part);
        return pos.subtract(offset);
    }

    @Nullable @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(PART) == firstPart(state.getValue(PART)) ? new Vault(pos, state) : new CratePart(pos, state);
    }

    @Override public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                            InteractionHand hand, BlockHitResult hit) {
        ItemStack held = player.getItemInHand(hand);
        int part = state.getValue(PART);
        boolean front = hit.getDirection() == state.getValue(FACING);
        boolean monitor = front && (part == 5 || part >= FIRST_PART && part < FIRST_PART + 6 || part >= COMPACT_PART && part < COMPACT_PART + 4);
        boolean upgrade = front && (part == 4 || part >= FIRST_PART && part < FIRST_PART + 6 || part >= COMPACT_PART && part < COMPACT_PART + 4)
            && held.is(Storage.UPGRADE.get());
        boolean connector = held.is(Storage.CONNECTOR.get());
        boolean ender = held.is(Storage.ENDER_UPGRADE.get());
        boolean transfer = held.is(Storage.TRANSFER.get());
        boolean painting = held.getItem() instanceof DyeItem || held.is(Items.WATER_BUCKET) && state.getValue(PAINT) != 0;
        if (!monitor && !upgrade && !connector && !painting && !ender && !transfer) return InteractionResult.PASS;
        BlockPos anchor = anchor(pos, state);
        if (player instanceof ServerPlayer serverPlayer && level.hasChunkAt(anchor)
            && level.getBlockEntity(anchor) instanceof Vault vault) {
            if (transfer) {
                TransferTool.use(serverPlayer, vault, held);
            } else if (ender) {
                if (EnderDirectory.get(serverPlayer.server).install(serverPlayer, vault)) {
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    player.displayClientMessage(Component.literal("Ender storage activated."), true);
                } else player.displayClientMessage(Component.literal("Only one active Ender crate per owner. Ownership required."), true);
            } else if (connector || upgrade || painting) {
                if (!vault.lock.isOwner(serverPlayer)) {
                    player.displayClientMessage(Component.translatable("message.daldon_storage.owner"), true);
                } else if (connector) {
                    CompoundTag signal = TerminalBlock.Link.of(vault).save();
                    signal.putUUID("Operator", player.getUUID());
                    held.addTagElement("Signal", signal);
                    player.displayClientMessage(Component.translatable("message.daldon_storage.signal_taken"), true);
                } else if (upgrade && vault.upgrade()) {
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    level.playSound(null, pos, net.minecraft.sounds.SoundEvents.IRON_TRAPDOOR_CLOSE, net.minecraft.sounds.SoundSource.BLOCKS, 0.6F, 1.2F);
                    player.displayClientMessage(Component.translatable("message.daldon_storage.upgraded", vault.capacity()), true);
                } else if (painting) {
                    int paint = held.getItem() instanceof DyeItem dye ? dye.getDyeColor().getId() + 1 : 0;
                    if (state.getValue(PAINT) != paint && repaint(level, state, anchor, paint) && !player.getAbilities().instabuild) {
                        if (held.is(Items.WATER_BUCKET)) player.setItemInHand(hand, new ItemStack(Items.BUCKET));
                        else held.shrink(1);
                    }
                }
            } else {
                NetworkHooks.openScreen(serverPlayer, new SimpleMenuProvider(
                    (id, inventory, p) -> new TerminalMenu(id, inventory, vault),
                    Component.translatable("menu.daldon_storage.crate")), buf -> {});
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    // Handle washing before vanilla bucket placement, including when sneaking.
    static void washCrate(net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickBlock event) {
        Level level = event.getLevel();
        BlockState state = level.getBlockState(event.getPos());
        if (!state.is(Storage.BLOCK.get()) || state.getValue(PAINT) == 0
            || !event.getItemStack().is(Items.WATER_BUCKET)) return;
        if (!level.mayInteract(event.getEntity(), event.getPos())) return;
        InteractionResult result = state.use(level, event.getEntity(), event.getHand(), event.getHitVec());
        event.setCancellationResult(result);
        event.setCanceled(true);
    }

    private static boolean repaint(Level level, BlockState state, BlockPos anchor, int paint) {
        Direction facing = state.getValue(FACING);
        for (int i = firstPart(state.getValue(PART)); i < endPart(state.getValue(PART)); i++) {
            BlockPos pos = partPos(anchor, facing, i);
            if (!level.hasChunkAt(pos)) return false;
            BlockState current = level.getBlockState(pos);
            if (!current.is(Storage.BLOCK.get()) || current.getValue(PART) != i || current.getValue(FACING) != facing) return false;
        }
        for (int i = firstPart(state.getValue(PART)); i < endPart(state.getValue(PART)); i++) {
            BlockPos pos = partPos(anchor, facing, i);
            level.setBlock(pos, level.getBlockState(pos).setValue(PAINT, paint), Block.UPDATE_CLIENTS);
        }
        level.playSound(null, anchor, net.minecraft.sounds.SoundEvents.WOOD_PLACE, net.minecraft.sounds.SoundSource.BLOCKS, 1, 0.8F);
        return true;
    }

    private boolean mayBreak(BlockState state, Level level, BlockPos pos, Player player) {
        if (!player.getMainHandItem().canPerformAction(net.minecraftforge.common.ToolActions.AXE_DIG)) return false;
        BlockPos anchor = anchor(pos, state);
        for (int i = firstPart(state.getValue(PART)); i < endPart(state.getValue(PART)); i++) {
            if (!level.hasChunkAt(partPos(anchor, state.getValue(FACING), i))) return false;
        }
        return !(player instanceof ServerPlayer serverPlayer) || !(level.getBlockEntity(anchor) instanceof Vault vault)
            || !vault.lock.isSet() || vault.lock.isOwner(serverPlayer);
    }

    @Override public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player,
                                                boolean willHarvest, net.minecraft.world.level.material.FluidState fluid) {
        return mayBreak(state, level, pos, player) && super.onDestroyedByPlayer(state, level, pos, player, willHarvest, fluid);
    }

    @Override public void onBlockExploded(BlockState state, Level level, BlockPos pos, Explosion explosion) {}

    @Override public float getDestroyProgress(BlockState state, Player player, BlockGetter level, BlockPos pos) {
        if (level instanceof Level world && !mayBreak(state, world, pos, player)) return 0;
        return super.getDestroyProgress(state, player, level, pos);
    }

    @Override public void onRemove(BlockState state, Level level, BlockPos pos, BlockState replacement, boolean moving) {
        if (!level.isClientSide && !replacement.is(this)) {
            BlockPos anchor = anchor(pos, state);
            Direction facing = state.getValue(FACING);
            if (level.hasChunkAt(anchor) && level.getBlockEntity(anchor) instanceof Vault vault && !vault.disassembling) {
                vault.disassembling = true;
                if (vault.ender && level instanceof net.minecraft.server.level.ServerLevel serverLevel)
                    EnderDirectory.get(serverLevel.getServer()).remove(vault);
                ItemStack packed = new ItemStack(Storage.KITS.get(state.getValue(WOOD)).get());
                if (state.getValue(PAINT) != 0) packed.getOrCreateTag().putInt("Paint", state.getValue(PAINT));
                if (level.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS)) {
                    popResource(level, pos, packed);
                    for (Vault.Entry entry : vault.entries()) dropStacks(level, pos, entry.item(), entry.count());
                    dropStacks(level, pos, new ItemStack(Storage.UPGRADE.get()), vault.upgradeCount());
                    if (vault.ender) popResource(level, pos, new ItemStack(Storage.ENDER_UPGRADE.get()));
                }
                for (int i = firstPart(state.getValue(PART)); i < endPart(state.getValue(PART)); i++) {
                    BlockPos other = partPos(anchor, facing, i);
                    if (other.equals(pos) || !level.hasChunkAt(other)) continue;
                    BlockState neighbor = level.getBlockState(other);
                    if (neighbor.is(this) && neighbor.getValue(PART) == i && neighbor.getValue(FACING) == facing) {
                        level.removeBlock(other, false);
                    }
                }
            }
        }
        super.onRemove(state, level, pos, replacement, moving);
    }

    private static void dropStacks(Level level, BlockPos pos, ItemStack sample, long count) {
        while (count > 0) {
            int amount = (int) Math.min(count, sample.getMaxStackSize());
            popResource(level, pos, sample.copyWithCount(amount));
            count -= amount;
        }
    }

    @Override public net.minecraft.world.phys.shapes.VoxelShape getOcclusionShape(BlockState state,
                                                                                 BlockGetter level, BlockPos pos) {
        if (state.getValue(PART) >= FIRST_PART) return net.minecraft.world.phys.shapes.Shapes.empty();
        return super.getOcclusionShape(state, level, pos);
    }

}
