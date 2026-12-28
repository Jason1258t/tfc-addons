package frontier;

import frontier.LandSurvey.Finding;
import frontier.SettlementService.Context;
import frontier.TradePost.Layout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import static frontier.Territory.require;

/** The yard title covers the addition only. No container, item or employment contract changes hands. */
public final class YardLand {
    private YardLand() {}
    public record Conflict(BlockPos pos,String use,UUID owner) {
        public String describe() { return pos.toShortString()+" · "+use+(owner==null?"":" · владелец "+owner); }
    }
    public record Report(boolean pending,int cells,UUID parcel,List<Conflict> conflicts) {
        public Report { conflicts=List.copyOf(conflicts); }
        public boolean clear() { return !pending && conflicts.isEmpty(); }
        public String summary() {
            if (clear()) return (parcel==null?"Земля для двора доступна":"Двор зарегистрирован")+" · "+cells+" клеток";
            return (pending?"Сверка отложена":"Земля недоступна")+" · "+conflicts.getFirst().describe();
        }
    }

    /** Only approve can construct this short-lived evidence, never the network or a command payload. */
    static final class Permit {
        final UUID town,owner;
        final Layout layout;
        final Map<BlockPos,Finding> found;
        private Permit(UUID town,UUID owner,Layout layout,Map<BlockPos,Finding> found) {
            this.town=town;
            this.owner=owner;
            this.layout=layout;
            this.found=Map.copyOf(found);
        }
    }

    private static Context access(ServerPlayer actor,BlockPos book) {
        var c=LandFoundation.context(actor,book);
        require(c.roster().town(book.asLong())==c.town() && c.town().owner().equals(actor.getUUID())
                && actor.distanceToSqr(Vec3.atCenterOf(book))<=64 && c.level().mayInteract(actor,book),
                "Подойдите к собственной книге учреждённого поселения на расстояние до восьми блоков");
        return c;
    }

    /** Read-only title lookup. The live state of the building is assessed separately. */
    public static UUID registered(ServerLevel level,BlockPos book) {
        var land=Territory.get(level);
        var roster=SettlementRoster.get(level);
        roster.mutable();
        UUID id=land.yard(book);
        if (id==null) return null;
        var parcel=land.parcel(id);
        var town=roster.town(book.asLong());
        require(town!=null && town.id().equals(parcel.town()) && town.owner().equals(parcel.owner()),
                "Владелец двора расходится с переписью");
        return id;
    }

    static boolean automatic(Finding f,UUID town,BlockPos p) {
        return f!=null && f.town().equals(town) && f.use()==LandSurvey.Use.STORAGE && !f.reviewed()
                && f.version()==1 && f.low().equals(p) && f.high().equals(p) && f.traces().equals(Set.of(p));
    }

    static Map<BlockPos,TradePost.Cell> gallery(ServerLevel l,Layout layout) {
        var slots=new LinkedHashMap<BlockPos,TradePost.Cell>();
        for (var cell:YardPlan.get(l,layout.front()).cells()) if (cell.key().equals("C"))
            slots.put(layout.at(cell.x(),cell.y(),cell.z()),cell);
        require(slots.size()==8,"Проверьте схему складской галереи");
        return slots;
    }

    private static boolean unassigned(ServerLevel l,ChestBlockEntity chest,boolean accepted) {
        // Loot must be tested before touching inventory. Reading an unopened inventory may generate it.
        if (chest.isRemoved() || chest.getLootTable()!=null || chest.getCustomName()!=null
                || chest.components().iterator().hasNext() || !chest.getPersistentData().isEmpty()) return false;
        CompoundTag tag=chest.saveCustomOnly(l.registryAccess());
        return !tag.contains("Lock") && !tag.contains("LootTable") && (accepted || chest.isEmpty());
    }

    // Let the owner repair the exact original slot, without allowing a new warehouse
    // designation, a private contract or arbitrary containers in a protected building.
    static boolean repair(ServerPlayer actor,BlockPos pos,Territory.Parcel p) {
        var l=actor.serverLevel();
        var layout=Territory.get(l).yardLayout(p.id());
        if (layout==null || !p.owner().equals(actor.getUUID())
                || !p.id().equals(registered(l,layout.at(2,1,1)))) return false;
        var cell=gallery(l,layout).get(pos);
        return cell!=null && TradePost.matches(l,pos,cell,l.getBlockState(pos))
                && l.getBlockEntity(pos) instanceof ChestBlockEntity chest && unassigned(l,chest,false);
    }

    private static Report error(UUID id,BlockPos at,String use,boolean pending) {
        return new Report(pending,0,id,List.of(new Conflict(at,use,null)));
    }

    public static Report preview(ServerPlayer actor,BlockPos book) {
        return inspect(access(actor,book),book,new LinkedHashMap<>());
    }

