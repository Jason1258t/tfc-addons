package frontier;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;

import static frontier.KitchenTfc.is;

/** One order's segregated cargo. No inventory callbacks or transfers while evaluating a recipe. */
final class KitchenPizza {
    private static final String FOOD="firmalife:food/";
    static final String RAW=FOOD+"raw_pizza", COOKED=FOOD+"cooked_pizza", GRATED=FOOD+"shredded_cheese";
    private static final String RECIPES="com.eerussianguy.firmalife.common.recipes.";

    record Batch(ItemStack raw,ItemStack leftover,ItemStack knife,CompoundTag source,float threshold,int duration) {}

    private static ItemStack unit(ServerLevel level,ItemStack stack,String id) {
        if (!is(stack,id) || stack.getCount()!=1) throw new IllegalArgumentException(id);
        var copy=KitchenReadiness.detached(level,stack);
        if (!KitchenTfc.fresh(copy)) throw new IllegalArgumentException("Проверьте свежесть продуктов");
        return copy;
    }

    private record Craft(ItemStack result,ItemStack tool) {}

    private static Craft craft(ServerLevel level,String name,List<ItemStack> input) {
        var grid=CraftingInput.of(input.size(),1,input);
        var selected=level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,grid,level).orElseThrow();
        if (!selected.id().equals(ResourceLocation.parse("firmalife:crafting/food/"+name)))
            throw new IllegalStateException("Изменился рецепт "+name);
        var result=selected.value().assemble(grid,level.registryAccess());
        var rest=selected.value().getRemainingItems(grid);
        boolean shred=input.size()==2;
        if (!is(result,FOOD+name) || result.getCount()!=(shred?4:1) || rest.size()!=input.size()
                || !KitchenTfc.fresh(result)) throw new IllegalStateException("Проверьте выход "+name);
        for (int i=shred?1:0;i<rest.size();i++)
            if (!rest.get(i).isEmpty()) throw new IllegalStateException("Лишний остаток "+name);
        if (shred) {
            var tool=input.getFirst();
            var expected=tool.copy();
            expected.setDamageValue(tool.getDamageValue()+1);
            if (!ItemStack.matches(expected,rest.getFirst())) throw new IllegalStateException("Сверьте износ ножа");
        }
        return new Craft(result,shred?rest.getFirst():ItemStack.EMPTY);
    }

    /** Replace the four reserved items only after both recipes and the actual oven lookup succeed.
     * A rejected order leaves its cargo intact. The cook puts the three remaining shreds back separately. */
    static Batch assemble(ServerLevel level,ItemStack base,ItemStack sauce,ItemStack portion,ItemStack knife)
            throws ReflectiveOperationException {
        if (!level.getServer().isSameThread() || !CheeseSlice.portion(level,portion)
                || !CheeseSlice.knife(knife) || !knife.isDamageableItem() || knife.getDamageValue()+1>=knife.getMaxDamage())
            throw new IllegalArgumentException("Нужна выдержанная гауда и исправный нож");
        var dough=unit(level,base,FOOD+"pizza_dough");
        var topping=unit(level,sauce,FOOD+"tomato_sauce");
        var cheese=KitchenReadiness.detached(level,portion);
        var source=(CompoundTag)cheese.save(level.registryAccess());
        var tool=KitchenReadiness.detached(level,knife);
        var cut=craft(level,"shredded_cheese",List.of(tool,cheese));
        var grated=cut.result();
        var raw=craft(level,"raw_pizza",List.of(dough,KitchenReadiness.detached(level,grated).copyWithCount(1),topping)).result();
        var recipe=level.getRecipeManager().byKey(ResourceLocation.parse("firmalife:oven/cook_pizza")).orElseThrow();
        var selected=Class.forName(RECIPES+"OvenRecipe").getMethod("getRecipe",ItemStack.class).invoke(null,raw);
        if (selected!=recipe.value()) throw new IllegalStateException("Проверьте рецепт печи");
        float threshold=(float)DairyTfc.read(selected,"getTemperature");
        int duration=(int)DairyTfc.read(selected,"getDuration");
        if (duration<=0 || duration>=Integer.MAX_VALUE-1 || !(threshold>0) || !Float.isFinite(threshold)) throw new IllegalStateException("Проверьте нагрев");
        grated.shrink(1);
        return new Batch(raw,grated,cut.tool(),source,threshold,duration);
    }
}
