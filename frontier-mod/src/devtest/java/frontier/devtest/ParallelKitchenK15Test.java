package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.crafting.RecipeInput;
import net.neoforged.neoforge.items.IItemHandler;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

import static frontier.devtest.SupplyTest.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

/** Disposable flat world. Save with two lit TFC pots, then serve a resident and a player on independent trays. */
@EventBusSubscriber(modid="frontier_devtest")
public final class ParallelKitchenK15Test {
    private static final UUID FIRST=new UUID(15,1), SECOND=new UUID(15,2), CANCEL=new UUID(15,3),
            REFILL=new UUID(15,4), CLASH=new UUID(15,5);
    private static final BlockPos OTHER=TARGET.west(7), HOUSE=BASE.offset(17,0,13), POT=OTHER.north(4);
    private static final String SOUP="tfc:food/vegetables_soup", BOWL="tfc:ceramic/bowl", CARROT="tfc:food/carrot";
    private static final String LOG="tfc:wood/log/oak";
    private static final String BUCKET="tfc:wooden_bucket";
    private static FluidStack drop;
    private static String mode, result="IDLE",info="";
    private static UUID firstCook,secondCook;
    private static int clock,overlap,eating,refilling,extinguished;
    private static Vec3 left,right;
    private static double leftWalk,rightWalk;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-k15-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"start","resume","choice","cold","cold-resume","cold-limit","cold-finish","water","water-resume"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            if (SettlementRoster.get(level).towns().isEmpty()==reload(action)) return 0;
            mode=action;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K15 "+mode),true);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K15 "+result+" "+info),true);
            return 1;
        })));
    }

    private static boolean reload(String action) { return action.endsWith("resume") || action.startsWith("cold-"); }

    private static void trace(String line) {
        info="mode="+mode+" tick="+clock+" "+line;
        System.out.println("FRONTIER K15 "+result+" "+info);
    }

    private static void denied(Runnable callback) {
        try { callback.run(); } catch (IllegalArgumentException|IllegalStateException expected) { return; }
        throw new AssertionError("unexpected transaction");
    }

    private static int stock(BlockPos pos,String id) { return chest(pos).countItem(item(id).getItem()); }

    private static void calendar() throws Exception {
        var time=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        time.getClass().getMethod("setCalendarTickRate",float.class).invoke(time,1f);
        time.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(time,true);
    }

    private static int boiling(BlockPos pos) throws Exception {
        var pot=level.getBlockEntity(pos);
        return (int)pot.getClass().getMethod("getBoilingTicks").invoke(pot);
    }

    @SuppressWarnings({"unchecked","rawtypes"})
    private static String heat(BlockPos pos) throws Exception {
        var pot=level.getBlockEntity(pos);
        var inv=(IItemHandler)pot.getClass().getMethod("getInventory").invoke(pot);
        var n=pot.saveCustomOnly(level.registryAccess());
        var recipe=level.getRecipeManager().byKey(ResourceLocation.parse("tfc:pot/soup_3")).orElseThrow().value();
        boolean matches=((net.minecraft.world.item.crafting.Recipe)recipe).matches((RecipeInput)inv,level);
        return "lit="+pot.getBlockState().getValue(BlockStateProperties.LIT)
                +" fuel="+n.getInt("burnTicks")+" temp="+n.getFloat("temperature")
                +" pre="+n.getInt("preBoilingTicks")+" boil="+n.getInt("boilingTicks")
                +" last="+n.getLong("lastPlayerTick")+" soup3="+matches
                +" hot="+pot.getClass().getMethod("isBoiling").invoke(pot)
                +" water="+((IFluidHandler)inv).getFluidInTank(0).getAmount()
                +" inputs="+inv.getStackInSlot(4)+","+inv.getStackInSlot(5)+","+inv.getStackInSlot(6);
    }

    private static void diagnostics() throws Exception {
        var time=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        System.out.println("FRONTIER K15 HEAT "+mode+" tick="+clock+" game="+level.getGameTime()
                +" player="+time.getClass().getMethod("getTicks").invoke(time)
                +" A["+heat(TARGET.north(4))+"] B["+heat(POT)+"]");
    }

    private static void setup() throws Exception {
        StandCalendar.set(level,1200);
        firstCook=MunicipalK8Test.setup();
        chest(KitchenK4Test.TILL).setItem(2,item(SPUR).copyWithCount(64));
        bed(HOUSE);
        level.setBlock(POT.above(4),Blocks.STONE.defaultBlockState(),3);
        level.setBlock(POT,BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:pot")).orElseThrow().defaultBlockState(),3);
        var pot=level.getBlockEntity(POT);
        var tank=(IFluidHandler)pot.getClass().getMethod("getInventory").invoke(pot);
        require(tank.fill(new FluidStack(Fluids.WATER,1000),IFluidHandler.FluidAction.EXECUTE)==1000,"fill second pot");
        near(OTHER);
        owner.getInventory().selected=7;
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
        PrivateEmployment.placeChest(context(),OTHER);
        var c=context();
        var job=SettlementService.vacancy(c,"cook",HOUSE,POT);
        secondCook=SettlementService.invite(c,job.id());
        SettlementService.hire(c,secondCook);
        var pantry=chest(OTHER);
        pantry.setItem(0,item(FOOD));
        pantry.setItem(1,item(CARROT).copyWithCount(2));
        pantry.setItem(2,item("tfc:wood/log/oak"));
        pantry.setItem(3,item(BOWL));
        pantry.setItem(4,item(BOWL));
        near(TARGET.west(3));
        require(SettlementService.balance(c)==192 && !firstCook.equals(secondCook),"two distinct cooks");
    }

    private static Supper.View player(UUID id) { return Supper.single(owner,CORE,id,secondCook,OTHER,6); }

    // Single server turn on a fresh fixture. Remove temporary obstructions before ticking any entity.
    private static void choice() {
        var t=context().town().id();
        MunicipalAdvance.issue(context(),worker,6);
        DiningRoom.configure(owner,t,firstCook,TARGET,DiningRoom.revision(level),true);
        DiningRoom.configure(owner,t,secondCook,OTHER,DiningRoom.revision(level),true);
        var pos=level.getEntity(worker).blockPosition();
        require(pos.distManhattan(OTHER)<pos.distManhattan(TARGET),"expected nearest B "+pos);
        var front=TARGET.relative(chest(TARGET).getBlockState().getValue(ChestBlock.FACING));
        require(level.getBlockState(front).isAir(),"front occupied");
        for (var dir:Direction.Plane.HORIZONTAL)
            require(level.getBlockState(POT.relative(dir)).isAir(),"pot approach occupied");
        var stone=Blocks.STONE.defaultBlockState();
        var air=Blocks.AIR.defaultBlockState();
        require(player(CANCEL).phase().equals("PICKUP"),"busy B");
        level.setBlock(front,stone,3);
        denied(()->MunicipalLunch.choose(owner,worker));
        require(!MunicipalLunch.pending(level,worker) && KitchenJob.remainingOrders(level)==8191,"busy or blocked");
        require(Supper.cancel(owner,CANCEL).phase().equals("CANCELLED"),"cancel B");
        for (var dir:Direction.Plane.HORIZONTAL) level.setBlock(POT.relative(dir),stone,3);
        denied(()->MunicipalLunch.choose(owner,worker));
        require(!MunicipalLunch.pending(level,worker) && KitchenJob.remainingOrders(level)==8191,"blocked stove");
        level.setBlock(front,air,3);
        var meal=MunicipalLunch.choose(owner,worker);
        require(meal.phase().equals("PICKUP") && KitchenJob.status(owner,meal.meal()).cook().equals(firstCook),
                "did not choose A "+meal);
        for (var dir:Direction.Plane.HORIZONTAL) level.setBlock(POT.relative(dir),air,3);
        require(KitchenReadiness.orders(owner,CORE,secondCook,OTHER).canPrepare()
                && MunicipalLunch.choose(owner,worker).equals(meal) && meal.meal().equals(ResidentDining.latest(owner,worker))
                && KitchenJob.remainingOrders(level)==8190 && meal.wallet().balance()==6
                && stock(TARGET,SPUR)==0 && stock(OTHER,SPUR)==0 && SettlementService.balance(context())==186,
                "changed ticket or early charge");
        result="CHOICE";
        trace("busy=skipped noApproach=skipped blockedPot=skipped selected=A sameTicket="+meal.receipt()
                +" wallet=6 treasury=186 paid=0");
    }

    private static void place() throws Exception {
        calendar();
        if (mode.equals("start")) chest(TARGET).setItem(2,item(LOG).copyWithCount(4));
        MunicipalAdvance.issue(context(),worker,6);
        var meal=MunicipalLunch.order(owner,CORE,FIRST,worker,firstCook,TARGET,6);
        require(meal.phase().equals("PICKUP"),"resident order "+meal);
        require(KitchenReadiness.orders(owner,CORE,secondCook,OTHER).canPrepare(),"independent counter blocked");
        denied(()->Supper.single(owner,CORE,CLASH,firstCook,OTHER,6));
        denied(()->Supper.single(owner,CORE,CLASH,secondCook,TARGET,6));
        denied(()->player(FIRST));
        require(player(CANCEL).phase().equals("PICKUP"),"second pickup");
        var stranger=FakePlayerFactory.get(level,new GameProfile(new UUID(15,8),"OtherOwner"));
        stranger.setPos(owner.position());
        denied(()->Supper.cancel(stranger,CANCEL));
        var before=chest(TARGET).saveCustomOnly(level.registryAccess());
        require(Supper.cancel(owner,CANCEL).phase().equals("CANCELLED") && meal.equals(MunicipalLunch.status(owner,worker,FIRST))
                && before.equals(chest(TARGET).saveCustomOnly(level.registryAccess())),"cancel touched wrong counter");
        var order=player(SECOND);
        require(order.phase().equals("PICKUP") && order.equals(player(SECOND)) && !order.first().equals(meal.receipt())
                && KitchenJob.remainingOrders(level)==8189 && SettlementService.balance(context())==186,"parallel reservations");
        denied(()->KitchenJob.status(owner,CLASH));
        left=level.getEntity(firstCook).position();
        right=level.getEntity(secondCook).position();
        trace("twoOrders=true cancelled=own-only ticketA="+meal.receipt()+" ticketB="+order.first());
    }

    private static void start(KitchenJob.View a,KitchenJob.View b) throws Exception {
        var p=level.getEntity(firstCook).position();
        var q=level.getEntity(secondCook).position();
        leftWalk+=left.distanceTo(p);
        rightWalk+=right.distanceTo(q);
        left=p;
        right=q;
        require(!a.phase().equals("DONE") && !b.phase().equals("DONE"),"missed concurrent cooking");
        if (!a.phase().equals("COOK") || !b.phase().equals("COOK")) return;
        require(level.getBlockState(TARGET.north(4)).getValue(BlockStateProperties.LIT)
                && level.getBlockState(POT).getValue(BlockStateProperties.LIT),"unlit pot");
        if (mode.equals("cold")) {
            if (++overlap<20) return;
            diagnostics();
            for (var point:new BlockPos[]{TARGET.north(4),POT}) {
                var pot=level.getBlockEntity(point);
                pot.getClass().getMethod("extinguish",BlockState.class).invoke(pot,pot.getBlockState());
                pot.setChanged();
            }
            coldCheck(a,b);
            freeze();
            diagnostics();
            result="COLD";
            trace("bothLit=false orders=2 wallet=6 paid=0");
            return;
        }
        // Unloading both cold pots while RCON sleeps consumes an entire minute of TFC fuel
        // without any warm-up on reload. Save two actual boils, with time left on both logs.
        if (++overlap<20 || clock<1050 || boiling(TARGET.north(4))<1 || boiling(POT)<1) return;
        diagnostics();
        require(stock(TARGET,LOG)==3,"overfed hot pot");
        require(leftWalk>.2 && rightWalk>.2 && stock(TARGET,BOWL)==0 && stock(OTHER,BOWL)==1
                && stock(TARGET,CARROT)==0 && stock(OTHER,CARROT)==0 && stock(TARGET,FOOD)==0 && stock(OTHER,FOOD)==0
                && stock(TARGET,SPUR)==0 && stock(OTHER,SPUR)==0 && MunicipalLunch.wallet(owner,worker).balance()==6,
                "wrong stock, payment or movement");
        freeze();
        result="COOKING";
        trace("bothLit=true overlap="+overlap+" cookA="+firstCook+" cookB="+secondCook+" walkA="+leftWalk
                +" walkB="+rightWalk+" treasury=186 wallet=6");
    }

    private static void freeze() throws Exception {
        StandCalendar.set(level,(int)Math.floorMod(level.getDayTime(),24000L));
        // The FakePlayer is leaving. A zero calendar rate alone still advances TFC playerTime.
        var time=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        time.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(time,false);
    }

    private static void coldCheck(KitchenJob.View a,KitchenJob.View b) throws Exception {
        require(a.phase().equals("COOK") && b.phase().equals("COOK") && a.served()==0 && b.served()==0
                && stock(TARGET,BOWL)==0 && stock(OTHER,BOWL)==1 && stock(TARGET,SPUR)==0 && stock(OTHER,SPUR)==0
                && stock(TARGET,SOUP)==0 && stock(OTHER,SOUP)==0 && MunicipalLunch.wallet(owner,worker).balance()==6
                && SettlementService.balance(context())==186 && KitchenJob.remainingOrders(level)==8189,
                "unexpected sale or new order "+a+" "+b);
        for (var counter:new BlockPos[]{TARGET,OTHER}) {
            var pot=level.getBlockEntity(counter.north(4));
            var inv=(IItemHandler)pot.getClass().getMethod("getInventory").invoke(pot);
            var saved=pot.saveCustomOnly(level.registryAccess());
            require(!pot.getBlockState().getValue(BlockStateProperties.LIT) && saved.getInt("burnTicks")==0
                    && stock(counter,"tfc:wood/log/oak")==0 && stock(counter,CARROT)==0 && stock(counter,FOOD)==0,
                    "free fuel or new stock");
            for (int i=0;i<4;i++) require(inv.getStackInSlot(i).isEmpty(),"unexpected pot fuel");
            var id=counter.equals(TARGET)?FIRST:SECOND;
            String pause=KitchenJob.pause(owner,id);
            require(pause.startsWith("Не хватает огня.") && saved.equals(pot.saveCustomOnly(level.registryAccess())),
                    "unproven batch or changed contents "+id+" "+pause);
        }
    }

    private static void interruptions(KitchenJob.View a,KitchenJob.View b) throws Exception {
        coldCheck(a,b);
        require(a.reason().contains("огонь") && b.reason().contains("огонь"),"no real visits after restart "+a+" "+b);
        var pot=level.getBlockEntity(POT);
        var inv=(IItemHandler)pot.getClass().getMethod("getInventory").invoke(pot);
        var original=inv.getStackInSlot(4);
        require(!original.has(DataComponents.CUSTOM_NAME),"fixture vegetable");
        original.set(DataComponents.CUSTOM_NAME,Component.literal("K15 changed"));
        try {
            require(KitchenJob.pause(owner,SECOND).startsWith("Партия изменилась")
                    && KitchenJob.pause(owner,FIRST).startsWith("Не хватает огня."),"accepted a substituted batch");
        } finally { original.remove(DataComponents.CUSTOM_NAME); }
        var abilities=owner.getAbilities();
        boolean build=abilities.mayBuild;
        abilities.mayBuild=false;
        try { require(KitchenJob.pause(owner,FIRST).contains("доступ"),"missing access check"); }
        finally { abilities.mayBuild=build; }
        var cook=level.getEntity(secondCook);
        var seat=new ArmorStand(level,cook.getX(),cook.getY(),cook.getZ());
        var pos=cook.position();
        require(cook.startRiding(seat,true),"could not interrupt cook");
        try { require(KitchenJob.pause(owner,SECOND).startsWith("Повар недоступен"),"reported cooking without cook"); }
        finally { cook.stopRiding(); cook.setPos(pos); }
        coldCheck(a,b);
        diagnostics();
        trace("parties=2 changed=refused denied=refused cookUnavailable=true wallet=6 paid=0 fuel=0");
    }

    private static IItemHandler inventory(BlockPos p) throws Exception {
        var pot=level.getBlockEntity(p);
        return (IItemHandler)pot.getClass().getMethod("getInventory").invoke(pot);
    }

    private static void coldResume(KitchenJob.View a,KitchenJob.View b) throws Exception {
        if (clock<240) return;
        var point=TARGET.north(4);
        var pot=level.getBlockEntity(point);
        boolean lit=pot.getBlockState().getValue(BlockStateProperties.LIT);
        boolean first=mode.equals("cold-resume"),limit=mode.equals("cold-limit");
        int logs=first?1:3;
        if (clock==240) {
            if (first) interruptions(a,b); else coldCheck(a,b);
            // Stock arrives only after both cooks have been observed waiting. Keep B empty.
            chest(TARGET).setItem(2,item(LOG).copyWithCount(logs));
            if (first) inventory(point).getStackInSlot(4).set(DataComponents.CUSTOM_NAME,Component.literal("K15 changed"));
            else {
                // A second basket would be available if the cook incorrectly started a new batch.
                chest(TARGET).setItem(0,item(FOOD));
                chest(TARGET).setItem(1,item(CARROT).copyWithCount(2));
            }
        }
        if (first && clock<=300) {
            require(!lit && stock(TARGET,LOG)==1 && KitchenJob.pause(owner,FIRST).startsWith("Партия изменилась"),
                    "changed A spent a log");
            if (clock==300) inventory(point).getStackInSlot(4).remove(DataComponents.CUSTOM_NAME);
            return;
        }
        require(stock(TARGET,CARROT)==(first?0:2) && stock(TARGET,FOOD)==(first?0:1)
                && stock(OTHER,LOG)==0 && stock(OTHER,BOWL)==1 && stock(OTHER,SPUR)==0 && stock(OTHER,SOUP)==0
                && b.phase().equals("COOK") && b.served()==0 && !level.getBlockState(POT).getValue(BlockStateProperties.LIT)
                && stock(TARGET,LOG)>=logs-1 && KitchenJob.remainingOrders(level)==8189,
                "extra withdrawal or wrong kitchen");
        if (refilling==0) {
            require(stock(TARGET,SPUR)==0 && MunicipalLunch.wallet(owner,worker).balance()==6,"paid before meal");
            if (first || limit) {
                if (extinguished==0) {
                    if (!lit || first && boiling(point)<80) return;
                    require(stock(TARGET,LOG)==logs-1,"unbacked ignition");
                    diagnostics();
                    pot.getClass().getMethod("extinguish",BlockState.class).invoke(pot,pot.getBlockState());
                    pot.setChanged();
                    extinguished=clock;
                    return;
                }
                require(!lit && stock(TARGET,LOG)==logs-1,"repeated charge after interruption");
                if (first) {
                    if (boiling(point)>0 || (float)pot.getClass().getMethod("getTemperature").invoke(pot)>230) return;
                    coldCheck(a,b);
                    freeze();
                    result="RELIT";
                    trace("firstAutomatic=1 advanced=true cooled=true B=waiting wallet=6 paid=0");
                } else {
                    if (clock-extinguished<260) return;
                    String note=KitchenJob.pause(owner,FIRST);
                    require(note.startsWith("Варка не продвинулась") && a.phase().equals("COOK"),"no progress guard "+note);
                    result="REFUSED";
                    trace("secondAutomatic=1 progress=false remaining=2 carrots=2 cabbage=1 B=waiting wallet=6 paid=0");
                }
                return;
            }
            if (!a.phase().equals("DONE")) return;
            require(a.served()==1 && stock(TARGET,LOG)==2 && stock(TARGET,SOUP)==1
                    && Supper.remainder(owner,FIRST).equals("FRESH")
                    && MunicipalLunch.status(owner,worker,FIRST).phase().equals("WAITING"),"wrong recovered tray");
            StandCalendar.set(level,5500);
            refilling=clock;
            return;
        }
        var mob=(Mob)level.getEntity(worker);
        if (mob.isUsingItem() && mob.getUseItem().is(item(SOUP).getItem())) eating++;
        var ticket=MunicipalLunch.status(owner,worker,FIRST);
        if (!ticket.phase().equals("DONE")) return;
        var tray=Restaurant.menu(owner,FIRST);
        require(tray.sold()==1 && tray.returned()==1 && stock(TARGET,BOWL)==1 && stock(TARGET,SPUR)==6
                && stock(TARGET,SOUP)==0 && ticket.wallet().wageSpent()==6 && ticket.wallet().balance()==0
                && stock(TARGET,LOG)==2 && SettlementService.balance(context())==186 && eating>0
                && Supper.remainder(owner,FIRST).equals("FRESH"),"wrong payment or bowl after reheat");
        denied(()->Supper.collect(owner,FIRST,1,6));
        require(stock(TARGET,SPUR)==6 && stock(TARGET,LOG)==2,"replayed sale");
        result="RECOVERED";
        trace("secondAutomatic=1 remaining=2 carrots=2 cabbage=1 B=waiting wallet=0 till=6 bowl=1 pot=FRESH eating="+eating);
    }

    private static IFluidHandler tank(BlockPos counter) throws Exception {
        return (IFluidHandler)inventory(counter.north(4));
    }

    private static IFluidHandler container(ItemStack bucket) {
        return bucket.getCapability(Capabilities.FluidHandler.ITEM);
    }

    private static void waterSetup() throws Exception {
        for (var counter:new BlockPos[]{TARGET,OTHER}) {
            var tank=tank(counter);
            var bucket=item(BUCKET);
            bucket.set(DataComponents.CUSTOM_NAME,Component.literal(counter.equals(TARGET)?"K15-A":"K15-B"));
            var charge=tank.drain(1000,EXECUTE);
            require(charge.getAmount()==1000 && container(bucket).fill(charge,EXECUTE)==1000,"prepare wooden bucket");
            if (counter.equals(OTHER)) require(tank.fill(new FluidStack(Fluids.WATER,400),EXECUTE)==400,"partial water");
            chest(counter).setItem(5,bucket);
            require(inventory(counter.north(4)).insertItem(3,item(LOG),false).isEmpty(),"load existing fuel");
        }
    }

    private static void waterPlace() throws Exception {
        var pot=level.getBlockEntity(POT);
        require((boolean)pot.getClass().getMethod("light",BlockState.class).invoke(pot,pot.getBlockState()),"existing flame");
        var before=chest(TARGET).saveCustomOnly(level.registryAccess());
        var first=KitchenReadiness.orders(owner,CORE,firstCook,TARGET);
        var second=KitchenReadiness.orders(owner,CORE,secondCook,OTHER);
        require(first.canPrepare() && second.canPrepare() && before.equals(chest(TARGET).saveCustomOnly(level.registryAccess()))
                && tank(TARGET).getFluidInTank(0).isEmpty() && tank(OTHER).getFluidInTank(0).getAmount()==400,
                "water preview "+first+" "+second+" "+container(chest(TARGET).getItem(5)).getClass());
        var bucket=chest(TARGET).removeItemNoUpdate(5);
        require(!KitchenReadiness.orders(owner,CORE,firstCook,TARGET).canPrepare(),"missing water");
        var salt=item(BUCKET);
        var brine=BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse("tfc:salt_water")).orElseThrow();
        require(container(salt).fill(new FluidStack(brine,1000),EXECUTE)==1000,"fixture seawater");
        chest(TARGET).setItem(5,salt);
        require(!KitchenReadiness.orders(owner,CORE,firstCook,TARGET).canPrepare()
                && container(salt).getFluidInTank(0).is(brine),"seawater accepted");
        chest(TARGET).setItem(5,bucket);
        place();
        drop=container(chest(TARGET).getItem(5)).drain(1,EXECUTE);
        require(drop.getAmount()==1,"missing drop");
    }

    private static void waterStart(KitchenJob.View a,KitchenJob.View b) throws Exception {
        if (drop!=null && drop.getAmount()==1) {
            require(a.phase().equals("PICKUP") && stock(TARGET,BUCKET)==1 && stock(TARGET,FOOD)==1
                    && stock(TARGET,CARROT)==2 && stock(TARGET,LOG)==1,"partial stock taken");
            if (a.reason().contains("ведре")) {
                require(container(chest(TARGET).getItem(5)).fill(drop,EXECUTE)==1,"bucket did not refill");
                drop=null;
            }
            return;
        }
        if (!a.phase().equals("LOAD")) return;
        if (drop==null) {
            // Change the pot after the cook withdrew the bucket, then undo the fixture change.
            drop=new FluidStack(Fluids.WATER,100);
            require(tank(TARGET).fill(drop.copy(),EXECUTE)==100,"fixture change");
        }
        if (!a.reason().contains("Объём воды изменился") || !b.phase().equals("COOK")) return;
        require(tank(TARGET).getFluidInTank(0).getAmount()==100 && inventory(TARGET.north(4)).getStackInSlot(4).isEmpty()
                && stock(TARGET,LOG)==1 && stock(OTHER,LOG)==1 && stock(TARGET,BUCKET)==0 && stock(OTHER,BUCKET)==0
                && tank(OTHER).getFluidInTank(0).getAmount()==1000 && FluidStack.matches(tank(TARGET).drain(100,EXECUTE),drop),
                "overfill or extra log");
        level.getBlockEntity(TARGET.north(4)).setChanged();
        freeze();
        diagnostics();
        result="WATER";
        trace("missing=refused salt=refused short=refused changed=refused A=LOAD B=COOK bucketA=1000 bucketB=400 logs=1,1");
    }

    private static void returned(BlockPos counter,int expected,String name) {
        require(stock(counter,BUCKET)==1 && stock(counter,LOG)==1,"lost bucket or overfed");
        var c=chest(counter);
        for (int i=0;i<c.getContainerSize();i++) {
            var item=c.getItem(i);
            if (!item.is(item(BUCKET).getItem())) continue;
            var fluid=container(item).getFluidInTank(0);
            require(item.getHoverName().getString().equals(name) && fluid.getAmount()==expected
                    && (expected==0 || fluid.is(Fluids.WATER)),"incorrect remainder "+item+" "+fluid);
        }
    }

    private static void waterResume(KitchenJob.View a,KitchenJob.View b) {
        require(stock(TARGET,LOG)==1 && stock(OTHER,LOG)==1 && KitchenJob.remainingOrders(level)==8189,
                "new order or extra fuel");
        if (!a.phase().equals("DONE") || !b.phase().equals("DONE")) return;
        returned(TARGET,0,"K15-A");
        returned(OTHER,400,"K15-B");
        if (refilling==0) {
            require(stock(TARGET,SPUR)==0 && stock(OTHER,SPUR)==0 && stock(TARGET,SOUP)==1 && stock(OTHER,SOUP)==1
                    && MunicipalLunch.wallet(owner,worker).balance()==6,"early payment or wrong tray");
            collect(SECOND,6);
            StandCalendar.set(level,5500);
            refilling=clock;
            return;
        }
        var ticket=MunicipalLunch.status(owner,worker,FIRST);
        if (!ticket.phase().equals("DONE")) return;
        require(ticket.wallet().balance()==0 && ticket.wallet().wageSpent()==6 && stock(TARGET,SPUR)==6
                && stock(OTHER,SPUR)==6 && stock(TARGET,BOWL)==1 && stock(OTHER,BOWL)==1
                && Supper.remainder(owner,FIRST).equals("FRESH") && Supper.remainder(owner,SECOND).equals("FRESH"),
                "incorrect payment or remainder");
        result="SUPPLIED";
        trace("restored=2 waterA=1000 waterB=600 returnedA=0 returnedB=400 logs=1,1 till=6,6 bowls=1,1");
    }

    private static void load() throws Exception {
        near(TARGET.west(3));
        var t=context().town();
        for (var r:t.residents()) if (t.vacancy(r.vacancy()).role().equals("artisan")) worker=r.npc();
        var a=KitchenJob.status(owner,FIRST);
        var b=KitchenJob.status(owner,SECOND);
        firstCook=a.cook();
        secondCook=b.cook();
        require(!firstCook.equals(secondCook) && a.phase().equals(mode.equals("water-resume")?"LOAD":"COOK") && b.phase().equals("COOK")
                && Supper.status(owner,CANCEL).phase().equals("CANCELLED") && KitchenJob.remainingOrders(level)==8189
                && MunicipalLunch.pending(level,worker) && MunicipalLunch.wallet(owner,worker).balance()==6
                && stock(TARGET,BOWL)==0 && stock(OTHER,BOWL)==1,"lost active run "+a+" "+b);
        denied(()->Supper.cancel(owner,FIRST));
        denied(()->Supper.cancel(owner,SECOND));
        diagnostics();
        calendar();
        trace("restored="+a.phase()+","+b.phase()+" worker="+worker);
    }

    private static void collect(UUID order,int expected) {
        require(owner.getInventory().getItem(3).isEmpty(),"occupied coin slot");
        owner.getInventory().setItem(3,item(SPUR).copyWithCount(6));
        require(Supper.collect(owner,order,1,6).equals("OK") && Supper.collect(owner,order,1,6).equals("REPLAY")
                && stock(OTHER,SPUR)==expected && stock(OTHER,SOUP)==0
                && owner.getInventory().countItem(item(SPUR).getItem())==0
                && owner.getInventory().countItem(item(SOUP).getItem())==expected/6,"sale "+order);
    }

    private static void resume(KitchenJob.View a,KitchenJob.View b) throws Exception {
        if (refilling==0) {
            if (!a.phase().equals("DONE") || !b.phase().equals("DONE")) return;
            require(a.served()==1 && b.served()==1 && stock(TARGET,SOUP)==1 && stock(OTHER,SOUP)==1
                    && Supper.remainder(owner,FIRST).equals("FRESH") && Supper.remainder(owner,SECOND).equals("FRESH")
                    && MunicipalLunch.status(owner,worker,FIRST).phase().equals("WAITING"),"two servings and two reserves");
            denied(()->Supper.collect(owner,FIRST,1,6));
            collect(SECOND,6);
            require(player(REFILL).phase().equals("PICKUP") && SECOND.equals(Supper.source(owner,REFILL))
                    && Supper.remainder(owner,SECOND).equals("CLAIMED") && Supper.remainder(owner,FIRST).equals("FRESH")
                    && stock(TARGET,SPUR)==0 && MunicipalLunch.wallet(owner,worker).balance()==6,"wrong pot reservation");
            StandCalendar.set(level,5500);
            refilling=clock;
            trace("refill=B resident=A treasury=186");
            return;
        }
        var mob=(Mob)level.getEntity(worker);
        if (mob.isUsingItem() && mob.getUseItem().is(item(SOUP).getItem())) eating++;
        var ticket=MunicipalLunch.status(owner,worker,FIRST);
        var refill=KitchenJob.status(owner,REFILL);
        require(!refill.phase().equals("HELD") && !ticket.phase().equals("SPOILED"),"return or refill held");
        if (!ticket.phase().equals("DONE") || !refill.phase().equals("DONE")) return;
        collect(REFILL,12);
        var menu=Restaurant.menu(owner,FIRST);
        require(stock(TARGET,LOG)==3 && menu.sold()==1 && menu.returned()==1 && stock(TARGET,BOWL)==1 && stock(TARGET,SPUR)==6
                && stock(TARGET,SOUP)==0 && stock(OTHER,BOWL)==0 && eating>0 && mob.getMainHandItem().isEmpty()
                && ticket.wallet().balance()==0 && ticket.wallet().wageSpent()==6 && !MunicipalLunch.pending(level,worker)
                && Supper.remainder(owner,FIRST).equals("FRESH") && Supper.remainder(owner,SECOND).equals("USED")
                && Supper.status(owner,SECOND).sold()==1 && Supper.status(owner,REFILL).sold()==1
                && KitchenJob.remainingOrders(level)==8188 && SettlementService.balance(context())==186
                && SettlementPayroll.get(level).paidTotal(CORE.asLong())==6,"independent sales or bowls "+ticket);
        result="PASS";
        trace("restored=2 sameTown=true treasury=186 wallet=0 tillA=6 tillB=12 bowlA=1 bowlB=0 potA=FRESH potB=USED"
                +" eating="+eating+" receipt="+ticket.receipt()+" playerMeals=2 replay=stable");
    }

    private static void run() throws Exception {
        if (clock<90) {
            if (reload(mode) && clock==2)
                System.out.println("FRONTIER K15 LOAD game="+level.getGameTime()+" day="+level.getDayTime());
            return;
        }
        if (clock==90) {
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            level.players().add(owner);
            if (reload(mode)) load(); else setup();
            return;
        }
        if (mode.equals("water") && clock<=155) {
            if (clock==120) waterSetup();
            if (clock==155) waterPlace();
            return;
        }
        if (mode.equals("choice")) {
            if (clock>=155) choice();
            return;
        }
        if (mode.equals("start") || mode.equals("cold")) {
            if (clock<155) return;
            if (clock==155) { place(); return; }
        }
        var a=KitchenJob.status(owner,FIRST);
        var b=KitchenJob.status(owner,SECOND);
        if (clock%150==0 && refilling==0) diagnostics();
        if (clock%150==0) trace("A="+a+" B="+b+" day="+level.getDayTime()+" logsA="+stock(TARGET,LOG)
                +" step="+chest(TARGET).getPersistentData().getCompound("FrontierKitchen").getString("FuelStep")
                +" pause="+KitchenJob.pause(owner,FIRST)
                +" contact="+level.getEntity(firstCook).onGround()+","+level.getEntity(secondCook).onGround());
        require(!a.phase().equals("HELD") && !b.phase().equals("HELD")
                && a.cook().equals(firstCook) && b.cook().equals(secondCook),"wrong assignment "+a+" "+b);
        if (mode.equals("start") || mode.equals("cold")) start(a,b);
        else if (mode.startsWith("cold-")) coldResume(a,b);
        else if (mode.equals("water")) waterStart(a,b);
        else if (mode.equals("water-resume")) waterResume(a,b);
        else resume(a,b);
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            require(clock<(mode.equals("start")?1150:3500),"timeout "+info);
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL";
            trace(failure.toString());
            failure.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
