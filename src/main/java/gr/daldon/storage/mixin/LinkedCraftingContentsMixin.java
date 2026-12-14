package gr.daldon.storage.mixin;

import gr.daldon.storage.TerminalClient;
import net.minecraft.world.entity.player.StackedContents;
import net.minecraft.world.inventory.CraftingMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CraftingMenu.class)
abstract class LinkedCraftingContentsMixin {
    // Official development name and Forge 1.20.1 runtime SRG name.
    // No global inventory mutation; regular crafting tables are untouched.
    @Inject(method = {"fillCraftSlotsStackedContents", "m_5816_"}, at = @At("TAIL"), remap = false, require = 1)
    private void daldon$includeLinkedStock(StackedContents contents, CallbackInfo ci) {
        TerminalClient.appendLinkedCraftingStock((CraftingMenu)(Object)this, contents);
    }
}
