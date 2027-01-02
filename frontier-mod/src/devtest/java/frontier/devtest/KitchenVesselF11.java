package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.KitchenJob;
import frontier.KitchenReadiness;
import frontier.SettlementRoster;
import frontier.Supper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.items.IItemHandler;
import static frontier.devtest.SupplyTest.*;
import static frontier.devtest.KitchenVesselF7.pack;

/** Disposable K6 world. First compare a physical pickup to native extractions, optionally finish the soup. */
@EventBusSubscriber(modid="frontier_devtest")
public final class KitchenVesselF11 {
    private static final String TFC="net.dries007.tfc.common.component.", CARROT="tfc:food/carrot", BOWL="tfc:ceramic/bowl";
    private static final UUID MEAL=new UUID(15,11);
    private static final List<ChunkPos> tickets=new ArrayList<>();
    private static final Map<Integer,Tag> initial=new LinkedHashMap<>(),remaining=new LinkedHashMap<>();
    private static final List<Tag> cargo=new ArrayList<>();
    private static UUID cook;
    private static String result="IDLE",mode;
    private static long now,step;
    private static int clock,motion;
    private static Vec3 lastPos;
    private static boolean loaded;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-f11-test").requires(s->s.hasPermission(4));
        for (String action:List.of("start","full")) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            if (!SettlementRoster.get(level).towns().isEmpty()) return 0;
            mode=action;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER F11 "+mode),true);
            return 1;
        }));
        cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER F11 "+result+" ticks="+clock),false);
            return result.startsWith("PASS")?1:0;
        }));
        event.getDispatcher().register(cmd);
    }

    private static void refuse(Runnable task) {
        try { task.run(); }
        catch (IllegalArgumentException | IllegalStateException expected) { return; }
        throw new AssertionError("F11 expected refusal");
    }

    private static IItemHandler vessel(ItemStack stack) throws ReflectiveOperationException {
        return (IItemHandler)Class.forName(TFC+"mold.Vessel").getMethod("get",ItemStack.class).invoke(null,stack);
    }

    private static Class<?> foods() throws ClassNotFoundException { return Class.forName(TFC+"food.FoodCapability"); }

    private static long expires(ItemStack stack) throws ReflectiveOperationException {
        var food=foods().getMethod("get",ItemStack.class).invoke(null,stack);
        return (long)Class.forName(TFC+"food.IFood").getMethod("getRottenDate").invoke(food);
    }

    // Only the fixture supplies ages. Both preservation and extraction run through the loaded TFC handler.
    private static ItemStack aged(String id,int age,int count) throws ReflectiveOperationException {
        var stack=item(id).copyWithCount(count);
        foods().getMethod("setCreationDate",ItemStack.class,long.class).invoke(null,stack,now-age*step);
        return stack;
    }

    private static void setup() throws Exception {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        level.players().add(owner);
        StandCalendar.set(level,1200);
        var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        var type=calendar.getClass();
        type.getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
        type.getMethod("setPlayersLoggedOn",boolean.class).invoke(calendar,true);
        if ((long)type.getMethod("getTicks").invoke(calendar)<24000L)
            type.getMethod("skipForwardBy",long.class).invoke(calendar,24000L);
        cook=SupperK6Test.kitchen();
        now=(long)type.getMethod("getTicks").invoke(calendar);
        step=Math.min(1200L,now/20);
        require(step>=100,"not enough calendar history "+now);
        var pantry=chest(TARGET);
        // Keep K6's fresh and sufficient original supply in slot 0 as the counterexample to slot order.
        var personal=pack(aged(CARROT,6,2),aged(FOOD,6,1));
        personal.set(DataComponents.CUSTOM_NAME,Component.literal("Личный запас"));
        pantry.setItem(1,personal);
        pantry.setItem(4,pack(aged(CARROT,1,1),aged(CARROT,2,3),aged(FOOD,1,1)));
        pantry.setItem(5,pack(aged(CARROT,3,1)));
        pantry.setItem(6,pack(aged(FOOD,1,1),aged(FOOD,3,2)));
        var rotten=item(FOOD);
        foods().getMethod("setRotten",ItemStack.class).invoke(null,rotten);
        pantry.setItem(7,pack(aged(CARROT,5,1),rotten));
        for (int slot:List.of(0,1,4,5,6,7)) initial.put(slot,pantry.getItem(slot).save(level.registryAccess()));
        var earliest=expires(vessel(pantry.getItem(5)).getStackInSlot(0));
        var second=expires(vessel(pantry.getItem(4)).getStackInSlot(1));
        var later=expires(vessel(pantry.getItem(4)).getStackInSlot(0));
        var fresh=expires(vessel(pantry.getItem(0)).getStackInSlot(1));
        require(now<earliest && earliest<second && second<later && later<=fresh,"fixture dates");
        System.out.println("FRONTIER F11 STOCK carrots "+earliest+" < "+second+" < "+later+" <= "+fresh);
    }

    private static void compare(Map<Integer,Tag> expected) {
        for (var entry:expected.entrySet())
            require(entry.getValue().equals(chest(TARGET).getItem(entry.getKey()).saveOptional(level.registryAccess())),
                    "vessel changed at "+entry.getKey());
    }

    private static Supper.View order() { return Supper.order(owner,CORE,MEAL,cook,TARGET,12); }

    private static void startOrder() {
        var pantry=chest(TARGET);
        require(!KitchenReadiness.canPreparePair(owner,CORE,cook,TARGET),"missing bowl accepted");
        refuse(KitchenVesselF11::order);
        compare(initial);
        pantry.setItem(3,item(BOWL).copyWithCount(2));
        var other=FakePlayerFactory.get(level,new GameProfile(new UUID(15,12),"OtherBoss"));
        other.setPos(owner.position());
        refuse(()->Supper.order(other,CORE,MEAL,cook,TARGET,12));
        require(KitchenReadiness.canPreparePair(owner,CORE,cook,TARGET),"basket refused");
        var ticket=order();
        require(ticket.phase().equals("PICKUP") && ticket.equals(order()),"ticket "+ticket);
        compare(initial);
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
        remaining.putAll(initial);
        // Independent, native extractions from saved controls. The first vessel empties, two split.
        int index=0;
        for (int slot:List.of(5,4,6)) {
            var control=ItemStack.parse(lookup,initial.get(slot)).orElseThrow();
            var portion=vessel(control).extractItem(slot==5?0:1,1,false);
            var actual=carried.getCompound(index++);
            require(!portion.isEmpty() && actual.equals(portion.save(lookup)),"TFC portion differs at "+slot+" "+actual);
            cargo.add(actual.copy());
            remaining.put(slot,control.save(lookup));
        }
        compare(remaining);
        var pantry=chest(TARGET);
        require(pantry.getItem(2).isEmpty() && pantry.getItem(3).isEmpty(),"incomplete basket");
        require(vessel(pantry.getItem(5)).getStackInSlot(0).isEmpty()
                && vessel(pantry.getItem(4)).getStackInSlot(1).getCount()==2
                && vessel(pantry.getItem(6)).getStackInSlot(1).getCount()==1,"wrong leftovers");
        require(order().phase().equals("LOAD"),"duplicate pickup");
        compare(remaining);
        System.out.println("FRONTIER F11 PICKUP ticks="+clock+" order=5.0,4.1,6.1 native=exact leftovers=0,2,1");
    }

    private static void pot() throws ReflectiveOperationException {
        var be=level.getBlockEntity(TARGET.north(4));
        var inv=(IItemHandler)be.getClass().getMethod("getInventory").invoke(be);
        require(cargo.size()==3,"pickup not observed");
        for (int i=0;i<3;i++) require(cargo.get(i).equals(inv.getStackInSlot(i+4).saveOptional(level.registryAccess())),
                "changed food in pot "+i);
        compare(remaining);
        loaded=true;
        System.out.println("FRONTIER F11 POT ticks="+clock+" moved="+motion+" ingredients=exact");
    }

    private static void run() throws Exception {
        if (clock==90) setup();
        if (clock==155) startOrder();
        if (clock<=155) return;
        var state=KitchenJob.status(owner,MEAL);
        require(!state.phase().equals("HELD"),"held "+state);
        var pos=level.getEntity(cook).position();
        if (lastPos!=null && lastPos.distanceToSqr(pos)>.0001) motion++;
        lastPos=pos;
        if (state.phase().equals("LOAD") && cargo.isEmpty()) pickup();
        if (state.phase().equals("IGNITE") && !loaded) pot();
        if (clock%300==0) System.out.println("FRONTIER F11 "+clock+" "+state);
        boolean full=mode.equals("full");
        if (full ? !state.phase().equals("DONE") : !loaded) return;
        require(loaded && motion>0,"no physical pickup");
        if (full) require(order().prepared()==2 && chest(TARGET).countItem(item("tfc:food/vegetables_soup").getItem())==2,
                "soup did not reach counter");
        compare(remaining);
        result="PASS stage="+state.phase()+" native=exact untouched=0,1,7 empty=5 split=4,6 moved="+motion;
    }

    // Observe the same game tick as ResidentRoutines, before a later server tick can change the TFC age.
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
        System.out.println("FRONTIER F11 "+result+" ticks="+clock);
    }
}
