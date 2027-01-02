package frontier.devtest;

import frontier.FactoriaCoreBlockEntity;
import frontier.materials.*;
import frontier.materials.Materials.*;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import tfc.stand.scene.Scene;
import static frontier.materials.BlockPalette.*;

/** Separate reference geometry fixture. Never used to place the cannon's build. */
final class D0Site {
    final int turn;
    final BlockPos anchor;
    final Scene scene;
    final Materials matrix;
    final ServerLevel level;
    final Map<Pos,BlockState> prior = new TreeMap<>();
    List<Cell> cells = List.of();
    String stage;
    D0Site(Scene scene, Scene.Ctx c,int turn,BlockPos anchor) {
        this.scene=scene;
        this.turn=turn;
        this.anchor=anchor;
        this.level=c.level();
        matrix=load(level);
        var far = p(24,0,20);
        for (var base : BlockPos.betweenClosed(anchor.below(),far.below())) {
            if (!level.isEmptyBlock(base)) throw new IllegalStateException("Нет свободной опоры "+base);
            c.set(base.immutable(),Blocks.SMOOTH_STONE.defaultBlockState());
        }
        note("anchor="+anchor);
    }
    BlockPos p(int x,int y,int z) { return at(anchor,D0Project.rotate(x,y,z,turn)); }
    BlockPos p(int[] coords) { return p(coords[0],coords[1],coords[2]); }
    void note(String msg) { scene.note("D0 site "+turn+" "+stage+" "+msg); }

