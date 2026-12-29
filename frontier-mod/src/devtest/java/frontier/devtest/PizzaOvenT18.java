package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.KitchenOven;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.items.IItemHandler;

import static frontier.devtest.SupplyTest.item;
import static frontier.devtest.SupplyTest.require;

/** One disposable server world. Prepared ingredients, synthetic aged slice and stationary actor.
 * The oven, its ticks, heat, fuel consumption and peel interaction are real. */
@EventBusSubscriber(modid="frontier_devtest")
public final class PizzaOvenT18 {
    private static final String LOG="FRONTIER PIZZA18 ", FOOD="firmalife:food/";
    private static final BlockPos TOP=new BlockPos(1608,201,1608);
    private static PizzaOvenT18 run;
    private String result="RUNNING";
    private int ticks,logs;
    private float peak;
    private IItemHandler tray;
    private KitchenOven.Order order;
    private FakePlayer cook;
    private ItemStack oak,peel;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-pizza18-test").requires(src->src.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (run!=null) return 0;
            run=new PizzaOvenT18();
            c.getSource().sendSuccess(()->Component.literal(LOG+"START"),false);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            if (run==null) return 0;
            c.getSource().sendSuccess(()->Component.literal(LOG+run.result+" ticks="+run.ticks),false);
            return run.result.startsWith("PASS ")?1:0;
        })));
    }

    private void setup(ServerLevel level) throws Exception {
        var clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        clock.getClass().getMethod("setCalendarTickRate",float.class).invoke(clock,1f);
        clock.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(clock,true);
        for (var p:BlockPos.betweenClosed(TOP.offset(-2,-2,-3),TOP.offset(2,-2,2)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        for (String part:new String[]{"bottom","top"}) {
            var block=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("firmalife:brick_oven_"+part)).orElseThrow();
            level.setBlock(part.equals("top")?TOP:TOP.below(),block.defaultBlockState(),3);
        }
        level.setBlock(TOP.south(),Blocks.BRICKS.defaultBlockState(),3);
        level.setBlock(TOP.east(),Blocks.BRICKS.defaultBlockState(),3);
        var be=level.getBlockEntity(TOP);
        tray=(IItemHandler)be.getClass().getMethod("getInventory").invoke(be);
        cook=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"FrontierBaker"));
        cook.setPos(Vec3.atBottomCenterOf(TOP.below().north(2)));
        var fixture=new GoudaMenuT18(level);
        var base=fixture.fresh(FOOD+"pizza_dough");
        var sauce=fixture.fresh(FOOD+"tomato_sauce");
        var slice=fixture.slice("AGED");
        var tool=item("tfc:stone/knife/igneous_extrusive");
        peel=item("firmalife:peel");
        oak=item("tfc:wood/log/oak");
        order=KitchenOven.start(level,TOP,UUID.randomUUID(),base,sauce,slice,tool);
        require(base.isEmpty() && sauce.isEmpty() && slice.isEmpty() && tool.isEmpty()
                && order.knife().getDamageValue()==1 && order.remaining()==3
                && order.leftoverImage().getString("id").equals(FOOD+"shredded_cheese"),"cargo "+order);
        var cold=order.oven().inspect(oak);
        require(cold.step()==KitchenOven.Step.INSULATE && cold.burn()==0,"uninsulated "+cold);
        try {
            order.oven().fire(oak);
            throw new AssertionError("wasted fuel");
        } catch (IllegalStateException expected) { require(oak.getCount()==1,"oak lost"); }
        level.setBlock(TOP.west(),Blocks.BRICKS.defaultBlockState(),3);
        System.out.println(LOG+"order "+order.source()+" leftover="+order.leftoverImage());
    }

    private void tick(ServerLevel level) throws Exception {
        if (++ticks==1) level.setChunkForced(100,100,true);
        if (ticks<90) return;
        if (ticks==90) { setup(level); return; }
        require(ticks<4600,"timeout");
        var oven=order.oven();
        var r=oven.inspect(oak);
        peak=Math.max(peak,r.food());
        if (ticks%100==0 || r.step()!=KitchenOven.Step.WAIT)
            System.out.println(LOG+"tick="+ticks+" "+r);
        require(r.step()!=KitchenOven.Step.CHECK && r.step()!=KitchenOven.Step.INSULATE,"stopped "+r);
        if (r.step()==KitchenOven.Step.FUEL) {
            require(logs<2,"fuel limit");
            oven.fire(oak);
            require(oak.isEmpty(),"fuel not consumed");
            logs++;
            oak=item("tfc:wood/log/oak");
        }
        if (r.step()!=KitchenOven.Step.TAKE) return;
        var other=new GoudaMenuT18(level).fresh(FOOD+"raw_pizza");
        require(tray.insertItem(3,other.copy(),false).isEmpty(),"second dish");
        require(oven.inspect(oak).step()==KitchenOven.Step.CHECK,"foreign tray");
        try {
            oven.take(cook,peel);
            throw new AssertionError("foreign click");
        } catch (IllegalStateException expected) {
            require(ItemStack.matches(other,tray.extractItem(3,1,false)) && tray.getStackInSlot(0).getCount()==1,"stolen");
        }
        var pizza=oven.take(cook,peel);
        require(logs>0 && peak>=400 && pizza.getCount()==1 && pizza.is(item(FOOD+"cooked_pizza").getItem())
                && oven.inspect(oak).step()==KitchenOven.Step.CHECK && oak.getCount()==1,"output or replay");
        System.out.println(LOG+"item="+pizza.save(level.registryAccess())+" peak="+peak);
        result="PASS cooked=1 grated=3 knife=1 cold=blocked foreign=blocked replay=blocked logs="+logs+" peak="+peak;
    }

    @SubscribeEvent public static void after(ServerTickEvent.Post event) {
        if (run==null || !run.result.equals("RUNNING")) return;
        try { run.tick(event.getServer().overworld()); }
        catch (Throwable problem) {
            run.result="FAIL "+problem;
            System.out.println(LOG+run.result+" ticks="+run.ticks);
            problem.printStackTrace();
        }
    }
}
