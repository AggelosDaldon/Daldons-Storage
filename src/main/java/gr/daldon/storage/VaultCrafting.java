package gr.daldon.storage;

import java.util.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.crafting.IShapedRecipe;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.Level;

final class VaultCrafting {
    private record Source(ItemStack item, int slot, long count) {}
    private record Ingredients(List<Source> all, Map<Item, List<Integer>> byItem) {
        List<Integer> candidates(Ingredient ingredient) {
            if (ingredient.getClass() != Ingredient.class) {
                List<Integer> matches = new ArrayList<>();
                for (int i = 0; i < all.size(); i++) {
                    if (ingredient.test(all.get(i).item())) matches.add(i);
                }
                return matches;
            }
            Set<Item> types = new HashSet<>();
            List<Integer> matches = new ArrayList<>();
            for (ItemStack example : ingredient.getItems()) {
                if (types.add(example.getItem())) matches.addAll(byItem.getOrDefault(example.getItem(), List.of()));
            }
            Collections.sort(matches);
            return matches;
        }
    }

    private record Plan(Source[] sources, ItemStack result) {}

    static List<TerminalNetwork.Row> available(Inventory inventory, Vault vault) {
        Level level = inventory.player.level();
        Ingredients sources = sources(inventory, vault);
        List<TerminalNetwork.Row> rows = new ArrayList<>();
        for (CraftingRecipe recipe : level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING)) {
            Plan plan = plan(inventory, recipe, sources);
            if (plan != null) rows.add(new TerminalNetwork.Row(plan.result(), plan.result().getCount(), recipe.getId()));
        }
        return rows;
    }

    static void fill(Inventory inventory, Vault vault, ResourceLocation id,
                     net.minecraft.world.inventory.CraftingContainer target) {
        if (!target.isEmpty()) return;
        Level level = inventory.player.level();
        Recipe<?> found = level.getRecipeManager().byKey(id).orElse(null);
        if (!(found instanceof CraftingRecipe recipe)) return;
        Plan plan = plan(inventory, recipe, sources(inventory, vault));
        if (plan == null) return;
        for (int i = 0; i < plan.sources().length; i++) {
            Source source = plan.sources()[i];
            if (source == null) continue;
            ItemStack stack = source.item().copyWithCount(1);
            if (source.slot() >= 0) inventory.removeItem(source.slot(), 1);
            else vault.extract(source.item(), 1);
            target.setItem(i, stack);
        }
        inventory.setChanged();
    }

    private static Ingredients sources(Inventory inventory, Vault vault) {
        List<Source> sources = new ArrayList<>();
        for (int index = 0; index < inventory.items.size(); index++) {
            ItemStack item = inventory.items.get(index);
            if (!item.isEmpty()) sources.add(new Source(item, index, item.getCount()));
        }
        for (Vault.Entry entry : vault.entries()) sources.add(new Source(entry.item(), -1, entry.count()));
        Map<Item, List<Integer>> byItem = new HashMap<>();
        for (int i = 0; i < sources.size(); i++) {
            byItem.computeIfAbsent(sources.get(i).item().getItem(), item -> new ArrayList<>()).add(i);
        }
        return new Ingredients(sources, byItem);
    }

    private static Plan plan(Inventory inventory, CraftingRecipe recipe, Ingredients sources) {
        if (recipe.isSpecial() || !recipe.canCraftInDimensions(3, 3)) return null;
        var ingredients = recipe.getIngredients();
        if (ingredients.isEmpty() || ingredients.size() > 9) return null;
        int stride = recipe instanceof IShapedRecipe<?> shaped ? shaped.getRecipeWidth() : 3;
        if (stride < 1 || stride > 3) return null;
        List<Integer> positions = new ArrayList<>();
        List<List<Integer>> choices = new ArrayList<>();
        for (int index = 0; index < ingredients.size(); index++) {
            Ingredient ingredient = ingredients.get(index);
            if (ingredient.isEmpty()) continue;
            int pos = index / stride * 3 + index % stride;
            if (pos >= 9) return null;
            List<Integer> matches = sources.candidates(ingredient);
            if (matches.isEmpty()) return null;
            positions.add(pos);
            choices.add(matches);
        }
        if (positions.isEmpty()) return null;
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < positions.size(); i++) order.add(i);
        order.sort(Comparator.comparingInt(i -> choices.get(i).size()));
        long[] remaining = sources.all().stream().mapToLong(Source::count).toArray();
        Source[] selected = new Source[9];
        TerminalMenu menu = (TerminalMenu) inventory.player.containerMenu;
        var grid = new TransientCraftingContainer(menu, 3, 3);
        return assign(inventory.player.level(), recipe, sources.all(), positions, choices, order,
            remaining, selected, grid, new int[] {30_000}, 0);
    }

    private static Plan assign(Level level, CraftingRecipe recipe, List<Source> sources,
                               List<Integer> positions, List<List<Integer>> choices, List<Integer> order,
                               long[] remaining, Source[] selected, TransientCraftingContainer grid,
                               int[] budget, int depth) {
        if (--budget[0] < 0) return null;
        if (depth == order.size()) {
            if (!recipe.matches(grid, level)) return null;
            ItemStack output = recipe.assemble(grid, level.registryAccess());
            return output.isEmpty() || !output.isItemEnabled(level.enabledFeatures()) ? null : new Plan(selected, output);
        }
        int index = order.get(depth);
        int position = positions.get(index);
        for (int candidate : choices.get(index)) {
            if (remaining[candidate] == 0) continue;
            Source source = sources.get(candidate);
            remaining[candidate]--;
            selected[position] = source;
            grid.setItem(position, source.item().copyWithCount(1));
            Plan plan = assign(level, recipe, sources, positions, choices, order, remaining, selected, grid, budget, depth + 1);
            if (plan != null) return plan;
            remaining[candidate]++;
            if (budget[0] <= 0) break;
        }
        selected[position] = null;
        grid.setItem(position, ItemStack.EMPTY);
        return null;
    }
}