    void extend(String name) {
        stage=name;
        cells=D0Project.cells(matrix,name,turn);
        snapshot("before",false);
        int delta=0;
        for (Cell cell : cells) {
            var pos=at(anchor,cell.pos());
            if (prior.containsKey(cell.pos())) continue;
            if (!level.isEmptyBlock(pos)) throw new IllegalStateException("Занято "+pos);
            // Paired doors and wall ladders need the whole layer before any neighbour updates.
            level.setBlock(pos,state(cell.source()),Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            delta++;
        }
        for (Cell cell : cells) {
            var pos=at(anchor,cell.pos());
            var actual=level.getBlockState(pos);
            var next=Block.updateFromNeighbourShapes(actual,level,pos);
            Block.updateOrDestroy(actual,next,level,pos,Block.UPDATE_ALL);
            level.updateNeighborsAt(pos,level.getBlockState(pos).getBlock());
        }
        note("added="+delta+" tick="+level.getGameTime());
    }

    /** Complete coordinate snapshots as dictionary indices. Order = frozen B, y,z,x. */
    void snapshot(String kind,boolean commit) {
        var dict=new LinkedHashMap<String,Integer>();
        var seq=new StringBuilder();
        int removed=0,replaced=0,changed=0,diff=0,count=0;
        for (Cell cell : cells) {
            var pos=at(anchor,cell.pos());
            var actual=level.getBlockState(pos);
            var old=prior.get(cell.pos());
            String value=actual.toString();
            int id=dict.computeIfAbsent(value,k->dict.size());
            if (id>=64) throw new IllegalStateException("Словарь");
            seq.append("0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz-_".charAt(id));
            if (!actual.isAir()) count++;
            if (old!=null && old!=actual) {
                if (actual.isAir()) removed++;
                else if (old.getBlock()!=actual.getBlock()) replaced++;
                else changed++;
                note("old "+cell.pos()+" "+old+" -> "+actual);
            }
            if (commit && actual!=state(cell.source())) {
                note("diff "+cell.pos()+" "+state(cell.source())+" -> "+actual);
                diff++;
            }
            if (commit) prior.put(cell.pos(),actual);
        }
        note("snapshot "+kind+" "+seq);
        dict.forEach((v,k)->note("dict "+kind+" "+k+" "+v));
        note(kind+" tick="+level.getGameTime()+" occupied="+count+" removed="+removed+" replaced="+replaced
                +" changed="+changed+" diff="+diff);
        scene.check("D0 preserved "+turn+" "+stage+" "+kind,removed==0 && replaced==0);
        if (commit) {
            scene.check("D0 occupied "+turn+" "+stage,count==cells.size());
            var core=(FactoriaCoreBlockEntity)level.getBlockEntity(p(2,1,1));
            note("core formed="+core.isFormed()+" owner="+core.owner());
        }
    }

    boolean clear(BlockPos feet) {
        return level.noCollision(new AABB(feet.getX()+.2,feet.getY(),feet.getZ()+.2,
                feet.getX()+.8,feet.getY()+1.8,feet.getZ()+.8))
            && level.getBlockState(feet.below()).isFaceSturdy(level,feet.below(),Direction.UP);
    }
    void doors(boolean open) {
        for (var coords : D0Project.drawing(stage).doors().values()) {
            var pos=p(coords);
            var bs=level.getBlockState(pos);
            var door=(DoorBlock)bs.getBlock();
            door.setOpen(null,level,bs,pos,open);
            scene.check("D0 door "+turn+" "+stage+" "+pos+" "+open,
                    level.getBlockState(pos).getValue(DoorBlock.OPEN)==open &&
                    level.getBlockState(pos.above()).getValue(DoorBlock.OPEN)==open && (!open || clear(pos)));
        }
    }
    void inspect() {
        var drawing=D0Project.drawing(stage);
        for (var e : drawing.work().entrySet()) {
            var feet=p(e.getValue().feet());
            var target=p(e.getValue().target());
            Direction side=Direction.byName(e.getValue().side());
            for(int i=0;i<turn;i++) side=side.getClockWise();
            var bs=level.getBlockState(target);
            boolean valid=clear(feet) && target.relative(side).equals(feet) && !bs.isAir();
            if (bs.getBlock() instanceof ChestBlock chest) {
                var container=ChestBlock.getContainer(chest,bs,level,target,false);
                valid &= container!=null && level.getBlockEntity(target) instanceof ChestBlockEntity entity
                        && container.getContainerSize()==entity.getContainerSize() && container.isEmpty();
            }
            if (!valid) note("contact "+e.getKey()+" "+feet+" "+target+" "+bs);
            scene.check("D0 contact "+turn+" "+stage+" "+e.getKey(),valid);
        }
        doors(true);
        var reached=new HashSet<BlockPos>();
        var todo=new ArrayDeque<BlockPos>();
        todo.add(p(2,1,0));
        while (!todo.isEmpty()) {
            var node=todo.remove();
            if (!reached.add(node)) continue;
            for (var dir : Direction.Plane.HORIZONTAL) {
                var next=node.relative(dir);
                if (next.distManhattan(anchor)<50 && !reached.contains(next) && clear(next)) todo.add(next);
            }
        }
        for (var e : drawing.work().entrySet()) if (e.getValue().feet()[1]==1)
            scene.check("D0 path "+turn+" "+stage+" "+e.getKey(),reached.contains(p(e.getValue().feet())));
        doors(false);
        if (!stage.equals("I")) {
            passage(13,stage.equals("II")?14:16,8,7);
            passage(13,14,12,3);
            boolean floor=true;
            for (int x=7;x<=12;x++) for (int z=0;z<=6;z++) {
                var base=p(x,0,z);
                floor &= level.getBlockState(base).isFaceSturdy(level,base,Direction.UP);
            }
            scene.check("D0 floor42 "+turn+" "+stage,floor);
        }
        if (stage.equals("III")) {
            passage(18,20,8,4);
            for (int y=1;y<=5;y++) {
                var pos=p(11,y,5);
                var b=level.getBlockState(pos);
                scene.check("D0 ladder "+turn+" "+y,b.is(Blocks.LADDER) && b.canSurvive(level,pos));
            }
        }
    }
    void passage(int x1,int x2,int depth,int height) {
        int min=12;
        for (int x=x1;x<=x2;x++) for (int z=0;z<=depth;z++) {
            int y=1;
            while (y<=12 && level.getBlockState(p(x,y,z)).getCollisionShape(level,p(x,y,z)).isEmpty()) y++;
            min=Math.min(min,y-1);
        }
        note("passage x="+x1+".."+x2+" z=0.."+depth+" clear="+min);
        scene.check("D0 passage "+turn+" "+stage+" "+x1,min>=height);
    }
}
