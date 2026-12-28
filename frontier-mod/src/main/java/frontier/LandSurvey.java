package frontier;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import frontier.SettlementService.Context;

/** A map annotation never grants title, a contract, access to a container or permission to clear land. */
public final class LandSurvey extends SettlementData {
    public enum Use { FIELD, STORAGE, HOME, WORKSHOP, MILL, WATER, ROAD, PRIVATE, UNKNOWN }
    public record Finding(UUID id, UUID town, long version, Use use, BlockPos low, BlockPos high,
                          Set<BlockPos> traces, boolean reviewed) {
        public Finding {
            traces=Set.copyOf(traces);
            if (version<1 || traces.isEmpty() || !low.equals(min(low,high)) || !high.equals(max(low,high))
                    || volume(low,high)>MAX_VOLUME || traces.stream().anyMatch(p -> !contains(low,high,p)))
                throw new IllegalArgumentException("Недопустимый контур объекта");
        }
        public String describe() {
            return id+" v"+version+" · "+use+" · "+low.toShortString()+" — "+high.toShortString()
                    +" · "+(reviewed?"разметка уточнена":"нужна сверка");
        }
    }
    private static final int MAX_VOLUME=65536, MAX_FINDINGS=8192, MAX_CELLS=262144;
    private final Map<UUID,Finding> findings=new LinkedHashMap<>();
    private final Map<Long,Finding> occupied=new HashMap<>();

