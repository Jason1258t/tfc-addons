package frontier;

import frontier.SettlementService.Context;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import static frontier.Territory.require;

/** The placed book has an owner before a shop, market, staff or payroll exists. */
final class LandFoundation {
    private LandFoundation() {}

    static Context context(ServerPlayer actor,BlockPos book) {
        var level=actor.serverLevel();
        require(level.hasChunkAt(book) && level.getBlockEntity(book) instanceof FactoriaCoreBlockEntity,
                "Нужна установленная книга");
        var roster=SettlementRoster.get(level);
        var core=(FactoriaCoreBlockEntity)level.getBlockEntity(book);
        require(actor.getUUID().equals(core.owner()),"Нужен владелец книги");
        var c=new Context(level,actor,core,roster,roster.proposal(book.asLong(),actor.getUUID()));
        validate(c);
        return c;
    }

    static void validate(Context c) {
        var a=c.actor();
        var book=BlockPos.of(c.town().core());
        var l=c.level();
        var current=c.roster().town(book.asLong());
        require(a.serverLevel()==l && a.isAlive() && !a.isSpectator() && a.mayBuild()
                && a.distanceToSqr(Vec3.atCenterOf(book))<=4096 && l.hasChunkAt(book)
                && l.getBlockEntity(book)==c.core() && a.getUUID().equals(c.core().owner())
                && c.roster()==SettlementRoster.get(l) && !c.roster().quarantined()
                && c.town().owner().equals(a.getUUID()) && (current==null || current==c.town()),
                "Проверьте права на книгу и поселение");
    }

    // Keep established markets and the historical pavilion operable during migration.
    static boolean firstVisit(ServerLevel level,FactoriaCoreBlockEntity core) {
        if (core.postLayout()==null || core.turnover()>0) return true;
        var roster=SettlementRoster.get(level);
        var town=roster.town(core.getBlockPos().asLong());
        var land=Territory.get(level);
        return town!=null && !roster.quarantined() && !land.quarantined()
                && town.owner().equals(core.owner()) && land.inside(town.id(),core.getBlockPos());
    }

    static TradePost.Layout layout(FactoriaCoreBlockEntity core) {
        return TradePost.Layout.fromBook(core.getBlockPos(),core.getBlockState().getValue(FactoriaCoreBlock.FACING));
    }

    static boolean includes(TradePost.Layout post,BlockPos first,BlockPos last) {
        for (int x:new int[]{0,6}) for (int z:new int[]{0,6}) {
            var p=post.at(x,0,z);
            if (p.getX()<first.getX() || p.getZ()<first.getZ()
                    || p.getX()>last.getX() || p.getZ()>last.getZ()) return false;
        }
        return true;
    }

    static void checkPost(Context c,BlockPos first,BlockPos last) {
        var core=c.core();
        if (core.isFormed() && core.postLayout()==null) return; // legacy pavilion
        var post=layout(core);
        require(includes(post,first,last),"Включите пост целиком · 7×7");
        if (core.isActivePost()) return;
        var level=c.level();
        require(post.loaded(level),"Дождитесь загрузки поста");
        for (int x=0;x<7;x++) for (int z=0;z<7;z++) for (int y=0;y<6;y++) {
            var p=post.at(x,y,z);
            if (p.equals(core.getBlockPos())) continue;
            require(level.isInWorldBounds(p) && !c.roster().claimed(p.asLong())
                    && !MarketZoneRegistry.get(level).protectedAt(p) && MarketStallRegistry.get(level).claimAt(p)==null
                    && LandSurvey.get(level).at(p)==null && Territory.get(level).at(p)==null
                    && !level.getBlockState(p).hasBlockEntity(),
                    "Пост пересекает занятое место · "+p.toShortString());
        }
    }

    /** Inspect before changing the market registry. A refusal leaves the old market intact. */
    static void market(ServerLevel level,FactoriaCoreBlockEntity core,MarketZone zone) {
        var roster=SettlementRoster.get(level);
        var town=roster.town(core.getBlockPos().asLong());
        var land=Territory.get(level);
        var survey=LandSurvey.get(level);
        if (land.quarantined() || roster.quarantined() || survey.quarantined()
                || town!=null && !town.owner().equals(core.owner())) throw new ZoneRejectedException(ZoneError.LAND);
        var id=town==null?null:town.id();
        for (var p:BlockPos.betweenClosed(zone.minX(),zone.y(),zone.minZ(),zone.maxX(),zone.y()+2,zone.maxZ())) {
            if (!land.marketAllowed(id,p) || survey.at(p)!=null || roster.claimed(p.asLong()))
                throw new ZoneRejectedException(ZoneError.LAND);
        }
    }
}
