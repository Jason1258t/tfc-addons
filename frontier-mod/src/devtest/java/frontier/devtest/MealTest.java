package frontier.devtest;

import frontier.*;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

import static frontier.devtest.SupplyTest.*;

/** Disposable full-pack world. One farm, one paid delivery, one municipal kitchen. */
@EventBusSubscriber(modid="frontier_devtest")
public final class MealTest {
    private static final String STEP=System.getProperty("frontier.wave6");
    static final UUID MEAL=new UUID(6,4);
    private static final BlockPos POT=BASE.offset(25,0,12), COOK_HOME=BASE.offset(20,0,12);
    private static final List<BlockPos> PLOTS=List.of(SOIL,SOIL.east());
    private static final String CARROT="tfc:food/carrot", LOG="tfc:wood/log/oak",
            BOWL="tfc:ceramic/bowl", SOUP="tfc:food/vegetables_soup";
    private static final Map<BlockPos,Object> grown=new HashMap<>();
    private static int sowings, kitchenStart, motion;
    private static UUID cook;
    private static Object calendar;
    private static String tag(ItemStack stack) {return stack.save(level.registryAccess()).toString();}
    private static void reject(Runnable op,String why) {
        try {op.run();} catch (IllegalArgumentException|IllegalStateException expected) {return;}
        throw new AssertionError(why);
    }

    private static CourierJob.View request(UUID number,long ceiling) {
        return SupplyOrder.request(owner,CORE,number,worker,TARGET,FOOD,1,ceiling);
    }

    static boolean provision(int wages) throws Exception {
        if (phase==0) {
            if (context().town().independent(farmer)==null) return false;
            for (var soil:PLOTS) plot(soil);
            chest(FARM).setItem(1,item(SEED).copyWithCount(2));
            reject(()->FieldWork.plan(owner,CORE,farmer,List.of(SOIL,SOIL),2,true,FIELD),"duplicate plot");
            FieldWork.plan(owner,CORE,farmer,PLOTS,2,true,FIELD);
            phase=1;
        }
        if (phase==1) {
            var plan=FieldWork.planView(level,farmer);
            require(plan!=null && plan.order().equals(FIELD) && plan.plots().size()==2,"plan");
            for (var f:plan.plots()) {
                require(!f.phase().equals("HELD"),"field held "+f);
                if (f.phase().equals("GROW")) {
                    var p=f.soil().above();
                    var be=level.getBlockEntity(p);
                    if (be!=null && grown.get(p)!=be) {
                        require(f.hydration()>=10 && f.hydration()<=65,"invalid moisture "+f);
                        mature(p);
                        grown.put(p,be);
                        sowings++;
                    }
                }
            }
            if (ticks%320==0) trace("plan "+plan);
            if (!plan.done()) return false;
            require(sowings==4 && plan.completed()==4 && grown.size()==2,"replant "+plan);
            var view=FarmMarket.view(level,farmer);
            if (view==null || view.free()==0) return false;
            require(view.free()==1 && chest(FARM).countItem(item(SEED).getItem())==2,"seed reserve "+view);
            trace("field farmer="+farmer+" plots=2 sowings="+sowings+" completed="+plan.completed()
                    +" seeds=2 foodAtHome="+chest(FARM).countItem(item(FOOD).getItem())+" offered=1");
            return dispatch(wages);
        }
        return pickup();
    }

