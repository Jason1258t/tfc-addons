package frontier.devtest;

import java.util.ArrayList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;

/** RecipeManager observation only. No crafting in the world and no claim about powered cooling. */
final class ColdStorageProbe {
    private ColdStorageProbe() {}
    static void log(ServerLevel level) {
        var key=ResourceLocation.parse("kubejs:crafting/fridge_upgrade");
        var holder=level.getRecipeManager().byKey(key);
        if (holder.isEmpty() || !(holder.get().value() instanceof CraftingRecipe recipe)) {
            System.out.println("FRONTIER COLD "+key+" crafting=false");
            return;
        }
        try {
            var samples=new ArrayList<ItemStack>();
            for (var entry:recipe.getIngredients()) {
                var options=entry.getItems();
                samples.add(options.length==0?ItemStack.EMPTY:options[0].copyWithCount(1));
            }
            var input=CraftingInput.of(3,3,samples);
            boolean valid=recipe.matches(input,level);
            var output=valid?recipe.assemble(input,level.registryAccess()):ItemStack.EMPTY;
            System.out.println("FRONTIER COLD "+key+" matches="+valid+" result="
                    +BuiltInRegistries.ITEM.getKey(output.getItem())+" inputs="+samples);
        } catch (RuntimeException ex) {
            System.out.println("FRONTIER COLD "+key+" inconclusive="+ex);
        }
    }
}
