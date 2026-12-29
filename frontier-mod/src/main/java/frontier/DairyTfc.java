package frontier;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

/** Narrow adapter for the snapshot. No TFC linkage on worlds without the optional mod. */
final class DairyTfc {
    private DairyTfc() {}
    static final int PORTION = 1000;
    // Stable order for the book and old saves. Firmalife's AnimalProductEvent replaces milk for goats and yaks.
    enum Milk {
        COW("tfc:cow","minecraft:milk","Коровье молоко","Корова"),
        GOAT("tfc:goat","firmalife:goat_milk","Козье молоко","Коза"),
        YAK("tfc:yak","firmalife:yak_milk","Молоко яка","Як");
        final ResourceLocation animal,fluid;
        final String label,name;
        Milk(String animal,String fluid,String label,String name) {
            this.animal=ResourceLocation.parse(animal);
            this.fluid=ResourceLocation.parse(fluid);
            this.label=label;
            this.name=name;
        }
        static Milk choose(int index) {
            if (index<0 || index>=values().length) throw new IllegalArgumentException("Выберите вид молока");
            return values()[index];
        }
        static Milk load(net.minecraft.nbt.CompoundTag tag) {
            if (!tag.contains("Species")) return COW;
            if (!tag.contains("Species",net.minecraft.nbt.Tag.TAG_INT)) throw new IllegalArgumentException("Неверный вид молока");
            return choose(tag.getInt("Species"));
        }
        static Milk of(Entity animal) {
            if (animal==null || !animal.isAlive()) return null;
            var id=BuiltInRegistries.ENTITY_TYPE.getKey(animal.getType());
            for (var m:values()) if (m.animal.equals(id)) return m;
            return null;
        }
        static int contents(FluidStack fluid) {
            if (fluid.isEmpty()) return -1;
            for (var m:values()) if (FluidStack.isSameFluidSameComponents(fluid,m.sample())) return m.ordinal();
            return -2;
        }
        FluidStack sample() {
            return BuiltInRegistries.FLUID.getOptional(fluid).map(f->new FluidStack(f,PORTION)).orElse(FluidStack.EMPTY);
        }
    }

    static Object read(Object object, String method) {
        try {
            return object.getClass().getMethod(method).invoke(object);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("TFC " + method, e);
        }
    }

    static boolean cow(Entity entity) {
        return Milk.of(entity)!=null;
    }

    static long cooldown(Entity cow) { return (long) read(cow, "getProductsCooldown"); }
    static int uses(Entity cow) { return (int) read(cow, "getUses"); }
    static boolean ready(Entity cow) {
        // ProducingMammal checks the configured threshold and uses Calendars.get(level).getTicks().
        return cow(cow) && (boolean) read(cow, "isReadyForAnimalProduct");
    }

    static String condition(Entity animal) {
        if (!cow(animal)) return "Животное недоступно";
        if (!(boolean)read(animal,"isFemale")) return "Самец · для разведения";
        var age = read(animal,"getAgeType").toString();
        if ("OLD".equals(age)) return "Старое животное · нужна смена";
        if (!"ADULT".equals(age)) return "Молодняк ещё растёт";
        long left = cooldown(animal);
        if (left>0) return "После прошлой дойки осталось " + left + " тиков TFC";
        if (!ready(animal)) return "Нужно повысить доверие кормлением";
        return "";
    }

    static String care(Entity animal) {
        if (!cow(animal)) return "";
        String feed = (boolean)read(animal,"isHungry") ? "Нужен корм" : "Сыта";
        if ("ADULT".equals(read(animal,"getAgeType").toString()) &&
                ((long)read(animal,"getOldTick")!=-1 || uses(animal)>=(int)read(animal,"getUsesToElderly")))
            return feed + " · близка старость, подготовьте смену";
        return feed;
    }

    // Only a SIMULATE request and a comparison value. Never passed to EXECUTE.
    static boolean bucket(ItemStack stack, boolean filled) {return bucket(stack,filled,Milk.COW);}
    static boolean bucket(ItemStack stack, boolean filled,Milk milk) {
        if (stack.getCount() != 1 || !BuiltInRegistries.ITEM.getKey(stack.getItem())
                .equals(ResourceLocation.parse("tfc:wooden_bucket"))) return false;
        var handler = stack.getCapability(Capabilities.FluidHandler.ITEM);
        if (handler == null || handler.getTanks() != 1 || milk.sample().isEmpty()) return false;
        var fluid = handler.getFluidInTank(0);
        return filled ? FluidStack.matches(fluid,milk.sample()) : fluid.isEmpty()
                && handler.fill(milk.sample(), IFluidHandler.FluidAction.SIMULATE) == PORTION;
    }

    static IFluidHandler tank(BlockEntity barrel) {
        return barrel instanceof MilkVat vat?vat.tank():(IFluidHandler) read(barrel, "getInventory");
    }

    static boolean accepts(BlockEntity barrel,Milk milk) {
        if (milk.sample().isEmpty()) return false;
        if (barrel instanceof MilkVat vat)
            return vat.tank().fill(milk.sample(),IFluidHandler.FluidAction.SIMULATE)==PORTION;
        var state = barrel.getBlockState();
        if (state.getValues().entrySet().stream().noneMatch(e -> e.getKey().getName().equals("sealed")
                    && Boolean.FALSE.equals(e.getValue()))
                || state.getValues().entrySet().stream().noneMatch(e -> e.getKey().getName().equals("facing")
                    && Direction.UP.equals(e.getValue()))) return false;
        var tank = tank(barrel);
        if (!(tank instanceof IItemHandler items) || tank.getTanks() != 1) return false;
        for (int i = 0; i < items.getSlots(); i++) if (!items.getStackInSlot(i).isEmpty()) return false;
        FluidStack fluid = tank.getFluidInTank(0);
        return (fluid.isEmpty() || FluidStack.isSameFluidSameComponents(fluid,milk.sample()))
                && tank.fill(milk.sample(), IFluidHandler.FluidAction.SIMULATE) == PORTION;
    }

    static boolean poured(IFluidHandler tank,int before) {return poured(tank,before,Milk.COW);}
    static boolean poured(IFluidHandler tank,int before,Milk milk) {
        var fluid = tank.getFluidInTank(0);
        return FluidStack.isSameFluidSameComponents(fluid,milk.sample()) && fluid.getAmount() == before + PORTION;
    }

    static FakePlayer adapter(ServerLevel level, Entity npc) {
        UUID id = UUID.nameUUIDFromBytes(("frontier:dairy/" + npc.getUUID()).getBytes(StandardCharsets.UTF_8));
        var player = new FakePlayer(level, new GameProfile(id, "FrontierDairy"));
        player.setPos(npc.position());
        if (player.getAbilities().instabuild || !player.getInventory().isEmpty()) throw new IllegalStateException("adapter");
        return player;
    }
}
