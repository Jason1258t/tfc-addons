package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.SettlementService;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.devtest.SupplyTest.*;

/** Disposable two-process scene. Synthetic supplies, server menu actions, hired Easy NPC and real appliances. */
@EventBusSubscriber(modid="frontier_devtest")
public final class PizzaOrderT18 {
    static final String LOG="FRONTIER PIZZAORDER18 ",ACTIVE="FrontierPizzaOrder",WITNESS="FrontierPizzaTest";
    static final BlockPos POT=TARGET.north(4),BOWL=POT.west(2),TOP=POT.east(3).above();
    static final UUID GUEST=new UUID(18,9981);
    static String result,step;
    static boolean resume;
    static ServerPlayer guest;
    static Vec3 previous;
    static int moves;
    static boolean mixed,sauce,baked;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-pizza-order18-test").requires(src->src.hasPermission(4));
        for (String action:new String[]{"start","resume"}) cmd.then(Commands.literal(action).executes(c->{
            if (result!=null || ticks!=0) return 0;
            resume=action.equals("resume");
            level=c.getSource().getServer().overworld();
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(LOG+"START "+action),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(LOG+result+" ticks="+ticks),false);
            return result!=null && (result.startsWith("SAVED") || result.startsWith("PASS"))?1:0;
        })));
    }

    static void setup() throws Exception {
        SupperK6Test.station();
        var bowl=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("firmalife:mixing_bowl")).orElseThrow();
        var spoon=(BooleanProperty)bowl.getClass().getField("SPOON").get(null);
        level.setBlock(BOWL,bowl.defaultBlockState().setValue(spoon,true),3);
        for (String part:new String[]{"bottom","top"}) {
            var b=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("firmalife:brick_oven_"+part)).orElseThrow();
            level.setBlock(part.equals("top")?TOP:TOP.below(),b.defaultBlockState(),3);
        }
        for (var p:new BlockPos[]{TOP.south(),TOP.west(),TOP.east()}) level.setBlock(p,Blocks.BRICKS.defaultBlockState(),3);
        var food=new GoudaMenuT18(level);
        var box=chest(TARGET);
        box.setItem(0,food.fresh("tfc:food/barley_dough"));
        box.setItem(1,item("tfc:powder/salt").copyWithCount(2));
        box.setItem(2,item("firmalife:spice/basil_leaves"));
        box.setItem(3,PizzaPrepT18.bucket("tfc:olive_oil"));
        box.setItem(4,food.fresh("tfc:food/tomato"));
        box.setItem(5,food.fresh("tfc:food/garlic"));
        box.setItem(6,food.slice("AGED"));
        box.setItem(7,item("tfc:stone/knife/igneous_extrusive"));
        box.setItem(8,item("firmalife:peel"));
        box.setItem(9,item("tfc:wood/log/oak").copyWithCount(6));
        box.setChanged();
    }

    static String action(ServerPlayer actor,String name) throws Exception {
        var commands=SupperK6Test.menuActions(actor);
        return commands.stream().filter(s->s.startsWith("/frontier-supper "+name+" ")).findFirst()
                .orElseThrow(()->new AssertionError("missing "+name+" "+commands));
    }

    static int click(ServerPlayer actor,String command) throws Exception {
        return level.getServer().getCommands().getDispatcher().execute(command.substring(1),actor.createCommandSourceStack());
    }

    static int count(String id) { return chest(TARGET).countItem(item(id).getItem()); }

    static void run() throws Exception {
        if (++ticks==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
        require(ticks<(resume?7400:1250),"timeout "+step);
        if (ticks<90) return;
        if (ticks==90) {
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            level.players().add(owner);
            guest=FakePlayerFactory.get(level,new GameProfile(GUEST,"GuestPizza"));
            if (!resume) {
                StandCalendar.set(level,1200);
                setup();
            }
            near(TARGET);
            guest.setPos(owner.position());
            return;
        }
        if (ticks<155) return;
        var box=chest(TARGET);
        var data=box.getPersistentData();
        if (ticks==155) {
            if (!resume) {
                require(click(owner,action(owner,"open"))==1,"open");
                require(click(owner,action(owner,"pizza post"))==1,"post");
                require(!data.contains(ACTIVE),"speculative cooking");
                String request=action(guest,"pizza order");
                require(click(guest,request)==1 && click(guest,request)==0,"order or duplicate");
            } else {
                var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
                calendar.getClass().getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
                calendar.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(calendar,true);
                require(data.contains(WITNESS),"missing source world");
            }
        }
        var state=data.getCompound(ACTIVE);
        var held=data.getCompound("FrontierPizzaStored");
        if (state.isEmpty() && held.size()==1)
            state=held.getCompound(held.getAllKeys().iterator().next());
        var ticket=state.getCompound("Ticket");
        require(ticket.hasUUID("Buyer") && GUEST.equals(ticket.getUUID("Buyer")),"buyer "+state);
        var cook=ticket.getCompound("Menu").getCompound("Point").getUUID("Cook");
        var npc=level.getEntity(cook);
        if (npc!=null) {
            if (previous!=null && previous.distanceToSqr(npc.position())>.0001) moves++;
            previous=npc.position();
        }
        String phase=state.getString("Phase");
        if (!phase.equals(step) || ticks%400==0)
            System.out.println(LOG+"phase="+phase+" ticks="+ticks+" moved="+moves+" work="+state.getCompound("Work").getAllKeys());
        step=phase;
        require(!phase.equals("HELD"),"held "+state);
        if (!resume) {
            if (!phase.equals("MIX")) return;
            require(state.getCompound("Work").isEmpty() && state.getCompound("Cargo").contains("DOUGH")
                    && count("tfc:food/barley_dough")==0 && count(SPUR)==0,"pickup "+state);
            data.put(WITNESS,ticket.copy());
            box.setChanged();
            result="SAVED pickup=1 paid=0 guest=bound";
            return;
        }
        require(ticket.equals(data.get(WITNESS)),"ticket changed");
        mixed|=phase.equals("MIX") && !state.getCompound("Work").isEmpty();
        sauce|=phase.equals("SAUCE") && !state.getCompound("Work").isEmpty();
        baked|=phase.equals("BAKE") && !state.getCompound("Work").isEmpty();
        if (!phase.equals("READY")) return;
        int price=ticket.getCompound("Menu").getInt("Price");
        require(moves>5 && mixed && sauce && baked && count("firmalife:food/cooked_pizza")==1 && count(SPUR)==0,"progress");
        require(count("firmalife:food/pizza_dough")==3 && count("firmalife:food/tomato_sauce")==2
                && count("firmalife:food/shredded_cheese")==3,"stock");
        String claim=action(guest,"pizza collect");
        require(click(owner,claim)==0 && click(guest,claim)==0 && count(SPUR)==0,"owner or insufficient funds");
        guest.getInventory().setItem(0,item(SPUR).copyWithCount(price));
        claim=action(guest,"pizza collect");
        require(click(guest,claim)==1 && click(guest,claim)==0,"sale or replay");
        require(!data.contains(ACTIVE) && !data.contains("FrontierPizzaStored") && count(SPUR)==price && count("firmalife:food/cooked_pizza")==0
                && guest.getInventory().countItem(item("firmalife:food/cooked_pizza").getItem())==1
                && guest.getInventory().countItem(item(SPUR).getItem())==0 && SettlementService.balance(context())==64
                && ticket.getUUID("Receipt").equals(data.getCompound("FrontierLastPizza").getUUID("Receipt")),"receipt");
        result="PASS sold=1 rest=3/2/3 reload=true replay=blocked paid="+price+" moves="+moves;
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post e) {
        if (!"RUNNING".equals(result)) return;
        try { run(); }
        catch (Throwable problem) {
            result="ASSERTFAIL "+problem;
            problem.printStackTrace();
        }
        if (!"RUNNING".equals(result)) {
            System.out.println(LOG+result);
            if (owner!=null) level.players().remove(owner);
            for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
        }
    }
}
