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
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

/** Disposable worlds. Input fixtures only. Two live TFC barrels must finish both recipes themselves. */
@EventBusSubscriber(modid="frontier_devtest")
public final class CheeseT18 {
    private static final String PREFIX="FRONTIER CHEESE18 ";
    private static final BlockPos SITE=new BlockPos(1605,200,1605);
    private static CheeseT18 run;
    private static String result="IDLE";

    private final ServerLevel level;
    private final boolean resume;
    private final Object clock;
    private final Method required,ready,start,stage,toggle;
    private boolean forced,adjusted,online,edge;
    private float originalRate;
    private int ticks,step;
    private long sealed;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-cheese18-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"start","resume"}) cmd.then(Commands.literal(action).executes(c->{
            if (run!=null) return 0;
            try {
                run=new CheeseT18(c.getSource().getServer().overworld(),action.equals("resume"));
                result="RUNNING "+action;
            } catch (Exception | LinkageError failure) { fail(failure); }
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result),false);
            return run!=null?1:0;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result),false);
            return result.startsWith("PASS")?1:0;
        })));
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

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (run==null || run.level.getServer()!=e.getServer()) return;
        try {
            if (++run.ticks==1) run.forced=run.level.setChunkForced(SITE.getX()>>4,SITE.getZ()>>4,true);
            if (run.ticks<30) return;
            check(run.ticks<260,"timeout step="+run.step);
            if (!run.resume) run.seed();
            else run.advance();
        } catch (Exception | LinkageError | AssertionError failure) { fail(failure); }
    }

    private static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }

    private static Method api(String name,Class<?>... parameters) throws Exception {
        var method=Class.forName("frontier.CheeseBarrel").getDeclaredMethod(name,parameters);
        method.setAccessible(true);
        return method;
    }

    private CheeseT18(ServerLevel level,boolean resume) throws Exception {
        this.level=level;
        this.resume=resume;
        clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        required=api("required",ServerLevel.class,BlockPos.class);
        ready=api("ready",ServerLevel.class,BlockPos.class,ItemStack.class);
        start=api("start",ServerLevel.class,BlockPos.class,UUID.class,ItemStack.class);
        stage=api("stage",ServerLevel.class,BlockPos.class,UUID.class);
        toggle=Class.forName("net.dries007.tfc.common.blocks.devices.BarrelBlock")
                .getMethod("toggleSeal",Level.class,BlockPos.class,BlockState.class);
    }

    private static Object read(Object object,String method) throws Exception {
        return object.getClass().getMethod(method).invoke(object);
    }
    private static ResourceLocation id(String key) {return ResourceLocation.parse(key);}
    private static ItemStack item(String name,int count) {
        return new ItemStack(BuiltInRegistries.ITEM.getOptional(id("firmalife:"+name)).orElseThrow(),count);
    }
    private static UUID order(int n) {return new UUID(18,n);}
    private static BlockPos pos(int n) {return SITE.east(2*n);}
    private BlockEntity barrel(int n) {return level.getBlockEntity(pos(n));}
    private IFluidHandler tank(int n) throws Exception {return (IFluidHandler)read(barrel(n),"getInventory");}
    private IItemHandler items(int n) throws Exception {return (IItemHandler)tank(n);}
    private long now() throws Exception {return (long)read(clock,"getTicks");}
    private String phase(int n) throws Exception {return stage.invoke(null,level,pos(n),order(n)).toString();}

    private void contents(int n,String fluid,String ingredient,int count) throws Exception {
        var actual=tank(n).getFluidInTank(0);
        var slot=items(n).getStackInSlot(2);
        check(actual.getAmount()==n*2000 && id(fluid).equals(BuiltInRegistries.FLUID.getKey(actual.getFluid()))
                && items(n).getStackInSlot(0).isEmpty() && items(n).getStackInSlot(1).isEmpty()
                && slot.getCount()==count && (count==0 || slot.is(item(ingredient,1).getItem())),
                "contents "+n+" "+actual+" slot="+slot);
    }

    private void timer(int n) throws Exception {
        check((long)read(barrel(n),"getRecipeTick")==sealed && (long)read(barrel(n),"getSealedTick")==sealed,
                "timer "+n+" "+barrel(n).saveWithoutMetadata(level.registryAccess()));
    }

    private void seed() throws Exception {
        sealed=now();
        for (int n=1;n<=2;n++) {
            var p=pos(n);
            check(level.isEmptyBlock(p),"empty site");
            level.setBlockAndUpdate(p.below(),Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(p,BuiltInRegistries.BLOCK.getOptional(id("tfc:wood/barrel/oak")).orElseThrow().defaultBlockState());
            var cargo=item("rennet",n);
            for (int i=1;i<=n*2;i++) {
                var milk=new FluidStack(BuiltInRegistries.FLUID.getOptional(id("minecraft:milk")).orElseThrow(),1000);
                check(tank(n).fill(milk,IFluidHandler.FluidAction.EXECUTE)==1000,"milk "+i);
                check((int)required.invoke(null,level,p)==(i%2==0?i/2:0),"amount "+i);
            }
            var before=barrel(n).saveWithoutMetadata(level.registryAccess());
            var wrong=item("rennet",3-n);
            check(!(boolean)ready.invoke(null,level,p,item("cheesecloth",n))
                    && !(boolean)start.invoke(null,level,p,order(n),wrong) && wrong.getCount()==3-n,"wrong cargo");
            check((boolean)ready.invoke(null,level,p,cargo) && (boolean)ready.invoke(null,level,p,item("rennet",3))
                    && before.equals(barrel(n).saveWithoutMetadata(level.registryAccess())) && cargo.getCount()==n,"preview "+n);
            check((boolean)start.invoke(null,level,p,order(n),cargo) && cargo.isEmpty(),"start "+n);
            waiting(n);
        }
        finish("sealed milk=2000+4000 rennet=1+2 tick="+sealed);
    }

    private void waiting(int n) throws Exception {
        var extra=item("rennet",n);
        check(phase(n).equals("WAITING") && stage.invoke(null,level,pos(n),order(3-n)).toString().equals("HELD")
                && (int)required.invoke(null,level,pos(n))==0
                && !(boolean)start.invoke(null,level,pos(n),order(n),extra) && extra.getCount()==n,"binding "+n+" "+phase(n));
        contents(n,"minecraft:milk","rennet",n);
        timer(n);
    }

    private void nearEnd(int duration) throws Exception {
        long delta=sealed+duration-20-now();
        check(delta>0,"too late for boundary "+delta);
        clock.getClass().getMethod("skipForwardBy",long.class).invoke(clock,delta);
        check(now()==sealed+duration-20,"clock advance");
        edge=false;
    }

    private void advance() throws Exception {
        if (step==0) {
            sealed=(long)read(barrel(1),"getSealedTick");
            for (int n=1;n<=2;n++) waiting(n);
            var original=(CompoundTag)read(clock,"write");
            originalRate=original.getFloat("calendarTickRate");
            online=original.getBoolean("arePlayersLoggedOn");
            adjusted=true;
            clock.getClass().getMethod("setCalendarTickRate",float.class).invoke(clock,1f);
            clock.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(clock,true);
            System.out.println(PREFIX+"loaded sealed="+sealed+" now="+now());
            nearEnd(4000);
            step=1;
            return;
        }
        long elapsed=now()-sealed;
        int duration=step==1?4000:1000;
        if (elapsed<duration) return;
        if (elapsed==duration) {
            for (int n=1;n<=2;n++) {
                timer(n);
                if (step==1) waiting(n);
                else contents(n,"tfc:curdled_milk","cheesecloth",n*2);
            }
            edge=true;
            System.out.println(PREFIX+"still sealed at "+elapsed+" tick="+now());
            return;
        }
        check(edge && elapsed<=duration+2,"timer edge "+elapsed);
        if (elapsed==duration+1 && !items(1).getStackInSlot(2).isEmpty()
                && items(1).getStackInSlot(2).is(item(step==1?"rennet":"cheesecloth",1).getItem())) return;
        for (int n=1;n<=2;n++) {
            timer(n);
            if (step==1) {
                check(phase(n).equals("DONE"),"finish "+phase(n));
                contents(n,"tfc:curdled_milk","",0);
            } else contents(n,"firmalife:whey","food/milk_curd",n*2);
        }
        System.out.println(PREFIX+"result duration="+duration+" elapsed="+elapsed+" tick="+now());
        if (step==2) {
            finish("curds=2+4 whey=2000+4000 sealed=4000+1000 restored=true");
            return;
        }
        var recipe=level.getRecipeManager().byKey(id("firmalife:barrel_sealed/food/milk_curd")).orElseThrow().value();
        for (int n=1;n<=2;n++) {
            toggle.invoke(null,level,pos(n),barrel(n).getBlockState());
            check(phase(n).equals("HELD"),"opened barrel");
            check(items(n).insertItem(2,item("cheesecloth",2*n),false).isEmpty(),"cloth");
            toggle.invoke(null,level,pos(n),barrel(n).getBlockState());
            check(read(barrel(n),"getRecipe")==recipe && (int)read(recipe,"getDuration")==1000,"loaded recipe");
        }
        sealed=now();
        nearEnd(1000);
        step=2;
    }

    private void close() throws Exception {
        if (adjusted) {
            clock.getClass().getMethod("setCalendarTickRate",float.class).invoke(clock,originalRate);
            clock.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(clock,online);
            adjusted=false;
        }
        if (forced) level.setChunkForced(SITE.getX()>>4,SITE.getZ()>>4,false);
    }

    private void finish(String evidence) throws Exception {
        close();
        result="PASS "+evidence;
        System.out.println(PREFIX+result);
        run=null;
    }
}