    static boolean dispatch(int wages) {
        hireKeeper(wages);
        owner.setPos(1610.75,200,1607.75);
        owner.getInventory().setItem(3,item(SPUR).copyWithCount(3));
        cargo=FreeFarmCounter.offer(owner,farmer).item().copy();
        reject(()->request(new UUID(6,8),2),"price ceiling");
        require(owner.getInventory().countItem(item(SPUR).getItem())==3 && chest(SOURCE).isEmpty()
                && FarmMarket.view(level,farmer).balance()==0,"charged on refusal");
        require(request(ORDER,3).phase()==CourierJob.Phase.RESERVED,"reserve");
        require(request(ORDER,3).phase()==CourierJob.Phase.RESERVED,"replay");
        require(ItemStack.matches(cargo,chest(SOURCE).getItem(0)) && chest(TARGET).isEmpty()
                && owner.getInventory().countItem(item(SPUR).getItem())==0
                && owner.getInventory().countItem(cargo.getItem())==0
                && FarmMarket.view(level,farmer).balance()==3,"receipt and source");
        trace("sale refusedAt=2 paid=3 replay=RESERVED item="+tag(cargo));
        phase=2;
        return pickup();
    }

    static boolean pickup() {
        var job=CourierJob.status(owner,ORDER);
        if (job.phase()==CourierJob.Phase.RESERVED) return false;
        require(job.phase()==CourierJob.Phase.CARRYING && ItemStack.matches(cargo,job.cargo())
                && chest(SOURCE).isEmpty() && chest(TARGET).isEmpty(),"pickup "+job);
        trace("PASS provision worker="+worker+" order="+ORDER+" cargo="+tag(job.cargo()));
        return true;
    }