    private static Report inspect(Context c,BlockPos book,Map<BlockPos,Finding> found) {
        var l=c.level();
        var land=Territory.get(l);
        var survey=LandSurvey.get(l);
        var town=c.town().id();
        var core=c.core();
        var layout=core.postLayout();
        var id=registered(l,book);
        if (layout==null || !layout.equals(LandFoundation.layout(core)))
            return error(id,book,"Сначала восстановите пост I",false);
        if (id!=null && !land.yardLayout(id).equals(layout))
            return error(id,book,"Поворот не соответствует зарегистрированному двору",false);
        if (!land.bounded(town)) return error(id,book,"Сначала утвердите границу поселения",false);

        var missing=YardInspection.missing(layout,p->l.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4)!=null);
        if (!missing.isEmpty()) return error(id,missing.getFirst().pos(),"Чанк двора не загружен",true);
        var extension=YardInspection.extension(layout);
        for (var p:extension) if (!l.isInWorldBounds(p) || !l.getWorldBorder().isWithinBounds(p))
            return error(id,p,"За границей мира",false);
        var rights=new ArrayList<>(extension);
        for (int x=0;x<7;x++) for (int z=0;z<7;z++) for (int y=0;y<6;y++) rights.add(layout.at(x,y,z));
        for (var p:rights) if (!l.mayInteract(c.actor(),p))
            return error(id,p,"Недостаточно прав на пост и двор",false);
        if (!CourierAccess.permitted(l,c.actor(),rights.toArray(BlockPos[]::new)))
            return error(id,book,"Приват или не подтверждены права на весь объём поста и двора",false);

        var shop=TradePost.inspect(l,layout);
        if (!core.isActivePost() || !shop.valid() || !shop.palette().equals(core.postPalette()))
            return error(id,shop.fault()==null?book:shop.fault(),"Изменился пост I",shop.pending());
        var zones=MarketZoneRegistry.get(l);
        if (core.marketZone()==null || !core.marketZone().equals(zones.zoneAt(book)))
            return error(id,book,"Сначала сверьте рынок фактории",false);

        var conflicts=new ArrayList<Conflict>();
        var slots=gallery(l,layout);
        var stalls=MarketStallRegistry.get(l);
        var routines=ResidentRoutineData.get(l);
        routines.mutable();
        var occupied=Set.copyOf(extension);
        for (var t:c.roster().towns()) {
            var places=routines.places(t.core(),t.owner());
            for (var place:new ResidentRoutineData.Point[]{places.food(),places.leisure()})
                if (place!=null && occupied.contains(BlockPos.of(place.pos())))
                    conflicts.add(new Conflict(BlockPos.of(place.pos()),"Место отдыха или питания",t.owner()));
        }
        try {
            LandReview.protect(l,extension,null);
        } catch (IllegalArgumentException busy) {
            conflicts.add(new Conflict(book,busy.getMessage(),null));
        }
        for (var p:extension) {
            if (!land.inside(town,p)) conflicts.add(new Conflict(p,"Вне границы поселения",null));
            var parcel=land.at(p);
            if (parcel!=null && !parcel.id().equals(id))
                conflicts.add(new Conflict(p,parcel.kind().label+" · "+parcel.id(),parcel.owner()));
            if (c.roster().claimed(p.asLong())) conflicts.add(new Conflict(p,"Занятая точка поселения",null));
            var stall=stalls.claimAt(p);
            if (stall!=null) conflicts.add(new Conflict(p,"Лавка",stall.owner()));
            if (zones.protectedAt(p)) conflicts.add(new Conflict(p,"Проход рынка",null));

            var f=survey.at(p);
            var expected=slots.get(p);
            var state=l.getBlockState(p);
            boolean store=expected!=null && TradePost.matches(l,p,expected,state)
                    && l.getBlockEntity(p) instanceof ChestBlockEntity chest && unassigned(l,chest,id!=null);
            if (f!=null) {
                if (store && automatic(f,town,p)) found.put(p,f);
                else conflicts.add(new Conflict(p,"Находка · "+f.describe(),null));
            }
            if (!store && state.hasBlockEntity())
                conflicts.add(new Conflict(p,expected==null?"Посторонний объект":
                        "Проверьте сундук галереи, его содержимое, замок и отметки владельца",null));
            // A bed, field or workshop can appear since the last survey even without a block entity.
            if (!state.hasBlockEntity() && (LandSurvey.hint(state)!=null
                    || state.getBlock() instanceof CropBlock || FieldGround.kind(state,"crop")))
                conflicts.add(new Conflict(p,"Занятая клетка хозяйства",null));
        }
        return new Report(false,extension.size(),id,conflicts);
    }

    /** Internal progression boundary. No command or client can provide the readiness result. */
    static UUID approve(ServerPlayer actor,BlockPos book,BooleanSupplier ready) {
        access(actor,book);
        require(ready.getAsBoolean(),"Не выполнены условия развития поселения");
        var c=access(actor,book);
        var found=new LinkedHashMap<BlockPos,Finding>();
        var report=inspect(c,book,found);
        require(report.clear(),report.summary());
        var actual=YardInspection.inspect(actor,book);
        if (!actual.valid()) throw new IllegalArgumentException(actual.defects().isEmpty()
                ?"Сначала завершите двор II":actual.defects().getFirst().message()+" · "+actual.defects().getFirst().pos().toShortString());
        if (report.parcel()!=null) return report.parcel();
        var permit=new Permit(c.town().id(),actor.getUUID(),actual.layout(),found);
        return LandSurvey.get(c.level()).handoverYard(permit,Territory.get(c.level()));
    }
}
