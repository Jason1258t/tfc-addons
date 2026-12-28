package frontier.devtest;

import frontier.Territory;
import frontier.WarehouseBuildInspection;
import frontier.WarehousePlan;
import frontier.materials.BlockPalette;
import frontier.materials.Materials;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

/** Geometry probe in the disposable stand only. Does not grant permits, place through player actions or accept work. */
public final class WarehouseInspectionProbe {
    private final ServerPlayer actor;
    private final ServerLevel level;
    private final BlockPos core,corner;
    private final Direction front;
    private final UUID booking;
    private final String wood;
    private final Map<BlockPos,BlockState> saved=new LinkedHashMap<>();

    private WarehouseInspectionProbe(ServerPlayer actor,BlockPos core,UUID booking,String wood) {
        this.actor=actor;this.level=actor.serverLevel();this.core=core;this.booking=booking;this.wood=wood;
        var entry=WarehousePlan.bookings(actor,core).stream().filter(b->b.id().equals(booking)).findFirst().orElseThrow();
        corner=entry.corner();front=entry.front();
    }
    private BlockPos at(int x,int y,int depth) {return WarehousePlan.at(corner,front,x,y,depth);}
    private static void require(boolean ok,String message) {
        if (!ok) throw new AssertionError("T12 inspection "+message);
    }
    private void set(BlockPos p,BlockState state) {
        require(saved.containsKey(p),"outside fixture "+p);
        level.setBlock(p,state,Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        require(level.getBlockState(p)==state,"fixture changed "+p);
    }
    private WarehouseBuildInspection.Report inspect() {
        return WarehouseBuildInspection.inspect(actor,core,booking,wood);
    }
    private void good(int logs,int planks,int chests) {
        var r=inspect();
        int left=logs+planks+chests;
        require(r.clear() && r.samples()==174 && r.installed()==39-left && r.logs()==logs && r.planks()==planks
                && r.chests()==chests && r.missing()==left && r.ready()==(left==0),"counts "+r);
    }
    private void denied(BlockPos p) {
        var r=inspect();
        require(!r.clear() && !r.ready() && r.conflicts().stream().anyMatch(x->x.pos().equals(p)),"missed "+p+" "+r);
    }
    private BlockState block(String family,Map<String,String> properties) {
        return BlockPalette.state(new Materials.State("tfc:wood/"+family+"/"+wood,properties,null));
    }
    private void chest(BlockPos p,BlockState expected) {
        var chest=(ChestBlockEntity)level.getBlockEntity(p);
        require(chest!=null && chest.isEmpty(),"fresh empty chest");
        chest.getPersistentData().putUUID("FrontierFarmOwner",new UUID(2,175));
        denied(p);
        require(chest.getPersistentData().hasUUID("FrontierFarmOwner"),"removed farm owner");
        chest.getPersistentData().remove("FrontierFarmOwner");
        chest.getPersistentData().putString("FrontierPrivate","fixture");
        denied(p);
        chest.getPersistentData().remove("FrontierPrivate");
        chest.setItem(0,new ItemStack(Items.PAPER,3));
        try {
            denied(p);
            require(chest.countItem(Items.PAPER)==3,"lost contents");
        } finally {chest.removeItemNoUpdate(0);}
        var old=chest.saveCustomOnly(level.registryAccess());
        var lock=old.copy();
        lock.putString("Lock","T12");
        chest.loadCustomOnly(lock,level.registryAccess());
        require(chest.saveCustomOnly(level.registryAccess()).contains("Lock"),"lock fixture");
        denied(p);
        chest.loadCustomOnly(old,level.registryAccess());
        good(0,0,0);
        set(p,expected.setValue(ChestBlock.FACING,front.getOpposite()));
        denied(p);
        set(p,expected.setValue(ChestBlock.TYPE,ChestType.LEFT));
        denied(p);
        set(p,expected);
        set(p.above(),Blocks.STONE.defaultBlockState());
        denied(p);
        set(p.above(),saved.get(p.above()));
        good(0,0,0);
    }
    private void assemble(boolean exercise) {
        var log=block("log",Map.of("axis","y","branch_direction","none"));
        var plank=block("planks",Map.of());
        var box=block("chest",Map.of("facing",front.getSerializedName(),"waterlogged","false","type","single"));
        for (int d:new int[]{0,4}) for (int x:new int[]{0,4}) set(at(x,0,d),log);
        good(8,25,2);
        if (exercise) {
            set(corner,block("log",Map.of("axis","x","branch_direction","none")));
            denied(corner);
            set(corner,log);
        }
        for (int d:new int[]{0,4}) for (int x:new int[]{0,4}) for (int y=1;y<=2;y++) set(at(x,y,d),log);
        for (int d=0;d<5;d++) for (int x=0;x<5;x++) set(at(x,3,d),plank);
        good(0,0,2);
        set(at(1,0,3),box);
        good(0,0,1);
        set(at(3,0,3),box);
        good(0,0,0);
        if (!exercise) return;
        chest(at(1,0,3),box);
        chest(at(3,0,3),box);
        for (var p:new BlockPos[]{at(2,-2,2),at(0,-1,0),at(2,-1,-2)}) {
            set(p,saved.get(p).is(Blocks.STONE_BRICKS)?Blocks.COBBLESTONE.defaultBlockState():Blocks.STONE_BRICKS.defaultBlockState());
            denied(p);
            set(p,saved.get(p));
        }
        for (var p:new BlockPos[]{at(2,0,-2),at(2,0,0),at(1,0,2),at(3,0,2)}) {
            set(p,Blocks.WATER.defaultBlockState());
            denied(p);
            set(p,saved.get(p));
            set(p.above(),Blocks.STONE.defaultBlockState());
            denied(p);
            set(p.above(),saved.get(p.above()));
        }
        set(at(2,3,2),Blocks.STONE.defaultBlockState());
        denied(at(2,3,2));
        set(at(2,3,2),plank);
        good(0,0,0);
    }

    /** Install a clean geometry fixture for the actual employee. Never used as evidence of manual placement. */
    static void build(ServerPlayer actor,BlockPos core,UUID booking,String wood) {
        var probe=new WarehouseInspectionProbe(actor,core,booking,wood);
        probe.good(12,25,2);
        for (var cell:WarehousePlan.layout(probe.corner,probe.front))
            probe.saved.put(cell.pos(),probe.level.getBlockState(cell.pos()));
        probe.assemble(false);
    }

    /** Requires a signed but completely unbuilt canopy in a fresh test world. */
    public static void check(ServerPlayer actor,BlockPos core,UUID booking,String wood) {
        var probe=new WarehouseInspectionProbe(actor,core,booking,wood);
        var land=Territory.get(probe.level);
        var before=land.save(new CompoundTag(),probe.level.registryAccess());
        probe.good(12,25,2);
        try {
            WarehouseBuildInspection.inspect(actor,core,booking,wood.equals("oak")?"maple":"oak");
            throw new AssertionError("T12 wrong species accepted");
        } catch (IllegalArgumentException expected) { /* signed species is fixed */ }
        for (var cell:WarehousePlan.layout(probe.corner,probe.front))
            probe.saved.put(cell.pos(),probe.level.getBlockState(cell.pos()));
        try {probe.assemble(true);}
        finally {
            probe.saved.forEach((p,state)->{
                if (probe.level.getBlockState(p)!=state) probe.set(p,state);
            });
        }
        probe.good(12,25,2);
        require(before.equals(land.save(new CompoundTag(),probe.level.registryAccess())),"ledger modified");
        System.out.println("FRONTIER T12 INSPECTION PASS front="+probe.front+" cells=174 partial=4,37,38 complete=39"
                +" chests=2 locks=blocked wet=blocked supports=blocked restored=true");
    }
}
