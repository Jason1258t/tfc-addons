package frontier.devtest;

import frontier.*;
import frontier.materials.BlockPalette;
import frontier.materials.Materials;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Alternative start for the disposable F1 world. Never changes the core's formed bit or creates a town directly. */
final class Wave3Post {
    static final boolean ENABLED = Boolean.getBoolean("frontier.wave3.post");
    private Wave3Post() {}

    private static void denied(ServerPlayer owner, BlockPos book, String reason) {
        try {
            SettlementService.context(owner,book,true);
        } catch (IllegalArgumentException expected) {
            System.out.println("Wave3 reject "+reason+" "+expected.getMessage());
            return;
        }
        throw new AssertionError("Unexpected admission: "+reason);
    }

    private static MarketZone market(BlockPos book, int offset) {
        var floor=book.offset(offset,-2,-1);
        return MarketZone.fromCorners(floor,floor.offset(3,0,3),book);
    }

    private static FactoriaCoreBlockEntity placed(ServerLevel level, ServerPlayer owner, BlockPos book) {
        var core=(FactoriaCoreBlockEntity)level.getBlockEntity(book);
        core.setOwnerOnPlacement(owner);
        if (!core.refresh() || core.turnover()!=0) throw new AssertionError("fresh structure "+book);
        return core;
    }

    static void seed(ServerLevel level, ServerPlayer owner, BlockPos book) {
        // Independent legacy control in the same loaded area, with floor and an assigned market.
        var old=book.east(15);
        for (int x=-1;x<=1;x++) for (int z=-1;z<=1;z++) {
            level.setBlock(old.offset(x,-1,z),Frontier.FACTORIA_FRAME.get().defaultBlockState(),2);
            level.setBlock(old.offset(x,1,z),Frontier.FACTORIA_ROOF.get().defaultBlockState(),2);
            if (x*z!=0) level.setBlock(old.offset(x,0,z),Frontier.FACTORIA_FRAME.get().defaultBlockState(),2);
        }
        level.setBlock(old,Frontier.FACTORIA_CORE.get().defaultBlockState(),3);
        var pavilion=placed(level,owner,old);
        pavilion.setMarketZone(market(old,2));
        if (pavilion.postLayout()!=null || !pavilion.isFormed()) throw new AssertionError("legacy");
        denied(owner,old,"legacy at zero");

        var anchor=book.offset(-2,-1,1);
        var cells=D0Project.cells(BlockPalette.load(level),"I",0);
        var replacements=D0Project.read("/d0/local.json",Materials.Rules.class).sources();
        for (var cell:cells) {
            var source=cell.source();
            var id=replacements.getOrDefault(source.id(),source.id());
            var target=new Materials.State(id,source.properties(),null);
            level.setBlock(BlockPalette.at(anchor,cell.pos()),BlockPalette.state(target),
                    Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        for (var cell:cells) {
            var p=BlockPalette.at(anchor,cell.pos());
            var s=level.getBlockState(p);
            Block.updateOrDestroy(s,Block.updateFromNeighbourShapes(s,level,p),level,p,Block.UPDATE_ALL);
            level.updateNeighborsAt(p,level.getBlockState(p).getBlock());
        }
        var core=placed(level,owner,book);
        if (!core.isActivePost() || core.postPalette().size()!=170) throw new AssertionError("live post");
        denied(owner,book,"no market");
        // The walking surface is flush with the shop foundation, including the customer approach.
        var start=book.offset(-6,-1,-1);
        var end=start.offset(3,0,3);
        for (var p:BlockPos.betweenClosed(start,end))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        core.setMarketZone(MarketZone.fromCorners(start,end,book));
        var approach=book.south();
        if (!level.isEmptyBlock(approach)) throw new AssertionError("approach");
        level.setBlock(approach,Blocks.STONE.defaultBlockState(),3);
        denied(owner,book,"blocked customer cell");
        level.setBlock(approach,Blocks.AIR.defaultBlockState(),3);
        if (!core.refresh() || !SettlementRoster.get(level).towns().isEmpty()) throw new AssertionError("premature town");
    }

    static void verify(ServerPlayer owner, BlockPos book) {
        var context=SettlementService.context(owner,book,true);
        if (!context.core().isActivePost() || context.core().turnover()!=0 || context.roster().towns().size()!=1
                || context.town().residents().size()!=1 || context.town().vacancies().size()!=1)
            throw new AssertionError("post/worker continuity");
        System.out.println("Wave3 PASS post=maple+andesite cells=170 deals=0 towns=1 residents=1 vacancies=1");
    }
}
