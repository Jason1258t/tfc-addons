package frontier;

import com.mojang.authlib.GameProfile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemStackHandler;

/** Narrow 4.2.9 adapter. Cooking, output count and bowl components are owned by TFC. */
final class KitchenTfc {
    static final String SOUP = "tfc:food/vegetables_soup";
    static final String BOWL = "tfc:ceramic/bowl";
    static final List<String> INPUTS = List.of("tfc:food/carrot", "tfc:food/carrot",
            "tfc:food/cabbage", "tfc:wood/log/oak", BOWL, BOWL);
    private static final String TFC = "net.dries007.tfc.common.";
    private static final int[] SLOTS = {4,5,6,3};

    static boolean is(ItemStack stack, String id) {
        return !stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(id);
    }

    static boolean fresh(ItemStack stack) {
        try {
            var api = Class.forName(TFC+"component.food.FoodCapability");
            var type = Class.forName(TFC+"component.food.IFood");
            var food = api.getMethod("get",ItemStack.class).invoke(null, stack.copy());
            return food!=null && !(boolean)type.getMethod("isRotten").invoke(food)
                    && (long)type.getMethod("getCreationDate").invoke(food)>=0;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Нет данных о свежести TFC", e);
        }
    }

    /** Call only on a detached stack. TFC sanitizes an expired creation date to -4 in place. */
    static boolean rottenSoup(ItemStack stack) {
        return rotten(stack,SOUP);
    }

    static boolean rotten(ItemStack stack,String dish) {
        if (stack.getCount()!=1 || !is(stack,dish)) return false;
        try {
            var api=Class.forName(TFC+"component.food.FoodCapability");
            var food=api.getMethod("get",ItemStack.class).invoke(null,stack);
            return food!=null && (boolean)Class.forName(TFC+"component.food.IFood").getMethod("isRotten").invoke(food);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Не удалось подтвердить порчу TFC",e);
        }
    }

    static boolean plainBowl(ItemStack item) {
        return is(item,BOWL) && item.getComponentsPatch().isEmpty();
    }

    enum Fire { ADD, QUEUED, HOT }

    static boolean ready(BlockEntity pot,boolean local) {
        if (KitchenPrep.busy(pot)) return false;
        var inv=(IItemHandler)DairyTfc.read(pot,"getInventory");
        if (inv.getSlots()!=9 || DairyTfc.read(pot,"getOutput")!=null || boil(pot)>0) return false;
        for (int i=4;i<9;i++) if (!inv.getStackInSlot(i).isEmpty()) return false;
        int water=KitchenWater.volume(pot);
        if (!local) return !lit(pot) && !queued(pot) && water==1000;
        return water>=0 && water<=1000 && (!queued(pot) || readyLog(pot));
    }

    /** Existing fire or a real log in the stove is used first. Reassess the live burn during COOK. */
    static Fire fire(BlockEntity pot,ServerLevel level) {
        if (queued(pot)) return Fire.QUEUED;
        if (lit(pot)) return Fire.HOT;
        return shortOfHeat(level,pot)?Fire.ADD:Fire.HOT;
    }

    /** Plan against a detached pot, including the measured dose from a real bucket. */
    static boolean recipe(ServerLevel level,BlockEntity pot,List<ItemStack> cargo,KitchenWater water,Fire fire,boolean local) {
        if (!ready(pot,local) || !water.fits(pot) || local && level.isRainingAt(pot.getBlockPos())) return false;
        if (local) {
            var now=fire(pot,level);
            if (fire==Fire.ADD && now!=Fire.ADD || fire==Fire.QUEUED && now==Fire.ADD) return false;
        }
        var inv=(IItemHandler)DairyTfc.read(pot,"getInventory");
        for (int i=0;i<(fire==Fire.ADD?4:3);i++) {
            var stack=cargo.get(i);
            if (i<3 && !fresh(stack) || !inv.insertItem(SLOTS[i],stack.copy(),true).isEmpty()) return false;
        }
        return (fire!=Fire.ADD || usableFuel(pot,cargo.get(3))) && soupRecipe(level,pot,cargo,water);
    }

