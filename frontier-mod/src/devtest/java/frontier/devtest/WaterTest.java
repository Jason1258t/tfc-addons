package frontier.devtest;

import frontier.Earthworks;
import frontier.FieldWork;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.SupplyTest.*;

/** The only fixture water is six blocks away. TFC itself fills the channel and measures both beds. */
@EventBusSubscriber(modid="frontier_devtest")
public final class WaterTest {
    private static String outcome,preview;
    private static final BlockPos END=SOIL.east(), OUT=SOIL.south(4);
    private static final String CHANNEL="tfc:rock/aqueduct/andesite", DIRT="tfc:dirt/mollisol",
            HOE="tfc:metal/hoe/copper", LID="tfc:rock/raw/andesite_slab";
    private static int low,high;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-water-test").requires(src -> src.hasPermission(2))
                .then(Commands.literal("start").executes(c -> {
                    if (outcome!=null || ticks!=0) return 0;
                    outcome="START";
                    c.getSource().sendSuccess(()->Component.literal("WATER START"),false);
                    return 1;
                }))
                .then(Commands.literal("report").executes(c -> {
                    c.getSource().sendSuccess(()->Component.literal(outcome+" "+last+" ticks="+ticks),false);
                    return 1;
                })));
    }
    private static void place(BlockPos pos,String id) {
        level.setBlock(pos,BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow().defaultBlockState(),3);
    }
    private static int measure(BlockPos p) throws Exception {
        return (int)Class.forName("net.dries007.tfc.common.blocks.soil.FarmlandBlock")
                .getMethod("getInstantHydration",Level.class,BlockPos.class).invoke(null,level,p);
    }
    private static void prepare() throws Exception {
        for (var p:BlockPos.betweenClosed(SOIL.offset(-2,-2,-2),SOIL.offset(3,-1,7)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        place(SOIL,DIRT);
        place(SOIL.above(),DIRT);
        level.setBlock(END,Blocks.AIR.defaultBlockState(),3);
        place(END.below(),DIRT);
        int base=measure(SOIL);
        level.setBlock(SOIL.below(),Blocks.CLAY.defaultBlockState(),3);
        require(measure(SOIL)==Math.min(100,base*2),"clay");
        level.setBlock(SOIL.below(),Blocks.SAND.defaultBlockState(),3);
        require(measure(SOIL)==base/2,"sand");
        level.setBlock(SOIL.below(),Blocks.GRAVEL.defaultBlockState(),3);
        require(measure(SOIL)==base/2,"gravel");
        low=Math.min(100,Math.min(base,measure(END))+40);
        high=Math.min(100,Math.max(base,measure(END))+40);
        level.setBlock(OUT,Blocks.AIR.defaultBlockState(),3);
        place(OUT.south(),CHANNEL);
        level.setBlock(OUT.south(2),Blocks.WATER.defaultBlockState(),3);
        var c=chest(FARM);
        c.setItem(2,item(DIRT).copyWithCount(2));
        c.setItem(3,item(HOE));
        c.setItem(4,item(LID));
        try {
            Earthworks.plan(owner,CORE,farmer,SOIL,END,low,high,OUT,true);
            throw new AssertionError("water without an aqueduct");
        } catch (IllegalStateException expected) { }
        c.setItem(5,item(CHANNEL));
        preview=Earthworks.plan(owner,CORE,farmer,SOIL,END,low,high,OUT,false);
        require(c.getItem(2).getCount()==2 && level.isEmptyBlock(OUT),"preview spent stock");
        Earthworks.plan(owner,CORE,farmer,SOIL,END,low,high,OUT,true);
        try {
            FieldWork.assign(owner,CORE,farmer,SOIL,FIELD);
            throw new AssertionError("concurrent job");
        } catch (IllegalStateException expected) { }
        trace("WATER base="+base+" preview="+preview);
    }
    private static boolean run() throws Exception {
        if (phase==0) {
            if (context().town().independent(farmer)==null) return false;
            prepare();
            phase++;
        }
        var state=Earthworks.status(owner,CORE,farmer,false);
        if (!state.equals(last) || ticks%100==0) {
            last=state;
            trace("WATER "+last+" first="+level.getBlockState(SOIL)+" end="+level.getBlockState(END)
                    +" outlet="+level.getBlockState(OUT)+" npc="+level.getEntity(farmer).position());
        }
        if (!state.contains("Готово")) return false;
        int first=measure(SOIL),second=measure(END);
        var c=chest(FARM);
        require(first>=low && first<=high && second>=low && second<=high && !level.getFluidState(OUT).isEmpty()
                && !level.isEmptyBlock(OUT.above()) && !level.isEmptyBlock(END) && level.isEmptyBlock(SOIL.above())
                && c.getItem(2).isEmpty() && c.getItem(3).getDamageValue()==2
                && c.getItem(4).isEmpty() && c.getItem(5).isEmpty(),"real tally "+c.saveCustomOnly(level.registryAccess()));
        // Change just one bed while the standing instruction still says READY.
        level.setBlock(END.below(),Blocks.GRAVEL.defaultBlockState(),3);
        int dry=measure(END);
        require(dry<low,"fixture needs a dry cell");
        try {
            FieldWork.assign(owner,CORE,farmer,END,FIELD);
            throw new AssertionError("outlier accepted for planting");
        } catch (IllegalArgumentException expected) { require(expected.getMessage().contains("Влажность"),"wrong guard "+expected); }
        Earthworks.status(owner,CORE,farmer,true);
        int average=(first+dry)/2;
        try {
            Earthworks.plan(owner,CORE,farmer,SOIL,END,average,average+1,null,false);
            throw new AssertionError("average masked outliers");
        } catch (IllegalStateException expected) { require(expected.getMessage().contains("2 из 2"),"missing diagnostics "+expected); }
        outcome="FRONTIER WATER PASS first="+first+" second="+second+" dry="+dry+" outliers=blocked preview="+preview+" elapsed="+ticks;
        return true;
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (outcome==null || ticks<0) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            if (ticks<90) return;
            if (ticks==90) start();
            require(ticks<1060,"timeout "+last);
            if (!run()) return;
        } catch (Throwable problem) {
            outcome="ASSERTFAIL "+problem;
            problem.printStackTrace();
        }
        trace(outcome);
        ticks=-1;
        level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
