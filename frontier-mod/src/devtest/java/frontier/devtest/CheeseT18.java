package frontier.devtest;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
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

/** Disposable worlds. Input fixtures only. Live TFC barrels must finish both recipes themselves. */
@EventBusSubscriber(modid="frontier_devtest")
public final class CheeseT18 {
    private static String prefix="FRONTIER CHEESE18 ";
    private static final BlockPos SITE=new BlockPos(1605,200,1605);
    private static CheeseT18 run;
    private static String result="IDLE";

    private final ServerLevel level;
    private final boolean resume,curds;
    private final int barrels;
    private final Object clock;
    private final Method required,ready,start,stage,toggle;
    private boolean forced,adjusted,online,edge;
    private float originalRate;
    private int ticks,step;
    private long sealed;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        register(event,false);
        register(event,true);
    }

    private static void register(RegisterCommandsEvent event,boolean curds) {
        String label=curds ? "FRONTIER CURD18 " : "FRONTIER CHEESE18 ";
        var cmd=Commands.literal(curds ? "frontier-curd18-test" : "frontier-cheese18-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"start","resume"}) cmd.then(Commands.literal(action).executes(c->{
            if (run!=null) return 0;
            prefix=label;
            try {
                run=new CheeseT18(c.getSource().getServer().overworld(),action.equals("resume"),curds);
                result="RUNNING "+action;
            } catch (Exception | LinkageError failure) { fail(failure); }
            c.getSource().sendSuccess(()->Component.literal(prefix+result),false);
            return run!=null?1:0;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(prefix+result),false);
            return prefix.equals(label) && result.startsWith("PASS")?1:0;
        })));
    }

    private static void fail(Throwable failure) {
        failure.printStackTrace();
        result="ASSERTFAIL "+failure;
        System.out.println(prefix+result);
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
            if (!run.resume && run.step==0) run.seed();
            if (run!=null) run.advance();
        } catch (Exception | LinkageError | AssertionError failure) { fail(failure); }
    }

    private static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }

    private static Method api(String name,Class<?>... parameters) throws Exception {
        var method=Class.forName("frontier.CheeseBarrel").getDeclaredMethod(name,parameters);
        method.setAccessible(true);
        return method;
    }

    private CheeseT18(ServerLevel level,boolean resume,boolean curds) throws Exception {
        this.curds=curds;
        this.barrels=curds?3:2;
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
    // Third barrel keeps a second 2 L batch sealed until it actually spoils.
    private static int portions(int n) {return n==3?1:n;}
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
        check(actual.getAmount()==portions(n)*2000 && id(fluid).equals(BuiltInRegistries.FLUID.getKey(actual.getFluid()))
                && items(n).getStackInSlot(0).isEmpty() && items(n).getStackInSlot(1).isEmpty()
                && slot.getCount()==count && (count==0 || slot.is(item(ingredient,1).getItem())),
                "contents "+n+" "+actual+" slot="+slot);
    }

    private void timer(int n) throws Exception {
        check((long)read(barrel(n),"getRecipeTick")==sealed && (long)read(barrel(n),"getSealedTick")==sealed,
                "timer "+n+" "+barrel(n).saveWithoutMetadata(level.registryAccess()));
    }

    // Only on a rejected preview. Revisit each guard without swallowing the original adapter error.
    private void explain(int n,ItemStack stack) {
        try {
            var p=pos(n);
            var held=stack.copyWithCount(portions(n));
            var slot=items(n);
            System.out.println(prefix+"ingredient="+stack+" patch="+stack.getComponentsPatch()+" max="+stack.getMaxStackSize()
                    +" rennet="+api("rennet",ItemStack.class).invoke(null,stack));
            var physical=api("inspect",ServerLevel.class,BlockPos.class,boolean.class).invoke(null,level,p,false);
            var expected=api("recipe",ServerLevel.class).invoke(null,level);
            var key=id("firmalife:barrel_sealed/curdled_milk");
            System.out.println(prefix+"physical="+(physical!=null)+" recipe="+(expected!=null)
                    +" required="+required.invoke(null,level,p)+" valid="+slot.isItemValid(2,held)
                    +" simulatedRemainder="+slot.insertItem(2,held.copy(),true));
            try {
                if (physical!=null) System.out.println(prefix+"production selector="+api("selected",ServerLevel.class,
                        physical.getClass(),ItemStack.class,Recipe.class,ResourceLocation.class).invoke(null,level,physical,held,expected,key));
            } catch (Exception | LinkageError failure) {
                failure.printStackTrace();
            }
            // Independent selector control on a new, unplaced TFC block entity. No live slot or world write.
            var be=barrel(n);
            var isolated=be.getType().create(p,be.getBlockState());
            check(isolated!=null && isolated!=be && !isolated.hasLevel(),"isolated barrel");
            var copy=(IFluidHandler)read(isolated,"getInventory");
            check(copy!=slot,"isolated inventory");
            int filled=copy.fill(tank(n).getFluidInTank(0).copy(),IFluidHandler.FluidAction.EXECUTE);
            var rest=((IItemHandler)copy).insertItem(2,held.copy(),false);
            System.out.println(prefix+"isolated fill="+filled+" rest="+rest);
            var type=Class.forName("net.dries007.tfc.common.recipes.input.BarrelInventory");
            var get=Class.forName("net.dries007.tfc.common.recipes.BarrelRecipe").getMethod("get",Level.class,Supplier.class,type);
            var types=Class.forName("net.dries007.tfc.common.recipes.TFCRecipeTypes");
            for (String name:new String[]{"BARREL_SEALED","BARREL_INSTANT","BARREL_INSTANT_FLUID"}) {
                var selected=(RecipeHolder<?>)get.invoke(null,level,types.getField(name).get(null),copy);
                System.out.println(prefix+"isolated "+name+"="+(selected==null?"none":selected.id()+" same="+(selected.value()==expected)));
            }
        } catch (Exception | LinkageError | AssertionError failure) {
            failure.printStackTrace();
        }
    }

    private void seed() throws Exception {
        sealed=now();
        for (int n=1;n<=barrels;n++) {
            var p=pos(n);
            check(level.isEmptyBlock(p),"empty site");
            level.setBlockAndUpdate(p.below(),Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(p,BuiltInRegistries.BLOCK.getOptional(id("tfc:wood/barrel/oak")).orElseThrow().defaultBlockState());
            int amount=portions(n);
            var cargo=item("rennet",amount);
            for (int i=1;i<=amount*2;i++) {
                var milk=new FluidStack(BuiltInRegistries.FLUID.getOptional(id("minecraft:milk")).orElseThrow(),1000);
                check(tank(n).fill(milk,IFluidHandler.FluidAction.EXECUTE)==1000,"milk "+i);
                check((int)required.invoke(null,level,p)==(i%2==0?i/2:0),"amount "+i);
            }
            var before=barrel(n).saveWithoutMetadata(level.registryAccess());
            var wrong=item("rennet",3-amount);
            check(!(boolean)ready.invoke(null,level,p,item("cheesecloth",amount))
                    && !(boolean)start.invoke(null,level,p,order(n),wrong) && wrong.getCount()==3-amount,"wrong cargo");
            boolean exact=(boolean)ready.invoke(null,level,p,cargo);
            boolean stock=(boolean)ready.invoke(null,level,p,item("rennet",3));
            var after=barrel(n).saveWithoutMetadata(level.registryAccess());
            if (!exact || !stock || !before.equals(after) || cargo.getCount()!=amount) {
                System.out.println(prefix+"preview "+n+" before="+before+" after="+after);
                explain(n,cargo);
                explain(n,item("rennet",3));
                throw new AssertionError("preview "+n+" exact="+exact+" stock="+stock
                        +" stable="+before.equals(after)+" left="+cargo.getCount());
            }
            check((boolean)start.invoke(null,level,p,order(n),cargo) && cargo.isEmpty(),"start "+n);
            waiting(n);
        }
        if (!curds) finish("sealed milk=2000+4000 rennet=1+2 tick="+sealed);
    }

    private void waiting(int n) throws Exception {
        var extra=item("rennet",portions(n));
        check(phase(n).equals("WAITING") && stage.invoke(null,level,pos(n),order(3-n)).toString().equals("HELD")
                && (int)required.invoke(null,level,pos(n))==0
                && !(boolean)start.invoke(null,level,pos(n),order(n),extra) && extra.getCount()==portions(n),"binding "+n+" "+phase(n));
        contents(n,"minecraft:milk","rennet",portions(n));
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
            for (int n=1;n<=barrels;n++) {
                if (curds && resume) curdWaiting(n);
                else waiting(n);
            }
            var original=(CompoundTag)read(clock,"write");
            originalRate=original.getFloat("calendarTickRate");
            online=original.getBoolean("arePlayersLoggedOn");
            adjusted=true;
            clock.getClass().getMethod("setCalendarTickRate",float.class).invoke(clock,1f);
            clock.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(clock,true);
            System.out.println(prefix+"loaded sealed="+sealed+" now="+now());
            step=curds && resume ? 2 : 1;
            nearEnd(step==1?4000:1000);
            return;
        }
        long elapsed=now()-sealed;
        int duration=step==1?4000:1000;
        if (elapsed<duration) return;
        if (elapsed==duration) {
            for (int n=1;n<=barrels;n++) {
                timer(n);
                if (step==1) waiting(n);
                else if (curds) curdWaiting(n);
                else contents(n,"tfc:curdled_milk","cheesecloth",n*2);
            }
            edge=true;
            System.out.println(prefix+"still sealed at "+elapsed+" tick="+now());
            return;
        }
        check(edge && elapsed<=duration+2,"timer edge "+elapsed);
        if (elapsed==duration+1 && !items(1).getStackInSlot(2).isEmpty()
                && items(1).getStackInSlot(2).is(item(step==1?"rennet":"cheesecloth",1).getItem())) return;
        for (int n=1;n<=barrels;n++) {
            timer(n);
            if (step==1) {
                check(phase(n).equals("DONE"),"finish "+phase(n));
                contents(n,"tfc:curdled_milk","",0);
            } else contents(n,"firmalife:whey","food/milk_curd",portions(n)*2);
        }
        System.out.println(prefix+"result duration="+duration+" elapsed="+elapsed+" tick="+now());
        if (step==2) {
            if (curds) {
                for (int n=1;n<=2;n++) collect(n);
                expiry();
                finish("collected=2+4 whey=2000+4000 date=true restored=true spoiled=held");
            } else finish("curds=2+4 whey=2000+4000 sealed=4000+1000 restored=true");
            return;
        }
        var recipe=level.getRecipeManager().byKey(id("firmalife:barrel_sealed/food/milk_curd")).orElseThrow().value();
        for (int n=1;n<=barrels;n++) {
            if (curds) secondSeal(n);
            else {
                toggle.invoke(null,level,pos(n),barrel(n).getBlockState());
                check(phase(n).equals("HELD"),"opened barrel");
                check(items(n).insertItem(2,item("cheesecloth",2*n),false).isEmpty(),"cloth");
                toggle.invoke(null,level,pos(n),barrel(n).getBlockState());
            }
            check(read(barrel(n),"getRecipe")==recipe && (int)read(recipe,"getDuration")==1000,"loaded recipe");
        }
        sealed=now();
        if (curds) {
            for (int n=1;n<=barrels;n++) curdWaiting(n);
            finish("cloth=2+4+2 sealed=true tick="+sealed);
            return;
        }
        nearEnd(1000);
        step=2;
    }

    private Object curd(String method,int n,UUID order,ItemStack... cargo) throws Exception {
        var type=Class.forName("frontier.CheeseCurd");
        var api=cargo.length==0 ? type.getDeclaredMethod(method,ServerLevel.class,BlockPos.class,UUID.class)
                : type.getDeclaredMethod(method,ServerLevel.class,BlockPos.class,UUID.class,ItemStack.class);
        api.setAccessible(true);
        return cargo.length==0 ? api.invoke(null,level,pos(n),order) : api.invoke(null,level,pos(n),order,cargo[0]);
    }

    private void secondSeal(int n) throws Exception {
        int count=portions(n)*2;
        var cargo=item("cheesecloth",count);
        var before=barrel(n).saveWithoutMetadata(level.registryAccess());
        var shortStack=item("cheesecloth",count-1);
        var large=item("cheesecloth",count+1);
        check((int)curd("required",n,order(n))==count && (int)curd("required",n,order(0))==0
                && !(boolean)curd("ready",n,order(n),item("rennet",count))
                && !(boolean)curd("start",n,order(0),cargo) && cargo.getCount()==count
                && !(boolean)curd("start",n,order(n),shortStack) && shortStack.getCount()==count-1
                && (boolean)curd("ready",n,order(n),large)
                && !(boolean)curd("start",n,order(n),large) && large.getCount()==count+1
                && before.equals(barrel(n).saveWithoutMetadata(level.registryAccess())),"cloth preview "+n);
        check((boolean)curd("start",n,order(n),cargo) && cargo.isEmpty(),"second seal "+n);
    }

    private void curdWaiting(int n) throws Exception {
        var repeat=item("cheesecloth",portions(n)*2);
        check(curd("stage",n,order(n)).toString().equals("WAITING")
                && curd("stage",n,order(0)).toString().equals("HELD")
                && (int)curd("required",n,order(n))==0
                && !(boolean)curd("start",n,order(n),repeat) && repeat.getCount()==portions(n)*2
                && ((ItemStack)curd("collect",n,order(n))).isEmpty(),"cloth binding "+n);
        contents(n,"tfc:curdled_milk","cheesecloth",portions(n)*2);
        timer(n);
    }

    private static Object food(ItemStack stack) throws Exception {
        return Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                .getMethod("get",ItemStack.class).invoke(null,stack);
    }

    private void collect(int n) throws Exception {
        check(curd("stage",n,order(n)).toString().equals("DONE")
                && ((ItemStack)curd("collect",n,order(0))).isEmpty()
                && !(boolean)curd("collected",n,order(n)),"fresh curd "+n);
        var stack=items(n).getStackInSlot(2);
        long date=(long)read(food(stack),"getCreationDate");
        var image=stack.save(level.registryAccess());
        var taken=(ItemStack)curd("collect",n,order(n));
        check(taken.getCount()==2*portions(n) && date>=0 && date==(long)read(food(taken),"getCreationDate")
                && !(boolean)read(food(taken),"isRotten") && image.equals(taken.save(level.registryAccess()))
                && (boolean)curd("collected",n,order(n)) && !(boolean)curd("collected",n,order(0))
                && ((ItemStack)curd("collect",n,order(n))).isEmpty(),"collection "+n);
        contents(n,"firmalife:whey","",0);
        System.out.println(prefix+"taken="+taken.getCount()+" created="+date+" now="+now());
    }

    private void expiry() throws Exception {
        var dairy=food(items(3).getStackInSlot(2));
        long date=(long)read(dairy,"getCreationDate"),expiry=(long)read(dairy,"getRottenDate");
        check(date>=0 && expiry>now()+1,"expiry "+date+" "+expiry);
        var skip=clock.getClass().getMethod("skipForwardBy",long.class);
        skip.invoke(clock,expiry-now()-1);
        check(now()==expiry-1 && curd("stage",3,order(3)).toString().equals("DONE")
                && !(boolean)read(dairy,"isRotten"),"last fresh tick");
        skip.invoke(clock,1L);
        check(now()==expiry && curd("stage",3,order(3)).toString().equals("HELD")
                && ((ItemStack)curd("collect",3,order(3))).isEmpty() && !(boolean)curd("collected",3,order(3))
                && (boolean)read(dairy,"isRotten"),"first spoiled tick");
        contents(3,"firmalife:whey","food/milk_curd",2);
        timer(3);
        System.out.println(prefix+"spoiled created="+date+" expiry="+expiry+" lifetime="+(expiry-date));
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
        System.out.println(prefix+result);
        run=null;
    }
}