    private static boolean soupRecipe(ServerLevel level,BlockEntity pot,List<ItemStack> cargo,KitchenWater dose) {
        var recipe=level.getRecipeManager().byKey(ResourceLocation.parse("tfc:pot/soup_3")).orElse(null);
        if (recipe==null || !recipe.value().getClass().getName().equals(TFC+"recipes.SoupPotRecipe")) return false;
        // KubeJS adds incompatible kjs$self bridges to RecipeInput and IItemHandler.
        // Use the pack's own PotInventory on a detached block entity. Deserialization
        // avoids slot callbacks that would try to update a recipe in a live world.
        var preview=pot.getType().create(pot.getBlockPos(),pot.getBlockState());
        if (preview==null || preview==pot || preview.hasLevel()) return false;
        var image=DairyTfc.read(preview,"getInventory");
        var live=DairyTfc.read(pot,"getInventory");
        if (image==live || !(image instanceof RecipeInput input) || !(image instanceof IFluidHandler tank)
                || !(DairyTfc.read(image,"getItemHandler") instanceof ItemStackHandler slots)) return false;
        var water=((IFluidHandler)live).getFluidInTank(0).copy();
        if (!water.isEmpty() && tank.fill(water,IFluidHandler.FluidAction.EXECUTE)!=water.getAmount()) return false;
        if (dose.carried() && tank.fill(dose.preview(),IFluidHandler.FluidAction.EXECUTE)!=dose.dose()) return false;
        if (tank.getFluidInTank(0).getAmount()!=1000) return false;
        var ingredients=new ItemStackHandler(9);
        for (int i=0;i<3;i++) ingredients.setStackInSlot(SLOTS[i],cargo.get(i).copy());
        slots.deserializeNBT(level.registryAccess(),ingredients.serializeNBT(level.registryAccess()));
        return matches(recipe.value(),input,level) && selected(recipe,input,level);
    }

    // PotBlockEntity.updateCachedRecipe chooses the first match, not necessarily the recipe named by the order.
    @SuppressWarnings({"rawtypes","unchecked"})
    private static boolean selected(net.minecraft.world.item.crafting.RecipeHolder<?> soup,RecipeInput input,ServerLevel level) {
        var type=(net.minecraft.world.item.crafting.RecipeType)soup.value().getType();
        return soup.equals(level.getRecipeManager().getRecipeFor(type,input,level).orElse(null));
    }

    // Evidence only. Never deserialize this as cargo or put it back in the world.
    static ListTag ingredients(ServerLevel level,List<ItemStack> cargo) {
        var image=new ListTag();
        for (int i=0;i<3;i++) {
            var item=KitchenReadiness.detached(level,cargo.get(i));
            image.add(item.save(level.registryAccess()));
        }
        return validIngredients(image)?image:null;
    }

    static boolean validIngredients(ListTag image) {
        if (image.size()!=3 || image.sizeInBytes()>32768) return false;
        for (int i=0;i<3;i++) {
            var slot=image.getCompound(i);
            if (!INPUTS.get(i).equals(slot.getString("id")) || slot.getInt("count")!=1 || CourierFood.date(slot)<0)
                return false;
        }
        return true;
    }

    /** Check the loaded recipe on copies. No calls to light, consumeFuel or the recipe output. */
    static String batchProblem(ServerLevel level,BlockEntity pot,ListTag image) {
        if (DairyTfc.read(pot,"getOutput")!=null) return "Проверьте блюдо в котелке";
        if (image==null) return "Огонь погас. Нет записи о закладке. Проверьте котелок вручную";
        var inv=(IItemHandler)DairyTfc.read(pot,"getInventory");
        if (inv.getSlots()!=9 || !inv.getStackInSlot(7).isEmpty() || !inv.getStackInSlot(8).isEmpty())
            return "Проверьте лишние продукты в котелке";
        var water=((IFluidHandler)inv).getFluidInTank(0);
        if (water.getFluid()!=Fluids.WATER || water.getAmount()!=1000 || !water.getComponentsPatch().isEmpty())
            return "Проверьте воду в котелке. Нужно ровно 1000 мБ";
        var inputs=new ArrayList<ItemStack>();
        for (int i=0;i<3;i++) {
            var item=inv.getStackInSlot(SLOTS[i]);
            if (item.getCount()!=1 || !is(item,INPUTS.get(i))) return "Состав котелка не совпадает с заказом";
            item=KitchenReadiness.detached(level,item);
            var expected=image.getCompound(i);
            if (CourierFood.inspect(item,CourierFood.date(expected))!=CourierFood.State.FRESH
                    || !expected.equals(item.save(level.registryAccess())))
                return "Партия изменилась или испортилась. Проверьте котелок";
            inputs.add(item);
        }
        if (!soupRecipe(level,pot,inputs,KitchenWater.FULL)) return "Проверьте рецепт овощного супа TFC";
        return "";
    }

