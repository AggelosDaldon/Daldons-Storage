package gr.daldon.storage;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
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
        if (player != null && player.containerMenu instanceof TerminalMenu menu && menu.containerId == update.menu()) {
            menu.receive(update);
        }
    }

    private record Category(String name, ItemStack icon, Set<Item> items, String namespace) {}
    private record Indexed(int index, Row row) {}

    private static final class Screen extends AbstractContainerScreen<TerminalMenu> {
        private static final String[] MODES = {"All items", "Creative tabs", "By mod"};
        private final List<Indexed> visible = new ArrayList<>();
        private List<Category> categories = List.of();
        private int mode = Storage.VIEW_MODE.get();
        private int selected;
        private int tabPage;
        private int scroll;
        private int lastChanges = -1;
        private boolean crafting;
        private boolean pinOpen;
        private EditBox search;
        private EditBox pin;
        private Button submitPin;
        private Button clearPin;
        private Row selectedRecipe;
        private Button craftButton;
        private Button packButton;

        Screen(TerminalMenu menu, Inventory inventory, Component title) {
            super(menu, inventory, title);
            imageWidth = 278;
            imageHeight = 218;
            inventoryLabelX = 21;
            inventoryLabelY = 128;
        }

        @Override protected void init() {
            String query = search == null ? "" : search.getValue();
            super.init();
            topPos = Math.max(22, topPos);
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
                crafting = !crafting;
                scroll = 0;
                selectedRecipe = null;
                send(crafting ? CRAFT_MODE : LEAVE_CRAFT, 0, null);
                refresh();
            }).bounds(leftPos + 168, topPos + 16, 16, 17)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Storage / Crafting"))).build());
            addRenderableWidget(Button.builder(Component.empty(), button -> {
                if (!menu.clientOwner && !menu.clientLocked) return;
                pinOpen = !pinOpen;
                pin.setValue("");
                if (pinOpen) setFocused(pin);
            }).bounds(leftPos + 186, topPos + 16, 16, 17)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Storage lock"))).build());
            packButton = addRenderableWidget(Button.builder(Component.literal("Pack Items"), button -> send(PACK, 0, null))
                .bounds(leftPos + 206, topPos + 174, 64, 18).build());
            craftButton = addRenderableWidget(Button.builder(Component.literal("Craft"), button -> {
                if (selectedRecipe != null) send(CRAFT, 0, selectedRecipe.recipe());
            }).bounds(leftPos + 151, topPos + 112, 33, 15).build());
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

        private void sendPin(boolean clear) {
            if (clear || pin.getValue().length() == 4) {
                send(clear ? CLEAR_PIN : PIN, clear ? 0 : Integer.parseInt(pin.getValue()), null);
                pin.setValue("");
                pinOpen = false;
            }
        }

        private void send(int kind, int index, net.minecraft.resources.ResourceLocation recipe) {
            CHANNEL.sendToServer(new Action(menu.containerId, kind, menu.clientRevision, index, recipe));
        }

        @Override protected void containerTick() {
            super.containerTick();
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
            List<Row> rows = crafting ? menu.clientRecipes : menu.clientStock;
            Category category = !crafting && selected > 0 && selected <= categories.size() ? categories.get(selected - 1) : null;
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
            if (selectedRecipe != null && menu.clientRecipes.stream().noneMatch(r -> r.recipe().equals(selectedRecipe.recipe()))) {
                selectedRecipe = null;
            }
        }

        private int maxScroll() { return Math.max(0, (visible.size() + 8) / 9 - (crafting ? 4 : 5)); }

        @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
            renderBackground(graphics);
            boolean locked = menu.clientLocked || pinOpen;
            search.visible = !locked;
            pin.visible = submitPin.visible = locked || pinOpen;
            clearPin.visible = pinOpen && menu.clientOwner && !menu.clientLocked;
            clearPin.active = menu.clientPinSet;
            craftButton.visible = crafting && !locked;
            craftButton.active = selectedRecipe != null;
            packButton.active = !locked && menu.slots.get(36 + Packing.INPUT).hasItem()
                && !menu.slots.get(36 + Packing.OUTPUT).hasItem()
                && menu.slots.subList(36, 36 + Packing.INPUT).stream().anyMatch(net.minecraft.world.inventory.Slot::hasItem);
            super.render(graphics, mouseX, mouseY, delta);
            controls(graphics);
            renderTooltip(graphics, mouseX, mouseY);
            Indexed entry = locked ? null : entry(mouseX, mouseY);
            if (entry != null && menu.getCarried().isEmpty()) {
                var tooltip = new ArrayList<>(getTooltipFromItem(minecraft, entry.row().item()));
                tooltip.add(Component.literal(crafting ? "Click to select" : String.format(Locale.ROOT, "%,d stored", entry.row().count())));
                if (crafting && minecraft.level != null) {
                    var recipe = minecraft.level.getRecipeManager().byKey(entry.row().recipe()).orElse(null);
                    if (recipe != null) {
                        var ingredients = new LinkedHashMap<String, Integer>();
                        for (var ingredient : recipe.getIngredients()) {
                            ItemStack[] examples = ingredient.getItems();
                            if (examples.length == 0) continue;
                            String name = examples[0].getHoverName().getString();
                            if (examples.length > 1) name += " (+" + (examples.length - 1) + " variants)";
                            ingredients.merge(name, 1, Integer::sum);
                        }
                        ingredients.forEach((name, amount) -> tooltip.add(Component.literal(amount + " × " + name)));
                    }
                }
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
            graphics.drawString(font, crafting ? "Crafting" : MODES[mode], 21, 6, 0x404040, false);
            String capacity = menu.clientUsed + " / " + menu.clientCapacity;
            graphics.drawString(font, capacity, 184 - font.width(capacity), 6, 0x404040, false);
            graphics.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, 0x404040, false);
            graphics.drawString(font, "Packing", 209, 36, 0x404040, false);
            graphics.drawString(font, "In   →  Out", 210, 146, 0x404040, false);
            if (crafting && selectedRecipe != null && !menu.clientLocked) {
                graphics.renderItem(selectedRecipe.item(), 21, 111);
                String label = font.plainSubstrByWidth(selectedRecipe.item().getHoverName().getString(), 107);
                graphics.drawString(font, label, 40, 115, 0x404040, false);
            }
        }

        @Override protected void renderBg(GuiGraphics graphics, float delta, int mouseX, int mouseY) {
            int x = leftPos;
            int y = topPos;
            graphics.fill(x, y, x + imageWidth, y + imageHeight, 0xff171717);
            graphics.fill(x + 1, y + 1, x + imageWidth - 2, y + imageHeight - 2, 0xffffffff);
            graphics.fill(x + 3, y + 3, x + imageWidth - 3, y + imageHeight - 3, 0xffc6c6c6);
            graphics.fill(x + 201, y + 33, x + 202, y + 210, 0xff8b8b8b);
            int length = crafting ? 36 : 45;
            for (int i = 0; i < length; i++) {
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
            for (var entry : menu.slots) slot(graphics, x + entry.x - 1, y + entry.y - 1);
            graphics.fill(x + 185, y + 36, x + 194, y + 126, 0xff777777);
            int thumb = maxScroll() == 0 ? 0 : 75 * scroll / maxScroll();
            graphics.fill(x + 186, y + 37 + thumb, x + 193, y + 50 + thumb, 0xffe6e6e6);
            if (menu.clientLocked || pinOpen) {
                graphics.fill(x + 42, y + 51, x + 160, y + 120, 0xff393939);
                graphics.fill(x + 43, y + 52, x + 159, y + 119, 0xffc6c6c6);
                graphics.drawCenteredString(font, menu.clientLocked ? "Enter PIN" : "Set PIN for others", x + 101, y + 57, 0xff404040);
            }
            if (!crafting && mode != 0 && !menu.clientLocked) {
                for (int pos = 0; pos < 6; pos++) {
                    int tab = tabPage * 6 + pos;
                    if (tab > categories.size()) break;
                    int tx = x + 7 + pos * 27;
                    graphics.fill(tx, y - 22, tx + 25, y + 3, 0xff202020);
                    graphics.fill(tx + 1, y - 21, tx + 24, y + 3, tab == selected ? 0xffc6c6c6 : 0xffa4a4a4);
                    graphics.renderItem(tab == 0 ? new ItemStack(Items.CHEST) : categories.get(tab - 1).icon(), tx + 4, y - 19);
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
            graphics.renderItem(new ItemStack(Items.CRAFTING_TABLE), 0, 0);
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
            graphics.fill(x, y, x + 18, y + 18, 0xffffffff);
            graphics.fill(x, y, x + 17, y + 17, 0xff373737);
            graphics.fill(x + 1, y + 1, x + 17, y + 17, 0xff8b8b8b);
        }

        private static boolean inside(double x, double y, int left, int top, int width, int height) {
            return x >= left && y >= top && x < left + width && y < top + height;
        }

        private int tabAt(double x, double y) {
            if (crafting || mode == 0 || !inside(x, y, leftPos + 7, topPos - 22, 162, 22)) return -1;
            int tab = tabPage * 6 + ((int) x - leftPos - 7) / 27;
            return tab <= categories.size() ? tab : -1;
        }

        private Indexed entry(double mouseX, double mouseY) {
            if (!inside(mouseX, mouseY, leftPos + 20, topPos + 36, 162, crafting ? 72 : 90)) return null;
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
            if (!crafting && mode != 0 && button == 0 && inside(x, y, leftPos + 170, topPos - 22, 31, 22)) {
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
            if ((button == 0 || button == 1) && inside(x, y, leftPos + 20, topPos + 36, 162, crafting ? 72 : 90)) {
                Indexed entry = entry(x, y);
                if (crafting) selectedRecipe = entry == null ? null : entry.row();
                else if (!menu.getCarried().isEmpty()) send(DEPOSIT, 0, null);
                else if (entry != null) send(hasShiftDown() ? TAKE_INVENTORY : button == 1 ? TAKE_HALF : TAKE, entry.index(), null);
                return true;
            }
            if (inside(x, y, leftPos + 185, topPos + 36, 9, 90)) {
                scroll = Math.max(0, Math.min(maxScroll(), (int) Math.round((y - topPos - 42) * maxScroll() / 75)));
                return true;
            }
            return super.mouseClicked(x, y, button);
        }

        @Override public boolean mouseScrolled(double x, double y, double amount) {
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
            return super.keyPressed(key, scan, modifiers);
        }
    }
}
