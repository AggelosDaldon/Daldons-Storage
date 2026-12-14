package gr.daldon.storage;

import java.util.UUID;
import net.minecraft.core.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.gametest.*;

@GameTestHolder(Storage.ID)
@PrefixGameTestTemplate(false)
public final class StorageGameTests {
    @GameTest(template = "empty")
    public static void bulkInventoryAndAutomation(GameTestHelper test) {
        Vault vault = vault(test);
        ItemStack stone = new ItemStack(Items.COBBLESTONE);
        test.assertTrue(vault.capacity() == 270 && vault.insert(stone, 1024) == 1024, "Base capacity and aggregate insertion");
        test.assertTrue(vault.entries().size() == 1 && vault.used() == 16, "One visible row, sixteen slots");
        test.assertTrue(vault.upgrade() && vault.capacity() == 297, "One upgrade adds 27 slots");
        var handler = vault.getCapability(ForgeCapabilities.ITEM_HANDLER).orElseThrow(AssertionError::new);
        test.assertTrue(handler.getSlots() == 1 && handler.getStackInSlot(0).isEmpty(), "Automation sees only one input port");
        test.assertTrue(handler.extractItem(0, 64, true).isEmpty() && handler.extractItem(0, 64, false).isEmpty()
            && vault.used() == 16, "Automation cannot extract even without PIN");
        test.assertTrue(handler.insertItem(0, stone.copyWithCount(64), true).isEmpty() && vault.used() == 16,
            "Simulated insertion preserves stock");
        test.assertTrue(handler.insertItem(0, stone.copyWithCount(64), false).isEmpty() && vault.used() == 17,
            "Insertion reaches shared inventory");
        test.assertTrue(vault.extract(stone, 128) == 128 && vault.used() == 15, "Manual extraction remains available");
        ItemStack different = new ItemStack(Items.COBBLESTONE);
        different.setHoverName(net.minecraft.network.chat.Component.literal("Marked"));
        test.assertTrue(vault.insert(different, 1) == 1 && vault.entries().size() == 2, "NBT variants stay distinct");
        Vault copy = new Vault(vault.getBlockPos(), vault.getBlockState());
        copy.load(vault.saveWithoutMetadata());
        test.assertTrue(copy.entries().size() == 2 && copy.used() == 16 && copy.capacity() == 297, "Vault saves slots, variants, and upgrades");
        copy.lock.claim(UUID.randomUUID());
        copy.lock.set(7);
        test.assertTrue(copy.lock.matches(7) && !copy.lock.matches(70), "PIN with leading zeroes");
        var protectedHandler = copy.getCapability(ForgeCapabilities.ITEM_HANDLER).orElseThrow(AssertionError::new);
        test.assertTrue(protectedHandler.getSlots() == 1 && protectedHandler.extractItem(0, 64, false).isEmpty(),
            "PIN does not expose stored items");
        test.assertTrue(protectedHandler.insertItem(0, new ItemStack(Items.APPLE, 8), false).isEmpty()
            && copy.used() == 17, "PIN does not prevent deposits");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void packOnlyStagedItems(GameTestHelper test) {
        SimpleContainer slots = new SimpleContainer(Packing.OUTPUT + 1);
        ItemStack shulker = new ItemStack(Items.BLUE_SHULKER_BOX);
        shulker.setHoverName(net.minecraft.network.chat.Component.literal("Trip supplies"));
        slots.setItem(Packing.INPUT, shulker);
        slots.setItem(0, new ItemStack(Items.BREAD, 19));
        slots.setItem(2, new ItemStack(Items.APPLE, 13));
        slots.setItem(3, new ItemStack(Items.RED_SHULKER_BOX));
        var result = Packing.plan(slots);
        test.assertTrue(result != null && result.moved().get(0) == 19 && result.moved().get(2) == 13
            && result.moved().get(3) == 0, "Packing selects staged food and refuses nested boxes");
        NonNullList<ItemStack> contents = NonNullList.withSize(27, ItemStack.EMPTY);
        CompoundTag tag = BlockItem.getBlockEntityData(result.box());
        ContainerHelper.loadAllItems(tag, contents);
        test.assertTrue(result.box().is(Items.BLUE_SHULKER_BOX) && "Trip supplies".equals(result.box().getHoverName().getString()),
            "Box color and name survive");
        test.assertTrue(contents.get(0).getCount() == 19 && contents.get(1).getCount() == 13, "Items are saved in the packed box");
        slots.setItem(Packing.INPUT, result.box());
        slots.setItem(0, new ItemStack(Items.BREAD, 50));
        slots.setItem(2, ItemStack.EMPTY);
        var refill = Packing.plan(slots);
        test.assertTrue(refill != null, "Refilling a partially packed box works");
        ContainerHelper.loadAllItems(BlockItem.getBlockEntityData(refill.box()), contents);
        test.assertTrue(contents.get(0).getCount() == 64 && contents.get(1).getCount() == 13
            && contents.get(2).getCount() == 5, "Refilling tops up existing stacks and preserves other items");
        slots.setItem(Packing.OUTPUT, refill.box());
        test.assertTrue(Packing.plan(slots) == null, "Existing output blocks packing");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void adaptivePackingLargeContainer(GameTestHelper test) {
        test.assertTrue(Packing.stagingSlots(50) == 50 && Packing.stagingSlots(27) == 27, "Staging follows target size");
        SimpleContainer slots = new SimpleContainer(Packing.OUTPUT + 1);
        var handler = new net.minecraftforge.items.ItemStackHandler(50);
        for (int i = 0; i < 50; i++) slots.setItem(i, new ItemStack(Items.COBBLESTONE, 64));
        var moved = Packing.packIntoHandler(slots, handler);
        test.assertTrue(moved.stream().mapToInt(Integer::intValue).sum() == 3200,
            "A 50-slot capability accepts all 50 stacks, not just the first 15");
        for (int i = 0; i < 50; i++)
            test.assertTrue(handler.getStackInSlot(i).getCount() == 64, "Every destination slot filled");
        test.assertTrue(slots.getItem(49).getCount() == 64, "Planning does not consume staged items prematurely");
        slots = new SimpleContainer(Packing.OUTPUT + 1);
        slots.setItem(Packing.INPUT, new ItemStack(Items.SHULKER_BOX));
        for (int i = 0; i < 27; i++) slots.setItem(i, new ItemStack(Items.STONE, 64));
        var packed = Packing.plan(slots);
        test.assertTrue(packed != null && packed.moved().stream().mapToInt(Integer::intValue).sum() == 1728,
            "A shulker can fill all 27 slots in one operation");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void unpackKeepsRemainder(GameTestHelper test) {
        Vault vault = vault(test);
        vault.insert(new ItemStack(Items.COBBLESTONE), 269 * 64);
        SimpleContainer slots = new SimpleContainer(Packing.OUTPUT + 1);
        slots.setItem(Packing.INPUT, new ItemStack(Items.BLUE_SHULKER_BOX));
        slots.setItem(0, new ItemStack(Items.APPLE, 64));
        slots.setItem(1, new ItemStack(Items.BREAD, 12));
        var packed = Packing.plan(slots);
        test.assertTrue(packed != null, "Box prepared");
        ItemStack unpacked = Packing.unpack(packed.box(), vault);
        test.assertTrue(!unpacked.isEmpty() && vault.used() == 270, "One available slot filled");
        var remainder = NonNullList.withSize(27, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(BlockItem.getBlockEntityData(unpacked), remainder);
        test.assertTrue(remainder.stream().mapToInt(ItemStack::getCount).sum() == 12, "Unfitting contents remain in box");
        test.assertTrue(Packing.unpack(unpacked, vault).isEmpty(), "Full storage does not consume box");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void cardboardRegistryCapacities(GameTestHelper test) {
        String ns = "daldons_cardboard_boxes";
        test.assertTrue(Packing.cardboardSlots(new net.minecraft.resources.ResourceLocation(ns, "crate")) == 108,
            "Uncolored crate has 108 slots");
        test.assertTrue(Packing.cardboardSlots(new net.minecraft.resources.ResourceLocation(ns, "cardboard_box")) == 27,
            "Uncolored cardboard box retains 27 slots");
        for (DyeColor color : DyeColor.values()) {
            test.assertTrue(Packing.cardboardSlots(new net.minecraft.resources.ResourceLocation(ns, color.getName() + "_crate")) == 108,
                "All colored crates recognized");
            test.assertTrue(Packing.cardboardSlots(new net.minecraft.resources.ResourceLocation(ns, color.getName() + "_cardboard_box")) == 27,
                "All colored cardboard boxes recognized");
        }
        test.assertTrue(Packing.cardboardSlots(new net.minecraft.resources.ResourceLocation("minecraft", "crate")) == 0,
            "Unrelated mod IDs are not mistaken for this format");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void installedCrateRoundTrip(GameTestHelper test) {
        if (!net.minecraftforge.fml.ModList.get().isLoaded("daldons_cardboard_boxes")) {
            test.succeed();
            return;
        }
        var registry = net.minecraftforge.registries.ForgeRegistries.ITEMS;
        var item = registry.getValue(new net.minecraft.resources.ResourceLocation("daldons_cardboard_boxes", "blue_crate"));
        test.assertTrue(item instanceof BlockItem, "Colored crate exists");
        ItemStack crate = new ItemStack(item);
        test.assertTrue(Packing.acceptsBox(crate) && Packing.boxSlots(crate) == 108, "Crate accepted with full capacity");
        SimpleContainer slots = new SimpleContainer(Packing.OUTPUT + 1);
        slots.setItem(Packing.INPUT, crate);
        for (int i = 0; i < 108; i++) slots.setItem(i, new ItemStack(Items.COBBLESTONE, 64));
        var packed = Packing.plan(slots);
        test.assertTrue(packed != null && packed.moved().stream().mapToInt(Integer::intValue).sum() == 6912,
            "All 108 stacks packed in one operation");
        var contents = NonNullList.withSize(108, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(BlockItem.getBlockEntityData(packed.box()), contents);
        test.assertTrue(contents.get(107).getCount() == 64, "Last slot survives serialization");
        var world = test.getLevel();
        BlockPos target = test.absolutePos(new BlockPos(4, 2, 4));
        Block block = ((BlockItem)item).getBlock();
        var state = block.defaultBlockState();
        world.setBlock(target, state, Block.UPDATE_ALL);
        block.setPlacedBy(world, target, state, null, packed.box());
        test.assertTrue(world.getBlockEntity(target) instanceof Container inv
            && inv.getContainerSize() == 108 && inv.getItem(107).getCount() == 64,
            "Placed crate restores all slots");
        Vault vault = vault(test);
        ItemStack unpacked = Packing.unpack(packed.box(), vault);
        test.assertTrue(!unpacked.isEmpty() && vault.entries().stream().mapToLong(Vault.Entry::count).sum() == 6912,
            "Unpack transfers all 108 stacks");
        ContainerHelper.loadAllItems(BlockItem.getBlockEntityData(unpacked), contents = NonNullList.withSize(108, ItemStack.EMPTY));
        test.assertTrue(contents.stream().allMatch(ItemStack::isEmpty), "Unpacked crate is empty");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void installedCardboardBoxRoundTrip(GameTestHelper test) {
        if (!net.minecraftforge.fml.ModList.get().isLoaded("daldons_cardboard_boxes")) {
            test.succeed();
            return;
        }
        var registry = net.minecraftforge.registries.ForgeRegistries.ITEMS;
        var boxId = new net.minecraft.resources.ResourceLocation("daldons_cardboard_boxes", "blue_cardboard_box");
        var item = registry.getValue(boxId);
        test.assertTrue(item instanceof BlockItem, "Daldon's color variant is registered");
        var box = new ItemStack(item);
        box.addTagElement("BlockEntityTag", new CompoundTag());
        box.getTagElement("BlockEntityTag").putString("CustomName",
            net.minecraft.network.chat.Component.Serializer.toJson(net.minecraft.network.chat.Component.literal("Food supply")));
        SimpleContainer slots = new SimpleContainer(Packing.OUTPUT + 1);
        slots.setItem(Packing.INPUT, box);
        slots.setItem(0, new ItemStack(Items.COOKED_BEEF, 23));
        slots.setItem(1, box.copy());
        Packing.Result packed = Packing.plan(slots);
        test.assertTrue(packed != null && packed.moved().get(0) == 23 && packed.moved().get(1) == 0,
            "The original Cardboard Box accepts selected food and refuses nested cardboard");
        BlockPos target = test.absolutePos(new BlockPos(4, 2, 4));
        Block block = ((BlockItem) item).getBlock();
        var state = block.defaultBlockState();
        test.getLevel().setBlock(target, state, Block.UPDATE_ALL);
        block.setPlacedBy(test.getLevel(), target, state, null, packed.box());
        var entity = test.getLevel().getBlockEntity(target);
        test.assertTrue(entity instanceof Container inventory && inventory.getItem(0).getCount() == 23
            && inventory.getItem(0).is(Items.COOKED_BEEF)
            && ((Nameable) entity).getName().getString().equals("Food supply"), "Placed box preserves content and label");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void crateLifecycle(GameTestHelper test) {
        var world = test.getLevel();
        var player = new net.minecraft.server.level.ServerPlayer(world.getServer(), world,
            new com.mojang.authlib.GameProfile(UUID.randomUUID(), "crate-test"));
        BlockPos target = test.absolutePos(new BlockPos(4, 2, 4));
        BlockPos support = target.below();
        world.setBlock(support, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
        player.moveTo(target.getX() + 0.5, target.getY(), target.getZ() - 3.5, 0, 0);
        ItemStack kit = new ItemStack(Storage.KITS.get(1).get());
        var hit = new BlockHitResult(Vec3.atCenterOf(support), Direction.UP, support, false);
        var context = new UseOnContext(world, player, InteractionHand.MAIN_HAND, kit, hit);
        test.assertTrue(ContainerBlock.place(context, 1).consumesAction(), "Crate kit places");
        var state = world.getBlockState(target);
        Direction front = state.getValue(ContainerBlock.FACING);
        BlockPos anchor = target.relative(front.getClockWise());
        Vault vault = (Vault) world.getBlockEntity(anchor);
        test.assertTrue(vault != null && vault.lock.isOwner(player) && state.getValue(ContainerBlock.WOOD) == 1, "Anchor, ownership and wood");
        for (int i = 0; i < 12; i++) {
            BlockPos part = anchor.relative(front.getCounterClockWise(), i % 2)
                .above(i / 2 % 2).relative(front.getOpposite(), i / 4);
            test.assertTrue(world.getBlockState(part).getValue(ContainerBlock.PART) == 26 + i,
                "New crate occupies every cell of its 2×3×2 volume");
        }
        var savedLink = TerminalBlock.Link.read(TerminalBlock.Link.of(vault).save());
        test.assertTrue(savedLink != null && savedLink.resolve(player.server) == vault, "Serialized link resolves original vault");
        var explosion = world.explode(null, target.getX() + 0.5, target.getY() + 1, target.getZ() + 0.5, 4, net.minecraft.world.level.Level.ExplosionInteraction.TNT);
        test.assertTrue(world.getBlockEntity(anchor) == vault && !explosion.getToBlow().contains(anchor), "TNT leaves vault intact");
        test.assertTrue(!state.onDestroyedByPlayer(world, target, player, true, state.getFluidState()), "Empty hand cannot break crate");
        test.assertTrue(vault.insert(new ItemStack(Items.APPLE), 100) == 100 && vault.upgrade(), "Crate contains stock and an upgrade");
        BlockPos rear = anchor.relative(front.getOpposite(), 2).relative(front.getCounterClockWise(), 1).above();
        var rearState = world.getBlockState(rear);
        var handler = world.getBlockEntity(rear).getCapability(net.minecraftforge.common.capabilities.ForgeCapabilities.ITEM_HANDLER).orElseThrow(IllegalStateException::new);
        int used = vault.used();
        test.assertTrue(handler.insertItem(0, new ItemStack(Items.STICK, 2), true).isEmpty()
            && vault.used() == used, "Simulated insertion through non-anchor changes nothing");
        test.assertTrue(handler.insertItem(0, new ItemStack(Items.STICK, 2), false).isEmpty()
            && vault.used() == used + 1, "Non-anchor accepts automation into shared storage");
        test.assertTrue(handler.extractItem(0, 2, false).isEmpty(), "Automation cannot extract from non-anchor");
        test.assertTrue(vault.extract(new ItemStack(Items.STICK), 2) == 2, "Manual retrieval works");
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
        test.assertTrue(rearState.getDestroySpeed(world, rear) == Blocks.OBSIDIAN.defaultBlockState().getDestroySpeed(world, rear),
            "Crate hardness matches obsidian");
        test.assertTrue(rearState.onDestroyedByPlayer(world, rear, player, true, rearState.getFluidState()), "An axe breaks the rear corner");
        var drops = world.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
            new net.minecraft.world.phys.AABB(rear).inflate(2)).stream()
            .map(net.minecraft.world.entity.item.ItemEntity::getItem).toList();
        test.assertTrue(drops.stream().filter(stack -> stack.is(Items.APPLE)).mapToInt(ItemStack::getCount).sum() == 100,
            "Every stored apple drops near the broken corner");
        test.assertTrue(drops.stream().filter(stack -> stack.is(Storage.KITS.get(1).get())).count() == 1
            && drops.stream().anyMatch(stack -> stack.is(Storage.UPGRADE.get())), "One crate and its upgrade drop separately");
        for (int i = 0; i < 12; i++) {
            BlockPos part = anchor.relative(front.getCounterClockWise(), i % 2)
                .above(i / 2 % 2).relative(front.getOpposite(), i / 4);
            test.assertTrue(!world.getBlockState(part).is(Storage.BLOCK.get()), "No orphan part " + i);
        }
        test.assertTrue(savedLink.resolve(player.server) == null, "Breaking invalidates the link");
        test.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 120)
    public static void insertOnlyAutomationAllFaces(GameTestHelper test) {
        var world = test.getLevel();
        BlockPos anchor = test.absolutePos(new BlockPos(4, 2, 4));
        for (int i = 0; i < 12; i++) {
            BlockPos part = anchor.west(i % 2).above(i / 2 % 2).south(i / 4);
            world.setBlock(part, Storage.BLOCK.get().defaultBlockState()
                .setValue(ContainerBlock.PART, 26 + i), Block.UPDATE_ALL);
        }
        Vault vault = (Vault) world.getBlockEntity(anchor);
        vault.lock.claim(UUID.randomUUID());
        vault.lock.set(1234);
        for (int i = 0; i < 12; i++) {
            BlockPos part = anchor.west(i % 2).above(i / 2 % 2).south(i / 4);
            for (Direction side : Direction.values()) {
                var port = world.getBlockEntity(part).getCapability(ForgeCapabilities.ITEM_HANDLER, side)
                    .orElseThrow(AssertionError::new);
                ItemStack input = new ItemStack(Items.COBBLESTONE);
                test.assertTrue(port.getSlots() == 1 && port.isItemValid(0, input)
                    && port.insertItem(0, input, true).isEmpty() && input.getCount() == 1, "Pipe simulation accepts from any face");
                test.assertTrue(port.insertItem(0, input, false).isEmpty() && input.getCount() == 1,
                    "Pipe insertion accepts from any face");
                test.assertTrue(port.getStackInSlot(0).isEmpty() && port.extractItem(0, 64, false).isEmpty(),
                    "No automated extraction from any face");
            }
        }
        test.assertTrue(vault.entries().stream().mapToLong(Vault.Entry::count).sum() == 72, "All 72 sided transfers reach one vault exactly once");
        // Real vanilla hopper block entities: feed a non-anchor from above and from the side.
        BlockPos top = anchor.west().above(2);
        BlockPos side = anchor.east().south(2);
        BlockPos below = anchor.below();
        world.setBlock(top, Blocks.HOPPER.defaultBlockState()
            .setValue(net.minecraft.world.level.block.HopperBlock.FACING, Direction.DOWN), Block.UPDATE_ALL);
        world.setBlock(side, Blocks.HOPPER.defaultBlockState()
            .setValue(net.minecraft.world.level.block.HopperBlock.FACING, Direction.WEST), Block.UPDATE_ALL);
        world.setBlock(below, Blocks.HOPPER.defaultBlockState(), Block.UPDATE_ALL);
        var topHopper = (net.minecraft.world.level.block.entity.HopperBlockEntity) world.getBlockEntity(top);
        var sideHopper = (net.minecraft.world.level.block.entity.HopperBlockEntity) world.getBlockEntity(side);
        var bottomHopper = (net.minecraft.world.level.block.entity.HopperBlockEntity) world.getBlockEntity(below);
        topHopper.setItem(0, new ItemStack(Items.APPLE, 3));
        sideHopper.setItem(0, new ItemStack(Items.BREAD, 3));
        test.runAfterDelay(60, () -> {
            test.assertTrue(topHopper.isEmpty() && sideHopper.isEmpty(), "Actual hoppers feed top and side");
            test.assertTrue(bottomHopper.isEmpty(), "Hopper below cannot extract");
            test.assertTrue(vault.entries().stream().mapToLong(Vault.Entry::count).sum() == 78,
                "All hopper items arrive exactly once");
            test.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void insertPortPreservesRemainder(GameTestHelper test) {
        Vault vault = vault(test);
        ItemStack stone = new ItemStack(Items.COBBLESTONE);
        vault.insert(stone, 270 * 64 - 2);
        var port = vault.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP).orElseThrow(AssertionError::new);
        ItemStack input = stone.copyWithCount(10);
        test.assertTrue(port.insertItem(0, input, true).getCount() == 8
            && vault.insertionAmount(stone, 64) == 2, "Simulation does not fill the vault");
        test.assertTrue(port.insertItem(0, input, false).getCount() == 8 && input.getCount() == 10,
            "Only available space is consumed");
        test.assertTrue(port.insertItem(0, input, false).getCount() == 10,
            "Full vault returns all items to the source");
        test.assertTrue(vault.used() == vault.capacity(), "Capacity is respected");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void legacyCrateRemainsUsable(GameTestHelper test) {
        var world = test.getLevel();
        BlockPos origin = test.absolutePos(new BlockPos(6, 2, 4));
        for (int i = 0; i < 8; i++) {
            BlockPos pos = origin.west(i % 4).above(i / 4);
            world.setBlock(pos, Storage.BLOCK.get().defaultBlockState().setValue(ContainerBlock.PART, i), Block.UPDATE_ALL);
        }
        var vault = (Vault) world.getBlockEntity(origin);
        test.assertTrue(vault != null && vault.insert(new ItemStack(Items.APPLE), 100) == 100
            && vault.entries().size() == 1, "The original anchor still loads and aggregates over-stack stock");
        var player = test.makeMockSurvivalPlayer();
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
        BlockPos part = origin.west(1).above();
        var state = world.getBlockState(part);
        test.assertTrue(state.onDestroyedByPlayer(world, part, player, true, state.getFluidState()), "Legacy monitor can disassemble the crate");
        for (int i = 0; i < 8; i++) {
            test.assertTrue(world.getBlockState(origin.west(i % 4).above(i / 4)).isAir(), "No legacy orphan blocks");
        }
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void mixedSourceCrafting(GameTestHelper test) {
        var world = test.getLevel();
        var player = new net.minecraft.server.level.ServerPlayer(world.getServer(), world,
            new com.mojang.authlib.GameProfile(UUID.randomUUID(), "craft-test"));
        Vault vault = vault(test);
        var inventory = player.getInventory();
        player.connection = new net.minecraft.server.network.ServerGamePacketListenerImpl(world.getServer(),
            new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND), player);
        var workbench = new TerminalMenu(9, inventory, vault);
        player.containerMenu = workbench;
        var center = vault.getBlockPos().getCenter();
        player.moveTo(center.x + 2, center.y, center.z, 0, 0);
        inventory.setItem(0, new ItemStack(Items.STICK, 2));
        vault.insert(new ItemStack(Items.IRON_INGOT), 3);
        var recipe = world.getRecipeManager().byKey(new net.minecraft.resources.ResourceLocation("minecraft", "iron_pickaxe"))
            .orElseThrow();
        workbench.handlePlacement(false, recipe, player);
        test.assertTrue(vault.used() == 0 && !inventory.contains(new ItemStack(Items.STICK)),
            "Vanilla recipe placement debits the crate and player inventory");
        test.assertTrue(workbench.getSlot(0).getItem().is(Items.IRON_PICKAXE),
            "The vanilla result slot assembles the selected recipe");
        test.assertTrue(workbench.getSlot(5).remove(1).is(Items.STICK), "The center stick was removed");
        test.assertTrue(workbench.getSlot(0).getItem().isEmpty(), "Removing an ingredient removes the result");
        inventory.setItem(0, new ItemStack(Items.STICK, 5));
        vault.insert(new ItemStack(Items.IRON_INGOT), 6);
        workbench.handlePlacement(true, recipe, player);
        test.assertTrue(workbench.getSlot(1).getItem().getCount() == 3 && workbench.getSlot(5).getItem().getCount() == 3,
            "The recipe book fills the maximum using staged, player and crate ingredients");
        test.assertTrue(workbench.getSlot(0).getItem().is(Items.IRON_PICKAXE) && vault.used() == 0,
            "Batch placement preserves the crafting output and debits the crate");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void vanillaLinkedCrafting(GameTestHelper test) {
        var world = test.getLevel();
        var player = new net.minecraft.server.level.ServerPlayer(world.getServer(), world,
            new com.mojang.authlib.GameProfile(UUID.randomUUID(), "linked-craft-test"));
        player.connection = new net.minecraft.server.network.ServerGamePacketListenerImpl(world.getServer(),
            new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND), player);
        Vault vault = vault(test);
        var center = vault.getBlockPos().getCenter();
        player.moveTo(center.x + 2, center.y, center.z, 0, 0);
        TerminalMenu terminal = new TerminalMenu(9, player.getInventory(), vault);
        LinkedCraftingMenu crafting = new LinkedCraftingMenu(10, player.getInventory(), terminal);
        player.containerMenu = crafting;
        test.assertTrue(crafting.getType() == net.minecraft.world.inventory.MenuType.CRAFTING
            && crafting.slots.size() == 46, "Uses real vanilla menu type and slot layout");
        test.assertTrue(crafting.stillValid(player), "Local vault authorizes crafting");
        player.getInventory().setItem(0, new ItemStack(Items.STICK, 2));
        vault.insert(new ItemStack(Items.IRON_INGOT), 3);
        var recipe = world.getRecipeManager().byKey(new net.minecraft.resources.ResourceLocation("minecraft", "iron_pickaxe")).orElseThrow();
        crafting.handlePlacement(false, recipe, player);
        test.assertTrue(vault.used() == 0 && !player.getInventory().contains(new ItemStack(Items.STICK))
            && crafting.getSlot(0).getItem().is(Items.IRON_PICKAXE), "Native grid uses inventory and vault");
        crafting.removed(player);
        test.assertTrue(player.getInventory().contains(new ItemStack(Items.STICK))
            && player.getInventory().contains(new ItemStack(Items.IRON_INGOT)), "Closing returns unused grid items");
        vault.lock.claim(UUID.randomUUID());
        vault.lock.set(1234);
        test.assertTrue(!crafting.stillValid(player), "PIN changes invalidate unauthorized crafting");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void enderDirectoryAndTransfer(GameTestHelper test) {
        var world = test.getLevel();
        var player = new net.minecraft.server.level.ServerPlayer(world.getServer(), world,
            new com.mojang.authlib.GameProfile(UUID.randomUUID(), "ender-test"));
        var stranger = new net.minecraft.server.level.ServerPlayer(world.getServer(), world,
            new com.mojang.authlib.GameProfile(UUID.randomUUID(), "other-test"));
        Vault source = vault(test);
        source.lock.claim(player.getUUID());
        EnderDirectory directory = EnderDirectory.get(world.getServer());
        test.assertTrue(directory.install(player, source), "Owner activates Ender upgrade");
        test.assertTrue(!directory.install(stranger, source) && directory.resolve(stranger) == null,
            "Another player cannot access the personal Ender link");
        test.assertTrue(directory.resolve(player) == source && !directory.install(player, source),
            "Owner resolves the original vault and cannot install twice");
        EnderDirectory restored = EnderDirectory.load(directory.save(new CompoundTag()));
        test.assertTrue(restored.resolve(player) == source, "Ender link persists across save/load");
        Vault target = new Vault(source.getBlockPos().offset(1,0,0), source.getBlockState());
        ItemStack marked = new ItemStack(Items.DIAMOND);
        marked.setHoverName(net.minecraft.network.chat.Component.literal("Keep NBT"));
        target.insert(new ItemStack(Items.COBBLESTONE), 269 * 64);
        source.insert(marked, 70);
        test.assertTrue(source.transferTo(target) == 64 && source.entries().iterator().next().count() == 6,
            "Partial transfer conserves items when destination fills");
        test.assertTrue(target.entries().stream().anyMatch(e -> ItemStack.isSameItemSameTags(e.item(), marked) && e.count() == 64),
            "Named item NBT survives transfer");
        test.assertTrue(source.transferTo(target) == 0 && source.transferTo(source) == 0,
            "Full destination and self-transfer are safe");
        directory.remove(source);
        test.assertTrue(directory.resolve(player) == null, "Removed vault loses Ender access");
        test.succeed();
    }

    private static Vault vault(GameTestHelper test) {
        BlockPos pos = test.absolutePos(new BlockPos(3, 2, 3));
        test.getLevel().setBlock(pos, Storage.BLOCK.get().defaultBlockState(), Block.UPDATE_ALL);
        return (Vault) test.getLevel().getBlockEntity(pos);
    }
}
