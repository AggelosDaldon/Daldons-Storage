package gr.daldon.storage;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.*;

@Mod(Storage.ID)
public final class Storage {
    public static final String ID = "daldon_storage";
    private static final ForgeConfigSpec.Builder CLIENT_CONFIG = new ForgeConfigSpec.Builder();
    static final ForgeConfigSpec.IntValue VIEW_MODE = CLIENT_CONFIG.comment("0 = All items, 1 = Creative tabs, 2 = By mod")
        .defineInRange("viewMode", 0, 0, 2);
    private static final ForgeConfigSpec CLIENT_SPEC = CLIENT_CONFIG.build();
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, ID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(ForgeRegistries.MENU_TYPES, ID);
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ID);
    static final RegistryObject<TerminalBlock> TERMINAL = BLOCKS.register("terminal", TerminalBlock::new);
    static final RegistryObject<Item> TERMINAL_ITEM = ITEMS.register("terminal", () -> new BlockItem(TERMINAL.get(), new Item.Properties()));
    static final RegistryObject<TerminalBlock> ENDER_TERMINAL = BLOCKS.register("ender_terminal", TerminalBlock::new);
    static final RegistryObject<Item> ENDER_TERMINAL_ITEM = ITEMS.register("ender_terminal", () -> new BlockItem(ENDER_TERMINAL.get(), new Item.Properties()));
    static final RegistryObject<Item> ENDER_UPGRADE = ITEMS.register("ender_upgrade", () -> new Item(new Item.Properties()));
    static final RegistryObject<Item> TRANSFER = ITEMS.register("transfer_tool", () -> new Item(new Item.Properties().stacksTo(1)));
    static final RegistryObject<Item> CONNECTOR = ITEMS.register("connector", () -> new Item(new Item.Properties().stacksTo(1)));
    static final RegistryObject<BlockEntityType<TerminalBlock.Endpoint>> TERMINAL_ENTITY = ENTITIES.register("endpoint",
        () -> BlockEntityType.Builder.of(TerminalBlock.Endpoint::new, TERMINAL.get(), ENDER_TERMINAL.get()).build(null));

    static final RegistryObject<ContainerBlock> BLOCK = BLOCKS.register("container", ContainerBlock::new);
    static final java.util.List<RegistryObject<CrateKit>> KITS = java.util.stream.IntStream.range(0, CrateKit.WOODS.size())
        .mapToObj(index -> ITEMS.register(CrateKit.WOODS.get(index) + "_crate", () -> new CrateKit(index))).toList();
    static final RegistryObject<BlockEntityType<CratePart>> PART_ENTITY = ENTITIES.register("crate_part",
        () -> BlockEntityType.Builder.of(CratePart::new, BLOCK.get()).build(null));
    static final RegistryObject<Item> UPGRADE = ITEMS.register("storage_upgrade", () -> new Item(new Item.Properties()));
    static final RegistryObject<BlockEntityType<Vault>> ENTITY = ENTITIES.register("vault",
        () -> BlockEntityType.Builder.of(Vault::new, BLOCK.get()).build(null));
    static final RegistryObject<MenuType<TerminalMenu>> MENU = MENUS.register("terminal",
        () -> IForgeMenuType.create((id, inventory, data) -> new TerminalMenu(id, inventory, null)));
    static final RegistryObject<CreativeModeTab> TAB = TABS.register("storage", () -> CreativeModeTab.builder()
        .title(Component.translatable("itemGroup.daldon_storage")).icon(() -> new ItemStack(KITS.get(0).get()))
        .displayItems((params, output) -> { KITS.forEach(kit -> output.accept(kit.get())); output.accept(UPGRADE.get()); output.accept(TERMINAL_ITEM.get()); output.accept(CONNECTOR.get()); output.accept(ENDER_UPGRADE.get()); output.accept(ENDER_TERMINAL_ITEM.get()); output.accept(TRANSFER.get()); }).build());

    public Storage() {
        IEventBus bus = FMLJavaModLoadingContext.get().getModEventBus();
        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, CLIENT_SPEC);
        BLOCKS.register(bus);
        ITEMS.register(bus);
        ENTITIES.register(bus);
        MENUS.register(bus);
        TABS.register(bus);
        TerminalNetwork.register();
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(ContainerBlock::washCrate);
    }

    static ResourceLocation id(String path) {
        return new ResourceLocation(ID, path);
    }
}
