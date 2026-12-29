package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

import static frontier.devtest.SupplyTest.*;

/** Disposable world on K4's plot. A single order, real TFC vessel and two independent issues. */
@EventBusSubscriber(modid="frontier_devtest")
public final class SupperK6Test {
    private static final UUID MEAL=new UUID(12,60), CANCEL=new UUID(12,61), AGAIN=new UUID(12,62);
    private static final String SOUP="tfc:food/vegetables_soup",BOWL="tfc:ceramic/bowl",CARROT="tfc:food/carrot";
    private static final BlockPos POT=TARGET.north(4), HOUSE=TARGET.west(5), TILL=KitchenK4Test.TILL;
    private static UUID cook;
    private static String mode, result="NOT_STARTED", info="";
    private static int clock,motion;
    private static Vec3 previousCook;
    private static boolean boiling;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-k6-test").requires(src->src.hasPermission(4));
        for (String action:new String[]{"start","resume","expired"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            if (SettlementRoster.get(level).towns().isEmpty()!=action.equals("start")) return 0;
            mode=action;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K6 "+mode),true);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K6 "+result+" "+info),true);
            return 1;
        })));
    }

    private static void log(String line) {
        info="tick="+clock+" "+line;
        System.out.println("FRONTIER K6 "+result+" "+info);
    }

    private static void refuse(Runnable action) {
        try { action.run(); } catch (IllegalStateException|IllegalArgumentException expected) { return; }
        throw new AssertionError("expected refusal");
    }

    private static Supper.View order(UUID id) { return Supper.order(owner,CORE,id,cook,TARGET,12); }

    private static KitchenReadiness.Orders read() {
        var before=chest(TARGET).saveCustomOnly(level.registryAccess());
        var pot=level.getBlockEntity(POT).saveCustomOnly(level.registryAccess());
        var a=KitchenReadiness.orders(owner,CORE,cook,TARGET);
        var b=KitchenReadiness.orders(owner,CORE,cook,TARGET);
        require(a.equals(b) && before.equals(chest(TARGET).saveCustomOnly(level.registryAccess()))
                && pot.equals(level.getBlockEntity(POT).saveCustomOnly(level.registryAccess())),"preview mutated kitchen");
        return a;
    }

    private static void fill(boolean again) throws Exception {
        var pot=level.getBlockEntity(POT);
        if (again) pot.getClass().getMethod("extinguish",BlockState.class).invoke(pot,pot.getBlockState());
        var tank=(IFluidHandler)pot.getClass().getMethod("getInventory").invoke(pot);
        require(tank.fill(new FluidStack(Fluids.WATER,1000),IFluidHandler.FluidAction.EXECUTE)==1000,"fill pot");
    }

    static UUID kitchen() throws Exception {
        ColdStorageProbe.log(level);
        KitchenVesselF7.check(level);
        station();
        var pantry=chest(TARGET);
        pantry.setItem(0,KitchenVesselF7.pack(item(FOOD),item(CARROT).copyWithCount(2)));
        pantry.setItem(2,item("tfc:wood/log/oak"));
        pantry.setItem(3,item(BOWL));
        return cook;
    }

    static UUID station() throws Exception {
        for (var p:BlockPos.betweenClosed(BASE.offset(0,-1,-3),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        near(FARM);
        Wave3Post.seed(level,owner,CORE);
        LandCommand.found(owner,CORE,BASE.north(3),BASE.offset(31,0,15));
        context().core().setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        level.setBlock(TILL,Blocks.CHEST.defaultBlockState(),3);
        chest(TILL).setItem(0,item(SPUR).copyWithCount(64));
        SettlementService.bindTreasury(context(),TILL);
        bed(HOUSE);
        level.setBlock(POT.above(4),Blocks.STONE.defaultBlockState(),3);
        var block=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:pot")).orElseThrow();
        level.setBlock(POT,block.defaultBlockState(),3);
        fill(false);
        near(TARGET);
        owner.getInventory().selected=7;
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
        PrivateEmployment.placeChest(context(),TARGET);
        var c=context();
        var job=SettlementService.vacancy(c,"cook",HOUSE,POT);
        cook=SettlementService.invite(c,job.id());
        SettlementService.hire(c,cook);
        return cook;
    }

    private static void setup() throws Exception {
        kitchen();
        var pantry=chest(TARGET);
        var one=pantry.saveCustomOnly(level.registryAccess());
        require(read().canPrepare() && !KitchenReadiness.canPreparePair(owner,CORE,cook,TARGET),"one bowl");
        refuse(()->order(MEAL));
        require(one.equals(pantry.saveCustomOnly(level.registryAccess())),"rejected order took food");
        pantry.setItem(3,item(BOWL).copyWithCount(2));
        var preview=read();
        require(!preview.served() && preview.canPrepare() && preview.route(),"first order "+preview);
        refuse(()->Supper.order(owner,CORE,MEAL,cook,TARGET,6));
        var other=FakePlayerFactory.get(level,new GameProfile(new UUID(12,63),"OtherBoss"));
        other.setPos(owner.position());
        refuse(()->Supper.order(other,CORE,MEAL,cook,TARGET,12));
        var before=pantry.getItem(0).save(level.registryAccess());
        require(order(CANCEL).phase().equals("PICKUP"),"cancel setup");
        refuse(()->Supper.cancel(other,CANCEL));
        var cancelled=Supper.cancel(owner,CANCEL);
        require(cancelled.phase().equals("CANCELLED") && cancelled.equals(order(CANCEL))
                && cancelled.equals(Supper.cancel(owner,CANCEL)) && before.equals(pantry.getItem(0).save(level.registryAccess())),
                "cancel changed inventory or restarted job");
        log("refusals=price,owner,missing-bowl cancelled=true ready="+read());
    }

    // Verify the exact server-generated chat commands, without simulating a client click.
    static java.util.List<String> menuActions() throws Exception {
        return menuActions(owner);
    }

    static java.util.List<String> menuActions(net.minecraft.server.level.ServerPlayer actor) throws Exception {
        var method=Class.forName("frontier.SupperMenu").getDeclaredMethod("at",
                net.minecraft.server.level.ServerPlayer.class,BlockPos.class);
        method.setAccessible(true);
        var menu=(net.minecraft.network.chat.Component)method.invoke(null,actor,TARGET);
        var commands=new java.util.ArrayList<String>();
        menu.visit((style,part)->{
            var click=style.getClickEvent();
            if (click!=null && click.getAction()==net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND)
                commands.add(click.getValue());
            return java.util.Optional.empty();
        },net.minecraft.network.chat.Style.EMPTY);
        return commands;
    }

    private static void startOrder() throws Exception {
        var pantry=chest(TARGET);
        var offered=menuActions();
        require(offered.size()==3 && offered.stream().anyMatch(s->s.startsWith("/frontier-supper open "))
                && offered.stream().anyMatch(s->s.startsWith("/frontier-supper order ")
                && s.contains(cook.toString()) && s.endsWith(" 12")) && offered.stream().anyMatch(s->
                s.startsWith("/frontier-supper single ") && s.contains(cook.toString()) && s.endsWith(" 6")),
                "missing counter offer "+offered);
        require(pantry.countItem(item(SOUP).getItem())==0 && pantry.countItem(item(BOWL).getItem())==2
                && pantry.countItem(item("tfc:wood/log/oak").getItem())==1 && read().canPrepare(),"speculative cooking");
        var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        calendar.getClass().getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
        calendar.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(calendar,true);
        var v=order(MEAL);
        require(v.phase().equals("PICKUP") && v.equals(order(MEAL)) && !v.first().equals(v.second()),"ticket "+v);
        require(menuActions().contains("/frontier-supper cancel "+MEAL),"missing cancellation");
        refuse(()->KitchenJob.local(owner,CORE,MEAL,cook,TARGET));
        refuse(()->Supper.collect(owner,MEAL,1,6));
        log("order="+v);
    }

    private static void verify(int sold) throws Exception {
        var v=order(MEAL);
        var pantry=chest(TARGET);
        var menu=Restaurant.menu(owner,MEAL);
        var actions=menuActions();
        for (int portion=1;portion<=2;portion++)
            require(actions.contains("/frontier-supper collect "+MEAL+" "+portion+" 6")==
                    (sold==0 || sold==1 && portion==1),"wrong collection actions "+actions);
        require(v.prepared()==2 && v.sold()==sold && v.phase().equals("DONE")
                && menu.sold()==sold && menu.available()==2-sold && !KitchenReadiness.inspect(owner,CORE).ready()
                && pantry.countItem(item(SPUR).getItem())==sold*6 && pantry.countItem(item(SOUP).getItem())==2-sold
                && SettlementService.balance(context())==64,"order or till "+v+" "+menu);
        var vessel=pantry.getItem(0);
        require(vessel.is(item("tfc:ceramic/vessel").getItem()) && vessel.getCount()==1,"vessel lost");
        var inv=(IItemHandler)Class.forName("net.dries007.tfc.common.component.mold.Vessel")
                .getMethod("get",ItemStack.class).invoke(null,vessel);
        for (int i=0;i<4;i++) require(inv.getStackInSlot(i).isEmpty(),"unused food in vessel");
        var r=read();
        require(r.sold()==sold && r.served()==(sold>0) && r.route() && r.ready()==(sold==2)
                && r.equals(KitchenReadiness.orders(owner,CORE)),"wrong readiness "+r);
        if (sold>0) require("REPLAY".equals(Supper.collect(owner,MEAL,2,6)),"second receipt replay");
        refuse(()->Supper.cancel(owner,MEAL));
        refuse(()->Restaurant.buy(owner,MEAL,v.first()));
        require(menu.equals(Restaurant.menu(owner,MEAL)),"replay modified tray");
    }

    private static void first() throws Exception {
        require(boiling && motion>5,"no active cooking");
        StandCalendar.set(level,(int)Math.floorMod(level.getDayTime(),24000L));
        var pantry=chest(TARGET);
        require(pantry.countItem(item(BOWL).getItem())==0 && pantry.countItem(item("tfc:wood/log/oak").getItem())==0,
                "materials not consumed");
        // Prepare the next basket. Even a ready pot and complete ingredients cannot replace the reservation.
        fill(true);
        for (int i=11;i<15;i++) require(pantry.getItem(i).isEmpty(),"fixture slot");
        pantry.setItem(11,item(FOOD));
        pantry.setItem(12,item(CARROT).copyWithCount(2));
        pantry.setItem(13,item("tfc:wood/log/oak"));
        pantry.setItem(14,item(BOWL).copyWithCount(2));
        verify(0);
        require(!Supper.discardable(owner,MEAL,1) && !Supper.discardable(owner,MEAL,2),"fresh write-off offered");
        refuse(()->Supper.discard(owner,MEAL,1));
        var other=FakePlayerFactory.get(level,new GameProfile(new UUID(12,63),"OtherBoss"));
        refuse(()->Supper.collect(other,MEAL,2,6));
        refuse(()->Supper.collect(owner,MEAL,2,5));
        refuse(()->Supper.collect(owner,MEAL,2,6));
        refuse(()->KitchenJob.local(owner,CORE,AGAIN,cook,TARGET));
        refuse(()->order(AGAIN));
        owner.getInventory().setItem(3,item(SPUR).copyWithCount(6));
        require("OK".equals(Supper.collect(owner,MEAL,2,6)),"second ticket");
        verify(1);
        require(owner.getInventory().countItem(item(SOUP).getItem())==1
                && owner.getInventory().countItem(item(SPUR).getItem())==0,"first payment");
        result="FIRST";
        log("meal="+MEAL+" plate=2 sold=1 till=6 reserved=1 F7=empty moved="+motion+" replay=stable");
    }

    private static void expire() throws Exception {
        var pantry=chest(TARGET);
        int slot=-1;
        for (int i=0;i<27;i++) if (pantry.getItem(i).is(item(SOUP).getItem())) slot=i;
        require(slot>=0,"remaining serving");
        var dish=pantry.getItem(slot);
        var food=Class.forName("net.dries007.tfc.common.component.food.FoodCapability").getMethod("get",ItemStack.class).invoke(null,dish);
        var end=(long)Class.forName("net.dries007.tfc.common.component.food.IFood").getMethod("getRottenDate").invoke(food);
        var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        var type=calendar.getClass();
        var now=(long)type.getMethod("getTicks").invoke(calendar);
        require(end>now && end-now<100000000L,"bad expiry");
        type.getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
        type.getMethod("skipForwardBy",long.class).invoke(calendar,end-now+256L);
        refuse(()->Supper.collect(owner,MEAL,1,6));
        require(owner.getInventory().countItem(item(SPUR).getItem())==6 && pantry.countItem(item(SPUR).getItem())==6
                && pantry.countItem(item(SOUP).getItem())==1 && Restaurant.menu(owner,MEAL).available()==0,"rotten order");
        var other=FakePlayerFactory.get(level,new GameProfile(new UUID(12,63),"OtherBoss"));
        other.setPos(owner.position());
        require(Supper.discardable(owner,MEAL,1) && !Supper.discardable(owner,MEAL,2)
                && !Supper.discardable(other,MEAL,1),"write-off rights or expiry");
        refuse(()->Supper.discard(other,MEAL,1));
        refuse(()->Supper.discard(owner,MEAL,2));
        var changed=dish.copy();
        changed.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,Component.literal("Другая миска"));
        pantry.setItem(slot,changed);
        require(!Supper.discardable(owner,MEAL,1),"changed stack");
        refuse(()->Supper.discard(owner,MEAL,1));
        pantry.setItem(slot,dish);
        var before=dish.save(level.registryAccess()).copy();
        require(Supper.discard(owner,MEAL,1).equals("OK") && Supper.discard(owner,MEAL,1).equals("REPLAY")
                && !Supper.discardable(owner,MEAL,1),"write-off replay");
        refuse(()->Supper.collect(owner,MEAL,1,6));
        var state=Supper.status(owner,MEAL);
        require(state.discarded()==1 && state.sold()==1 && KitchenJob.discarded(level,MEAL)==1
                && Supper.collect(owner,MEAL,2,6).equals("REPLAY") && pantry.getItem(slot)==dish
                && before.equals(dish.save(level.registryAccess())) && pantry.countItem(item(SPUR).getItem())==6
                && owner.getInventory().countItem(item(SPUR).getItem())==6,"write-off changed goods or money");
        // Advance only placed ingredients in the first batch. Keep every stale item in its original slot.
        require(pantry.getItem(21).isEmpty() && pantry.getItem(22).isEmpty(),"restock slots");
        pantry.setItem(21,item(FOOD));
        pantry.setItem(22,item(CARROT).copyWithCount(2));
        var next=read();
        require(next.ready() && next.sold()==1,"reservation not released "+next);
        require(order(AGAIN).phase().equals("PICKUP") && Supper.cancel(owner,AGAIN).phase().equals("CANCELLED")
                && pantry.getItem(slot)==dish && before.equals(dish.save(level.registryAccess()))
                && read().ready() && read().sold()==1,"replacement reset service or removed spoiled dish");
        result="EXPIRED";
        log("sold=1 rotten=1 retained=6 till=6 discarded=1 unchanged=true replay=stable next=ready");
    }

    private static void run() throws Exception {
        if (clock<90) return;
        if (clock==90) {
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            level.players().add(owner);
            if (mode.equals("start")) {
                StandCalendar.set(level,1200);
                setup();
                return;
            }
            near(TARGET);
            cook=Supper.status(owner,MEAL).phase().equals("DONE") ? KitchenJob.status(owner,MEAL).cook() : null;
            verify(1);
            require(owner.getInventory().countItem(item(SOUP).getItem())==0,"FakePlayer replay created food");
            owner.getInventory().setItem(3,item(SPUR).copyWithCount(6));
            if (mode.equals("expired")) { expire(); return; }
            require("OK".equals(Supper.collect(owner,MEAL,1,6)) && "REPLAY".equals(Supper.collect(owner,MEAL,1,6)),
                    "first ticket after restart");
            return;
        }
        if (!mode.equals("start")) {
            if (clock<155) return;
            verify(2);
            require(owner.getInventory().countItem(item(SOUP).getItem())==1
                    && owner.getInventory().countItem(item(SPUR).getItem())==0,"second payment");
            result="RESUMED";
            log("meal="+MEAL+" sold=2 till=12 reserved=0 replay=stable next=ready soup=0 F7=empty");
            return;
        }
        if (clock<155) return;
        if (clock==155) { startOrder(); return; }
        var state=KitchenJob.status(owner,MEAL);
        if (clock%300==0) log("cooking="+state+" day="+level.getDayTime());
        if (state.phase().equals("COOK")) boiling=true;
        var pos=level.getEntity(cook).position();
        if (previousCook!=null && previousCook.distanceToSqr(pos)>.0001) motion++;
        previousCook=pos;
        require(!state.phase().equals("HELD"),"held "+state);
        if (state.phase().equals("DONE")) first();
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post e) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            require(clock<(mode.equals("start")?3500:260),"timeout "+info);
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL";
            log(failure.toString());
            failure.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
