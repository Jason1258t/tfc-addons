package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.KitchenPrep;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

import static frontier.devtest.SupplyTest.item;
import static frontier.devtest.SupplyTest.require;
import static frontier.KitchenPrep.Part.*;
import static frontier.KitchenPrep.Step.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

/** Station test, separate from the oven, movement, employment and payment. */
@EventBusSubscriber(modid="frontier_devtest")
public final class PizzaPrepT18 {
    private static final String LOG="FRONTIER PREP18 ";
    private static final BlockPos POT=new BlockPos(1608,200,1608), BOWL=POT.east();
    private static PizzaPrepT18 run;
    private String result="RUNNING";
    private int ticks,logs;
    private FakePlayer cook;
    private KitchenPrep sauce,base;
    private List<ItemStack> dough;
    private ItemStack oil,water;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-prep18-test").requires(src->src.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (run!=null) return 0;
            run=new PizzaPrepT18();
            c.getSource().sendSuccess(()->Component.literal(LOG+"START"),false);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            if (run==null) return 0;
            c.getSource().sendSuccess(()->Component.literal(LOG+run.result+" ticks="+run.ticks),false);
            return run.result.startsWith("PASS ")?1:0;
        })));
    }

    private static ItemStack bucket(String id) {
        var bucket=item("tfc:wooden_bucket");
        var fluid=BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse(id)).orElseThrow();
        var cap=bucket.getCapability(Capabilities.FluidHandler.ITEM);
        require(cap!=null && cap.fill(new FluidStack(fluid,1000),EXECUTE)==1000,"bucket "+id);
        return bucket;
    }

    private static int amount(ItemStack stack) {
        return stack.getCapability(Capabilities.FluidHandler.ITEM).getFluidInTank(0).getAmount();
    }

    private static Object inventory(ServerLevel level,BlockPos pos) throws Exception {
        var entity=level.getBlockEntity(pos);
        return entity.getClass().getMethod("getInventory").invoke(entity);
    }

    private void blocked(ServerLevel level,BlockPos pos,KitchenPrep.Part part,List<ItemStack> food,ItemStack bucket) throws Exception {
        try {
            KitchenPrep.start(level,pos,cook,part,UUID.randomUUID(),food,bucket);
            throw new AssertionError("accepted "+part);
        } catch (IllegalStateException expected) {
            require(amount(bucket)==1000 && food.stream().allMatch(s->s.getCount()==1),"changed "+part);
        }
    }

    private void setup(ServerLevel level) throws Exception {
        var time=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        time.getClass().getMethod("setCalendarTickRate",float.class).invoke(time,1f);
        time.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(time,true);
        cook=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"FrontierPrep"));
        cook.setPos(Vec3.atBottomCenterOf(POT.north()));
        for (var p:BlockPos.betweenClosed(POT.offset(-1,-1,-1),POT.offset(2,-1,1)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        level.setBlock(POT.above(4),Blocks.STONE.defaultBlockState(),3);
        level.setBlock(POT,BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:pot")).orElseThrow().defaultBlockState(),3);
        var block=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("firmalife:mixing_bowl")).orElseThrow();
        level.setBlock(BOWL,block.defaultBlockState(),3);
        var fixture=new GoudaMenuT18(level);
        var mix=List.of(fixture.fresh("tfc:food/barley_dough"),item("tfc:powder/salt"),item("firmalife:spice/basil_leaves"));
        var ingredients=List.of(fixture.fresh("tfc:food/tomato"),item("tfc:powder/salt"),fixture.fresh("tfc:food/garlic"));
        oil=bucket("tfc:olive_oil");
        water=bucket("minecraft:water");
        blocked(level,BOWL,BASE,mix,oil);
        var spoon=(BooleanProperty)block.getClass().getField("SPOON").get(null);
        level.setBlock(BOWL,block.defaultBlockState().setValue(spoon,true),3);
        var inv=(IItemHandler)inventory(level,POT);
        var carrot=fixture.fresh("tfc:food/carrot");
        require(inv.insertItem(4,carrot.copy(),false).isEmpty(),"occupied pot");
        blocked(level,POT,SAUCE,ingredients,water);
        require(ItemStack.matches(carrot,inv.extractItem(4,1,false)),"foreign ingredient");
        base=KitchenPrep.start(level,BOWL,cook,BASE,UUID.randomUUID(),mix,oil);
        sauce=KitchenPrep.start(level,POT,cook,SAUCE,UUID.randomUUID(),ingredients,water);
        require(amount(oil)==900 && amount(water)==900 && mix.stream().allMatch(ItemStack::isEmpty)
                && ingredients.stream().allMatch(ItemStack::isEmpty),"dose");
    }

    private void tick(ServerLevel level) throws Exception {
        if (++ticks==1) level.setChunkForced(100,100,true);
        if (ticks<90) return;
        if (ticks==90) { setup(level); return; }
        require(ticks<4000,"timeout");
        if (dough==null) {
            var step=base.inspect();
            require(step==WAIT || step==READY,"mix "+step);
            if (step==READY) {
                dough=base.collect();
                require(dough.size()==4 && base.inspect()==CHECK,"base count");
                System.out.println(LOG+"base tick="+ticks+" "+dough.getFirst().save(level.registryAccess()));
            }
        }
        var action=sauce.inspect();
        if (ticks%200==0 || action!=WAIT) System.out.println(LOG+"sauce tick="+ticks+" "+action);
        switch (action) {
            case ADD_LOG -> {
                require(logs<2,"fuel limit");
                var log=item("tfc:wood/log/oak");
                sauce.addLog(log);
                require(log.isEmpty(),"fuel");
                logs++;
            }
            case LIGHT -> sauce.light();
            case CHECK -> throw new AssertionError("sauce "+level.getBlockEntity(POT).saveCustomOnly(level.registryAccess()));
            case READY -> {
                var out=sauce.collect();
                require(dough!=null && out.size()==3 && sauce.inspect()==CHECK && amount(oil)==900
                        && amount(water)==900 && logs>0,"batch");
                for (var pos:List.of(POT,BOWL))
                    require(((IFluidHandler)inventory(level,pos)).getFluidInTank(0).isEmpty(),"liquid left");
                System.out.println(LOG+"sauce "+out.getFirst().save(level.registryAccess()));
                result="PASS dough=4 sauce=3 water=100 oil=100 spoon=blocked occupied=blocked replay=blocked logs="+logs;
            }
            case WAIT -> {}
        }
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
