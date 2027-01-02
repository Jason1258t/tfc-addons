package frontier;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** Face-connected components are indivisible. No search past the first missing chunk or oversize group. */
record MilkVatLayout(Set<BlockPos> sections,int capacity) {
    enum Part { TAP, SECTION, OTHER, UNLOADED }
    static final MilkVatLayout NONE=new MilkVatLayout(Set.of(),0);
    static final int MAX=45, UNIT=5000;

    // Aim one pixel inside the near face. From the adjacent cell a ray to the centre
    // can enter the upper section before it reaches the tap below it.
    static Vec3 tapAim(BlockPos tap,Vec3 eye) {
        var centre=Vec3.atCenterOf(tap);
        double x=eye.x-centre.x,z=eye.z-centre.z;
        double scale=(7.0/16)/Math.max(0.5,Math.max(Math.abs(x),Math.abs(z)));
        return centre.add(x*scale,0,z*scale);
    }

    static MilkVatLayout scan(BlockPos tap,Function<BlockPos,Part> read) {
        if (read.apply(tap)!=Part.TAP) return NONE;
        var seen=new HashSet<BlockPos>();
        var parts=new HashSet<BlockPos>();
        var todo=new ArrayDeque<BlockPos>();
        parts.add(tap.immutable());
        seen.add(tap);
        todo.add(tap);
        int x0=tap.getX(), x1=x0, z0=tap.getZ(), z1=z0, top=tap.getY();
        while (!todo.isEmpty()) {
            var p=todo.removeFirst();
            for (var dir:Direction.values()) {
                var q=p.relative(dir);
                if (!seen.add(q)) continue;
                var kind=read.apply(q);
                if (kind==Part.OTHER) continue;
                if (kind!=Part.SECTION || parts.size()>=MAX || q.getY()<tap.getY()) return NONE;
                x0=Math.min(x0,q.getX());
                x1=Math.max(x1,q.getX());
                z0=Math.min(z0,q.getZ());
                z1=Math.max(z1,q.getZ());
                top=Math.max(top,q.getY());
                if (x1-x0>2 || z1-z0>2 || top-tap.getY()>4) return NONE;
                parts.add(q);
                todo.add(q);
            }
        }
        int width=x1-x0+1, height=top-tap.getY()+1;
        if (width!=z1-z0+1 || parts.size()!=width*width*height
                || tap.getX()!=x0 && tap.getX()!=x1 || tap.getZ()!=z0 && tap.getZ()!=z1
                || !(height==width+1 || width==3 && height==5)) return NONE;
        return new MilkVatLayout(Set.copyOf(parts),parts.size()*UNIT);
    }
}
