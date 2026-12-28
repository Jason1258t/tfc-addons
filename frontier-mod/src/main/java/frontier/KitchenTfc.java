package frontier;

import com.mojang.authlib.GameProfile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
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
        if (stack.getCount()!=1 || !is(stack,SOUP)) return false;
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

    static boolean ready(BlockEntity pot) {
        var inv = (IItemHandler) DairyTfc.read(pot,"getInventory");
        if (inv.getSlots()!=9 || lit(pot) || DairyTfc.read(pot,"getOutput")!=null) return false;
        for (int i=0; i<9; i++) if (!inv.getStackInSlot(i).isEmpty()) return false;
        var water = ((IFluidHandler)inv).getFluidInTank(0);
        return water.getFluid()==Fluids.WATER && water.getAmount()==1000;
    }

    static boolean canLoad(BlockEntity pot, List<ItemStack> cargo) {
        if (!ready(pot)) return false;
        var inv = (IItemHandler) DairyTfc.read(pot,"getInventory");
        for (int i=0; i<SLOTS.length; i++) {
            var stack = cargo.get(i);
            if (i<3 && !fresh(stack) || !inv.insertItem(SLOTS[i],stack.copy(),true).isEmpty()) return false;
        }
        return true;
    }

    /** Run the loaded recipe against a read-only IPotInventory image. No insertion or getOutput call. */
    static boolean recipe(ServerLevel level, BlockEntity pot, List<ItemStack> cargo) {
        if (!canLoad(pot,cargo)) return false;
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
        if (tank.fill(water,IFluidHandler.FluidAction.EXECUTE)!=1000) return false;
        var ingredients=new ItemStackHandler(9);
        for (int i=0;i<3;i++) ingredients.setStackInSlot(SLOTS[i],cargo.get(i).copy());
        slots.deserializeNBT(level.registryAccess(),ingredients.serializeNBT(level.registryAccess()));
        return matches(recipe.value(),input,level);
    }

    static void load(ServerLevel level, BlockEntity pot, List<ItemStack> cargo) {
        var inv = (IItemHandler) DairyTfc.read(pot,"getInventory");
        for (int i=0; i<SLOTS.length; i++) {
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
        if (!is(inv.getStackInSlot(0),INPUTS.get(3))) return false;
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
