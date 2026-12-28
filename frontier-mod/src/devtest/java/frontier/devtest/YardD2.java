package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.FactoriaCoreBlockEntity;
import frontier.YardInspection;
import frontier.materials.BlockPalette;
import frontier.materials.Materials;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Fixture only. No cannon, NPC traversal, growth, settlement registration or economic progress. */
@EventBusSubscriber(modid="frontier_devtest")
public final class YardD2 {
    private static final BlockPos CENTER=new BlockPos(1840,200,1840);
    private static final int FLAGS=Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static int ticks;
    private static String result="D2 not started";

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var test=Commands.literal("frontier-d2-test").requires(src->src.hasPermission(2));
        test.then(Commands.literal("run").executes(c->{
            if (ticks!=0) return 0;
            ticks=1;
            result="D2 START";
            c.getSource().sendSuccess(()->Component.literal(result),false);
            return 1;
        }));
        test.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(result),false);
            return result.contains("PASS")?1:0;
        }));
        event.getDispatcher().register(test);
    }

    private static void require(boolean good,String message) {
        if (!good) throw new AssertionError(message);
    }

    private static void install(ServerLevel level,BlockPos origin,List<Materials.Cell> cells,
                                Map<String,String> replacements,Map<BlockPos,BlockState> prior) {
        for (var c:cells) {
            var p=BlockPalette.at(origin,c.pos());
            if (prior.containsKey(p)) continue;
            require(level.isEmptyBlock(p),"occupied fixture "+p);
            var s=c.source();
            var target=new Materials.State(replacements.getOrDefault(s.id(),s.id()),s.properties(),null);
            level.setBlock(p,BlockPalette.state(target),FLAGS);
        }
        for (var c:cells) {
            var p=BlockPalette.at(origin,c.pos());
            var s=level.getBlockState(p);
            Block.updateOrDestroy(s,Block.updateFromNeighbourShapes(s,level,p),level,p,Block.UPDATE_ALL);
            level.updateNeighborsAt(p,level.getBlockState(p).getBlock());
        }
    }

    private static void defect(ServerPlayer owner,BlockPos book,BlockPos p,BlockState broken) {
        var level=owner.serverLevel();
        var old=level.getBlockState(p);
        level.setBlock(p,broken,FLAGS);
        var report=YardInspection.inspect(owner,book);
        require(!report.valid() && !report.pending() && report.defects().stream().anyMatch(d->d.pos().equals(p)),
                "missed fault "+p+" "+report);
        require(((FactoriaCoreBlockEntity)level.getBlockEntity(book)).isActivePost(),"fault disabled I");
        level.setBlock(p,old,FLAGS);
    }

    private static void probe(ServerLevel level,int turn) {
        var origin=BlockPalette.at(CENTER,D0Project.rotate(3,0,3,turn));
        var end=BlockPalette.at(origin,D0Project.rotate(14,0,14,turn));
        for (var p:BlockPos.betweenClosed(origin.below(),end.below()))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),FLAGS);
        var matrix=BlockPalette.load(level);
        var shop=D0Project.cells(matrix,"I",turn);
        var yard=D0Project.cells(matrix,"II",turn);
        Map<String,String> local=turn%2==0?Map.of():D0Project.read("/d0/local.json",Materials.Rules.class).sources();
        var book=BlockPalette.at(origin,D0Project.rotate(2,1,1,turn));
        var owner=FakePlayerFactory.get(level,new GameProfile(new UUID(10,turn+1),"YardOwner"+turn));
        owner.setPos(Vec3.atBottomCenterOf(BlockPalette.at(origin,D0Project.rotate(2,1,0,turn))));
        install(level,origin,shop,local,Map.of());
        var core=(FactoriaCoreBlockEntity)level.getBlockEntity(book);
        core.setOwnerOnPlacement(owner);
        require(core.refresh() && core.isActivePost(),"invalid I");
        var layout=core.postLayout();
        var before=core.saveCustomOnly(level.registryAccess());
        var kept=new HashMap<BlockPos,BlockState>();
        for (var c:shop) {
            var p=BlockPalette.at(origin,c.pos());
            kept.put(p,level.getBlockState(p));
        }
        var first=YardInspection.inspect(owner,book);
        require(!first.pending() && !first.valid() && first.matched()==0,"empty lot accepted");
        install(level,origin,yard,local,kept);
        var intake=layout.at(6,1,10);
        var inventory=(ChestBlockEntity)level.getBlockEntity(intake);
        inventory.setItem(0,new ItemStack(Items.STICK,7));
        var ready=YardInspection.inspect(owner,book);
        require(ready.valid() && ready.matched()==398,"bad yard "+ready);
        var stranger=FakePlayerFactory.get(level,new GameProfile(new UUID(10,10),"YardGuest"));
        stranger.setPos(owner.position());
        try {
            YardInspection.inspect(stranger,book);
            throw new AssertionError("foreign inspection");
        } catch (IllegalArgumentException expected) { /* owner-only */ }
        var stone=Blocks.STONE.defaultBlockState();
        defect(owner,book,layout.at(7,10,6),stone);
        defect(owner,book,layout.at(14,1,8),stone);
        defect(owner,book,layout.at(2,2,10),stone);
        defect(owner,book,layout.at(6,1,9),stone);
        defect(owner,book,layout.at(12,1,13),stone);
        defect(owner,book,layout.at(6,-1,10),Blocks.AIR.defaultBlockState());
        var roof=layout.at(8,4,9);
        defect(owner,book,roof,level.getBlockState(roof).setValue(StairBlock.FACING,layout.front()));
        var shipping=layout.at(10,1,10);
        defect(owner,book,shipping,level.getBlockState(shipping).setValue(ChestBlock.FACING,layout.front().getOpposite()));
        level.setBlock(intake.above(),stone,FLAGS);
        require(YardInspection.inspect(owner,book).defects().stream().anyMatch(d->d.pos().equals(intake)),"closed lid");
        level.setBlock(intake.above(),Blocks.AIR.defaultBlockState(),FLAGS);
        level.setBlock(layout.at(5,1,7),stone,FLAGS);
        require(YardInspection.inspect(owner,book).valid(),"alternative path rejected");
        for (int x=0;x<15;x++) level.setBlock(layout.at(x,1,7),stone,FLAGS);
        require(YardInspection.inspect(owner,book).defects().stream().anyMatch(d->d.pos().equals(layout.at(6,1,9))),
                "cut off gallery");
        for (int x=0;x<15;x++) level.setBlock(layout.at(x,1,7),Blocks.AIR.defaultBlockState(),FLAGS);
        require(YardInspection.inspect(owner,book).valid() && kept.size()==170 && core.isActivePost()
                && core==level.getBlockEntity(book) && before.equals(core.saveCustomOnly(level.registryAccess()))
                && inventory==level.getBlockEntity(intake) && inventory.countItem(Items.STICK)==7,"state changed");
        kept.forEach((p,state)->require(level.getBlockState(p)==state,"changed I "+p));
        System.out.println("D2 turn="+turn+" local="+!local.isEmpty()+" retained=170 added=398 inventory=7");
    }

    private static void force(ServerLevel level,boolean active) {
        for (int x=113;x<=116;x++) for (int z=113;z<=116;z++) level.setChunkForced(x,z,active);
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (ticks<=0) return;
        var level=event.getServer().overworld();
        try {
            if (ticks++==1) force(level,true);
            if (ticks<100 || ticks%20!=0) return;
            probe(level,(ticks-100)/20);
            if (ticks<160) return;
            result="FRONTIER D2 PASS turns=4 retained=170 added=398 repairs=true";
        } catch (Throwable failure) {
            result="ASSERTFAIL D2 "+failure;
            failure.printStackTrace();
        }
        ticks=-1;
        force(level,false);
        System.out.println(result);
    }
}
