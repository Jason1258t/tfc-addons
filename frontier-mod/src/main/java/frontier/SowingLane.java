package frontier;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** First cell is the centre soil at the hitch. Never give a live drill access to an unverified turn. */
record SowingLane(UUID order, UUID town, UUID owner, UUID farmer, UUID horse, UUID drill, BlockPos core,
                  BlockPos work, BlockPos first, Direction heading, int length, FieldCrop crop) {
    // Pre-barley orders and their existing fixtures always planted cabbage.
    SowingLane(UUID order, UUID town, UUID owner, UUID farmer, UUID horse, UUID drill, BlockPos core,
               BlockPos work, BlockPos first, Direction heading, int length) {
        this(order,town,owner,farmer,horse,drill,core,work,first,heading,length,FieldCrop.CABBAGE);
    }

    static boolean supports(FieldCrop crop) {
        return crop==FieldCrop.CABBAGE || crop==FieldCrop.BARLEY;
    }

    SowingLane {
        if (!supports(crop))
            throw new IllegalArgumentException("Положите семена капусты или ячменя в первую ячейку сеялки");
        if (heading==null || heading.getAxis()!=Direction.Axis.Z || length<2 || length>12
                || !inRange(first,work) || farmer.equals(horse)
                || farmer.equals(drill) || horse.equals(drill))
            throw new IllegalArgumentException("Нужна прямая полоса на север или юг длиной 2–12 блоков");
        core=core.immutable();
        work=work.immutable();
        first=first.immutable();
    }

    static boolean inRange(BlockPos first,BlockPos work) {
        return first.getY()+1==work.getY() && first.distManhattan(work)<=44;
    }
    static boolean headroom(Level level,BlockPos p) {
        return level.isInWorldBounds(p.above(3)) && level.isEmptyBlock(p.above(2)) && level.isEmptyBlock(p.above(3));
    }
    static void checkMargin(ServerLevel level,UUID town,BlockPos p) {
        var land=Territory.get(level);
        if (!land.inside(town,p)) throw new IllegalArgumentException("Выезд за границу · "+p.toShortString());
        for (int y=0;y<=3;y++) {
            var q=p.above(y);
            var parcel=land.at(q);
            if (parcel!=null && (parcel.kind()!=Territory.Kind.ROAD || parcel.state()!=Territory.State.ACTIVE)
                    || LandSurvey.get(level).at(q)!=null)
                throw new IllegalArgumentException("Проезд занят · "+q.toShortString());
        }
    }

    int total() { return length*3; }
    UUID field(ServerLevel level,boolean apply) {
        var beds=new java.util.ArrayList<BlockPos>(total());
        var land=Territory.get(level);
        for (int row=-3;row<=length+3;row++) for (int x=-2;x<=2;x++) {
            var p=soil(x,row);
            if (row>=0 && row<length && Math.abs(x)<2) beds.add(p);
            else checkMargin(level,town,p);
        }
        return land.field(town,owner,farmer,beds,null,apply);
    }
    UUID reservation() { return UUID.nameUUIDFromBytes(("frontier:sowing/"+order).getBytes(StandardCharsets.UTF_8)); }
    BlockPos soil(int x,int row) { return first.offset(x,0,row*heading.getStepZ()); }
    boolean covers(BlockPos p) {
        long row=((long)p.getZ()-first.getZ())*heading.getStepZ();
        return p.getY()==first.getY() && Math.abs((long)p.getX()-first.getX())<=2 && row>=-3 && row<=length+3;
    }
    boolean overlaps(SowingLane other) {
        if (farmer.equals(other.farmer) || horse.equals(other.horse) || drill.equals(other.drill)) return true;
        for (int row=-3;row<=length+3;row++)
            if (other.covers(soil(-2,row)) || other.covers(soil(2,row))) return true;
        return false;
    }

    boolean free(ServerLevel level) {
        var ledger=FieldLedger.get(level);
        return !Earthworks.blocks(level,farmer,this::covers) && !ledger.quarantined() && ledger.jobs.values().stream().noneMatch(j -> !j.plan.done()
                && (farmer.equals(j.plot.farmer()) || j.plan.beds.stream().anyMatch(b -> covers(b.plot.soil()))));
    }

    FieldAccess access(ServerPlayer actor) {
        if (actor==null || !owner.equals(actor.getUUID()) || !SowingJob.permitted(actor,farmer,first,heading,length))
            return null;
        var level=actor.serverLevel();
        if (!level.hasChunksAt(soil(-2,-3).offset(-4,-1,-4).north(heading==Direction.NORTH?length+6:0),
                soil(2,length+3).offset(4,3,4).south(heading==Direction.NORTH?length+6:0))) return null;
        var p=new FieldAccess.Plot(order,town,owner,farmer,core,work,first,false);
        // The entire rectangle fits in at most two chunks on each axis for most lanes; check every crossed chunk.
        for (int x : new int[]{-2,2})
            for (int row : new int[]{-3,6,length+3})
                if (FieldAccess.check(level,p.at(soil(x,Math.min(row,length+3))),actor)==null) return null;
        return FieldAccess.check(level,p,actor);
    }

    double forward(Entity entity) { return (entity.getZ()-first.getZ()-.5)*heading.getStepZ(); }
    boolean aligned(AbstractHorse h, Entity c) {
        double lead=forward(h)-forward(c);
        return Math.abs(h.getX()-first.getX()-.5)<.2 && Math.abs(c.getX()-first.getX()-.5)<.2
                && Math.abs(h.getY()-first.getY()-1)<.25 && Math.abs(c.getY()-first.getY()-1)<.25
                && forward(h)>=-.25 && forward(h)<=length+2.9 && forward(c)>=-2.7 && lead>1.3 && lead<2.7;
    }

    static FieldCrop loadedCrop(Entity drill) {
        if (drill instanceof Container inv && inv.getContainerSize()==9) {
            var seed=inv.getItem(0);
            for (var candidate:FieldCrop.values()) if (supports(candidate) && candidate.seed(seed)) return candidate;
        }
        return null;
    }

    int inventory(Entity c) {
        var id=BuiltInRegistries.ENTITY_TYPE.getKey(c.getType());
        if (!id.getNamespace().equals("tfcastikorcarts") || !id.getPath().startsWith("seed_drill/")
                || !(c instanceof Container inv) || inv.getContainerSize()!=9) return -1;
        for (int i=1;i<9;i++) if (!inv.getItem(i).isEmpty()) return -1;
        ItemStack seed=inv.getItem(0);
        if (seed.isEmpty()) return 0;
        return crop.seed(seed) && seed.getCount()<=seed.getMaxStackSize() ? seed.getCount() : -1;
    }

    // EntityData seeds are consumed by the installed drill. Rebind them to its real inventory after reload.
    static void sync(Entity c) throws ReflectiveOperationException {
        var update=c.getClass().getMethod("onContentsChanged",int.class);
        for (int i=0;i<9;i++) update.invoke(c,i);
    }

    record Survey(long mask, String problem) {}
    Survey survey(ServerPlayer actor) throws ReflectiveOperationException {
        var l=actor.serverLevel();
        var plantBlock=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:crop/"+crop.id)).orElseThrow();
        long mask=0;
        for (int row=-3;row<=length+3;row++) for (int x=-2;x<=2;x++) {
            var p=soil(x,row);
            var plant=p.above();
            if (!l.mayInteract(actor,p) || !l.mayInteract(actor,plant)) return new Survey(0,"ACCESS");
            if (!headroom(l,p))
                return new Survey(0,"OBSTACLE");
            var state=l.getBlockState(plant);
            if (Math.abs(x)==2 || row<0 || row>=length) {
                if (!state.isAir() || !l.getBlockState(p).isFaceSturdy(l,p,Direction.UP)
                        || plantBlock.defaultBlockState().canSurvive(l,plant)) return new Survey(0,"MARGIN");
                continue;
            }
            if (!state.isAir() && !state.is(plantBlock)) return new Survey(0,"OCCUPIED");
            if (state.is(plantBlock)) {
                if (l.getBlockEntity(plant)==null) return new Survey(0,"CROP");
                mask|=1L<<(row*3+x+1);
            }
            var weather=FieldCrop.measure(l,p);
            if (weather!=null && !Earthworks.allows(l,farmer,p,weather.hydration())) return new Survey(0,"HYDRATION");
            if (weather==null || !crop.suitable(l,p,weather)) return new Survey(0,"CLIMATE");
        }
        return new Survey(mask,null);
    }
}
