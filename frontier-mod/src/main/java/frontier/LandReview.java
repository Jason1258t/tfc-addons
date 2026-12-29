package frontier;

import frontier.FieldAccess.Plot;
import frontier.SettlementService.Context;
import frontier.Territory.Kind;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.SlabBlock;
import static frontier.Territory.require;

/** One explicit decision by the proprietor. Coordinates and beneficiaries come from live records. */
public final class LandReview {
    public record Site(Plot plot,List<BlockPos> beds,BlockPos outlet,int layout) {
        public Site(Plot plot,List<BlockPos> beds,BlockPos outlet) { this(plot,beds,outlet,0); }
        public Site { beds=List.copyOf(beds); }
        public UUID farmer() { return plot.farmer(); }
        public UUID order() { return plot.order(); }
    }

    private final UUID town,owner,farmer;
    private final BlockPos store;
    private final Map<Kind,Set<BlockPos>> parts;

    private LandReview(UUID town,UUID owner,UUID farmer,BlockPos store,Map<Kind,Set<BlockPos>> parts) {
        this.town=town;
        this.owner=owner;
        this.farmer=farmer;
        this.store=store;
        this.parts=Map.copyOf(parts);
    }

    UUID town() { return town; }
    UUID owner() { return owner; }
    UUID farmer() { return farmer; }
    Map<Kind,Set<BlockPos>> parts() { return parts; }
    boolean warehouseAt(BlockPos p) { return p.equals(store); }

    private static Context context(ServerPlayer actor,BlockPos core) {
        var c=SettlementService.context(actor,core,true);
        require(actor.isAlive() && actor.mayBuild() && c.town().owner().equals(actor.getUUID())
                && !c.roster().quarantined(),"Нужен собственник у действующего поста");
        return c;
    }

    private static void access(Context c,Collection<BlockPos> cells) {
        var l=c.level();
        var land=Territory.get(l);
        for (var p:cells) require(land.inside(c.town().id(),p) && l.hasChunkAt(p) && l.isInWorldBounds(p)
                && l.getWorldBorder().isWithinBounds(p) && l.mayInteract(c.actor(),p),
                "Вне границы или недоступно · "+p.toShortString());
        require(CourierAccess.permitted(l,c.actor(),cells.toArray(BlockPos[]::new)),"Участок закрыт приватом");
    }

    /** The corners are at foot level. Do not pave, flatten or demolish anything here. */
    public static UUID road(ServerPlayer owner,BlockPos core,BlockPos first,BlockPos last) {
        var c=context(owner,core);
        long width=1+Math.abs((long)first.getX()-last.getX()),depth=1+Math.abs((long)first.getZ()-last.getZ());
        require(first.getY()==last.getY() && width<=Territory.MAX_CELLS && depth<=Territory.MAX_CELLS
                && width*depth<=Territory.MAX_CELLS/3,"Нужен проход на одной высоте до 5461 клетки");
        var steps=BlockPos.betweenClosedStream(first,last).map(BlockPos::immutable).toList();
        var cells=Territory.columns(steps);
        access(c,cells);
        for (var p:steps) require(FieldGround.solid(c.level(),p.below())
                && c.level().isEmptyBlock(p) && c.level().isEmptyBlock(p.above()),
                "Нужны прочная опора и свободный проход · "+p.toShortString());
        return Territory.get(c.level()).register(c.town().id(),owner.getUUID(),Kind.ROAD,cells,true);
    }

    static boolean warehouseAt(SettlementRoster.Town t,BlockPos pos,String block) {
        return t.vacancies().stream().anyMatch(v->v.work()==pos.asLong()
                && PrivatePayroll.ROLE.equals(v.role()) && block.equals(v.workBlock()));
    }

    public static UUID warehouse(ServerPlayer actor,BlockPos core,BlockPos pos) {
        var c=context(actor,core);
        var cells=Territory.columns(List.of(pos));
        access(c,cells);
        boolean registered;
        if (TerritoryGuard.barrel(actor,c.town(),pos)) {
            registered=warehouseAt(c.town(),pos,"minecraft:barrel");
        } else {
            var chest=TerritoryGuard.warehouse(actor,c.town(),pos);
            var data=chest.getPersistentData();
            registered=PrivateEmployment.marked(chest)
                    ? c.town().privateAccounts.values().stream().anyMatch(a->a.state()==PrivatePayroll.State.ACTIVE
                    && a.person().work()==pos.asLong() && a.employer().equals(actor.getUUID())
                    && PrivateEmployment.bound(c.town(),a,pos.asLong(),data))
                    : warehouseAt(c.town(),pos,"minecraft:chest");
        }
        require(registered && c.roster().claimed(pos.asLong()),"Нужна запись склада или действующий договор");
        var review=new LandReview(c.town().id(),actor.getUUID(),null,pos,Map.of(Kind.STORAGE,cells));
        return LandSurvey.get(c.level()).handover(review,Territory.get(c.level()));
    }

    private static Plot strip(SowingLane lane) {
        return new Plot(lane.order(),lane.town(),lane.owner(),lane.farmer(),lane.core(),lane.work(),lane.first(),false);
    }

    private static List<Site> sites(ServerLevel l) {
        var fields=FieldLedger.get(l);
        fields.mutable();
        var result=new ArrayList<Site>();
        for (var j:fields.jobs.values()) if (!j.plan.done())
            result.add(new Site(j.plot,j.plan.beds.stream().map(b->b.plot.soil()).toList(),null));
        Earthworks.visitSites(l,result::add);
        SowingJob.visitActive(l,lane->result.add(new Site(strip(lane),SownStrip.soils(lane),null)));
        return result;
    }

