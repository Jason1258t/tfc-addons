package frontier;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/** One authorized straight pass. Inventory stays in the real drill, the ledger stores observations only. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class SowingJob extends SettlementData {
    public record View(UUID order, String phase, String status, int planted, int total, int remaining, String crop) {}
    enum Phase { APPROACH, TOWING, PAUSED, HELD, CANCELLED, DONE }

    static final class Run {
        final SowingLane lane;
        Phase phase=Phase.APPROACH;
        String status="HITCH";
        long mask;
        int remaining;
        private WeakReference<Mob> actor=new WeakReference<>(null);
        private WeakReference<PostRoute> route=new WeakReference<>(null);
        private BlockPos target;
        private WeakReference<Entity> synced=new WeakReference<>(null);

        Run(SowingLane lane) { this.lane=lane; remaining=lane.total(); }
        boolean active() { return phase!=Phase.DONE && phase!=Phase.CANCELLED; }
        View view() { return new View(lane.order(),phase.name(),status,Long.bitCount(mask),lane.total(),remaining,lane.crop().id); }
        void stop() {
            if (actor.get()!=null && route.get()!=null) actor.get().goalSelector.removeGoal(route.get());
            actor.clear();
            route.clear();
            target=null;
        }
        // The farmer leads the horse from a dry pedestrian track. Keep the horse still until he catches up.
        boolean lead(ServerLevel level, Mob farmer, int row) {
            var next=lane.soil(-2,row).above();
            var goal=route.get();
            if (actor.get()!=farmer || goal==null || !next.equals(target) || !goal.canUse()) {
                stop();
                goal=new PostRoute(level,farmer,lane.work());
                if (!goal.request(next,80)) return false;
                farmer.goalSelector.addGoal(0,goal);
                actor=new WeakReference<>(farmer);
                route=new WeakReference<>(goal);
                target=next;
            }
            return farmer.onGround() && farmer.distanceToSqr(Vec3.atBottomCenterOf(next))<.25;
        }
        void pause(AbstractHorse h, Entity c, String reason, boolean disputed) {
            stop();
            if (HorseTeam.owned(lane.reservation(),h,c)) HorseTeam.release(lane.reservation(),h,c);
            phase=disputed ? Phase.HELD : Phase.PAUSED;
            status=reason;
        }
        boolean observe(long now, int stock) {
            if ((now & mask)!=mask || (now >>> lane.total())!=0 || Long.bitCount(now)+stock!=lane.total()
                    || stock<0 || stock>remaining) return false;
            mask=now;
            remaining=stock;
            return true;
        }

        void advance(ServerLevel level) throws ReflectiveOperationException {
            var p=lane;
            var id=p.reservation();
            var owner=level.players().stream().filter(a -> p.owner().equals(a.getUUID())).findFirst().orElse(null);
            var c=level.getEntity(p.drill());
            if (!(level.getEntity(p.horse()) instanceof AbstractHorse h) || c==null) {
                stop();
                status="UNLOADED";
                return;
            }
            var access=p.access(owner);
            if (access==null || !p.free(level)) { pause(h,c,"ACCESS",false); return; }
            try {
                if (p.field(level,false)==null) { pause(h,c,"LAND",false); return; }
            } catch (IllegalArgumentException | IllegalStateException blocked) {
                pause(h,c,"LAND",false);
                return;
            }
            if (!p.aligned(h,c)) { pause(h,c,"ALIGN",false); return; }
            var survey=p.survey(owner);
            if (survey.problem()!=null) { pause(h,c,survey.problem(),false); return; }
            long previous=mask;
            if (!observe(survey.mask(),p.inventory(c))) { pause(h,c,"COUNT",true); return; }
            // Only a new, balanced seed debit can mark a planting. Never re-mark a replacement.
            SownStrip.mark(level,p,mask & ~previous);
            if (phase==Phase.PAUSED) {
                if (!HorseTeam.claim(owner,id,h,c,new BlockPos(p.first().getX(),p.first().getY()+1,h.getBlockZ()))) {
                    status="HITCH";
                    return;
                }
                phase=Phase.APPROACH;
            }
            if (!HorseTeam.owned(id,h,c) || !HorseTeam.attached(h,c)) { pause(h,c,"DETACHED",false); return; }
            if (synced.get()!=c) {
                SowingLane.sync(c);
                synced=new WeakReference<>(c);
            }
            if (remaining==0) {
                if (!HorseTeam.release(id,h,c)) { pause(h,c,"UNHITCH",true); return; }
                stop();
                phase=Phase.DONE;
                status="COMPLETE";
                return;
            }
            if (p.forward(h)>p.length()+2.5) { pause(h,c,"GAP",true); return; }
            int row=Math.max(0,(int)Math.round(p.forward(h)));
            if (!lead(level,access.npc(),row)) { status="WALK"; return; }
            if (!HorseTeam.drive(id,h,c,p.heading())) { pause(h,c,"BLOCKED",false); return; }
            phase=Phase.TOWING;
            status="SOW";
        }
    }

    private final Map<UUID,Run> jobs=new LinkedHashMap<>();
    private boolean stepping;
    static SowingJob book(ServerLevel level) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Нужен серверный поток");
        return get(level,"frontier_sowing",SowingJob::new,(tag,lookup)->load(tag));
    }
    public static boolean busy(ServerLevel level, UUID farmer) {
        var b=book(level);
        return b.quarantined() || b.jobs.values().stream().anyMatch(r->r.active() && r.lane.farmer().equals(farmer));
    }
    public static boolean reserved(ServerLevel level, BlockPos soil) {
        var b=book(level);
        return b.quarantined() || b.jobs.values().stream().anyMatch(r->r.active() && r.lane.covers(soil));
    }
    static void visitActive(ServerLevel level,java.util.function.Consumer<SowingLane> visitor) {
        var data=book(level);
        data.mutable();
        for (var r:data.jobs.values()) if (r.active()) visitor.accept(r.lane);
    }

    static SowingLane completed(ServerLevel level, UUID order) {
        var book=book(level);
        book.mutable();
        var run=book.jobs.get(order);
        if (book.stepping || run==null || run.phase!=Phase.DONE || run.remaining!=0
                || Long.bitCount(run.mask)!=run.lane.total())
            throw new IllegalArgumentException("Нужен завершённый проход сеялки");
        return run.lane;
    }

    static boolean permitted(ServerPlayer owner, UUID farmer, BlockPos first, Direction heading, int length) {
        return owner.isAlive() && owner.mayBuild() && !owner.isSpectator();
    }

    public static View view(ServerLevel level, UUID farmer) {
        var b=book(level);
        b.mutable();
        View latest=null;
        for (var run:b.jobs.values()) if (run.lane.farmer().equals(farmer)) latest=run.view();
        return latest;
    }

    public static View assign(ServerPlayer owner, BlockPos core, UUID farmer, UUID order, UUID horse, UUID drill,
                              BlockPos first, Direction heading, int length) {
        var level=owner.serverLevel();
        var book=book(level);
        book.mutable();
        var town=SettlementService.context(owner,core,true).town();
        var person=town.independent(farmer);
        if (!owner.getUUID().equals(town.owner()) || person==null || book.stepping)
            throw new IllegalArgumentException("Нужны основатель и самостоятельный фермер");
        var old=book.jobs.get(order);
        var c=level.getEntity(drill);
        // Replay identifies the original order even after the last seed left the drill.
        var crop=old==null?SowingLane.loadedCrop(c):old.lane.crop();
        var p=new SowingLane(order,town.id(),town.owner(),farmer,horse,drill,core,BlockPos.of(person.work()),first,heading,length,crop);
        if (old!=null) {
            if (!old.lane.equals(p)) throw new IllegalArgumentException("Этот номер уже занят");
            return old.view();
        }
        if (book.jobs.size()>=2048 || book.jobs.values().stream().anyMatch(r->r.active() && p.overlaps(r.lane))
                || !p.free(level) || p.access(owner)==null)
            throw new IllegalArgumentException("Полоса, упряжка или хозяйство недоступны");
        if (!(level.getEntity(horse) instanceof AbstractHorse h) || c==null || !p.aligned(h,c)
                || p.inventory(c)!=p.total())
            throw new IllegalArgumentException("Проверьте стойло и семена "+crop.genitive+" в первой ячейке сеялки. Нужно ровно "+p.total()+" семян");
        try {
            var survey=p.survey(owner);
            if (survey.problem()!=null || survey.mask()!=0)
                throw new IllegalArgumentException("Проверьте полосу: "+(survey.mask()!=0?"есть посевы":survey.problem()));
            SowingLane.sync(c);
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IllegalStateException("Недоступна сеялка или климат TFC", failure);
        }
        p.field(level,false);
        if (!HorseTeam.claim(owner,p.reservation(),h,c,first.above()))
            throw new IllegalArgumentException("Нельзя запрячь эту лошадь или сеялку");
        try {
            p.field(level,true);
        } catch (RuntimeException denied) {
            HorseTeam.release(p.reservation(),h,c);
            throw denied;
        }
        var run=new Run(p);
        book.jobs.put(order,run);
        book.setDirty();
        return run.view();
    }

    public static View cancel(ServerPlayer owner,UUID order) {
        var level=owner.serverLevel();
        var b=book(level);
        b.mutable();
        var run=b.jobs.get(order);
        if (run==null || !run.lane.owner().equals(owner.getUUID()) || b.stepping)
            throw new IllegalArgumentException("Нет доступа к поручению");
        if (!run.active()) return run.view();
        var p=run.lane;
        if (!(level.getEntity(p.horse()) instanceof AbstractHorse h) || level.getEntity(p.drill())==null)
            throw new IllegalArgumentException("Сначала загрузите упряжку");
        var c=level.getEntity(p.drill());
        if (HorseTeam.owned(p.reservation(),h,c) && !HorseTeam.release(p.reservation(),h,c))
            throw new IllegalStateException("Проверьте сцепку");
        run.stop();
        run.phase=Phase.CANCELLED;
        run.status="STOP";
        b.setDirty();
        return run.view();
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Pre event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var book=book(level);
        if (book.quarantined() || book.stepping || book.jobs.isEmpty()) return;
        book.stepping=true;
        try {
            for (var run:book.jobs.values()) {
                if (!run.active() || run.phase==Phase.HELD || run.phase==Phase.PAUSED && level.getGameTime()%20!=0) continue;
                var before=run.view();
                try {
                    run.advance(level);
                } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
                    var h=level.getEntity(run.lane.horse());
                    run.pause(h instanceof AbstractHorse horse ? horse : null,level.getEntity(run.lane.drill()),"UNAVAILABLE",true);
                    org.slf4j.LoggerFactory.getLogger("frontier").warn("Sowing {}",run.lane.order(),failure);
                }
                if (!run.view().equals(before)) book.setDirty();
            }
        } finally { book.stepping=false; }
    }

    @Override CompoundTag encode(CompoundTag root) {
        var rows=new ListTag();
        for (var run:jobs.values()) {
            var p=run.lane;
            var t=new CompoundTag();
            t.putUUID("Order",p.order());
            t.putUUID("Town",p.town());
            t.putUUID("Owner",p.owner());
            t.putUUID("Farmer",p.farmer());
            t.putUUID("Horse",p.horse());
            t.putUUID("Drill",p.drill());
            t.putLong("Core",p.core().asLong());
            t.putLong("Work",p.work().asLong());
            t.putLong("First",p.first().asLong());
            t.putString("Heading",p.heading().name());
            t.putInt("Length",p.length());
            if (p.crop()!=FieldCrop.CABBAGE) t.putString("Crop",p.crop().name());
            t.putString("Phase",run.phase.name());
            t.putString("Status",run.status);
            t.putLong("Mask",run.mask);
            t.putInt("Remaining",run.remaining);
            rows.add(t);
        }
        root.put("Orders",rows);
        return root;
    }

    static SowingJob load(CompoundTag root) {
        var b=new SowingJob();
        try {
            header(root);
            for (var row:rows(root,"Orders",2048)) {
                var t=(CompoundTag)row;
                var p=new SowingLane(t.getUUID("Order"),t.getUUID("Town"),t.getUUID("Owner"),t.getUUID("Farmer"),
                        t.getUUID("Horse"),t.getUUID("Drill"),BlockPos.of(number(t,"Core")),BlockPos.of(number(t,"Work")),
                        BlockPos.of(number(t,"First")),Direction.valueOf(t.getString("Heading")),t.getInt("Length"),
                        t.contains("Crop")?FieldCrop.valueOf(t.getString("Crop")):FieldCrop.CABBAGE);
                var run=new Run(p);
                run.phase=Phase.valueOf(t.getString("Phase"));
                run.status=t.getString("Status");
                if (!t.contains("Remaining",3) || !run.observe(number(t,"Mask"),t.getInt("Remaining"))
                        || run.phase==Phase.DONE && run.remaining!=0
                        || run.active() && b.jobs.values().stream().anyMatch(r->r.active() && p.overlaps(r.lane))
                        || b.jobs.put(p.order(),run)!=null) throw new IllegalArgumentException("invalid sowing record");
            }
        } catch (RuntimeException error) { b.quarantine(root,error); }
        return b;
    }
}
