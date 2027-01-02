package frontier.devtest;

import java.lang.reflect.Method;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

/** Disposable world. Milk, rennet, cheesecloth and fluids are inputs. All outputs come from ticking barrels. */
@EventBusSubscriber(modid="frontier_devtest")
public final class CheeseWheelT18 {
    private static final String PREFIX="FRONTIER WHEEL18 ", SALT="tfc:salt_water";
    private static final BlockPos SITE=new BlockPos(1601,200,1605), CHEST=SITE.south(3);
    private static CheeseWheelT18 run;
    private static String result="IDLE";

    private final ServerLevel level;
    private final boolean resume;
    private final Object clock;
    private final Class<?> milk,curd,wheel;
    private CompoundTag original;
    private boolean forced,edge;
    private long sealed;
    private int ticks,step;

    private CheeseWheelT18(ServerLevel level,boolean resume) throws Exception {
        this.level=level;
        this.resume=resume;
        clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        milk=Class.forName("frontier.CheeseBarrel");
        curd=Class.forName("frontier.CheeseCurd");
        wheel=Class.forName("frontier.CheeseWheelBatch");
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-wheel18-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"start","resume"}) cmd.then(Commands.literal(action).executes(c->{
            if (run!=null) return 0;
            try {
                run=new CheeseWheelT18(c.getSource().getServer().overworld(),action.equals("resume"));
                result="RUNNING "+action;
            } catch (Exception | LinkageError failure) { fail(failure); }
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result),false);
            return run!=null?1:0;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result),false);
            return result.startsWith("PASS")?1:0;
        })));
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (run==null || run.level.getServer()!=e.getServer()) return;
        try {
            if (++run.ticks==1) run.forced=run.level.setChunkForced(SITE.getX()>>4,SITE.getZ()>>4,true);
            if (run.ticks<30) return;
            check(run.ticks<240,"timeout step "+run.step);
            if (run.step==0) run.begin();
            else run.advance();
        } catch (Exception | LinkageError | AssertionError failure) { fail(failure); }
    }

    private static void fail(Throwable failure) {
        failure.printStackTrace();
        result="ASSERTFAIL "+failure;
        System.out.println(PREFIX+result);
        if (run!=null) {
            try {run.close();} catch (Exception e) {e.printStackTrace();}
            run=null;
        }
    }

    private void close() throws Exception {
        if (original!=null) {
            clock.getClass().getMethod("setCalendarTickRate",float.class).invoke(clock,original.getFloat("calendarTickRate"));
            clock.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(clock,original.getBoolean("arePlayersLoggedOn"));
        }
        if (forced) level.setChunkForced(SITE.getX()>>4,SITE.getZ()>>4,false);
    }

    private void finish(String evidence) throws Exception {
        close();
        result="PASS "+evidence;
        System.out.println(PREFIX+result);
        run=null;
    }

    private static void check(boolean ok,String message) {if (!ok) throw new AssertionError(message);}
    private static BlockPos source(int n) {return SITE.east(n*4);}
    private static BlockPos destination(int n) {return source(n).east(2);}
    private static UUID order(int n) {return new UUID(18,900+n);}
    private static int amount(int n) {return n==1?1000:750;}
    private static ResourceLocation id(String key) {return ResourceLocation.parse(key);}
    private static Object read(Object object,String name) throws Exception {
        return object.getClass().getMethod(name).invoke(object);
    }
    private static Method method(Class<?> type,String name,Class<?>... args) throws Exception {
        var m=type.getDeclaredMethod(name,args);
        m.setAccessible(true);
        return m;
    }
    private long now() throws Exception {return (long)read(clock,"getTicks");}
    private void skip(long delta) throws Exception {
        check(delta>0,"invalid time jump "+delta);
        clock.getClass().getMethod("skipForwardBy",long.class).invoke(clock,delta);
    }
    private ChestBlockEntity chest() {return (ChestBlockEntity)level.getBlockEntity(CHEST);}
    private IFluidHandler tank(BlockPos p) throws Exception {return (IFluidHandler)read(level.getBlockEntity(p),"getInventory");}
    private ItemStack slot(BlockPos p) throws Exception {return ((IItemHandler)tank(p)).getStackInSlot(2);}
    private void liquid(BlockPos p,String name,int mb) throws Exception {
        var f=tank(p).getFluidInTank(0);
        check(mb==0 ? f.isEmpty() : f.getAmount()==mb && id(name).equals(BuiltInRegistries.FLUID.getKey(f.getFluid())),
                "fluid "+p+" expected "+mb+" got "+f);
    }
    private void place(BlockPos p,String fluid,int mb) throws Exception {
        check(level.isEmptyBlock(p),"blocked "+p);
        level.setBlockAndUpdate(p.below(),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(p,BuiltInRegistries.BLOCK.getOptional(id("tfc:wood/barrel/oak")).orElseThrow().defaultBlockState());
        var fill=new FluidStack(BuiltInRegistries.FLUID.getOptional(id(fluid)).orElseThrow(),mb);
        check(tank(p).fill(fill,IFluidHandler.FluidAction.EXECUTE)==mb,"fill "+fluid+" "+mb);
    }
    private static Object food(ItemStack stack) throws Exception {
        return Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                .getMethod("get",ItemStack.class).invoke(null,stack);
    }
    private void ingredient(Class<?> type,int n,String item,int count) throws Exception {
        var stack=new ItemStack(BuiltInRegistries.ITEM.getOptional(id("firmalife:"+item)).orElseThrow(),count);
        var start=method(type,"start",ServerLevel.class,BlockPos.class,UUID.class,ItemStack.class);
        check((boolean)start.invoke(null,level,source(n),order(n),stack) && stack.isEmpty(),"ingredient "+item+" "+n);
    }
    private Object batch(int n,int order,long created) throws Exception {
        var ctor=wheel.getDeclaredConstructor(UUID.class,BlockPos.class,BlockPos.class,int.class,long.class);
        ctor.setAccessible(true);
        return ctor.newInstance(order(order),source(n),destination(n),amount(n),created);
    }
    private Object batch(int n) throws Exception {
        return batch(n,n,(long)read(food(chest().getItem(n)),"getCreationDate"));
    }
    private boolean offer(Object batch,String action,ItemStack stack) throws Exception {
        return (boolean)method(wheel,action,ServerLevel.class,ItemStack.class).invoke(batch,level,stack);
    }
    private Object action(Object batch,String name) throws Exception {
        return method(wheel,name,ServerLevel.class).invoke(batch,level);
    }

    private void begin() throws Exception {
        original=(CompoundTag)read(clock,"write");
        clock.getClass().getMethod("setCalendarTickRate",float.class).invoke(clock,1f);
        clock.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(clock,true);
        if (resume) {
            for (int n=0;n<2;n++) waiting(n);
            check(chest().getItem(2).getCount()==4,"spoilage control lost");
            arm(3,destination(0),16000);
            return;
        }
        check(level.isEmptyBlock(CHEST),"occupied chest");
        level.setBlockAndUpdate(CHEST.below(),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(CHEST,Blocks.CHEST.defaultBlockState());
        var salt=method(wheel,"saltWater",ServerLevel.class,BlockPos.class);
        var wrong=SITE.east(12);
        place(wrong,"tfc:brine",1000);
        check((int)salt.invoke(null,level,wrong)==0,"accepted brine");
        for (int n=0;n<3;n++) {
            place(source(n),"minecraft:milk",4000);
            place(destination(n),SALT,amount(n));
            check((int)salt.invoke(null,level,destination(n))==amount(n),"salt water "+n);
            ingredient(milk,n,"rennet",2);
        }
        arm(1,source(0),4000);
    }

    private void arm(int phase,BlockPos pos,int duration) throws Exception {
        step=phase;
        sealed=(long)read(level.getBlockEntity(pos),"getSealedTick");
        edge=false;
        skip(sealed+duration-20-now());
        check(now()==sealed+duration-20,"clock");
    }

    private void advance() throws Exception {
        int duration=step==1?4000:step==2?1000:16000;
        long elapsed=now()-sealed;
        if (elapsed<duration) return;
        if (elapsed==duration) {
            if (step==3) for (int n=0;n<2;n++) waiting(n);
            edge=true;
            return;
        }
        check(edge && elapsed<=duration+2,"timer "+step+" "+elapsed);
        // The TFC clock may advance between the barrel tick and ServerTickEvent.Post.
        boolean output=switch (step) {
            case 1 -> slot(source(0)).isEmpty();
            case 2 -> is(slot(source(0)),"food/milk_curd");
            case 3 -> is(slot(destination(0)),"gouda_wheel");
            default -> throw new AssertionError(step);
        };
        if (elapsed==duration+1 && !output) return;
        System.out.println(PREFIX+"step="+step+" elapsed="+elapsed+" now="+now());
        if (step==1) {
            for (int n=0;n<3;n++) ingredient(curd,n,"cheesecloth",4);
            arm(2,source(0),1000);
        } else if (step==2) seal();
        else collect();
    }

    private static boolean is(ItemStack stack,String item) {
        return id("firmalife:"+item).equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    private void seal() throws Exception {
        for (int n=0;n<3;n++) {
            var stack=(ItemStack)method(curd,"collect",ServerLevel.class,BlockPos.class,UUID.class)
                    .invoke(null,level,source(n),order(n));
            check(is(stack,"food/milk_curd") && stack.getCount()==4,"curds "+n);
            chest().setItem(n,stack);
            long date=(long)read(food(stack),"getCreationDate");
            var b=batch(n);
            var before=level.getBlockEntity(destination(n)).saveWithoutMetadata(level.registryAccess());
            check(!offer(batch(n,99,date),"ready",stack) && !offer(batch(n,n,date+1),"ready",stack)
                    && offer(b,"ready",stack) && !offer(b,"start",stack) && stack.getCount()==4
                    && before.equals(level.getBlockEntity(destination(n)).saveWithoutMetadata(level.registryAccess())),
                    "preview or foreign order "+n);
            check(!(boolean)action(b,"spent"),"claimed before transfer "+n);
            if (n==2) continue;
            var cargo=chest().removeItem(n,3);
            check(offer(b,"start",cargo) && cargo.isEmpty(),"wheel start "+n);
            waiting(n);
        }
        var same=wheel.getDeclaredConstructor(UUID.class,BlockPos.class,BlockPos.class,int.class,long.class);
        same.setAccessible(true);
        var replay=same.newInstance(order(0),source(0),destination(2),750,(long)read(food(chest().getItem(2)),"getCreationDate"));
        check(!offer(replay,"ready",chest().getItem(2)) && !(boolean)action(replay,"spent"),"spent order accepted again");
        finish("sealed=2 saltWater=750,1000 curds=6 spare=2");
    }

    private void waiting(int n) throws Exception {
        var b=batch(n);
        var stack=slot(destination(n));
        check(chest().getItem(n).getCount()==1 && stack.getCount()==3 && is(stack,"food/milk_curd")
                && read(food(stack),"getCreationDate").equals(read(food(chest().getItem(n)),"getCreationDate"))
                && (boolean)action(b,"spent") && action(b,"stage").toString().equals("WAITING") && ((ItemStack)action(b,"collect")).isEmpty(),
                "waiting "+n+" "+action(b,"stage"));
        liquid(destination(n),SALT,amount(n));
        liquid(source(n),"firmalife:whey",4000);
    }

    private void collect() throws Exception {
        for (int n=0;n<2;n++) {
            var b=batch(n);
            long date=(long)read(food(chest().getItem(n)),"getCreationDate");
            var foreign=batch(n,99,date);
            check((boolean)action(b,"spent") && !(boolean)action(foreign,"spent")
                    && action(b,"stage").toString().equals("DONE") && action(foreign,"stage").toString().equals("HELD")
                    && ((ItemStack)action(foreign,"collect")).isEmpty() && !(boolean)action(b,"collected"),"binding "+n);
            var taken=(ItemStack)action(b,"collect");
            check(is(taken,"gouda_wheel") && taken.getCount()==1 && (boolean)action(b,"collected")
                    && (boolean)action(b,"spent") && !(boolean)action(foreign,"collected") && ((ItemStack)action(b,"collect")).isEmpty(),"wheel "+n);
            check(chest().getItem(n).getCount()==1 && is(chest().getItem(n),"food/milk_curd")
                    && !(boolean)read(food(chest().getItem(n)),"isRotten"),"spare curd "+n);
            chest().setItem(3+n,taken);
            liquid(destination(n),SALT,amount(n)-750);
            liquid(source(n),"firmalife:whey",4000);
        }
        var control=chest().getItem(2);
        var b=batch(2);
        long expiry=(long)read(food(control),"getRottenDate");
        skip(expiry-16002-now());
        check(now()==expiry-16002 && offer(b,"ready",control),"last admissible start");
        skip(1);
        check(now()==expiry-16001 && !(boolean)read(food(control),"isRotten")
                && !offer(b,"ready",control),"too little lifetime");
        skip(16001);
        check(now()==expiry && !offer(b,"ready",control) && (boolean)read(food(control),"isRotten")
                && control.getCount()==4 && slot(destination(2)).isEmpty(),"expired curds");
        liquid(destination(2),SALT,750);
        finish("wheels=2 left=0,250 restored=true stale=blocked foreign=blocked");
    }
}
