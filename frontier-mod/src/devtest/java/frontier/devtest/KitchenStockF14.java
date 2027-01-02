package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.KitchenJob;
import frontier.KitchenReadiness;
import frontier.Restaurant;
import frontier.SettlementRoster;
import frontier.Supper;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.items.IItemHandler;
import static frontier.devtest.SupplyTest.*;
import static frontier.devtest.KitchenVesselF7.pack;

/** Disposable K6 kitchen. Only the test controls the age of the starting stock. */
@EventBusSubscriber(modid="frontier_devtest")
public final class KitchenStockF14 {
    private static final UUID MEAL=new UUID(15,140);
    private static final String TFC="net.dries007.tfc.common.component.", CARROT="tfc:food/carrot";
    private static final List<ChunkPos> tickets=new ArrayList<>();
    private static final Tag[] expected=new Tag[9];
    private static String mode,result="IDLE";
    private static int clock;
    private static UUID cook;
    private static boolean picked;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-f14-test").requires(s->s.hasPermission(4));
        for (String action:List.of("start","full")) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            if (!SettlementRoster.get(level).towns().isEmpty()) return 0;
            mode=action;
            result="RUNNING";
            return 1;
        }));
        cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER F14 "+result+" ticks="+clock),false);
            return result.startsWith("PASS")?1:0;
        }));
        event.getDispatcher().register(cmd);
    }

    private static IItemHandler vessel(ItemStack stack) throws ReflectiveOperationException {
        return (IItemHandler)Class.forName(TFC+"mold.Vessel").getMethod("get",ItemStack.class).invoke(null,stack);
    }

    private static ItemStack at(String id,long tick,int amount) throws ReflectiveOperationException {
        var stack=item(id).copyWithCount(amount);
        Class.forName(TFC+"food.FoodCapability").getMethod("setCreationDate",ItemStack.class,long.class)
                .invoke(null,stack,tick);
        return stack;
    }

    private static long expires(ItemStack stack) throws ReflectiveOperationException {
        var component=Class.forName(TFC+"food.FoodCapability").getMethod("get",ItemStack.class).invoke(null,stack);
        return (long)Class.forName(TFC+"food.IFood").getMethod("getRottenDate").invoke(component);
    }

    private static void setup() throws Exception {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        level.players().add(owner);
        StandCalendar.set(level,1200);
        var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        var type=calendar.getClass();
        type.getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
        type.getMethod("setPlayersLoggedOn",boolean.class).invoke(calendar,true);
        long now=(long)type.getMethod("getTicks").invoke(calendar);
        long carrots=expires(at(CARROT,now,1))-now, cabbage=expires(at(FOOD,now,1))-now;
        long age=Math.max(carrots,cabbage);
        require(Math.min(carrots,cabbage)>100000 && age<30000000,"invalid food lifetimes");
        // Leave enough positive history for TFC's own age conversion. No cook, pantry or town exists yet.
        if (now<2*age) type.getMethod("skipForwardBy",long.class).invoke(calendar,((2*age-now)/24000+1)*24000);
        cook=SupperK6Test.kitchen();
        now=(long)type.getMethod("getTicks").invoke(calendar);
        var pantry=chest(TARGET);
        pantry.setItem(0,at(CARROT,now,2));
        pantry.setItem(1,at(FOOD,now-7*cabbage/8,2));
        pantry.setItem(2,item("tfc:wood/log/oak").copyWithCount(2));
        pantry.setItem(3,item("tfc:ceramic/bowl").copyWithCount(2));
        pantry.setItem(4,pack(at(CARROT,now-3*carrots/4,1)));
        pantry.setItem(5,pack(at(CARROT,now-5*carrots/8,1)));
        pantry.setItem(6,pack(at(FOOD,now-3*cabbage/4,2)));
        var privateBatch=pack(at(CARROT,now-7*carrots/8,1));
        privateBatch.set(DataComponents.CUSTOM_NAME,Component.literal("Личное"));
        pantry.setItem(7,privateBatch);
        long soon=expires(vessel(pantry.getItem(4)).getStackInSlot(0));
        long tie=expires(vessel(pantry.getItem(5)).getStackInSlot(0));
        // Derive an exact tie from the real preserved deadline, without predicting its age conversion.
        pantry.setItem(8,at(CARROT,tie-carrots,2));
        long prior=expires(vessel(privateBatch).getStackInSlot(0));
        long stored=expires(vessel(pantry.getItem(6)).getStackInSlot(0));
        require(now<prior && prior<soon && soon<tie && tie==expires(pantry.getItem(8)) && tie<expires(pantry.getItem(0))
                && now<expires(pantry.getItem(1)) && expires(pantry.getItem(1))<stored,"stock deadlines");
        for (int i=9;i<pantry.getContainerSize();i++) pantry.setItem(i,new ItemStack(Items.STICK));
        for (int i=0;i<expected.length;i++) expected[i]=pantry.getItem(i).save(level.registryAccess());
        System.out.println("FRONTIER F14 STOCK protected="+prior+" first="+soon+" packedTie="+tie
                +" looseTie="+expires(pantry.getItem(8))+" fresh="+expires(pantry.getItem(0)));
    }

    private static void compare() {
        for (int i=0;i<expected.length;i++) if (i!=2 && i!=3)
            require(expected[i].equals(chest(TARGET).getItem(i).saveOptional(level.registryAccess())),"stock changed "+i);
    }

    private static void refused(int price,String reason) {
        try {
            Supper.order(owner,CORE,MEAL,cook,TARGET,price);
            throw new AssertionError("accepted "+price);
        } catch (IllegalArgumentException denied) {
            require(denied.getMessage().contains(reason),"unexpected refusal "+denied);
        }
    }

    private static void order() throws ReflectiveOperationException {
        var pantry=chest(TARGET);
        var before=pantry.saveCustomOnly(level.registryAccess());
        // Only the two bowls leave a slot free. Taking the first loose stacks would incorrectly make room.
        refused(12,"Освободите место");
        require(before.equals(pantry.saveCustomOnly(level.registryAccess())),"refused order took stock");
        pantry.removeItemNoUpdate(26);
        before=pantry.saveCustomOnly(level.registryAccess());
        require(KitchenReadiness.canPreparePair(owner,CORE,cook,TARGET),"missing room after clearing a slot");
        refused(6,"12");
        require(before.equals(pantry.saveCustomOnly(level.registryAccess())),"preview changed pantry");
        var v=Supper.order(owner,CORE,MEAL,cook,TARGET,12);
        require(v.phase().equals("PICKUP") && v.equals(Supper.order(owner,CORE,MEAL,cook,TARGET,12)),"replay");
        compare();
        // Simulate the owner replacing the earliest cabbage before pickup. The cook must now prefer slot 6.
        var fresh=item(FOOD).copyWithCount(2);
        require(expires(fresh)>expires(vessel(pantry.getItem(6)).getStackInSlot(0)),"replacement age");
        pantry.setItem(1,fresh);
        expected[1]=fresh.save(level.registryAccess());
    }

    private static void pickup() throws ReflectiveOperationException {
        var getter=KitchenJob.class.getDeclaredMethod("get",ServerLevel.class);
        getter.setAccessible(true);
        var job=(SavedData)getter.invoke(null,level);
        var lookup=level.registryAccess();
        var rows=job.save(new CompoundTag(),lookup).getList("Orders",Tag.TAG_COMPOUND);
        var row=rows.getCompound(rows.size()-1);
        var carried=row.getList("Cargo",Tag.TAG_COMPOUND);
        require(row.getUUID("Order").equals(MEAL) && carried.size()==6,"missing load");
        // Compare with independent TFC extractions at the exact pickup tick, including age and traits.
        int index=0;
        for (int slot:List.of(4,8,6)) {
            var control=ItemStack.parse(lookup,expected[slot]).orElseThrow();
            var portion=slot==8 ? control.split(1) : vessel(control).extractItem(0,1,false);
            var actual=carried.getCompound(index++);
            require(!portion.isEmpty() && actual.equals(portion.save(lookup)),"TFC portion differs at "+slot+" "+actual);
            expected[slot]=control.save(lookup);
        }
        compare();
        var pantry=chest(TARGET);
        require(pantry.getItem(2).getCount()==1 && pantry.getItem(3).isEmpty()
                && vessel(pantry.getItem(4)).getStackInSlot(0).isEmpty() && pantry.getItem(8).getCount()==1
                && vessel(pantry.getItem(6)).getStackInSlot(0).getCount()==1,"incorrect leftovers");
        require(Supper.order(owner,CORE,MEAL,cook,TARGET,12).phase().equals("LOAD"),"duplicate pickup");
        compare();
        picked=true;
        System.out.println("FRONTIER F14 PICKUP order=4,8,6 tie=loose native=exact leftovers=0,1,1 protected=7");
    }

    private static void full() {
        var pantry=chest(TARGET);
        var soup=item("tfc:food/vegetables_soup").getItem();
        require(Supper.status(owner,MEAL).prepared()==2 && pantry.countItem(soup)==2,"missing soup");
        compare();
        // Leave one open carrot, one protected vessel and no other carrots. Never count the open one twice.
        var loose=pantry.removeItemNoUpdate(0);
        var stored=pantry.removeItemNoUpdate(5);
        try {
            var before=pantry.saveCustomOnly(level.registryAccess());
            var needs=Restaurant.needs(owner,MEAL);
            require(needs.carrots()==1 && needs.cabbage()==0
                    && before.equals(pantry.saveCustomOnly(level.registryAccess())),"restock "+needs);
        } finally {
            pantry.setItem(0,loose);
            pantry.setItem(5,stored);
        }
        pantry.removeItemNoUpdate(25);
        owner.getInventory().setItem(3,item(SPUR).copyWithCount(6));
        require("OK".equals(Supper.collect(owner,MEAL,1,6)) && "REPLAY".equals(Supper.collect(owner,MEAL,1,6))
                && pantry.countItem(item(SPUR).getItem())==6 && pantry.countItem(soup)==1
                && owner.getInventory().countItem(soup)==1,"sale or replay");
        compare();
    }

    private static void run() throws Exception {
        if (clock==90) setup();
        if (clock==155) order();
        if (clock<=155) return;
        var state=KitchenJob.status(owner,MEAL);
        require(!state.phase().equals("HELD"),"held "+state);
        if (!picked && state.phase().equals("LOAD")) pickup();
        if (clock%300==0) System.out.println("FRONTIER F14 "+clock+" "+state);
        if (!picked) return;
        if (mode.equals("full")) {
            if (!state.phase().equals("DONE")) return;
            full();
        }
        result="PASS stage="+state.phase()+" native=exact tie=loose room=checked protected=7"
                +(mode.equals("full")?" need=1 sold=1 paid=6 replay=stable":"");
    }

    @SubscribeEvent(priority=EventPriority.LOWEST) public static void tick(LevelTickEvent.Post event) {
        if (!result.equals("RUNNING") || event.getLevel()!=level) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++)
                if (level.setChunkForced(x,z,true)) tickets.add(new ChunkPos(x,z));
            require(clock<(mode.equals("full")?3500:1200),"timeout");
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL "+failure;
            failure.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        for (var pos:tickets) level.setChunkForced(pos.x,pos.z,false);
        System.out.println("FRONTIER F14 "+result+" ticks="+clock);
    }
}