    public static LandSurvey get(ServerLevel level) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Нужен серверный поток");
        return get(level,"frontier_land_survey",LandSurvey::new,(tag,lookup)->load(tag));
    }
    public Finding at(BlockPos p) {
        mutable();
        return occupied.get(p.asLong());
    }
    public List<Finding> list(UUID town) {
        mutable();
        return findings.values().stream().filter(f->f.town.equals(town)).toList();
    }
    private static BlockPos min(BlockPos a,BlockPos b) {
        return new BlockPos(Math.min(a.getX(),b.getX()),Math.min(a.getY(),b.getY()),Math.min(a.getZ(),b.getZ()));
    }
    private static BlockPos max(BlockPos a,BlockPos b) {
        return new BlockPos(Math.max(a.getX(),b.getX()),Math.max(a.getY(),b.getY()),Math.max(a.getZ(),b.getZ()));
    }
    private static boolean contains(BlockPos a,BlockPos b,BlockPos p) {
        return p.getX()>=a.getX() && p.getX()<=b.getX() && p.getY()>=a.getY() && p.getY()<=b.getY()
                && p.getZ()>=a.getZ() && p.getZ()<=b.getZ();
    }
    private static long volume(BlockPos a,BlockPos b) {
        long w=1L+b.getX()-a.getX(),h=1L+b.getY()-a.getY(),d=1L+b.getZ()-a.getZ();
        return w>MAX_VOLUME || h>MAX_VOLUME || d>MAX_VOLUME ? Long.MAX_VALUE : w*h*d;
    }
    static Use hint(BlockState s) {
        if (s.isAir()) return null;
        if (s.is(Blocks.FARMLAND) || FieldGround.kind(s,"farmland")) return Use.FIELD;
        if (s.getBlock() instanceof ChestBlock || s.getBlock() instanceof BarrelBlock) return Use.STORAGE;
        if (s.getBlock() instanceof BedBlock) return Use.HOME;
        if (FieldGround.kind(s,"rock/aqueduct")) return Use.WATER;
        var id=BuiltInRegistries.BLOCK.getKey(s.getBlock());
        var device=StorageCatalog.find(id.toString());
        if (device!=null) return switch(device) {
            case LINK, CONTROLLER, EXTENSION, ITEM_PORT, FLUID_PORT, TICKER, TAP, GAS_CORE -> Use.WORKSHOP;
            case BAG, PERSONAL, ENDER -> Use.PRIVATE;
            default -> Use.STORAGE;
        };
        if (id.getNamespace().equals("create")) return id.getPath().contains("water_wheel") ? Use.MILL : Use.WORKSHOP;
        if (id.getNamespace().equals("frontier") || FieldGround.kind(s,"crop")) return null;
        return s.hasBlockEntity() ? Use.UNKNOWN : null;
    }
    private static void authorize(Context c) {
        var a=c.actor();
        if (!a.getUUID().equals(c.town().owner()) || !a.isAlive() || !a.mayBuild()
                || SettlementService.context(a,BlockPos.of(c.town().core()),true).town()!=c.town())
            throw new IllegalArgumentException("Требуется владелец поселения");
    }
    private static void checkArea(Context c,BlockPos low,BlockPos high,boolean initial) {
        var l=c.level();
        if (volume(low,high)>MAX_VOLUME || !l.isInWorldBounds(low) || !l.isInWorldBounds(high)
                || !l.getWorldBorder().isWithinBounds(low) || !l.getWorldBorder().isWithinBounds(high)
                || !l.hasChunksAt(low,high)) throw new IllegalArgumentException("Выберите до 65536 загруженных клеток");
        var land=Territory.get(l);
        var chunks=new ArrayList<BlockPos>();
        for (int x=low.getX();x<=high.getX();x++) for (int z=low.getZ();z<=high.getZ();z++) {
            var p=new BlockPos(x,low.getY(),z);
            if ((!initial && !land.inside(c.town().id(),p)) || !l.mayInteract(c.actor(),p))
                throw new IllegalArgumentException("За границей или нет прав · "+p.toShortString());
            if ((x==low.getX() || (x&15)==0) && (z==low.getZ() || (z&15)==0)) chunks.add(p);
        }
        if (!CourierAccess.permitted(l,c.actor(),chunks.toArray(BlockPos[]::new)))
            throw new IllegalArgumentException("Проверьте приваты на всей площади обследования");
    }
    private static Iterable<BlockPos> protectedCells(Finding f) {
        return f.reviewed?BlockPos.betweenClosed(f.low,f.high):f.traces;
    }

    static boolean covered(Finding f, UUID town, Use use, Set<BlockPos> cells) {
        if (!f.town.equals(town) || f.use!=use) return false;
        for (var p:protectedCells(f)) if (!cells.contains(p)) return false;
        return true;
    }

    // Both indexes remain intact throughout validation. Remove only annotations which
    // were fully replaced by a title with the same purpose, inside this server-thread call.
    UUID handover(LandReview review,Territory land) {
        mutable();
        var matches=new LinkedHashSet<Finding>();
        for (var entry:review.parts().entrySet()) {
            var cells=entry.getValue();
            var use=Use.valueOf(entry.getKey().name());
            for (var p:cells) {
                var f=at(p);
                if (f!=null && matches.add(f) && !covered(f,review.town(),use,cells))
                    throw new IllegalArgumentException("Сначала уточните границы и назначение · "+f.describe());
            }
        }
        UUID id=land.reconcile(review);
        for (var f:matches) {
            for (var p:protectedCells(f)) occupied.remove(p.asLong());
            findings.remove(f.id);
        }
        if (!matches.isEmpty()) changed();
        return id;
    }
    UUID handoverYard(YardLand.Permit permit,Territory land) {
        mutable();
        permit.found.forEach((p,f)->{
            if (at(p)!=f || !YardLand.automatic(f,permit.town,p))
                throw new IllegalArgumentException("Изменилась находка · "+p.toShortString());
        });
        UUID id=land.registerYard(permit);
        // All selected annotations were automatic, one exact chest per finding.
        permit.found.forEach((p,f)->{
            occupied.remove(p.asLong());
            findings.remove(f.id);
        });
        if (!permit.found.isEmpty()) changed();
        return id;
    }

    private void index(Finding f,Finding previous) {
        if (previous==null && (findings.size()>=MAX_FINDINGS || findings.containsKey(f.id)))
            throw new IllegalArgumentException("Карта заполнена или объект уже есть");
        int count=occupied.size();
        if (previous!=null) for (var p:protectedCells(previous)) count--;
        for (var p:protectedCells(f)) {
            var old=occupied.get(p.asLong());
            if (++count>MAX_CELLS || old!=null && old!=previous)
                throw new IllegalArgumentException("Пересечение или превышен лимит карты · "+p.toShortString());
        }
        if (previous!=null) for (var p:protectedCells(previous)) occupied.remove(p.asLong());
        for (var p:protectedCells(f)) occupied.put(p.asLong(),f);
        findings.put(f.id,f);
    }
    // Stage all findings before changing either the first boundary or the live index.
    public static List<Finding> scan(Context c,BlockPos a,BlockPos b,boolean initial) {
        return survey(c,a,b,initial,null,false);
    }
    static List<Finding> preview(Context c,BlockPos a,BlockPos b) {
        return survey(c,a,b,true,null,true);
    }

    /** Validate and stage the complete set before committing the funded expedition's reservation. */
    static List<Finding> scanExpansion(Context c,BlockPos low,BlockPos high,Runnable commit) {
        return survey(c,low,high,false,Objects.requireNonNull(commit),false);
    }

    private static List<Finding> survey(Context c,BlockPos a,BlockPos b,boolean initial,Runnable expansion,boolean preview) {
        if (initial) LandFoundation.validate(c);
        else authorize(c);
        var l=c.level();
        var data=get(l);
        data.mutable();
        var town=c.town().id();
        var land=Territory.get(l);
        var lo=min(a,b); var hi=max(a,b);
        checkArea(c,lo,hi,initial || expansion!=null);
        if (expansion!=null && !land.bounded(town))
            throw new IllegalArgumentException("Сначала утвердите первую границу");
        if (initial && (land.bounded(town) || !contains(lo,hi,BlockPos.of(c.town().core()))))
            throw new IllegalArgumentException("В первую разметку должна входить книга фактории");
        var post=initial?LandFoundation.checkPost(c,lo,hi):null;
        Map<BlockPos,Use> hints=new LinkedHashMap<>();
        for (var p:BlockPos.betweenClosed(lo,hi)) {
            if (data.at(p)!=null || land.at(p)!=null || c.roster().claimed(p.asLong())) continue;
            var hint=hint(l.getBlockState(p));
            if (hint!=null) hints.put(p.immutable(),hint);
        }
        var batch=group(town,hints);
        if (batch.size()+data.findings.size()>MAX_FINDINGS
                || data.occupied.size()+batch.stream().mapToInt(f->f.traces.size()).sum()>MAX_CELLS)
            throw new IllegalStateException("Слишком много объектов для сверки");
        if (preview) {
            land.previewFirst(town,lo,hi);
            return List.copyOf(batch);
        }
        if (initial) {
            land.previewFirst(town,lo,hi);
            c.roster().establish(c.town());
            land.found(town,lo,hi,post);
        }
        if (expansion!=null) expansion.run();
        for (var f:batch) data.index(f,null);
        if (!batch.isEmpty()) data.changed();
        return List.copyOf(batch);
    }

    private static List<Finding> group(UUID town,Map<BlockPos,Use> hints) {
        var batch=new ArrayList<Finding>();
        var pending=new ArrayDeque<BlockPos>();
        for (var start:new ArrayList<>(hints.keySet())) {
            var use=hints.remove(start);
            if (use==null) continue;
            var traces=new LinkedHashSet<BlockPos>();
            var low=start; var high=start;
            pending.add(start);
            while (!pending.isEmpty()) {
                var p=pending.remove();
                traces.add(p);
                low=min(low,p); high=max(high,p);
                for (var d:Direction.values()) {
                    var q=p.relative(d);
                    if (hints.remove(q,use)) pending.add(q);
                }
            }
            batch.add(new Finding(UUID.randomUUID(),town,1,use,low,high,traces,false));
        }
        return batch;
    }

    /** Keep the edited ID on the selected part. Unselected traces remain protected for review. */
    public static Finding revise(Context c,UUID id,long version,BlockPos a,BlockPos b,Use use) {
        authorize(c);
        var data=get(c.level());
        data.mutable();
        var f=data.findings.get(id);
        if (f==null || !f.town.equals(c.town().id()) || f.version!=version)
            throw new IllegalArgumentException("Объект изменился или недоступен");
        var low=min(a,b); var high=max(a,b);
        checkArea(c,f.low,f.high,false);
        checkArea(c,low,high,false);
        var chosen=new LinkedHashSet<BlockPos>();
        var rest=new LinkedHashMap<BlockPos,Use>();
        for (var p:f.traces) {
            if (contains(low,high,p)) chosen.add(p);
            else rest.put(p,f.reviewed ? Use.UNKNOWN : f.use);
        }
        if (chosen.isEmpty()) throw new IllegalArgumentException("Оставьте в контуре хотя бы одну найденную клетку");
        var next=new Finding(id,f.town,Math.addExact(version,1),Objects.requireNonNull(use),low,high,chosen,true);
        var land=Territory.get(c.level());
        // A rescan skips an entire reviewed footprint. A chest or workshop inside the added
        // volume may not have been present in the original traces. Check the excluded cells
        // while the old contour still protects them, before replacing either index.
        if (f.reviewed) for (var p:protectedCells(f)) {
            if (contains(low,high,p) || rest.containsKey(p) || land.at(p)!=null || c.roster().claimed(p.asLong())) continue;
            if (!c.level().mayInteract(c.actor(),p))
                throw new IllegalArgumentException("Нет доступа к прежнему контуру · "+p.toShortString());
            var detected=hint(c.level().getBlockState(p));
            if (detected!=null) rest.put(p.immutable(),detected);
        }
        for (var p:protectedCells(next))
            if (land.at(p)!=null || c.roster().claimed(p.asLong()) || !c.level().mayInteract(c.actor(),p))
                throw new IllegalArgumentException("Уже занято или нет доступа · "+p.toShortString());
        var fragments=stageSplit(data.findings.size(),data.occupied.size(),f,next,rest);
        data.index(next,f);
        for (var part:fragments) data.index(part,null);
        data.changed();
        return next;
    }

    static List<Finding> stageSplit(int findingCount,int occupiedCount,Finding f,Finding next,Map<BlockPos,Use> rest) {
        // group consumes its work map. Every excluded trace counts, even when several form one finding.
        int remainingCells=rest.size();
        var fragments=group(f.town,rest);
        // All fragment cells belonged to f and are disjoint from next. Check capacity before changing f.
        long oldSize=f.reviewed?volume(f.low,f.high):f.traces.size();
        if (findingCount+fragments.size()>MAX_FINDINGS
                || occupiedCount-oldSize+volume(next.low,next.high)+remainingCells>MAX_CELLS)
            throw new IllegalArgumentException("Недостаточно места для разделения объектов");
        return fragments;
    }

    @Override CompoundTag encode(CompoundTag root) {
        var list=new ListTag();
        for (var f:findings.values()) {
            var t=new CompoundTag();
            t.putUUID("Id",f.id); t.putUUID("Town",f.town); t.putLong("Revision",f.version);
            t.putLong("Low",f.low.asLong()); t.putLong("High",f.high.asLong());
            t.putBoolean("Reviewed",f.reviewed); t.putString("Use",f.use.name());
            t.putLongArray("Traces",f.traces.stream().mapToLong(BlockPos::asLong).toArray());
            list.add(t);
        }
        root.put("Findings",list);
        return root;
    }
    static LandSurvey load(CompoundTag root) {
        var data=new LandSurvey();
        try {
            header(root);
            for (var row:rows(root,"Findings",MAX_FINDINGS)) {
                var t=(CompoundTag)row;
                if (!t.contains("Reviewed",Tag.TAG_BYTE) || !t.contains("Traces",Tag.TAG_LONG_ARRAY))
                    throw new IllegalArgumentException("Повреждён контур");
                var traces=t.getLongArray("Traces");
                var cells=new LinkedHashSet<BlockPos>();
                for (long p:traces) if (!cells.add(BlockPos.of(p))) throw new IllegalArgumentException("Повтор клетки");
                data.index(new Finding(t.getUUID("Id"),t.getUUID("Town"),number(t,"Revision"),Use.valueOf(t.getString("Use")),
                        BlockPos.of(number(t,"Low")),BlockPos.of(number(t,"High")),cells,t.getBoolean("Reviewed")),null);
            }
        } catch (RuntimeException bad) { data.quarantine(root,bad); }
        return data;
    }
}