    /** All four slots are physical TFC inventory. Never add anything above a queued fuel stack. */
    static boolean queued(BlockEntity pot) {
        var inv=(IItemHandler)DairyTfc.read(pot,"getInventory");
        for (int i=0;i<4;i++) if (!inv.getStackInSlot(i).isEmpty()) return true;
        return false;
    }

    static boolean readyLog(BlockEntity pot) {
        var inv=(IItemHandler)DairyTfc.read(pot,"getInventory");
        for (int i=1;i<4;i++) if (!inv.getStackInSlot(i).isEmpty()) return false;
        return accepted(pot,inv.getStackInSlot(0));
    }

    static int boil(BlockEntity pot) { return (int)DairyTfc.read(pot,"getBoilingTicks"); }

    // One ordinary firepit tick without rain or bellows. The tick on which fuel reaches zero
    // already cools down. Count that heat too before committing an additional log.
    static float tail(float temperature,float target,float delta,int burn,long remaining) {
        long heated=Math.min(remaining,Math.max(0,burn-1));
        double peak=temperature>=target ? Math.max(target,temperature-heated*(double)delta)
                : Math.min(target,temperature+heated*(double)delta);
        return (float)Math.max(0,peak-(remaining-heated)*delta);
    }

    /** Called only after proving the batch fresh and checking all fuel slots. */
    static boolean shortOfHeat(ServerLevel level,BlockEntity pot) {
        if (level.isRainingAt(pot.getBlockPos())) return false;
        var state=pot.saveCustomOnly(level.registryAccess());
        if (state.getInt("airTicks")!=0) return false;
        var holder=level.getRecipeManager().byKey(ResourceLocation.parse("tfc:pot/soup_3")).orElse(null);
        if (holder==null || !holder.value().getClass().getName().equals(TFC+"recipes.SoupPotRecipe")) return false;
        var recipe=holder.value();
        int remaining=(int)DairyTfc.read(recipe,"getDuration")-boil(pot);
        if (remaining<=0 || (lit(pot) && !(boolean)DairyTfc.read(pot,"isBoiling"))) return false;
        long work=(long)remaining+1+Math.max(0,100-state.getInt("preBoilingTicks"));
        try {
            var heat=Class.forName(TFC+"component.heat.HeatCapability");
            float delta=(float)heat.getMethod("adjustDeviceTemp",float.class,float.class,int.class,boolean.class)
                    .invoke(null,0f,10000f,0,false);
            int burn=state.getInt("burnTicks");
            if (!(delta>0) || !Float.isFinite(delta) || burn<0 || (burn>0)!=lit(pot)) return false;
            float last=tail(state.getFloat("temperature"),state.getFloat("burnTemperature"),delta,burn,work);
            return !(boolean)recipe.getClass().getMethod("isHotEnough",float.class).invoke(recipe,last);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Нет данных о нагреве TFC",e);
        }
    }

    static boolean oneLog(ItemStack item) {
        return item.getCount()==1 && is(item,INPUTS.get(3)) && item.getComponentsPatch().isEmpty();
    }

    // PotBlockEntity.isItemValid(3, ...) checks both Fuel.get and the loaded firepit fuel tag.
    static boolean accepted(BlockEntity pot,ItemStack log) {
        var inv=(IItemHandler)DairyTfc.read(pot,"getInventory");
        return oneLog(log) && inv.isItemValid(3,log) && inv.insertItem(3,log.copy(),true).isEmpty() && usableFuel(pot,log);
    }

    private static boolean usableFuel(BlockEntity pot,ItemStack log) {
        var holder=pot.getLevel().getRecipeManager().byKey(ResourceLocation.parse("tfc:pot/soup_3")).orElse(null);
        return holder!=null && holder.value().getClass().getName().equals(TFC+"recipes.SoupPotRecipe")
                && heats(holder.value(),log);
    }

    static boolean heats(Object recipe,ItemStack log) {
        try {
            var fuel=Class.forName("net.dries007.tfc.util.data.Fuel").getMethod("get",ItemStack.class).invoke(null,log);
            return fuel!=null && (int)DairyTfc.read(fuel,"duration")>0
                    && (boolean)recipe.getClass().getMethod("isHotEnough",float.class).invoke(recipe,DairyTfc.read(fuel,"temperature"));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Нет данных о топливе TFC",e);
        }
    }

    static void addSpare(BlockEntity pot,ItemStack log) {
        var inv=(IItemHandler)DairyTfc.read(pot,"getInventory");
        if (!oneLog(log) || !inv.insertItem(3,log.copy(),false).isEmpty()
                || !ItemStack.matches(log,inv.getStackInSlot(3)))
            throw new IllegalStateException("Сверьте полено в котелке");
        pot.setChanged();
    }

