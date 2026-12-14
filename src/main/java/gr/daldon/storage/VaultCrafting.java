package gr.daldon.storage;

import java.util.*;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.Item;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.crafting.IShapedRecipe;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.Level;

final class VaultCrafting {
    private record Source(ItemStack item, int slot, long count) {}
    private record Candidate(ItemStack item, List<Source> sources, long count) {}
    private record Ingredients(List<Candidate> all, Map<Item, List<Integer>> byItem) {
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

    private record Plan(Candidate[] candidates, int amount) {}

    static boolean fill(Inventory inventory, Vault vault, Recipe<?> selected, CraftingContainer target, boolean maximum) {
        if (!(selected instanceof CraftingRecipe recipe) || recipe.isSpecial()) return false;
        Ingredients ingredients = sources(inventory, vault, target);
        int desired = recipe.matches(target, inventory.player.level())
            ? target.getItems().stream().filter(stack -> !stack.isEmpty()).mapToInt(ItemStack::getCount).min().orElse(0) + 1
            : 1;
        Plan plan = plan(inventory, recipe, ingredients, maximum ? 1 : desired);
        if (maximum && plan != null) {
            int low = 2;
            int high = 64;
            while (low <= high) {
                int middle = (low + high) / 2;
                Plan larger = plan(inventory, recipe, ingredients, middle);
                if (larger == null) high = middle - 1;
                else {
                    plan = larger;
                    low = middle + 1;
                }
            }
        }
        if (plan == null) return false;

        ItemStack[] staged = new ItemStack[9];
        for (int i = 0; i < staged.length; i++) staged[i] = target.removeItemNoUpdate(i);
        Map<Source, Long> consumed = new IdentityHashMap<>();
        for (int i = 0; i < plan.candidates().length; i++) {
            Candidate candidate = plan.candidates()[i];
            if (candidate == null) continue;
            consume(inventory, vault, staged, consumed, candidate, plan.amount());
            target.setItem(i, candidate.item().copyWithCount(plan.amount()));
        }
        for (ItemStack unused : staged) {
            if (!unused.isEmpty()) inventory.placeItemBackInInventory(unused);
        }
        inventory.setChanged();
        return true;
    }

    private static void consume(Inventory inventory, Vault vault, ItemStack[] staged, Map<Source, Long> consumed,
                                Candidate candidate, int amount) {
        int left = amount;
        for (Source source : candidate.sources()) {
            long alreadyUsed = consumed.getOrDefault(source, 0L);
            int take = (int) Math.min(left, source.count() - alreadyUsed);
            if (take == 0) continue;
            if (source.slot() >= 0) inventory.removeItem(source.slot(), take);
            else if (source.slot() == -1) vault.extract(source.item(), take);
            else staged[-source.slot() - 2].shrink(take);
            consumed.put(source, alreadyUsed + take);
            left -= take;
            if (left == 0) return;
        }
    }

    private static Ingredients sources(Inventory inventory, Vault vault, CraftingContainer target) {
        Map<CompoundTag, List<Source>> groups = new LinkedHashMap<>();
        for (int index = 0; index < target.getContainerSize(); index++) {
            ItemStack item = target.getItem(index);
            addSource(groups, item, -2 - index, item.getCount());
        }
        for (int index = 0; index < inventory.items.size(); index++) {
            ItemStack item = inventory.items.get(index);
            addSource(groups, item, index, item.getCount());
        }
        for (Vault.Entry entry : vault.entries()) addSource(groups, entry.item(), -1, entry.count());

        List<Candidate> candidates = new ArrayList<>();
        Map<Item, List<Integer>> byItem = new HashMap<>();
        for (List<Source> group : groups.values()) {
            ItemStack sample = group.get(0).item();
            byItem.computeIfAbsent(sample.getItem(), item -> new ArrayList<>()).add(candidates.size());
            candidates.add(new Candidate(sample, group, group.stream().mapToLong(Source::count).sum()));
        }
        return new Ingredients(candidates, byItem);
    }

    private static void addSource(Map<CompoundTag, List<Source>> groups, ItemStack item, int slot, long count) {
        if (item.isEmpty()) return;
        CompoundTag key = item.save(new CompoundTag());
        key.remove("Count");
        groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new Source(item.copyWithCount(1), slot, count));
    }

    private static Plan plan(Inventory inventory, CraftingRecipe recipe, Ingredients sources, int amount) {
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
            matches.removeIf(indexOfSource -> {
                Candidate candidate = sources.all().get(indexOfSource);
                return candidate.count() < amount || candidate.item().getMaxStackSize() < amount;
            });
            if (matches.isEmpty()) return null;
            positions.add(pos);
            choices.add(matches);
        }
        if (positions.isEmpty()) return null;
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < positions.size(); i++) order.add(i);
        order.sort(Comparator.comparingInt(i -> choices.get(i).size()));
        long[] remaining = sources.all().stream().mapToLong(Candidate::count).toArray();
        Candidate[] selected = new Candidate[9];
        var previewMenu = new net.minecraft.world.inventory.AbstractContainerMenu(null, -1) {
            @Override public ItemStack quickMoveStack(net.minecraft.world.entity.player.Player player, int slot) {
                return ItemStack.EMPTY;
            }

            @Override public boolean stillValid(net.minecraft.world.entity.player.Player player) {
                return false;
            }
        };
        var grid = new TransientCraftingContainer(previewMenu, 3, 3);
        return assign(inventory.player.level(), recipe, sources.all(), positions, choices, order,
            remaining, selected, grid, new int[] {30_000}, amount, 0);
    }

    private static Plan assign(Level level, CraftingRecipe recipe, List<Candidate> sources,
                               List<Integer> positions, List<List<Integer>> choices, List<Integer> order,
                               long[] remaining, Candidate[] selected, TransientCraftingContainer grid,
                               int[] budget, int amount, int depth) {
        if (--budget[0] < 0) return null;
        if (depth == order.size()) {
            if (!recipe.matches(grid, level)) return null;
            ItemStack output = recipe.assemble(grid, level.registryAccess());
            return output.isEmpty() || !output.isItemEnabled(level.enabledFeatures()) ? null : new Plan(selected, amount);
        }
        int index = order.get(depth);
        int position = positions.get(index);
        for (int candidate : choices.get(index)) {
            if (remaining[candidate] < amount) continue;
            Candidate source = sources.get(candidate);
            remaining[candidate] -= amount;
            selected[position] = source;
            grid.setItem(position, source.item().copyWithCount(amount));
            Plan plan = assign(level, recipe, sources, positions, choices, order, remaining, selected, grid, budget, amount, depth + 1);
            if (plan != null) return plan;
            remaining[candidate] += amount;
            if (budget[0] <= 0) break;
        }
        selected[position] = null;
        grid.setItem(position, ItemStack.EMPTY);
        return null;
    }
}
