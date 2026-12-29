package frontier.devtest;

import frontier.Earthworks;
import frontier.FactoriaCoreMenu;
import frontier.Frontier;
import frontier.Territory;
import java.lang.reflect.Method;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import static frontier.devtest.SupplyTest.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.*;

/** Separate flat world. Only the marker for the FakePlayer's tank is seeded by the fixture. */
@EventBusSubscriber(modid="frontier_devtest")
public final class IrrigationW17 {
    static final BlockPos OUT=SOIL.south(4), TANK=OUT.south(), CONTROL=SOIL.east();
    private static Method measure;
    static int dry,wet,ready;
    private static String result;
    private static NetworkBookF16 book;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-w17-test").requires(src->src.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (result!=null || ticks!=0) return 0;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER W17 START"),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER W17 "+result+" ticks="+ticks),false);
            return 1;
        })));
    }

    static int hydration(BlockPos p,long tick) throws Exception {
        if (measure==null) measure=Class.forName("net.dries007.tfc.common.blocks.soil.FarmlandBlock")
                .getMethod("getInstantHydration",Level.class,BlockPos.class,long.class);
        return (int)measure.invoke(null,level,p,tick);
    }
    static long now() throws Exception {
        var clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        return (long)clock.getClass().getMethod("getCalendarTicks").invoke(clock);
    }
    static void prepare() throws Exception {
        plot(SOIL);
        plot(CONTROL);
        for (var p:new BlockPos[]{SOIL,CONTROL}) {
            level.setBlock(p.below(2),Blocks.STONE.defaultBlockState(),2);
            level.setBlock(p.below(),Blocks.GRAVEL.defaultBlockState(),2);
        }
        level.setBlock(OUT.below(),Blocks.STONE.defaultBlockState(),2);
        level.setBlock(TANK.below(),Blocks.STONE.defaultBlockState(),2);
        level.setBlock(TANK,BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("create:fluid_tank"))
                .orElseThrow().defaultBlockState(),3);
        level.setBlock(OUT,Frontier.IRRIGATION_VALVE.get().defaultBlockState(),3);
        dry=hydration(SOIL,now());
        wet=dry+20;
        require(dry==hydration(CONTROL,now()) && wet>=15 && wet<=85,"fixture climate "+dry);
        var plan=Earthworks.plan(owner,CORE,farmer,SOIL,SOIL,wet,wet,OUT,true);
        require(plan.contains("вентиль"),plan);
        ready=ticks+40;
    }
    static IFluidHandler tank() {
        return level.getCapability(Capabilities.FluidHandler.BLOCK,TANK,Direction.NORTH);
    }
    static int remaining() { return tank().drain(1000,SIMULATE).getAmount(); }
    static void turn() {
        owner.setPos(Vec3.atBottomCenterOf(OUT.west().above()));
        var seed=owner.getMainHandItem();
        var hit=new BlockHitResult(Vec3.atCenterOf(OUT),Direction.UP,OUT,false);
        require(owner.gameMode.useItemOn(owner,level,seed,InteractionHand.MAIN_HAND,hit).consumesAction()
                && seed.getCount()==1,"valve use");
    }
    private static void check() throws Exception {
        require(level.getBlockState(SOIL.below()).is(Blocks.GRAVEL)
                && level.getBlockState(CONTROL.below()).is(Blocks.GRAVEL),"lost drain layer");
        owner.setItemInHand(InteractionHand.MAIN_HAND,item("tfc:seeds/carrot"));
        require(tank().fill(new FluidStack(Fluids.WATER,1000),EXECUTE)==1000,"fill");
        turn(); turn();
        require(remaining()==1000,"unapproved withdrawal");
        near(FARM);
        book=new NetworkBookF16(level,TANK);
        owner.containerMenu=new FactoriaCoreMenu(48,owner.getInventory(),CORE);
        book.scan();
        book.connect(TANK);
        var time=now();
        var held=tank().drain(1000,EXECUTE);
        require(held.getAmount()==1000,"empty fixture");
        turn();
        require(tank().fill(held,EXECUTE)==1000,"refill");
        turn();
        require(remaining()==1000 && hydration(SOIL,time)==dry,"refill confirmed an unavailable quote");
        require(remaining()==1000 && hydration(SOIL,time)==dry,"preview spent water");
        near(FARM);
        book.revoke(TANK,TANK);
        turn();
        require(remaining()==1000 && hydration(SOIL,time)==dry,"revoked after quote");
        near(FARM);
        book.reconnect(TANK);
        turn();
        require(remaining()==1000,"previous quote survived reconnection");
        turn();
        require(remaining()==975 && hydration(SOIL,time)==wet && hydration(CONTROL,time)==dry,
                "water or climate balance "+remaining()+" "+hydration(SOIL,time)+" control="+hydration(CONTROL,time));
        turn(); turn();
        require(remaining()==975 && level.getFluidState(OUT).isEmpty(),"duplicate dose or water source");
        for (long offset:new long[]{-1,6000})
            require(hydration(SOIL,time+offset)==hydration(CONTROL,time+offset),"water outside paid period");
        require(Territory.get(level).at(SOIL).kind()==Territory.Kind.FIELD,"field lost");
        near(FARM);
        book.revoke(TANK,TANK);
        result="PASS water=1000-975 repeat=blocked control=dry expired=true before="+dry+" after="+wet;
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (!"RUNNING".equals(result)) return;
        level=e.getServer().overworld();
        try {
            if (++ticks==1) force(true);
            if (ticks<90) return;
            if (ticks==90) start();
            require(ticks<1800,"immigration timeout");
            if (context().town().independent(farmer)==null) return;
            if (ready==0) prepare();
            if (ticks<ready) return;
            check();
        } catch (Throwable ex) {
            result="ASSERTFAIL W17 "+ex;
            ex.printStackTrace();
        }
        System.out.println("FRONTIER W17 "+result);
        if (book!=null) book.close();
        if (owner!=null) level.players().remove(owner);
        force(false);
    }
    static void force(boolean active) {
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,active);
    }
}