    static void load(ServerLevel level,BlockEntity pot,List<ItemStack> cargo,Fire fire) {
        var inv=(IItemHandler)DairyTfc.read(pot,"getInventory");
        for (int i=0;i<(fire==Fire.ADD?4:3);i++) {
            var expected = cargo.removeFirst();
            var rest = inv.insertItem(SLOTS[i],expected.copy(),false);
            if (!rest.isEmpty()) cargo.addFirst(rest);
            if (!rest.isEmpty() || !ItemStack.matches(expected, inv.getStackInSlot(SLOTS[i])))
                throw new IllegalStateException("Нужно проверить загрузку котелка");
        }
        pot.setChanged();
        if (!(inv instanceof RecipeInput input)
                || !level.getRecipeManager().byKey(ResourceLocation.parse("tfc:pot/soup_3"))
                    .map(recipe -> matches(recipe.value(),input,level)).orElse(false))
            throw new IllegalStateException("Рецепт TFC не совпал");
    }

    @SuppressWarnings({"rawtypes","unchecked"})
    private static boolean matches(net.minecraft.world.item.crafting.Recipe recipe, RecipeInput input, ServerLevel level) {
        return recipe.matches(input,level);
    }

    static boolean lit(BlockEntity pot) {
        return pot.getBlockState().getValue(BlockStateProperties.LIT);
    }

    static boolean light(BlockEntity pot) {
        if (lit(pot)) return true;
        var inv = (IItemHandler) DairyTfc.read(pot,"getInventory");
        if (!is(inv.getStackInSlot(0),INPUTS.get(3)) || !usableFuel(pot,inv.getStackInSlot(0))) return false;
        return ignite(pot);
    }

    static boolean ignite(BlockEntity pot) {
        try {
            return (boolean)pot.getClass().getMethod("light",BlockState.class).invoke(pot,pot.getBlockState())
                    && lit(pot);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Недоступен розжиг TFC", e);
        }
    }

    static int servings(BlockEntity pot) {
        Object out = DairyTfc.read(pot,"getOutput");
        if (out==null) return 0;
        if (!out.getClass().getName().equals(TFC+"recipes.SoupPotRecipe$SoupOutput")) return -1;
        var stack = (ItemStack)DairyTfc.read(out,"stack");
        return is(stack,SOUP) && fresh(stack) ? stack.getCount() : -1;
    }

    static boolean serve(ServerLevel level, KitchenAccess access, ArrayList<ItemStack> cargo) {
        var npc = access.npc();
        var pot = access.pot();
        int before = servings(pot);
        int size=cargo.size();
        if (size==1 && !plainBowl(cargo.getFirst())) throw new IllegalStateException("Нужна обычная керамическая миска");
        if (before<1 || !is(cargo.getFirst(), BOWL)) throw new IllegalStateException("Проверьте миску и блюдо");
        var id = UUID.nameUUIDFromBytes(("frontier:cook/"+npc.getUUID()).getBytes(StandardCharsets.UTF_8));
        var player = new FakePlayer(level,new GameProfile(id,"FrontierCook"));
        player.setPos(npc.position());
        if (player.getAbilities().instabuild || !player.getInventory().isEmpty()) throw new IllegalStateException("Неверный инвентарь повара");
        var pos = pot.getBlockPos();
        var hit = new BlockHitResult(Vec3.atCenterOf(pos),Direction.UP,pos,false);
        var hand = InteractionHand.MAIN_HAND;
        player.setItemInHand(hand,cargo.removeFirst());
        try {
            player.gameMode.useItemOn(player,level,player.getMainHandItem(),hand,hit);
        } finally {
            var inv = player.getInventory();
            for (int slot=0; slot<inv.getContainerSize(); slot++)
                if (!inv.getItem(slot).isEmpty()) cargo.add(inv.removeItemNoUpdate(slot));
            pot.setChanged();
        }
        int after = servings(pot);
        if (level.getBlockEntity(pos)!=pot || cargo.size()!=size || cargo.getLast().getCount()!=1)
            throw new IllegalStateException("Проверьте выдачу из котелка");
        if (is(cargo.getLast(), BOWL) && before==after) {
            cargo.addFirst(cargo.removeLast());
            return false;
        }
        if (!is(cargo.getLast(), SOUP) || before!=after+1) throw new IllegalStateException("Не совпал выход блюда");
        return true;
    }
}
