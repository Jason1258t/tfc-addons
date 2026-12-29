package frontier.devtest;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;
import net.neoforged.neoforge.items.ItemStackHandler;

import static frontier.devtest.SupplyTest.item;
import static frontier.devtest.SupplyTest.require;

/** Loaded recipe/ingredient and assembly probe. No world edits, inventory grants, baking or calendar changes. */
@EventBusSubscriber(modid="frontier_devtest")
public final class GoudaMenuT18 {
    private static final String LOG="FRONTIER GOUDAMENU18 ", FOOD="firmalife:food/";
    private static final String KNIFE="tfc:stone/knife/igneous_extrusive", DOUGH="tfc:food/barley_dough";
    private final ServerLevel level;
    private final Class<?> capability;
    private final long now;

    private GoudaMenuT18(ServerLevel level) throws Exception {
        this.level=level;
        capability=Class.forName("net.dries007.tfc.common.component.food.FoodCapability");
        now=(long)capability.getMethod("getRoundedCreationDate").invoke(null);
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("frontier-gouda-menu18-test").requires(src->src.hasPermission(4))
                .executes(c->{
                    try {
                        new GoudaMenuT18(c.getSource().getServer().overworld()).probe();
                        String result=LOG+"PASS aged=4 vintage=4 stale=blocked pizza=assembled oven=selected dough=4 sauce=3 soup=excluded";
                        System.out.println(result);
                        c.getSource().sendSuccess(()->Component.literal(result),false);
                        return 1;
                    } catch (Throwable problem) {
                        problem.printStackTrace();
                        System.out.println(LOG+"ASSERTFAIL "+problem);
                        c.getSource().sendFailure(Component.literal(LOG+"ASSERTFAIL "+problem));
                        return 0;
                    }
                }));
    }

    private Recipe<?> recipe(String id) {
        return level.getRecipeManager().byKey(ResourceLocation.parse(id))
                .orElseThrow(()->new AssertionError("recipe absent "+id)).value();
    }
    private JsonObject trace(String id) {
        var ops=level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        var data=Recipe.CODEC.encodeStart(ops,recipe(id)).getOrThrow().getAsJsonObject();
        System.out.println(LOG+"loaded "+id+" "+data);
        return data;
    }
    private static boolean tagged(ItemStack stack,String tag) {
        return stack.is(TagKey.create(Registries.ITEM,ResourceLocation.parse(tag)));
    }
    private ItemStack fresh(String id) throws Exception {
        var input=item(id);
        capability.getMethod("setCreationDate",ItemStack.class,long.class).invoke(null,input,now);
        require(!(boolean)capability.getMethod("isRotten",ItemStack.class).invoke(null,input),"fixture rotten "+id);
        return input;
    }
    private ItemStack slice(String name) throws Exception {
        var stack=fresh(FOOD+"gouda");
        var type=Class.forName("com.eerussianguy.firmalife.common.util.FoodAge");
        var holder=type.getMethod("getTrait").invoke(type.getField(name).get(null));
        capability.getMethod("applyTrait",ItemStack.class,Holder.class).invoke(null,stack,holder);
        capability.getMethod("setCreationDate",ItemStack.class,long.class).invoke(null,stack,now);
        var food=food(stack);
        var traits=food.getList("traits",Tag.TAG_STRING);
        require(traits.size()==1 && traits.getString(0).equals("firmalife:"+name.toLowerCase(Locale.ROOT))
                && food.getLong("creation_date")==now,"fixture age "+food);
        System.out.println(LOG+"synthetic slice "+food);
        return stack;
    }
    private CompoundTag food(ItemStack stack) {
        return ((CompoundTag)stack.save(level.registryAccess())).getCompound("components").getCompound("tfc:food");
    }
    private ItemStack craft(String id,CraftingInput grid,String output,int count,boolean knife) {
        var selected=level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,grid,level).orElseThrow();
        require(selected.id().toString().equals(id),"expected "+id+" selected "+selected.id());
        var result=selected.value().assemble(grid,level.registryAccess());
        require(result.is(item(output).getItem()) && result.getCount()==count,"unexpected "+id+" "+result);
        var rest=selected.value().getRemainingItems(grid);
        if (knife) {
            var tool=rest.getFirst();
            require(tool.is(item(KNIFE).getItem()) && tool.getCount()==1 && tool.getDamageValue()==1,"tool "+rest);
        }
        for (int i=knife?1:0;i<rest.size();i++) require(rest.get(i).isEmpty(),"extra remainder "+rest);
        System.out.println(LOG+"assemble "+id+" result="+result.save(level.registryAccess())+" rest="+rest);
        return result;
    }

    private static Object read(Object object,String name) throws Exception {
        return object.getClass().getMethod(name).invoke(object);
    }
    private void ingredients(String id,String fluid,int amount,String... inputs) throws Exception {
        var r=recipe(id);
        var list=(List<?>)read(r,"getItemIngredients");
        require(list.size()==inputs.length,"ingredients "+id);
        for (int i=0;i<inputs.length;i++)
            require(((Ingredient)list.get(i)).test(item(inputs[i])),"rejected "+inputs[i]+" in "+id);
        var raw=read(r,"getFluidIngredient");
        var need=(SizedFluidIngredient)(raw instanceof Optional<?> opt?opt.orElseThrow():raw);
        var liquid=BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse(fluid)).orElseThrow();
        require(need.test(new FluidStack(liquid,amount)) && !need.test(new FluidStack(liquid,amount-1)),"fluid "+id);
    }

    // SimpleOutput is a package-private TFC record. Inspect the result without firing live slot callbacks.
    private static Object field(Object record,String name) throws Exception {
        var method=record.getClass().getMethod(name);
        require(method.trySetAccessible(),"inaccessible "+name);
        return method.invoke(record);
    }
    @SuppressWarnings({"rawtypes","unchecked"})
    private List<?> sauce(String id) throws Exception {
        var pot=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:pot")).orElseThrow();
        var detached=((EntityBlock)pot).newBlockEntity(BlockPos.ZERO,pot.defaultBlockState());
        require(detached!=null && !detached.hasLevel(),"pot fixture");
        var inv=(RecipeInput)read(detached,"getInventory");
        var tank=(IFluidHandler)inv;
        require(tank.fill(new FluidStack(Fluids.WATER,1000),IFluidHandler.FluidAction.EXECUTE)==1000,"pot fill");
        var image=new ItemStackHandler(9);
        image.setStackInSlot(4,fresh("tfc:food/tomato"));
        image.setStackInSlot(5,item("tfc:powder/salt"));
        image.setStackInSlot(6,fresh("tfc:food/garlic"));
        ((ItemStackHandler)read(inv,"getItemHandler")).deserializeNBT(level.registryAccess(),image.serializeNBT(level.registryAccess()));
        var recipe=recipe(id);
        var selected=level.getRecipeManager().getRecipeFor((RecipeType)recipe.getType(),inv,level).orElseThrow();
        require(level.getRecipeManager().byKey(ResourceLocation.parse(id)).orElseThrow().equals(selected),"pot selected "+selected);
        var hot=recipe.getClass().getMethod("isHotEnough",float.class);
        require(!(boolean)hot.invoke(recipe,300f) && (boolean)hot.invoke(recipe,301f),"pot temperature");
        var inventoryType=Class.forName("net.dries007.tfc.common.blockentities.IPotInventory");
        var result=recipe.getClass().getMethod("getOutput",inventoryType).invoke(recipe,inv);
        var outputs=(List<?>)field(result,"itemOutputs");
        var rest=(FluidStack)field(result,"fluidOutput");
        System.out.println(LOG+"pot getOutput "+outputs+" water="+rest);
        require(outputs.size()==3 && rest.getFluid()==Fluids.WATER && rest.getAmount()==900,"pot batch");
        for (Object entry:outputs)
            require(entry instanceof ItemStack s && s.is(item(FOOD+"tomato_sauce").getItem()) && s.getCount()==1,"sauce "+entry);
        return outputs;
    }

    private void probe() throws Exception {
        String dough="firmalife:mixing_bowl/food/pizza_dough", sauce="firmalife:pot/food/tomato_sauce_5";
        String shred="firmalife:crafting/food/shredded_cheese", pizza="firmalife:crafting/food/raw_pizza";
        String oven="firmalife:oven/cook_pizza", sandwich="tfc:crafting/food/barley_bread_sandwich_sxx";
        for (String id:List.of(shred,pizza,oven,"tfc:crafting/food/barley_dough_1","firmalife:crafting/spice/basil_leaves"))
            trace(id);
        var d=trace(dough).getAsJsonObject("result_item");
        require(d.get("id").getAsString().equals(FOOD+"pizza_dough") && d.get("count").getAsInt()==4,"dough "+d);
        ingredients(dough,"tfc:olive_oil",100,DOUGH,"tfc:powder/salt","firmalife:spice/basil_leaves");
        var s=trace(sauce);
        var sauces=s.getAsJsonArray("item_output");
        require(s.get("duration").getAsInt()==2000 && s.get("temperature").getAsFloat()==300f
                && !s.get("uses_all_fluid").getAsBoolean() && sauces.size()==5,"sauce "+s);
        for (var entry:sauces) require(entry.getAsJsonObject().get("id").getAsString().equals(FOOD+"tomato_sauce")
                && (!entry.getAsJsonObject().has("count") || entry.getAsJsonObject().get("count").getAsInt()==1),"wrong sauce "+entry);
        ingredients(sauce,"minecraft:water",100,"tfc:food/tomato","tfc:powder/salt","tfc:food/garlic");
        var portions=sauce(sauce).iterator();
        require(tagged(item(KNIFE),"c:tools/knife") && tagged(item(DOUGH),"c:foods/dough"),"knife or dough tag");
        var stale=slice("AGED");
        capability.getMethod("setRotten",ItemStack.class).invoke(null,stale);
        var bad=CraftingInput.of(2,1,List.of(item(KNIFE),stale));
        require((boolean)capability.getMethod("isRotten",ItemStack.class).invoke(null,stale)
                && !((CraftingRecipe)recipe(shred)).matches(bad,level),"rotten cheese accepted");
        var ovenType=Class.forName("com.eerussianguy.firmalife.common.recipes.OvenRecipe");
        var wrapper=Class.forName("com.eerussianguy.firmalife.common.recipes.WrappedHeatingRecipe");
        for (String name:List.of("AGED","VINTAGE")) {
            var cheese=slice(name);
            require(tagged(cheese,"firmalife:foods/aged_cheeses") && tagged(cheese,"firmalife:foods/cheeses")
                    && tagged(cheese,"c:foods/dairy") && !tagged(cheese,"tfc:usable_in_soup"),"cheese tags "+name);
            var cheeseGrid=CraftingInput.of(2,1,List.of(item(KNIFE),cheese));
            var grated=craft(shred,cheeseGrid,FOOD+"shredded_cheese",4,true);
            var base=fresh(FOOD+"pizza_dough");
            var topping=(ItemStack)portions.next();
            require(!((CraftingRecipe)recipe(pizza)).matches(CraftingInput.of(3,1,List.of(base,cheese,topping)),level),
                    "ungrated cheese matches pizza");
            var raw=craft(pizza,CraftingInput.of(3,1,List.of(base,grated.copyWithCount(1),topping)),FOOD+"raw_pizza",1,false);
            var selected=ovenType.getMethod("getRecipe",ItemStack.class).invoke(null,raw);
            var heat=wrapper.getMethod("getRecipe",ItemStack.class).invoke(null,raw);
            require(selected==recipe(oven) && heat!=null && (boolean)read(heat,"oven")
                    && (int)read(heat,"duration")==1000 && (float)read(heat,"temperature")==400f
                    && !(boolean)wrapper.getMethod("isValidTemperature",float.class).invoke(heat,399f)
                    && (boolean)wrapper.getMethod("isValidTemperature",float.class).invoke(heat,400f),"heating cache "+heat);
            var preview=(ItemStack)wrapper.getMethod("assemble",ItemStack.class).invoke(heat,raw);
            require(preview.is(item(FOOD+"cooked_pizza").getItem()) && preview.getCount()==1
                    && food(raw).contains("creation_date",Tag.TAG_LONG)
                    && food(preview).getLong("creation_date")==food(raw).getLong("creation_date"),"oven preview "+preview);
            System.out.println(LOG+"oven assembly only "+preview.save(level.registryAccess()));
        }
        if (level.getRecipeManager().byKey(ResourceLocation.parse(sandwich)).isPresent()) {
            trace(sandwich);
            var bread=fresh("tfc:food/barley_bread");
            var grid=CraftingInput.of(2,3,List.of(item(KNIFE),bread,slice("AGED"),ItemStack.EMPTY,ItemStack.EMPTY,bread.copy()));
            var candidate=level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,grid,level);
            System.out.println(LOG+"sandwich alternative="+candidate.map(r->r.id()+" "+r.value().assemble(grid,level.registryAccess())
                    .saveOptional(level.registryAccess())).orElse("no match"));
        }
    }
}
