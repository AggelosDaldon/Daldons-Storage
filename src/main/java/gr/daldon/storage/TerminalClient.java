package gr.daldon.storage;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.entity.player.StackedContents;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.*;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import static gr.daldon.storage.TerminalNetwork.*;

@Mod.EventBusSubscriber(modid = Storage.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class TerminalClient {
    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            MenuScreens.register(Storage.MENU.get(), Screen::new);

            Storage.KITS.forEach(kit -> net.minecraft.client.renderer.item.ItemProperties.register(kit.get(),
                Storage.id("paint"), (stack, level, entity, seed) -> stack.hasTag() ? stack.getTag().getInt("Paint") : 0));
        });
    }

    static void update(Update update) {
        var player = Minecraft.getInstance().player;
        if (player == null || player.containerMenu.containerId != update.menu()) return;
        if (player.containerMenu instanceof TerminalMenu menu) menu.receive(update);
        else if (player.containerMenu instanceof net.minecraft.world.inventory.CraftingMenu menu) receiveCrafting(menu, update);
    }

    private static net.minecraft.world.inventory.CraftingMenu linkedMenu;
    private static List<Row> linkedStock = List.of();
    private static final List<Row> pendingStock = new ArrayList<>();
    private static long pendingRevision = Long.MIN_VALUE;
    private static final Map<net.minecraft.client.gui.screens.Screen, Button> backButtons = new WeakHashMap<>();

    private static void craftingScreenInit(net.minecraftforge.client.event.ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof net.minecraft.client.gui.screens.inventory.CraftingScreen screen)) return;
        var menu = screen.getMenu();
        if (linkedMenu != menu) {
            linkedMenu = null;
            linkedStock = List.of();
            pendingStock.clear();
            pendingRevision = Long.MIN_VALUE;
        }
        Button back = new WoodButton(Math.max(4, screen.width - 80), 5, 75, 18, "Storage", button -> {
            if (linkedMenu == menu)
                CHANNEL.sendToServer(new Action(menu.containerId, BACK_STORAGE, 0, 0));
        });
        back.visible = linkedMenu == menu;
        back.active = back.visible;
        backButtons.put(screen, back);
        event.addListener(back);
    }

    private static void receiveCrafting(net.minecraft.world.inventory.CraftingMenu menu, Update update) {
        if (update.kind() == CRAFT_RESET) {
            if (linkedMenu != menu) linkedStock = List.of();
            linkedMenu = menu;
            pendingRevision = update.revision();
            pendingStock.clear();
        } else if (linkedMenu == menu && pendingRevision == update.revision()) {
            if (update.kind() == CRAFT_STOCK) pendingStock.addAll(update.rows());
            if (update.kind() == CRAFT_COMPLETE) {
                linkedStock = List.copyOf(pendingStock);
                pendingStock.clear();
                pendingRevision = Long.MIN_VALUE;
                var minecraft = Minecraft.getInstance();
                if (minecraft.player != null) minecraft.player.getInventory().setChanged();
                Button back = backButtons.get(minecraft.screen);
                if (back != null) back.active = back.visible = true;
            }
        }
    }

    // Invoked only by our client mixin on the actual vanilla CraftingMenu.
    public static void appendLinkedCraftingStock(net.minecraft.world.inventory.CraftingMenu menu, StackedContents contents) {
        if (menu != linkedMenu || Minecraft.getInstance().player == null
            || Minecraft.getInstance().player.containerMenu != menu) return;
        for (Row row : linkedStock) {
            int amount = (int)Math.min(row.count(), 9L * row.item().getMaxStackSize());
            if (amount > 0) contents.accountStack(row.item().copyWithCount(amount), amount);
        }
    }

    private record Category(String name, ItemStack icon, Set<Item> items, String namespace) {}
    private record Indexed(int index, Row row) {}

    private static final class WoodButton extends Button {
        WoodButton(int x, int y, int w, int h, String text, Button.OnPress press) {
            super(x, y, w, h, Component.literal(text), press, DEFAULT_NARRATION);
        }

        @Override public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            int edge = active ? 0xffc7a576 : 0xff7c6b56;
            int face = !active ? 0xff574c3c : isHoveredOrFocused() ? 0xffad865a : 0xff79583d;
            graphics.fill(x, y, x + w, y + h, 0xff37291e);
            graphics.fill(x + 1, y + 1, x + w - 1, y + h - 1, face);
            graphics.fill(x + 1, y + 1, x + w - 1, y + 2, edge);
            graphics.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, 0xff523b2b);
            graphics.drawCenteredString(Minecraft.getInstance().font, getMessage(),
                x + w / 2, y + (h - 8) / 2, active ? 0xfff5e8d1 : 0xffb5aa99);
        }
    }

    private static final class Screen extends AbstractContainerScreen<TerminalMenu> {
        private static final String[] MODES = {"All items", "Creative tabs", "By mod"};
        private final List<Indexed> visible = new ArrayList<>();
        private List<Category> categories = List.of();
        private int mode = Storage.VIEW_MODE.get();
        private int selected;
        private int tabPage;
        private int scroll;
        private int lastChanges = -1;
        private static final int PANEL_TEXT = 0xffe6e1d3;
        private record RecipeEntry(CraftingRecipe recipe, ItemStack result, boolean available) {}
        private boolean craftableOnly = true;
        private Button craftFilter;
        private int recipeTab;
        private int recipeTabPage;
        private List<Category> recipeTabs = List.of();
        private void rebuildRecipeTabs() {
            if (minecraft.level == null || minecraft.player == null) return;
            CreativeModeTabs.tryRebuildTabContents(minecraft.level.enabledFeatures(),
                minecraft.player.canUseGameMasterBlocks(), minecraft.level.registryAccess());
            List<Category> tabs = new ArrayList<>();
            for (CreativeModeTab tab : CreativeModeTabs.tabs()) {
                if (tab.getType() != CreativeModeTab.Type.CATEGORY) continue;
                Set<Item> items = new HashSet<>();
                for (ItemStack stack : tab.getDisplayItems()) items.add(stack.getItem());
                tabs.add(new Category(tab.getDisplayName().getString(), tab.getIconItem(), items, null));
            }
            recipeTabs = tabs;
            recipeTab = Math.min(recipeTab, tabs.size());
        }
        private final List<RecipeEntry> craftable = new ArrayList<>();
        private int recipeScroll;
        private int recipeCooldown;
        private int recipeFingerprint = Integer.MIN_VALUE;
        private boolean recipesDirty = true;
        private boolean packingMode;
        private boolean craftingPage;
        private boolean storagePage() { return !packingMode && !craftingPage; }
        private boolean pinOpen;
        private EditBox search;
        private EditBox pin;
        private Button submitPin;
        private Button clearPin;
        private Button packButton;
        private Button unpackButton;
        private Button previousPackPage;
        private Button nextPackPage;
        private boolean stockPage() { return !craftingPage; }
        private int stockColumns() { return packingMode ? 9 : 18; }
        private int stockWidth() { return stockColumns() * 18; }
        private int scrollX() { return 12 + stockWidth() + 3; }
        private Button modeButton;
        private Button clearGridButton;

        Screen(TerminalMenu menu, Inventory inventory, Component title) {
            super(menu, inventory, title);
            imageWidth = 350;
            imageHeight = 226;
            inventoryLabelX = 180;
            inventoryLabelY = 134;
        }

        @Override protected void init() {
            String query = search == null ? "" : search.getValue();
            super.init();
            topPos = Math.max(22, topPos);
            menu.showCraftSlots = craftingPage;
            recipesDirty = true;
            search = new EditBox(font, leftPos + 12, topPos + 17, 127, 15, Component.literal("Search"));
            search.setMaxLength(80);
            search.setHint(Component.literal("Search…"));
            search.setValue(query);
            search.setResponder(value -> { scroll = recipeScroll = 0; refresh(); recipesDirty = true; });
            addRenderableWidget(search);
            modeButton = addRenderableWidget(Button.builder(Component.empty(), button -> {
                mode = (mode + 1) % MODES.length;
                Storage.VIEW_MODE.set(mode);
                Storage.VIEW_MODE.save();
                selected = tabPage = scroll = 0;
                rebuildCategories();
                refresh();
            }).bounds(leftPos + 142, topPos + 16, 16, 17)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Change view"))).build());

            addRenderableWidget(Button.builder(Component.empty(), button -> {
                if (!menu.clientOwner && !menu.clientLocked) return;
                pinOpen = !pinOpen;
                pin.setValue("");
                if (pinOpen) setFocused(pin);
            }).bounds(leftPos + 163, topPos + 16, 16, 17)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Storage lock"))).build());
            addRenderableWidget(new WoodButton(leftPos + 187, topPos + 16, 51, 17, "Storage", button -> switchPanel(0)));
            addRenderableWidget(new WoodButton(leftPos + 241, topPos + 16, 54, 17, "Crafting", button -> switchPanel(1)));
            addRenderableWidget(new WoodButton(leftPos + 298, topPos + 16, 44, 17, "Pack", button -> switchPanel(2)));
            packButton = addRenderableWidget(new WoodButton(leftPos + 12, topPos + 201, 77, 17, "Pack Items", button -> send(PACK, 0)));
            unpackButton = addRenderableWidget(new WoodButton(leftPos + 93, topPos + 201, 76, 17, "Unpack", button -> send(UNPACK, 0)));
            previousPackPage = addRenderableWidget(new WoodButton(leftPos + 307, topPos + 48, 34, 16, "<", button -> menu.setPackingPage(menu.packingPage() - 1)));
            nextPackPage = addRenderableWidget(new WoodButton(leftPos + 307, topPos + 84, 34, 16, ">", button -> menu.setPackingPage(menu.packingPage() + 1)));
            craftFilter = addRenderableWidget(new WoodButton(leftPos + 12, topPos + 179, 150, 17, "Craftable only", button -> {
                craftableOnly = !craftableOnly;
                button.setMessage(Component.literal(craftableOnly ? "Craftable only" : "All recipes"));
                recipeScroll = 0;
                recipesDirty = true;
            }));
            clearGridButton = addRenderableWidget(new WoodButton(leftPos + 212, topPos + 112, 77, 16, "Clear grid", button -> send(CLEAR_GRID, 0)));
            pin = new EditBox(font, leftPos + 72, topPos + 69, 58, 15, Component.literal("PIN"));
            pin.setMaxLength(4);
            pin.setFilter(value -> value.matches("[0-9]{0,4}"));
            pin.setFormatter((value, offset) -> Component.literal("*".repeat(value.length())).getVisualOrderText());
            pin.setHint(Component.literal("4 digits"));
            addRenderableWidget(pin);
            submitPin = addRenderableWidget(Button.builder(Component.literal("Apply"), button -> sendPin(false))
                .bounds(leftPos + 72, topPos + 86, 58, 15).build());
            clearPin = addRenderableWidget(Button.builder(Component.literal("Unlock"), button -> sendPin(true))
                .bounds(leftPos + 72, topPos + 102, 58, 15).build());
            rebuildCategories();
            if (craftingPage) rebuildRecipeTabs();
            refresh();
        }

        private void switchPanel(int page) {
            if (menu.clientLocked) return;

            packingMode = page == 2;
            scroll = 0;
            setFocused(null);
            craftingPage = page == 1;
            if (craftingPage) rebuildRecipeTabs();
            menu.showCraftSlots = craftingPage;
            menu.setPackingMode(packingMode);
            send(PACKING_MODE, packingMode ? 1 : 0);
            recipesDirty = true;
            recipeScroll = 0;
            rebuildWidgets();
        }

        private int maxRecipeScroll() { return Math.max(0, (craftable.size() + 6) / 7 - 7); }

        private RecipeEntry recipeAt(double x, double y) {
            if (!craftingPage || !inside(x, y, leftPos + 30, topPos + 38, 126, 126)) return null;
            int index = ((int)x - leftPos - 30) / 18 + (((int)y - topPos - 38) / 18 + recipeScroll) * 7;
            return index < craftable.size() ? craftable.get(index) : null;
        }

        // Do not invoke RecipeBookComponent/RecipeButton: their global mixins may
        // assume a vanilla crafting screen. The server still validates recipe placement.
        private void refreshRecipes() {
            if (minecraft.level == null || minecraft.player == null || menu.clientLocked) return;
            StackedContents contents = new StackedContents();
            minecraft.player.getInventory().fillStackedContents(contents);
            menu.fillCraftSlotsStackedContents(contents);
            String query = search.getValue().trim().toLowerCase(Locale.ROOT);
            craftable.clear();
            for (CraftingRecipe recipe : minecraft.level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING)) {
                if (recipe.isSpecial() || !recipe.canCraftInDimensions(3, 3)) continue;
                try {
                    ItemStack output = recipe.getResultItem(minecraft.level.registryAccess());
                    if (output.isEmpty() || !output.isItemEnabled(minecraft.level.enabledFeatures())) continue;
                    var id = BuiltInRegistries.ITEM.getKey(output.getItem());
                    if (recipeTab > 0 && !recipeTabs.get(recipeTab - 1).items().contains(output.getItem())) continue;
                    if (!query.isEmpty() && !output.getHoverName().getString().toLowerCase(Locale.ROOT).contains(query)
                        && !recipe.getId().toString().contains(query)
                        && !(query.startsWith("@") && id.getNamespace().contains(query.substring(1)))) continue;
                    boolean available = contents.canCraft(recipe, null);
                    if (available || !craftableOnly) craftable.add(new RecipeEntry(recipe, output.copy(), available));
                } catch (RuntimeException ignored) {
                    // Unsupported custom recipe previews must not crash the entire terminal.
                }
            }
            craftable.sort(Comparator.comparing((RecipeEntry e) -> e.result().getHoverName().getString(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(e -> e.recipe().getId().toString()));
            recipeScroll = Math.min(recipeScroll, maxRecipeScroll());
            recipesDirty = false;
        }

        private void sendPin(boolean clear) {
            if (clear || pin.getValue().length() == 4) {
                send(clear ? CLEAR_PIN : PIN, clear ? 0 : Integer.parseInt(pin.getValue()));
                pin.setValue("");
                pinOpen = false;
            }
        }

        private void send(int kind, int index) {
            CHANNEL.sendToServer(new Action(menu.containerId, kind, menu.clientRevision, index));
        }

        @Override protected void containerTick() {
            super.containerTick();
            if (craftingPage && !menu.clientLocked && !pinOpen && minecraft.player != null) {
                int fingerprint = menu.clientChanges;
                for (int i = 1; i < TerminalMenu.INVENTORY_END; i++) {
                    ItemStack item = menu.getSlot(i).getItem();
                    fingerprint = 31 * fingerprint + item.getCount();
                    fingerprint = 31 * fingerprint + item.getItem().hashCode();
                    fingerprint = 31 * fingerprint + Objects.hashCode(item.getTag());
                }
                if (fingerprint != recipeFingerprint) {
                    recipeFingerprint = fingerprint;
                    recipesDirty = true;
                }
                if (--recipeCooldown <= 0 && recipesDirty) {
                    refreshRecipes();
                    recipeCooldown = 5;
                }
            }
            if (lastChanges == menu.clientChanges) return;
            lastChanges = menu.clientChanges;
            if (mode == 2) rebuildCategories();
            refresh();
        }

        private void rebuildCategories() {
            String previous = selected > 0 && selected <= categories.size() ? categories.get(selected - 1).name() : "";
            List<Category> tabs = new ArrayList<>();
            if (mode == 1 && minecraft.level != null && minecraft.player != null) {
                CreativeModeTabs.tryRebuildTabContents(minecraft.level.enabledFeatures(),
                    minecraft.player.canUseGameMasterBlocks(), minecraft.level.registryAccess());
                for (CreativeModeTab tab : CreativeModeTabs.tabs()) {
                    if (tab.getType() != CreativeModeTab.Type.CATEGORY) continue;
                    Set<Item> items = new HashSet<>();
                    for (ItemStack stack : tab.getDisplayItems()) items.add(stack.getItem());
                    tabs.add(new Category(tab.getDisplayName().getString(), tab.getIconItem(), items, null));
                }
            } else if (mode == 2) {
                Map<String, ItemStack> namespaces = new TreeMap<>();
                for (Row row : menu.clientStock) {
                    var id = BuiltInRegistries.ITEM.getKey(row.item().getItem());
                    namespaces.putIfAbsent(id.getNamespace(), row.item());
                }
                namespaces.forEach((namespace, icon) -> tabs.add(new Category(ModList.get().getModContainerById(namespace)
                    .map(mod -> mod.getModInfo().getDisplayName()).orElse(namespace), icon, Set.of(), namespace)));
            }
            categories = tabs;
            selected = 0;
            for (int i = 0; i < tabs.size(); i++) {
                if (tabs.get(i).name().equals(previous)) { selected = i + 1; break; }
            }
            tabPage = Math.min(tabPage, tabs.size() / 6);
        }

        private void refresh() {
            visible.clear();
            if (search == null) return;
            String query = search.getValue().trim().toLowerCase(Locale.ROOT);
            List<Row> rows = menu.clientStock;
            Category category = selected > 0 && selected <= categories.size() ? categories.get(selected - 1) : null;
            for (int i = 0; i < rows.size(); i++) {
                Row row = rows.get(i);
                ItemStack stack = row.item();
                var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
                if (category != null && (category.namespace() == null ? !category.items().contains(stack.getItem())
                    : !category.namespace().equals(id.getNamespace()))) continue;
                if (!query.isEmpty() && !(stack.getHoverName().getString().toLowerCase(Locale.ROOT).contains(query)
                    || id.toString().contains(query)
                    || query.startsWith("@") && id.getNamespace().contains(query.substring(1)))) continue;
                visible.add(new Indexed(i, row));
            }
            visible.sort(Comparator.comparing(entry -> entry.row().item().getHoverName().getString(), String.CASE_INSENSITIVE_ORDER));
            scroll = Math.min(scroll, maxScroll());

        }

        private int maxScroll() { return Math.max(0, (visible.size() + stockColumns() - 1) / stockColumns() - 5); }

        @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
            renderBackground(graphics);
            boolean locked = menu.clientLocked || pinOpen;
            search.visible = !locked;
            modeButton.visible = !locked && stockPage();
            pin.visible = submitPin.visible = locked || pinOpen;
            clearPin.visible = pinOpen && menu.clientOwner && !menu.clientLocked;
            clearPin.active = menu.clientPinSet;
            menu.setPackingPage(menu.packingPage());
            packButton.visible = unpackButton.visible = packingMode && !locked;
            previousPackPage.visible = nextPackPage.visible = packingMode && !locked && menu.packingPageCount() > 1;
            previousPackPage.active = menu.packingPage() > 0;
            nextPackPage.active = menu.packingPage() + 1 < menu.packingPageCount();
            unpackButton.active = !locked && menu.slots.get(TerminalMenu.INVENTORY_END + Packing.INPUT).hasItem()
                && !menu.slots.get(TerminalMenu.INVENTORY_END + Packing.OUTPUT).hasItem();
            craftFilter.visible = craftingPage && !locked;
            clearGridButton.visible = craftingPage && !locked;
            clearGridButton.active = menu.hasCraftIngredients();
            packButton.active = !locked && menu.slots.get(TerminalMenu.INVENTORY_END + Packing.INPUT).hasItem()
                && !menu.slots.get(TerminalMenu.INVENTORY_END + Packing.OUTPUT).hasItem()
                && menu.slots.subList(TerminalMenu.INVENTORY_END, TerminalMenu.INVENTORY_END + Packing.INPUT)
                    .stream().anyMatch(Slot::hasItem);
            boolean showClear = clearPin.visible;
            if (locked) pin.visible = submitPin.visible = clearPin.visible = false;
            super.render(graphics, mouseX, mouseY, delta);
            controls(graphics);
            if (locked) {
                graphics.pose().pushPose();
                graphics.pose().translate(0, 0, 500);
                graphics.fill(0, 0, width, height, 0xa0000000);
                int x = leftPos + 42, y = topPos + 51;
                graphics.fill(x, y, x + 118, y + 69, 0xffc7a576);
                graphics.fill(x + 1, y + 1, x + 117, y + 68, 0xff65472f);
                graphics.drawCenteredString(font, menu.clientLocked ? "Enter PIN" : "Set PIN for others", x + 59, y + 6, PANEL_TEXT);
                pin.visible = submitPin.visible = true;
                clearPin.visible = showClear;
                pin.render(graphics, mouseX, mouseY, delta);
                submitPin.render(graphics, mouseX, mouseY, delta);
                if (showClear) clearPin.render(graphics, mouseX, mouseY, delta);
                graphics.pose().popPose();
                return;
            }
            renderTooltip(graphics, mouseX, mouseY);
            RecipeEntry recipe = locked ? null : recipeAt(mouseX, mouseY);
            if (recipe != null && menu.getCarried().isEmpty()) {
                var tips = new ArrayList<>(getTooltipFromItem(minecraft, recipe.result()));
                tips.add(Component.literal(recipe.available() ? "Click to place ingredients" : "Missing ingredients"));
                tips.add(Component.literal("Shift-click for maximum"));
                graphics.renderTooltip(font, tips, recipe.result().getTooltipImage(), mouseX, mouseY);
            }
            Indexed entry = locked ? null : entry(mouseX, mouseY);
            if (entry != null && menu.getCarried().isEmpty()) {
                var tooltip = new ArrayList<>(getTooltipFromItem(minecraft, entry.row().item()));
                tooltip.add(Component.literal(String.format(Locale.ROOT, "%,d stored", entry.row().count())));
                graphics.renderTooltip(font, tooltip, entry.row().item().getTooltipImage(), mouseX, mouseY);
            }
            if (!locked && inside(mouseX, mouseY, leftPos + 260, topPos + 3, 82, 11) && menu.clientCapacity >= 270) {
                graphics.renderTooltip(font, Component.literal(((menu.clientCapacity - 270) / 54) + " upgrades installed"), mouseX, mouseY);
            }
            int tab = tabAt(mouseX, mouseY);
            if (tab >= 0 && !locked) {
                graphics.renderTooltip(font, Component.literal(tab == 0 ? "All items" : categories.get(tab - 1).name()), mouseX, mouseY);
            }
        }

        @Override protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
            graphics.drawString(font, storagePage() ? MODES[mode] : craftingPage ? "Recipe workshop" : "Packing workshop", 21, 6, PANEL_TEXT, false);
            String capacity = menu.clientUsed + " / " + menu.clientCapacity;
            graphics.drawString(font, capacity, 342 - font.width(capacity), 6, PANEL_TEXT, false);
            graphics.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, PANEL_TEXT, false);
            if (packingMode) {
                graphics.drawString(font, "Pack: " + menu.packingCapacity() + " slots", 207, 37, PANEL_TEXT, false);
                if (menu.packingPageCount() > 1)
                    graphics.drawCenteredString(font, (menu.packingPage() + 1) + "/" + menu.packingPageCount(), 324, 68, PANEL_TEXT);
                if (menu.packingBoxSlots() > Packing.INPUT)
                    graphics.drawString(font, "Large box: pack again to fill", 12, 139, PANEL_TEXT, false);
                graphics.drawString(font, "In", 230, 109, PANEL_TEXT, false);
                graphics.drawString(font, "→", 263, 109, 0xffdcb77a, false);
                graphics.drawString(font, "Out", 303, 109, PANEL_TEXT, false);
                if (menu.packingBoxSlots() <= Packing.INPUT)
                    graphics.drawString(font, "Stored items", 12, 136, PANEL_TEXT, false);
                graphics.drawString(font, "Shift-click to stage items", 12, 151, PANEL_TEXT, false);
                graphics.drawString(font, "Place a box in the input.", 12, 163, PANEL_TEXT, false);
                graphics.drawString(font, "Unpack transfers contents", 12, 175, PANEL_TEXT, false);
                graphics.drawString(font, "into storage.", 12, 187, PANEL_TEXT, false);
            } else if (craftingPage) {
                graphics.drawString(font, craftable.size() + " recipes", 30, 167, PANEL_TEXT, false);
                graphics.drawString(font, "Crafting", 212, 44, PANEL_TEXT, false);
                graphics.drawString(font, "→", 264, 83, 0xffdcb77a, false);
            } else {
                graphics.drawString(font, "Storage capacity", 12, 138, PANEL_TEXT, false);
                graphics.drawString(font, capacity + " slots used", 12, 151, PANEL_TEXT, false);
            }

        }

        @Override protected void renderBg(GuiGraphics graphics, float delta, int mouseX, int mouseY) {
            int x = leftPos;
            int y = topPos;
            graphics.fill(x, y + 3, x + imageWidth, y + imageHeight - 3, 0xff302218);
            graphics.fill(x + 3, y, x + imageWidth - 3, y + imageHeight, 0xff302218);
            graphics.fill(x + 2, y + 2, x + imageWidth - 2, y + imageHeight - 2, 0xffa17a4f);
            graphics.fillGradient(x + 4, y + 4, x + imageWidth - 4, y + imageHeight - 4, 0xff917453, 0xff57402b);
            graphics.fill(x + 7, y + 12, x + 8, y + 217, 0xffae8956);
            int page = packingMode ? 2 : craftingPage ? 1 : 0;
            int[] starts = {187, 241, 298, 342};
            graphics.fill(x + starts[page], y + 33, x + starts[page + 1], y + 35, 0xffdcb77a);
            if (stockPage()) for (int i = 0; i < stockColumns() * 5; i++) {
                int px = x + 12 + i % stockColumns() * 18;
                int py = y + 38 + i / stockColumns() * 18;
                slot(graphics, px, py);
                int index = scroll * stockColumns() + i;
                if (menu.clientLocked || index >= visible.size()) continue;
                Row row = visible.get(index).row();
                if (inside(mouseX, mouseY, px, py, 18, 18)) graphics.fill(px + 1, py + 1, px + 17, py + 17, 0x70ffffff);
                graphics.renderItem(row.item(), px + 1, py + 1);
                graphics.renderItemDecorations(font, row.item(), px + 1, py + 1, "");
                if (row.count() > 1) drawAmount(graphics, quantity(row.count()), px + 17, py + 12);
            }
            if (craftingPage && !menu.clientLocked && !pinOpen) {
                graphics.fill(x + 27, y + 35, x + 168, y + 166, 0xff493321);
                for (int i = 0; i < 49; i++) {
                    int px = x + 30 + i % 7 * 18;
                    int py = y + 38 + i / 7 * 18;
                    slot(graphics, px, py);
                    int index = recipeScroll * 7 + i;
                    if (index >= craftable.size()) continue;
                    RecipeEntry row = craftable.get(index);
                    ItemStack result = row.result();
                    graphics.fill(px + 1, py + 1, px + 17, py + 17, row.available() ? 0xff526b40 : 0xff735044);
                    if (inside(mouseX, mouseY, px, py, 18, 18)) graphics.fill(px + 1, py + 1, px + 17, py + 17, 0x70ffffff);
                    graphics.renderItem(result, px + 1, py + 1);
                    graphics.renderItemDecorations(font, result, px + 1, py + 1);
                }
                graphics.fill(x + 158, y + 38, x + 166, y + 164, 0xff3d291b);
                int thumb = maxRecipeScroll() == 0 ? 0 : 111 * recipeScroll / maxRecipeScroll();
                graphics.fill(x + 159, y + 39 + thumb, x + 165, y + 52 + thumb, 0xffb7a176);
                for (int i = 0; i < 6; i++) {
                    int tab = recipeTabPage * 6 + i;
                    if (tab > recipeTabs.size()) break;
                    int ty = y + 38 + i * 21;
                    graphics.fill(x + 7, ty, x + 29, ty + 20, 0xff39281c);
                    graphics.fill(x + 8, ty + 1, x + 28, ty + 19, tab == recipeTab ? 0xffb4875a : 0xff79583d);
                    graphics.renderItem(tab == 0 ? new ItemStack(Items.CRAFTING_TABLE) : recipeTabs.get(tab - 1).icon(), x + 10, ty + 2);
                }
                graphics.drawString(font, "< >", x + 9, y + 165, PANEL_TEXT, false);
            }
            if (packingMode || craftingPage) {
                graphics.fill(x + 184, y + 38, x + 185, y + 125, 0xffb08a60);
            }
            graphics.fill(x + 174, y + 132, x + 344, y + 222, 0xff513b2b);
            graphics.fill(x + 175, y + 133, x + 343, y + 221, 0xff795c40);
            for (var entry : menu.slots) {
                if (entry.isActive()) slot(graphics, x + entry.x - 1, y + entry.y - 1);
            }
            if (stockPage()) {
                int sx = scrollX();
                graphics.fill(x + sx, y + 38, x + sx + 8, y + 128, 0xff3d291b);
                int thumb = maxScroll() == 0 ? 0 : 75 * scroll / maxScroll();
                graphics.fill(x + sx + 1, y + 39 + thumb, x + sx + 7, y + 52 + thumb, 0xffb7a176);
            }
            if (storagePage()) {
                graphics.fill(x + 12, y + 164, x + 166, y + 171, 0xff372719);
                int progress = menu.clientCapacity == 0 ? 0 : (int)(152L * menu.clientUsed / menu.clientCapacity);
                graphics.fill(x + 13, y + 165, x + 13 + progress, y + 170, 0xffd2a46d);
            }
            if (stockPage() && mode != 0 && !menu.clientLocked) {
                for (int pos = 0; pos < 6; pos++) {
                    int tab = tabPage * 6 + pos;
                    if (tab > categories.size()) break;
                    int tx = x + 7 + pos * 27;
                    boolean active = tab == selected;
                    boolean hovered = inside(mouseX, mouseY, tx, y - 22, 25, 22);
                    graphics.fill(tx, y - 19, tx + 25, y + 1, 0xff3b281c);
                    graphics.fill(tx + 2, y - 22, tx + 23, y - 19, 0xff3b281c);
                    graphics.fillGradient(tx + 2, y - 20, tx + 23, y + 1,
                        active ? 0xffb4875a : hovered ? 0xffa67d50 : 0xff7c5938,
                        active ? 0xff735339 : 0xff513522);
                    graphics.fill(tx + 4, y - 18, tx + 21, y - 2, 0xff5d4029);
                    if (active) graphics.fill(tx + 2, y - 1, tx + 23, y + 2, 0xffe7be81);
                    graphics.renderItem(tab == 0 ? new ItemStack(Items.CHEST) : categories.get(tab - 1).icon(), tx + 4, y - 18);
                }
                if (tabPage > 0) graphics.drawString(font, "<", x + 174, y - 15, 0xffffffff);
                if ((tabPage + 1) * 6 <= categories.size()) graphics.drawString(font, ">", x + 188, y - 15, 0xffffffff);
            }
        }

        private void controls(GuiGraphics graphics) {
            int x = leftPos;
            int y = topPos;
            int modeIcon = 0xffe6e3d5;
            if (stockPage() && !menu.clientLocked && !pinOpen) for (int col = 0; col < 3; col++) {
                for (int row = 0; row < 2; row++) {
                    int px = x + 145 + col * 4;
                    int py = y + 21 + row * 4;
                    graphics.fill(px, py, px + 3, py + 3, modeIcon);
                }
            }

            int lock = (menu.clientLocked || menu.clientPinSet) ? 0xffe0b35d : 0xffc7c7c7;
            graphics.fill(x + 169, y + 19, x + 174, y + 21, lock);
            graphics.fill(x + 168, y + 20, x + 170, y + 24, lock);
            graphics.fill(x + 173, y + 20, x + 175, y + 24, lock);
            graphics.fill(x + 167, y + 23, x + 176, y + 30, lock);
            graphics.fill(x + 171, y + 25, x + 172, y + 28, 0xff343434);
        }

        private void drawAmount(GuiGraphics graphics, String amount, int right, int y) {
            var pose = graphics.pose();
            pose.pushPose();
            pose.translate(right, y, 275);
            float scale = Math.min(1F, 15F / font.width(amount));
            pose.scale(scale, scale, 1);
            graphics.drawString(font, amount, -font.width(amount), 0, 0xffffffff, true);
            pose.popPose();
        }

        private static String quantity(long count) {
            if (count < 1000) return Long.toString(count);
            if (count < 1_000_000) return String.format(Locale.ROOT, "%.1fk", count / 1000.0).replace(".0k", "k");
            if (count < 1_000_000_000) return String.format(Locale.ROOT, "%.1fM", count / 1_000_000.0).replace(".0M", "M");
            return String.format(Locale.ROOT, "%.1fB", count / 1_000_000_000.0).replace(".0B", "B");
        }

        private static void slot(GuiGraphics graphics, int x, int y) {
            graphics.fill(x, y, x + 18, y + 18, 0xffb78d59);
            graphics.fill(x, y, x + 17, y + 17, 0xff39281c);
            graphics.fill(x + 1, y + 1, x + 17, y + 17, 0xff5b4431);
        }

        private static boolean inside(double x, double y, int left, int top, int width, int height) {
            return x >= left && y >= top && x < left + width && y < top + height;
        }

        private int tabAt(double x, double y) {
            if (!stockPage() || mode == 0 || !inside(x, y, leftPos + 7, topPos - 22, 162, 22)) return -1;
            int tab = tabPage * 6 + ((int) x - leftPos - 7) / 27;
            return tab <= categories.size() ? tab : -1;
        }

        private Indexed entry(double mouseX, double mouseY) {
            if (!stockPage() || !inside(mouseX, mouseY, leftPos + 12, topPos + 38, stockWidth(), 90)) return null;
            int index = ((int) mouseX - leftPos - 12) / 18 + (((int) mouseY - topPos - 38) / 18 + scroll) * stockColumns();
            return index < visible.size() ? visible.get(index) : null;
        }

        @Override public boolean mouseClicked(double x, double y, int button) {
            if (menu.clientLocked || pinOpen) {
                if (pin.mouseClicked(x, y, button)) { setFocused(pin); return true; }
                if (submitPin.mouseClicked(x, y, button) || clearPin.mouseClicked(x, y, button)) return true;
                if (pinOpen && !menu.clientLocked && inside(x, y, leftPos + 163, topPos + 16, 16, 17)) {
                    pinOpen = false;
                    setFocused(null);
                }
                return true;
            }
            if (craftingPage && button == 0 && inside(x, y, leftPos + 7, topPos + 38, 22, 126)) {
                int tab = recipeTabPage * 6 + ((int)y - topPos - 38) / 21;
                if (tab <= recipeTabs.size()) { recipeTab = tab; recipeScroll = 0; recipesDirty = true; }
                return true;
            }
            if (craftingPage && button == 0 && inside(x, y, leftPos + 7, topPos + 164, 22, 12)) {
                recipeTabPage = Math.max(0, Math.min(recipeTabs.size()/6, recipeTabPage + (x < leftPos + 18 ? -1 : 1)));
                return true;
            }
            if (craftingPage && inside(x, y, leftPos + 30, topPos + 38, 126, 126)) {
                RecipeEntry recipe = recipeAt(x, y);
                if (button == 0 && recipe != null && recipe.available() && minecraft.gameMode != null && menu.getCarried().isEmpty()) {
                    setFocused(null);
                    minecraft.gameMode.handlePlaceRecipe(menu.containerId, recipe.recipe(), hasShiftDown());
                    recipesDirty = true;
                }
                return true;
            }
            if (craftingPage && inside(x, y, leftPos + 158, topPos + 38, 8, 126)) {
                recipeScroll = Math.max(0, Math.min(maxRecipeScroll(), (int)Math.round((y - topPos - 42) * maxRecipeScroll() / 111)));
                return true;
            }
            if (stockPage() && mode != 0 && button == 0 && inside(x, y, leftPos + 170, topPos - 22, 31, 22)) {
                if (x < leftPos + 185) tabPage = Math.max(0, tabPage - 1);
                else tabPage = Math.min(categories.size() / 6, tabPage + 1);
                return true;
            }
            int tab = tabAt(x, y);
            if (tab >= 0 && button == 0) {
                selected = tab;
                scroll = 0;
                refresh();
                return true;
            }
            if (stockPage() && (button == 0 || button == 1) && inside(x, y, leftPos + 12, topPos + 38, stockWidth(), 90)) {
                Indexed entry = entry(x, y);
                if (!menu.getCarried().isEmpty()) send(DEPOSIT, 0);
                else if (entry != null) send(hasShiftDown() ? (packingMode ? TAKE_PACK : TAKE_INVENTORY) : button == 1 ? TAKE_HALF : TAKE, entry.index());
                return true;
            }
            if (stockPage() && inside(x, y, leftPos + scrollX(), topPos + 38, 8, 90)) {
                scroll = Math.max(0, Math.min(maxScroll(), (int) Math.round((y - topPos - 42) * maxScroll() / 75)));
                return true;
            }
            return super.mouseClicked(x, y, button);
        }

        @Override public boolean mouseScrolled(double x, double y, double amount) {
            if (menu.clientLocked || pinOpen) return true;
            if (craftingPage && !menu.clientLocked && !pinOpen && inside(x, y, leftPos + 30, topPos + 38, 136, 126)) {
                recipeScroll = Math.max(0, Math.min(maxRecipeScroll(), recipeScroll - (int)Math.signum(amount)));
                return true;
            }
            if (packingMode && !menu.clientLocked && !pinOpen && inside(x, y, leftPos + 205, topPos + 46, 138, 56)) {
                menu.setPackingPage(menu.packingPage() - (int)Math.signum(amount));
                return true;
            }
            if (stockPage() && !menu.clientLocked && inside(x, y, leftPos + 12, topPos + 38, stockWidth() + 11, 90)) {
                scroll = Math.max(0, Math.min(maxScroll(), scroll - (int) Math.signum(amount)));
                return true;
            }
            return super.mouseScrolled(x, y, amount);
        }

        @Override public boolean keyPressed(int key, int scan, int modifiers) {
            if (menu.clientLocked || pinOpen && pin.isFocused()) {
                if (key == 257 || key == 335) { sendPin(false); return true; }
                if (key != 256) return pin.keyPressed(key, scan, modifiers) || pin.canConsumeInput();
            }
            if (search.isFocused() && key != 256 && (search.keyPressed(key, scan, modifiers) || search.canConsumeInput())) return true;
            if (key == 256 && pinOpen && !menu.clientLocked) {
                pinOpen = false;
                setFocused(null);
                return true;
            }
            return super.keyPressed(key, scan, modifiers);
        }


    }
}
