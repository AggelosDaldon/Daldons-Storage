package gr.daldon.storage;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeUpdateListener;
import net.minecraft.world.inventory.ClickType;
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
    }

    private record Category(String name, ItemStack icon, Set<Item> items, String namespace) {}
    private record Indexed(int index, Row row) {}

    private static final class Screen extends AbstractContainerScreen<TerminalMenu> implements RecipeUpdateListener {
        private static final String[] MODES = {"All items", "Creative tabs", "By mod"};
        private final List<Indexed> visible = new ArrayList<>();
        private List<Category> categories = List.of();
        private int mode = Storage.VIEW_MODE.get();
        private int selected;
        private int tabPage;
        private int scroll;
        private int lastChanges = -1;
        private static final int PANEL_TEXT = 0xffe6e1d3;
        private final RecipeBookComponent recipeBook = new RecipeBookComponent();
        private boolean packingMode;
        private int bookX;
        private int bookY;
        private boolean pinOpen;
        private EditBox search;
        private EditBox pin;
        private Button submitPin;
        private Button clearPin;
        private Button packButton;
        private Button clearGridButton;

        Screen(TerminalMenu menu, Inventory inventory, Component title) {
            super(menu, inventory, title);
            imageWidth = 298;
            imageHeight = 218;
            inventoryLabelX = 21;
            inventoryLabelY = 128;
        }

        @Override protected void init() {
            String query = search == null ? "" : search.getValue();
            super.init();
            topPos = Math.max(22, topPos);
            boolean dock = width >= imageWidth + 182 && !packingMode
                && minecraft.player.getRecipeBook().isOpen(menu.getRecipeBookType());
            if (dock) leftPos = (width - imageWidth - 182) / 2 + 182;
            bookX = leftPos + (dock ? -151 : 26);
            bookY = topPos + 34;
            // Keep the native book open after recipe placement and position it beside our slots.
            recipeBook.init(147 + 2 * (bookX + 86), 166 + 2 * bookY, minecraft, false, menu);
            search = new EditBox(font, leftPos + 21, topPos + 17, 127, 15, Component.literal("Search"));
            search.setMaxLength(80);
            search.setHint(Component.literal("Search…"));
            search.setValue(query);
            search.setResponder(value -> { scroll = 0; refresh(); });
            addRenderableWidget(search);
            addRenderableWidget(Button.builder(Component.empty(), button -> {
                mode = (mode + 1) % MODES.length;
                Storage.VIEW_MODE.set(mode);
                Storage.VIEW_MODE.save();
                selected = tabPage = scroll = 0;
                rebuildCategories();
                refresh();
            }).bounds(leftPos + 150, topPos + 16, 16, 17)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Change view"))).build());
            addRenderableWidget(Button.builder(Component.empty(), button -> {
                if (!packingMode && !menu.clientLocked) {
                    recipeBook.toggleVisibility();
                    rebuildWidgets();
                }
            }).bounds(leftPos + 168, topPos + 16, 16, 17)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Recipe Book"))).build());
            addRenderableWidget(Button.builder(Component.empty(), button -> {
                if (!menu.clientOwner && !menu.clientLocked) return;
                pinOpen = !pinOpen;
                pin.setValue("");
                if (pinOpen) setFocused(pin);
            }).bounds(leftPos + 186, topPos + 16, 16, 17)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Storage lock"))).build());
            addRenderableWidget(Button.builder(Component.literal("Crafting"), button -> switchPanel(false))
                .bounds(leftPos + 207, topPos + 16, 43, 17).build());
            addRenderableWidget(Button.builder(Component.literal("Packing"), button -> switchPanel(true))
                .bounds(leftPos + 250, topPos + 16, 42, 17).build());
            packButton = addRenderableWidget(Button.builder(Component.literal("Pack Items"), button -> send(PACK, 0))
                .bounds(leftPos + 218, topPos + 174, 71, 18).build());
            clearGridButton = addRenderableWidget(Button.builder(Component.literal("Clear grid"), button -> send(CLEAR_GRID, 0))
                .bounds(leftPos + 212, topPos + 130, 77, 18).build());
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
            refresh();
        }

        private void switchPanel(boolean packing) {
            if (menu.clientLocked || packingMode == packing) return;
            if (packing && recipeBook.isVisible()) recipeBook.toggleVisibility();
            packingMode = packing;
            menu.setPackingMode(packing);
            send(PACKING_MODE, packing ? 1 : 0);
            rebuildWidgets();
        }

        private boolean showBook() {
            return recipeBook.isVisible() && !packingMode && !menu.clientLocked && !pinOpen;
        }

        private boolean overBook(double x, double y) {
            return showBook() && inside(x, y, bookX - 30, bookY, 177, 166);
        }

        @Override public RecipeBookComponent getRecipeBookComponent() { return recipeBook; }

        @Override public void recipesUpdated() { recipeBook.recipesUpdated(); }

        @Override protected void slotClicked(Slot slot, int slotId, int button, ClickType click) {
            super.slotClicked(slot, slotId, button, click);
            recipeBook.slotClicked(slot);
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
            recipeBook.tick();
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

        private int maxScroll() { return Math.max(0, (visible.size() + 8) / 9 - 5); }

        @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
            renderBackground(graphics);
            boolean locked = menu.clientLocked || pinOpen;
            search.visible = !locked;
            pin.visible = submitPin.visible = locked || pinOpen;
            clearPin.visible = pinOpen && menu.clientOwner && !menu.clientLocked;
            clearPin.active = menu.clientPinSet;
            packButton.visible = packingMode && !locked;
            clearGridButton.visible = !packingMode && !locked;
            clearGridButton.active = menu.hasCraftIngredients();
            packButton.active = !locked && menu.slots.get(TerminalMenu.INVENTORY_END + Packing.INPUT).hasItem()
                && !menu.slots.get(TerminalMenu.INVENTORY_END + Packing.OUTPUT).hasItem()
                && menu.slots.subList(TerminalMenu.INVENTORY_END, TerminalMenu.INVENTORY_END + Packing.INPUT)
                    .stream().anyMatch(Slot::hasItem);
            super.render(graphics, mouseX, mouseY, delta);
            controls(graphics);
            if (showBook()) {
                recipeBook.renderGhostRecipe(graphics, leftPos, topPos, true, delta);
                graphics.pose().pushPose();
                graphics.pose().translate(0, 0, 200);
                recipeBook.render(graphics, mouseX, mouseY, delta);
                recipeBook.renderTooltip(graphics, leftPos, topPos, mouseX, mouseY);
                graphics.pose().popPose();
            }
            if (!overBook(mouseX, mouseY)) renderTooltip(graphics, mouseX, mouseY);
            Indexed entry = locked || overBook(mouseX, mouseY) ? null : entry(mouseX, mouseY);
            if (entry != null && menu.getCarried().isEmpty()) {
                var tooltip = new ArrayList<>(getTooltipFromItem(minecraft, entry.row().item()));
                tooltip.add(Component.literal(String.format(Locale.ROOT, "%,d stored", entry.row().count())));
                graphics.renderTooltip(font, tooltip, entry.row().item().getTooltipImage(), mouseX, mouseY);
            }
            if (!locked && inside(mouseX, mouseY, leftPos + 100, topPos + 3, 84, 11) && menu.clientCapacity >= 270) {
                graphics.renderTooltip(font, Component.literal(((menu.clientCapacity - 270) / 27) + " upgrades installed"), mouseX, mouseY);
            }
            int tab = tabAt(mouseX, mouseY);
            if (tab >= 0 && !locked) {
                graphics.renderTooltip(font, Component.literal(tab == 0 ? "All items" : categories.get(tab - 1).name()), mouseX, mouseY);
            }
        }

        @Override protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
            graphics.drawString(font, MODES[mode], 21, 6, PANEL_TEXT, false);
            String capacity = menu.clientUsed + " / " + menu.clientCapacity;
            graphics.drawString(font, capacity, 184 - font.width(capacity), 6, PANEL_TEXT, false);
            graphics.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, PANEL_TEXT, false);
            if (packingMode) {
                graphics.drawString(font, "In   →  Out", 223, 143, PANEL_TEXT, false);
            } else {
                graphics.drawString(font, "Crafting grid", 212, 44, PANEL_TEXT, false);
                graphics.drawString(font, "→", 264, 83, 0xffdcb77a, false);
            }

        }

        @Override protected void renderBg(GuiGraphics graphics, float delta, int mouseX, int mouseY) {
            int x = leftPos;
            int y = topPos;
            graphics.fill(x, y + 3, x + imageWidth, y + imageHeight - 3, 0xff121b20);
            graphics.fill(x + 3, y, x + imageWidth - 3, y + imageHeight, 0xff121b20);
            graphics.fill(x + 2, y + 2, x + imageWidth - 2, y + imageHeight - 2, 0xff526d70);
            graphics.fillGradient(x + 4, y + 4, x + imageWidth - 4, y + imageHeight - 4, 0xff344749, 0xff253238);
            graphics.fill(x + 9, y + 12, x + 12, y + 205, 0xffae8956);
            graphics.fill(x + 205, y + 37, x + 206, y + 207, 0xff708e8b);
            graphics.fill(x + 210, y + 38, x + 292, y + 206, 0xff26363b);
            graphics.fill(x + 207 + (packingMode ? 43 : 0), y + 33,
                x + 249 + (packingMode ? 43 : 0), y + 35, 0xffdcb77a);
            for (int i = 0; i < 45; i++) {
                int px = x + 20 + i % 9 * 18;
                int py = y + 36 + i / 9 * 18;
                slot(graphics, px, py);
                int index = scroll * 9 + i;
                if (menu.clientLocked || index >= visible.size()) continue;
                Row row = visible.get(index).row();
                if (inside(mouseX, mouseY, px, py, 18, 18)) graphics.fill(px + 1, py + 1, px + 17, py + 17, 0x70ffffff);
                graphics.renderItem(row.item(), px + 1, py + 1);
                graphics.renderItemDecorations(font, row.item(), px + 1, py + 1, "");
                if (row.count() > 1) drawAmount(graphics, quantity(row.count()), px + 17, py + 12);
            }
            for (var entry : menu.slots) {
                if (entry.isActive()) slot(graphics, x + entry.x - 1, y + entry.y - 1);
            }
            graphics.fill(x + 185, y + 36, x + 194, y + 126, 0xff18262d);
            int thumb = maxScroll() == 0 ? 0 : 75 * scroll / maxScroll();
            graphics.fill(x + 186, y + 37 + thumb, x + 193, y + 50 + thumb, 0xffb7a176);
            if (menu.clientLocked || pinOpen) {
                graphics.fill(x + 42, y + 51, x + 160, y + 120, 0xff393939);
                graphics.fill(x + 43, y + 52, x + 159, y + 119, 0xff31484c);
                graphics.drawCenteredString(font, menu.clientLocked ? "Enter PIN" : "Set PIN for others", x + 101, y + 57, PANEL_TEXT);
            }
            if (mode != 0 && !menu.clientLocked) {
                for (int pos = 0; pos < 6; pos++) {
                    int tab = tabPage * 6 + pos;
                    if (tab > categories.size()) break;
                    int tx = x + 7 + pos * 27;
                    boolean active = tab == selected;
                    boolean hovered = inside(mouseX, mouseY, tx, y - 22, 25, 22);
                    graphics.fill(tx, y - 19, tx + 25, y + 1, 0xff152329);
                    graphics.fill(tx + 2, y - 22, tx + 23, y - 19, 0xff152329);
                    graphics.fillGradient(tx + 2, y - 20, tx + 23, y + 1,
                        active ? 0xffb4875a : hovered ? 0xff5d7e7b : 0xff45615e,
                        active ? 0xff735339 : 0xff2a3e42);
                    graphics.fill(tx + 4, y - 18, tx + 21, y - 2, 0xff273b40);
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
            for (int col = 0; col < 3; col++) {
                for (int row = 0; row < 2; row++) {
                    int px = x + 153 + col * 4;
                    int py = y + 21 + row * 4;
                    graphics.fill(px, py, px + 3, py + 3, modeIcon);
                }
            }
            var pose = graphics.pose();
            pose.pushPose();
            pose.translate(x + 170, y + 19, 225);
            pose.scale(0.75F, 0.75F, 1);
            graphics.renderItem(new ItemStack(Items.KNOWLEDGE_BOOK), 0, 0);
            pose.popPose();
            int lock = (menu.clientLocked || menu.clientPinSet) ? 0xffe0b35d : 0xffc7c7c7;
            graphics.fill(x + 192, y + 19, x + 197, y + 21, lock);
            graphics.fill(x + 191, y + 20, x + 193, y + 24, lock);
            graphics.fill(x + 196, y + 20, x + 198, y + 24, lock);
            graphics.fill(x + 190, y + 23, x + 199, y + 30, lock);
            graphics.fill(x + 194, y + 25, x + 195, y + 28, 0xff343434);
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
            graphics.fill(x, y, x + 18, y + 18, 0xff839c98);
            graphics.fill(x, y, x + 17, y + 17, 0xff17282e);
            graphics.fill(x + 1, y + 1, x + 17, y + 17, 0xff536f72);
        }

        private static boolean inside(double x, double y, int left, int top, int width, int height) {
            return x >= left && y >= top && x < left + width && y < top + height;
        }

        private int tabAt(double x, double y) {
            if (mode == 0 || !inside(x, y, leftPos + 7, topPos - 22, 162, 22)) return -1;
            int tab = tabPage * 6 + ((int) x - leftPos - 7) / 27;
            return tab <= categories.size() ? tab : -1;
        }

        private Indexed entry(double mouseX, double mouseY) {
            if (!inside(mouseX, mouseY, leftPos + 20, topPos + 36, 162, 90)) return null;
            int index = ((int) mouseX - leftPos - 20) / 18 + (((int) mouseY - topPos - 36) / 18 + scroll) * 9;
            return index < visible.size() ? visible.get(index) : null;
        }

        @Override public boolean mouseClicked(double x, double y, int button) {
            if (menu.clientLocked || pinOpen) {
                if (pin.mouseClicked(x, y, button)) { setFocused(pin); return true; }
                if (submitPin.mouseClicked(x, y, button) || clearPin.mouseClicked(x, y, button)) return true;
                if (pinOpen && !menu.clientLocked && inside(x, y, leftPos + 186, topPos + 16, 16, 17)) {
                    pinOpen = false;
                    setFocused(null);
                }
                return true;
            }
            if (showBook() && recipeBook.mouseClicked(x, y, button)) {
                if (search.isFocused()) setFocused(null);
                return true;
            }
            if (overBook(x, y)) return true;
            if (mode != 0 && button == 0 && inside(x, y, leftPos + 170, topPos - 22, 31, 22)) {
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
            if ((button == 0 || button == 1) && inside(x, y, leftPos + 20, topPos + 36, 162, 90)) {
                Indexed entry = entry(x, y);
                if (!menu.getCarried().isEmpty()) send(DEPOSIT, 0);
                else if (entry != null) send(hasShiftDown() ? TAKE_INVENTORY : button == 1 ? TAKE_HALF : TAKE, entry.index());
                return true;
            }
            if (inside(x, y, leftPos + 185, topPos + 36, 9, 90)) {
                scroll = Math.max(0, Math.min(maxScroll(), (int) Math.round((y - topPos - 42) * maxScroll() / 75)));
                return true;
            }
            return super.mouseClicked(x, y, button);
        }

        @Override public boolean mouseScrolled(double x, double y, double amount) {
            if (overBook(x, y)) return true;
            if (!menu.clientLocked && inside(x, y, leftPos + 20, topPos + 36, 175, 90)) {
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
            if (showBook() && recipeBook.keyPressed(key, scan, modifiers)) return true;
            return super.keyPressed(key, scan, modifiers);
        }

        @Override public boolean charTyped(char character, int modifiers) {
            if (super.charTyped(character, modifiers)) return true;
            return showBook() && recipeBook.charTyped(character, modifiers);
        }

    }
}