    private static void prepareKitchen() throws Exception {
        near(TARGET);
        var pantry=chest(TARGET);
        pantry.setItem(1,item(CARROT).copyWithCount(2));
        pantry.setItem(2,item(LOG));
        pantry.setItem(3,item(BOWL).copyWithCount(2));
        level.setBlock(POT.above(4),Blocks.STONE.defaultBlockState(),3);
        level.setBlock(POT,BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:pot")).orElseThrow().defaultBlockState(),3);
        var pot=level.getBlockEntity(POT);
        var tank=(IFluidHandler)pot.getClass().getMethod("getInventory").invoke(pot);
        require(tank.fill(new FluidStack(Fluids.WATER,1000),IFluidHandler.FluidAction.EXECUTE)==1000,"fill pot");
        bed(COOK_HOME);
        chest(CITY).setItem(0,item(SPUR).copyWithCount(64));
        var c=context();
        require(SettlementService.balance(c)==64,"city spurs");
        reject(()->SettlementService.vacancy(c,"cook",COOK_HOME,TARGET),"cook needs a pot");
        var vacancy=SettlementService.vacancy(c,"cook",COOK_HOME,POT);
        cook=SettlementService.invite(c,vacancy.id());
        SettlementService.hire(c,cook);
        calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        calendar.getClass().getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
        calendar.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(calendar,true);
        KitchenJob.assign(owner,CORE,MEAL,cook,TARGET);
        reject(()->SettlementService.dismiss(c,cook),"dismiss during cooking");
        kitchenStart=ticks;
        previous=null;
        trace("kitchen cook="+cook+" cabbage=1 carrots=2 bowls=2 oak=1 water=1000");
    }

    static boolean serve() throws Exception {
        if (phase==0) {
            var plan=FieldWork.planView(level,farmer);
            require(plan.done() && plan.completed()==4 && plan.plots().size()==2,"plan after restart");
            require(FarmMarket.view(level,farmer).balance()==3 && chest(SOURCE).isEmpty()
                    && chest(TARGET).isEmpty(),"restart balances");
            owner.setPos(1610.75,200,1607.75);
            var job=request(ORDER,3);
            require(job.phase()==CourierJob.Phase.CARRYING,"restart replay "+job);
            cargo=job.cargo().copy();
            trace("resumed worker="+worker+" order="+ORDER+" cargo="+tag(cargo));
            phase=1;
        }
        if (phase==1) {
            var job=CourierJob.status(owner,ORDER);
            var now=level.getEntity(worker).position();
            if (previous!=null && previous.distanceToSqr(now)>0.0001) walked++;
            previous=now;
            if (job.phase()==CourierJob.Phase.CARRYING) return false;
            require(job.phase()==CourierJob.Phase.DONE && walked>5 && ItemStack.matches(cargo,chest(TARGET).getItem(0))
                    && request(ORDER,3).phase()==CourierJob.Phase.DONE,"receipt "+job);
            trace("delivered motion="+walked+" item="+tag(cargo));
            prepareKitchen();
            phase=2;
        }
        var view=KitchenJob.status(owner,MEAL);
        var now=level.getEntity(cook).position();
        if (previous!=null && previous.distanceToSqr(now)>0.0001) motion++;
        previous=now;
        if (!view.phase().equals(last) || ticks%300==0) {
            var pot=level.getBlockEntity(POT);
            trace("cook "+view+" pos="+now+" day="+level.getDayTime()+" heat="+pot.getClass().getMethod("getTemperature").invoke(pot)
                    +" boiling="+pot.getClass().getMethod("getBoilingTicks").invoke(pot));
            last=view.phase();
        }
        require(!view.phase().equals("HELD"),"kitchen "+view);
        if (!view.phase().equals("DONE")) return false;
        var pantry=chest(TARGET);
        require(ticks-kitchenStart>=1500 && motion>5 && view.served()==2 && pantry.countItem(item(SOUP).getItem())==2,
                "physical meal "+view+" motion="+motion);
        for (var id:List.of(FOOD,CARROT,LOG,BOWL)) require(pantry.countItem(item(id).getItem())==0,"left "+id);
        require(KitchenJob.assign(owner,CORE,MEAL,cook,TARGET).phase().equals("DONE")
                && pantry.countItem(item(SOUP).getItem())==2 && FarmMarket.view(level,farmer).balance()==3,"meal replay");
        for (int i=0;i<pantry.getContainerSize();i++) if (!pantry.getItem(i).isEmpty()) {
            String served=tag(pantry.getItem(i));
            require(served.contains(BOWL),"bowl component "+served);
            trace("dish "+served);
        }
        require(SettlementPayroll.get(level).account(farmer)==null && SettlementPayroll.get(level).account(worker)==null
                && SettlementPayroll.get(level).account(cook)!=null,"wrong employer");
        trace("PASS serve cook="+cook+" motion="+motion+" elapsed="+(ticks-kitchenStart)+" meals=2 farmer=3 private="
                +PrivateEmployment.view(context(),worker).paid()+" city="+SettlementService.balance(context()));
        return true;
    }

    private static boolean stand, delivered;
    private static String result;
    @SubscribeEvent public static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-k2-test").requires(src -> src.hasPermission(2))
                .then(Commands.literal("start").executes(c -> {
                    require(result==null && STEP==null && ticks==0,"fresh world required");
                    stand=true;
                    result="RUNNING";
                    c.getSource().sendSuccess(()->Component.literal("K2 started"),true);
                    return 1;
                }))
                .then(Commands.literal("report").executes(c -> {
                    c.getSource().sendSuccess(()->Component.literal(result+" phase="+phase+" ticks="+ticks+" "+last),true);
                    return 1;
                })));
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post event) {
        if ((!stand && STEP==null) || ticks<0) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1)
                for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            if (ticks<90) return;
            if (ticks==90) start();
            require(ticks<5500,"timeout "+STEP+" phase="+phase);
            if (stand) {
                if (!delivered) {
                    if (!provision(12)) return;
                    delivered=true;
                    phase=1;
                    previous=null;
                }
                if (!serve()) return;
                result="FRONTIER K2 PASS "+RestaurantK2.check(owner,MEAL,TARGET)+" elapsed="+ticks;
            } else if (!(STEP.equals("provision")?provision(12):serve())) return;
        } catch(Throwable failure) {
            result="ASSERTFAIL "+failure;
            trace("FAIL "+STEP+" phase="+phase+" "+failure);
            failure.printStackTrace();
        }
        ticks=-1;
        level.players().remove(owner);
        if (stand) {
            for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
        } else event.getServer().halt(false);
    }
}
