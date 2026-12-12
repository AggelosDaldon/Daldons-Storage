package gr.daldon.storage;

import java.util.List;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;

final class CrateKit extends Item {
    static final List<String> WOODS = List.of("oak", "spruce", "birch", "jungle", "acacia", "dark_oak",
        "mangrove", "cherry", "bamboo", "crimson", "warped");
    final int wood;

    CrateKit(int wood) {
        super(new Item.Properties().stacksTo(1));
        this.wood = wood;
    }

    @Override public net.minecraft.world.InteractionResult useOn(UseOnContext context) {
        return ContainerBlock.place(context, wood);
    }
}
