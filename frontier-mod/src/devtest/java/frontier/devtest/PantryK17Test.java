package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.devtest.SupplyTest.*;

/** Disposable flat world. Reload before and after the handoff. Expiry forks from the delivered world. */
@EventBusSubscriber(modid="frontier_devtest")
public final class PantryK17Test {
    private static final UUID SHIPMENT=new UUID(17,1), MEAL=new UUID(17,2);
    private static final BlockPos PANTRY=TARGET.west(2);
    private static final String SOUP="tfc:food/vegetables_soup";
    private static String mode,result="IDLE",info="";
    private static int clock;
    private static UUID keeper,cook;
    private static Object calendar;
    private static long created;
    private static Vec3 last;
    private static double distance;
    private static boolean carrying,boiling;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-k17-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"send","receive","cook","expired"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            if (SettlementRoster.get(level).towns().isEmpty()!=action.equals("send")) return 0;
            mode=action;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K17 "+mode),true);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K17 "+result+" "+info),true);
            return 1;
        })));
    }

    private static void trace(String line) {
        info="mode="+mode+" tick="+clock+" date="+created+" "+line;
        System.out.println("FRONTIER K17 "+result+" "+info);
    }

    private static void denied(Runnable callback) {
        try { callback.run(); } catch (IllegalArgumentException|IllegalStateException expected) { return; }
        throw new AssertionError("unexpected transaction");
    }

    private static long ticks() throws Exception {
        return (long)calendar.getClass().getMethod("getTicks").invoke(calendar);
    }

    private static void resumeClock() throws Exception {
        calendar.getClass().getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
        calendar.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(calendar,true);
    }

    private static void setup() throws Exception {
        resumeClock();
        calendar.getClass().getMethod("skipForwardBy",long.class).invoke(calendar,24000L);
        StandCalendar.set(level,1200);
        cook=MunicipalK8Test.setup();
        chest(KitchenK4Test.TILL).setItem(2,item(SPUR).copyWithCount(64));
        chest(TARGET).setItem(0,ItemStack.EMPTY);
        chest(TARGET).setItem(20,item(SPUR).copyWithCount(7));
        level.setBlock(SOURCE,Blocks.CHEST.defaultBlockState(),3);
        level.setBlock(PANTRY,Blocks.CHEST.defaultBlockState(),3);
        var home=BASE.offset(15,0,2);
        bed(home);
        var c=context();
        var job=SettlementService.vacancy(c,"warehouse_keeper",home,SOURCE);
        keeper=SettlementService.invite(c,job.id());
        SettlementService.hire(c,keeper);
        // Initial stock only. No post-pickup changes to the age or components of the real batch.
        var harvest=item(FOOD).copyWithCount(3);
        created=ticks()-1200;
        Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                .getMethod("setCreationDate",ItemStack.class,long.class).invoke(null,harvest,created);
        chest(SOURCE).setItem(0,harvest);
        chest(PANTRY).setItem(0,harvest.copyWithCount(1));
        require(created>=0 && date(harvest)==created,"age fixture");
    }

    private static long date(ItemStack stack) { return FreightL4Test.creation(stack.copyWithCount(1)); }

    private static void load() {
        StandCalendar.set(level,1200);
        var t=context().town();
        for (var r:t.residents()) if (t.vacancy(r.vacancy()).role().equals("cook")) cook=r.npc();
        var trip=CourierJob.status(owner,SHIPMENT);
        keeper=trip.worker();
        created=date(chest(SOURCE).getItem(0));
        require(trip.phase()==CourierJob.Phase.DONE && trip.cargo().isEmpty() && cook!=null,"missing receipt "+trip);
    }

    private static int stock(BlockPos pos,String id) { return chest(pos).countItem(item(id).getItem()); }

    private static void audit(int pantry,int kitchen) {
        require(stock(SOURCE,FOOD)==1 && stock(PANTRY,FOOD)==pantry && stock(TARGET,FOOD)==kitchen
                && stock(TARGET,SPUR)==7 && SettlementService.balance(context())==192,"stock or money");
        for (var pos:new BlockPos[]{SOURCE,PANTRY,TARGET})
            for (int i=0;i<chest(pos).getContainerSize();i++) {
                var stack=chest(pos).getItem(i);
                if (stack.is(item(FOOD).getItem())) require(date(stack)==created,"different age "+pos);
            }
    }

    private static void idle(boolean ready) {
        var report=KitchenReadiness.orders(owner,CORE,cook,TARGET);
        require(report.canPrepare()==ready && KitchenJob.remainingOrders(level)==8192 && stock(TARGET,SOUP)==0,
                "unexpected kitchen "+report);
    }

    private static KitchenPantry.View inspect() { return KitchenPantry.inspect(owner,PANTRY,TARGET); }

    private static void send() {
        if (clock==155) {
            DiningRoom.configure(owner,context().town().id(),cook,TARGET,DiningRoom.revision(level),true);
            denied(()->CourierJob.assign(owner,CORE,UUID.randomUUID(),keeper,TARGET,1));
            require(CourierJob.assign(owner,CORE,SHIPMENT,keeper,PANTRY,2).phase()==CourierJob.Phase.RESERVED,"reserve");
            denied(PantryK17Test::inspect);
            last=level.getEntity(keeper).position();
            return;
        }
        var pos=level.getEntity(keeper).position();
        distance+=last.distanceTo(pos);
        last=pos;
        var trip=CourierJob.status(owner,SHIPMENT);
        require(trip.phase()!=CourierJob.Phase.HELD,"held "+trip);
        if (clock%150==0) trace("trip="+trip+" distance="+distance);
        if (trip.phase()==CourierJob.Phase.CARRYING) {
            require(trip.cargo().getCount()==2 && date(trip.cargo())==created,"cargo "+trip);
            carrying=true;
        }
        if (trip.phase()!=CourierJob.Phase.DONE) return;
        audit(3,0);
        idle(false);
        var offer=inspect();
        require(carrying && distance>3 && trip.cargo().isEmpty() && offer.count()==2 && offer.date()==created,"trip "+trip);
        result="DELIVERED";
        trace("source=1 pantry=3 kitchen=0 carrying=2 distance="+distance+" directCounter=denied");
    }

    private static Component receipt;

    private static CompoundTag page(LandBook.Request request,boolean success) throws Exception {
        var method=Class.forName("frontier.LandLedger").getDeclaredMethod("page",
                ServerPlayer.class,BlockPos.class,LandBook.Request.class);
        method.setAccessible(true);
        var reply=(CompoundTag)method.invoke(null,owner,CORE,request);
        require(reply.getBoolean("Success")==success,"book "+request+" "+reply);
        return reply;
    }

    private static PlayerInteractEvent.RightClickBlock click() {
        var hit=new BlockHitResult(Vec3.atCenterOf(PANTRY),Direction.SOUTH,PANTRY,false);
        return NeoForge.EVENT_BUS.post(new PlayerInteractEvent.RightClickBlock(owner,InteractionHand.MAIN_HAND,PANTRY,hit));
    }

    // Visit a distant counter. Only the server-generated chat link goes to the dispatcher.
    private static void select() throws Exception {
        near(CORE);
        owner.containerMenu=new FactoriaCoreMenu(48,owner.getInventory(),CORE);
        try {
            var list=new LandBook.Request(48,LandBook.Action.KITCHENS,CORE,CORE,CORE,LandBook.NONE,0,0);
            var view=page(list,true);
            require(view.hasUUID("Visit") && view.getLong("Store")==TARGET.asLong(),"missing open counter "+view);
            var visit=new LandBook.Request(48,LandBook.Action.PANTRY_VISIT,CORE,TARGET,CORE,
                    view.getUUID("Visit"),view.getLong("Version"),0);
            page(new LandBook.Request(48,LandBook.Action.PANTRY_VISIT,CORE,PANTRY,CORE,visit.id(),visit.revision(),0),false);
            page(visit,false);
            page(list,true);
            require(page(visit,true).getBoolean("Armed"),"not armed");
            page(visit,false);
        } finally {
            owner.containerMenu=owner.inventoryMenu;
            near(TARGET.west());
        }
    }

    private static String waybill() throws Exception {
        select();
        receipt=null;
        owner.setShiftKeyDown(true);
        try {
            var first=click();
            require(first.isCanceled() && first.getCancellationResult()==InteractionResult.SUCCESS
                    && receipt!=null && receipt.getString().contains("×2") && receipt.getString().contains(Long.toString(created))
                    && receipt.getString().contains(PANTRY.toShortString()) && receipt.getString().contains(TARGET.toShortString()),
                    "missing waybill "+receipt);
            var command=receipt.getSiblings().stream().map(c->c.getStyle().getClickEvent())
                    .filter(e->e!=null && e.getAction()==ClickEvent.Action.RUN_COMMAND).findFirst().orElseThrow().getValue();
            require(command.startsWith("/frontier-kitchen receive ") && !click().isCanceled(),"reused selection");
            audit(3,0);
            idle(false);
            return command.substring(1);
        } finally { owner.setShiftKeyDown(false); }
    }

    private static void receive() throws Exception {
        audit(3,0);
        idle(false);
        var stranger=FakePlayerFactory.get(level,new GameProfile(new UUID(17,3),"OtherBoss"));
        stranger.setPos(owner.position());
        denied(()->KitchenPantry.inspect(stranger,PANTRY,TARGET));
        denied(()->KitchenPantry.inspect(owner,TARGET,PANTRY));
        var old=inspect();
        inspect();
        denied(()->KitchenPantry.accept(owner,PANTRY,TARGET,old.token()));
        var pending=inspect();
        var actual=chest(PANTRY).getItem(0);
        var replacement=actual.copy();
        replacement.set(DataComponents.CUSTOM_NAME,Component.literal("Подмена"));
        chest(PANTRY).setItem(0,replacement);
        denied(()->KitchenPantry.accept(owner,PANTRY,TARGET,pending.token()));
        chest(PANTRY).setItem(0,actual);
        var store=chest(TARGET);
        for (int i=0;i<store.getContainerSize();i++) if (store.getItem(i).isEmpty()) store.setItem(i,new ItemStack(Items.STONE));
        denied(PantryK17Test::inspect);
        for (int i=0;i<store.getContainerSize();i++) if (store.getItem(i).is(Items.STONE)) store.setItem(i,ItemStack.EMPTY);
        audit(3,0);
        // Use the mod's logout handler without disconnecting the shared stand or firing other mods' hooks.
        select();
        KitchenCommand.logout(new PlayerEvent.PlayerLoggedOutEvent(owner));
        owner.setShiftKeyDown(true);
        try { require(!click().isCanceled(),"selection survived logout"); }
        finally { owner.setShiftKeyDown(false); }
        var dispatcher=level.getServer().getCommands().getDispatcher();
        var previous=waybill();
        KitchenCommand.logout(new PlayerEvent.PlayerLoggedOutEvent(owner));
        require(dispatcher.execute(previous,owner.createCommandSourceStack())==0,"link survived logout");
        var replaced=waybill();
        var town=context().town().id();
        DiningRoom.configure(owner,town,cook,TARGET,DiningRoom.revision(level),false);
        DiningRoom.configure(owner,town,cook,TARGET,DiningRoom.revision(level),true);
        require(dispatcher.execute(replaced,owner.createCommandSourceStack())==0,"link survived service restart");
        audit(3,0);
        String cmd=waybill();
        require(dispatcher.execute(cmd,owner.createCommandSourceStack())==1,"confirmation");
        require(dispatcher.execute(cmd,owner.createCommandSourceStack())==0,"replay");
        denied(PantryK17Test::inspect);
        require(CourierJob.assign(owner,CORE,SHIPMENT,keeper,PANTRY,2).phase()==CourierJob.Phase.DONE,"replay");
        audit(1,2);
        idle(true);
        result="RECEIVED";
        trace("source=1 pantry=1 kitchen=2 till=7 treasury=192 orders=0 replay=denied changed=denied full=denied book=true click=true logout=denied reopen=denied");
    }

    private static void expire() throws Exception {
        audit(3,0);
        String cmd=waybill();
        var food=Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                .getMethod("get",ItemStack.class).invoke(null,chest(PANTRY).getItem(0));
        long end=(long)Class.forName("net.dries007.tfc.common.component.food.IFood").getMethod("getRottenDate").invoke(food);
        require(end>ticks() && end-ticks()<100000000L,"bad expiry");
        var field=Class.forName("net.dries007.tfc.util.calendar.Calendar").getDeclaredField("playerTicks");
        field.setAccessible(true);
        field.setLong(calendar,end+256);
        require(level.getServer().getCommands().getDispatcher().execute(cmd,owner.createCommandSourceStack())==0,
                "accepted expired link");
        denied(PantryK17Test::inspect);
        require((boolean)Class.forName("net.dries007.tfc.common.component.food.IFood").getMethod("isRotten").invoke(food)
                && stock(PANTRY,FOOD)==3 && stock(SOURCE,FOOD)==1 && stock(TARGET,FOOD)==0
                && stock(TARGET,SPUR)==7 && SettlementService.balance(context())==192,"spoiled delivery moved");
        idle(false);
        result="EXPIRED";
        trace("end="+end+" now="+ticks()+" rotten=true pantry=3 kitchen=0 orders=0");
    }

    private static void cook() throws Exception {
        if (clock==155) {
            denied(PantryK17Test::inspect);
            audit(1,2);
            idle(true);
            resumeClock();
            var prior=ResidentRoutineData.get(level).observation(cook);
            require(Supper.single(owner,CORE,MEAL,cook,TARGET,6).phase().equals("PICKUP"),"order");
            var pickup=ResidentRoutineData.get(level).observation(cook);
            require(pickup==null || pickup.retry().requests()==0,"pickup inherited an idle path budget");
            trace("pickup="+pickup+" old="+prior+" contact="+level.getEntity(cook).onGround());
            return;
        }
        var order=KitchenJob.status(owner,MEAL);
        require(!order.phase().equals("HELD"),"kitchen "+order);
        if (clock%150==0) {
            var npc=(net.minecraft.world.entity.Mob)level.getEntity(cook);
            trace("order="+order+" contact="+npc.onGround()+" pos="+npc.position()
                    +" nav="+npc.getNavigation().getTargetPos()+" done="+npc.getNavigation().isDone()
                    +" routine="+ResidentRoutineData.get(level).observation(cook));
        }
        if (order.phase().equals("COOK")) boiling=true;
        if (!order.phase().equals("DONE")) return;
        require(boiling && KitchenJob.remainingOrders(level)==8191 && stock(TARGET,SOUP)==1
                && Supper.remainder(owner,MEAL).equals("FRESH"),"pot "+order);
        audit(1,1);
        result="PASS";
        trace("source=1 pantry=1 kitchen=1 soup=1 pot=FRESH orders=1 till=7 treasury=192 replay=denied");
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            require(clock<(mode.equals("cook")?3500:1450),"timeout "+info);
            if (clock==90) {
                var profile=new GameProfile(OWNER,"FrontierBoss");
                owner=mode.equals("receive") || mode.equals("expired") ? new FakePlayer(level,profile) {
                    @Override public void sendSystemMessage(Component text) {receipt=text;}
                } : FakePlayerFactory.get(level,profile);
                level.players().add(owner);
                calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
                near(TARGET.west());
                if (mode.equals("send")) setup(); else load();
                near(TARGET.west());
            }
            if (clock<155) return;
            switch (mode) {
                case "send" -> send();
                case "receive" -> receive();
                case "expired" -> expire();
                case "cook" -> cook();
            }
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