    public static List<Site> pending(ServerPlayer actor,BlockPos core) {
        var c=context(actor,core);
        var land=Territory.get(c.level());
        return sites(c.level()).stream().filter(s->s.plot.owner().equals(actor.getUUID())
                && s.plot.core().equals(core) && s.plot.town().equals(c.town().id())
                && (s.beds.stream().anyMatch(p->land.at(p)==null)
                    || s.outlet!=null && land.at(s.outlet)==null)).toList();
    }

    private static boolean intersects(Set<BlockPos> cells,BlockPos anchor) {
        return cells.contains(anchor) || cells.contains(anchor.below()) || cells.contains(anchor.above());
    }

    private boolean matches(Plot p) {
        return p.farmer().equals(farmer) && p.town().equals(town) && p.owner().equals(owner);
    }

    /** Jobs predating the map still exclude every other project, even in a bare, unsurveyed cell. */
    static void protect(ServerLevel l,Collection<BlockPos> proposed,LandReview review) {
        var cells=Set.copyOf(proposed);
        var fields=FieldLedger.get(l);
        fields.mutable();
        for (var j:fields.jobs.values()) if (!j.plan.done() && (review==null || !review.matches(j.plot)))
            for (var bed:j.plan.beds) require(!intersects(cells,bed.plot.soil()),
                    "Есть полевое поручение · "+bed.plot.soil().toShortString());
        Earthworks.visitSites(l,s->{
            if (review!=null && review.matches(s.plot)) return;
            require(s.beds.stream().noneMatch(p->intersects(cells,p))
                    && (s.outlet==null || !intersects(cells,s.outlet)),"Участок занят уходом · "+s.order());
        });
        SowingJob.visitActive(l,lane->{
            if (review!=null && review.matches(strip(lane))) return;
            for (var p:cells) {
                int y=p.getY()-lane.first().getY();
                require(y< -1 || y>3 || !lane.covers(p.atY(lane.first().getY())),"Полоса занята сеялкой");
            }
        });
    }

    // Two old orders can share a farmer and overlap (maintenance plus planting).
    // Register the containing site first, or neither when the footprints disagree.
    static void complete(Site chosen,List<Site> pending) {
        for (var other:pending) {
            if (chosen==other || !chosen.farmer().equals(other.farmer())
                    || java.util.Collections.disjoint(chosen.beds,other.beds)) continue;
            require(chosen.plot.work().equals(other.plot.work()) && chosen.beds.containsAll(other.beds)
                    && (other.outlet==null || other.outlet.equals(chosen.outlet)),
                    "Сначала сверьте всё поле и водозабор · "+other.order());
        }
    }

    public static UUID reconcile(ServerPlayer actor,BlockPos core,UUID farmer,UUID order) {
        var c=context(actor,core);
        var l=c.level();
        var pending=pending(actor,core);
        var options=pending.stream().filter(s->s.order().equals(order) && s.farmer().equals(farmer)).toList();
        require(options.size()==1,"Нет однозначного прежнего поручения для сверки");
        var s=options.getFirst();
        complete(s,pending);
        var parts=new EnumMap<Kind,Set<BlockPos>>(Kind.class);
        parts.put(Kind.FIELD,Territory.columns(s.beds));
        if (s.outlet!=null) parts.put(Kind.WATER,Territory.columns(List.of(s.outlet)));
        for (var cells:parts.values()) access(c,cells);
        var fields=FieldLedger.get(l);
        require(!fields.busy,"Завершите текущий шаг");
        var job=fields.jobs.get(farmer);
        for (var p:s.beds) {
            var a=FieldAccess.check(l,s.plot.at(p),actor);
            require(a!=null && (job==null || job.matches(a.chest().getPersistentData())),
                    "Проверьте фермера, его сундук и запись о грузе");
            var soil=l.getBlockState(p);
            var plant=l.getBlockState(p.above());
            boolean prepared=FieldGround.kind(soil,"farmland") && l.getBlockEntity(p)!=null;
            boolean earth=soil.isAir() || FieldGround.dirt(soil) || FieldGround.kind(soil,"grass");
            var bed=job==null || job.plan.done()?null:job.plan.beds.stream()
                    .filter(b->b.plot.soil().equals(p)).findFirst().orElse(null);
            require(FieldGround.solid(l,p.below()) && (prepared && (plant.isAir() || FieldGround.kind(plant,"crop"))
                    || earth && (plant.isAir() || FieldGround.dirt(plant)) && bed==null),
                    "Проверьте состояние грядки · "+p.toShortString());
            if (bed!=null && (bed.phase==FieldLedger.Phase.GROW || bed.phase==FieldLedger.Phase.HARVEST)) {
                try {
                    require(bed.crop.stage(l,p.above())!=null && (!bed.plan.drilled || SownStrip.matches(l,bed.plot)),
                            "Посадка не соответствует поручению · "+p.toShortString());
                } catch (ReflectiveOperationException | LinkageError incompatible) {
                    throw new IllegalStateException("Нет данных о посадке TFC",incompatible);
                }
            }
        }
        if (s.outlet!=null) {
            var p=s.outlet;
            require(FieldAccess.check(l,s.plot.at(p),actor)!=null && FieldGround.solid(l,p.below())
                    && (l.isEmptyBlock(p) || FieldGround.kind(l.getBlockState(p),"rock/aqueduct")
                        || l.getBlockEntity(p) instanceof IrrigationValve valve && !valve.isRemoved())
                    && (l.isEmptyBlock(p.above()) || l.getBlockState(p.above()).getBlock() instanceof SlabBlock),
                    "Проверьте водозабор · "+p.toShortString());
        }
        var review=new LandReview(c.town().id(),actor.getUUID(),farmer,null,parts);
        return LandSurvey.get(l).handover(review,Territory.get(l));
    }
}
