package frontier;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import frontier.materials.Materials;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;

/** Compares the production delta to the unmodified D0 fixture, not to another generated yard. */
public final class YardChecks {
    private static int assertions;
    private static void check(boolean ok,String message) {
        assertions++;
        if (!ok) throw new AssertionError(message);
    }
    private static JsonObject d0(String name) throws IOException {
        return JsonParser.parseString(Files.readString(Path.of("src/devtest/resources/d0/"+name+".json"))).getAsJsonObject();
    }
    private static final Gson GSON=new Gson();
    private static void geometry(YardPlan.Drawing plan) throws IOException {
        var first=d0("I");
        var second=d0("II");
        var palette=d0("palette").getAsJsonObject("blocks");
        var local=d0("local").getAsJsonObject("sources");
        var matrix=new Materials(List.of(GSON.fromJson(Files.readString(
                Path.of("src/main/resources/data/frontier/materials/matrix.json")),Materials.Group[].class)),(tag,id)->true);
        var original=GSON.fromJson(first.get("layers"),String[][].class);
        var target=GSON.fromJson(second.get("layers"),String[][].class);
        var work=second.getAsJsonObject("work");
        first.getAsJsonObject("work").keySet().forEach(work::remove);
        check(GSON.toJsonTree(plan.work()).equals(work),"contact mismatch");
        int retained=0,added=0;
        for (int y=0;y<7;y++) for (int z=0;z<15;z++) for (int x=0;x<15;x++) {
            var key=plan.layers()[y][z].substring(x,x+1);
            var expected=target[y][z].substring(x,x+1);
            if (x<7 && z<7 && y<6) {
                check(key.equals("_") && original[y][z].substring(x,x+1).equals(expected),"shop changed");
                if (!".+".contains(expected)) retained++;
                continue;
            }
            check(key.equals(expected),"delta mismatch");
            if (".~+?_".contains(key)) continue;
            var symbol=plan.blocks().get(key);
            check(GSON.toJsonTree(symbol).equals(palette.get(key)),"wrong block state "+key);
            var group=matrix.group(symbol.id());
            check(group.roles().contains(YardPlan.role(key,y)),"wrong role "+key);
            if (local.has(symbol.id()))
                check(group.ids().contains(local.get(symbol.id()).getAsString()),"local variant");
            added++;
        }
        check(retained==170 && added==398,"geometry totals");
    }

    private static BlockPos rotated(int turn,int x,int y,int z) {
        int dx=x,dz=-z;
        for (int i=0;i<turn;i++) { int tmp=dx; dx=-dz; dz=tmp; }
        return new BlockPos(dx,y,dz);
    }
    private static void rotation(YardPlan.Drawing plan,String[][] full,int turn,Direction front) {
        var layout=new TradePost.Layout(BlockPos.ZERO,front);
        var additions=new HashSet<>(YardInspection.extension(layout));
        check(additions.size()==15*15*7-7*7*6+60*4,"protected volume");
        Set<BlockPos> clear=new HashSet<>();
        for (int x=0;x<15;x++) for (int z=0;z<15;z++) {
            boolean reserve=x>=7 && x<=12 && z<=6 || x>=13 && z<=8;
            for (int y=0;y<=10;y++) {
                var world=rotated(turn,x,y,z);
                check(layout.at(x,y,z).equals(world),"rotation "+turn);
                check(additions.contains(world)==(!(x<7 && z<7 && y<6) && (y<7 || reserve)),"envelope "+turn);
            }
            // The delta masks the entire shop. The walking surface includes its original rear apron.
            String feet=full[1][z].substring(x,x+1);
            String head=full[2][z].substring(x,x+1);
            if (".~+".contains(feet) && ".~+".contains(head)) clear.add(layout.at(x,1,z));
        }
        clear.remove(layout.at(5,1,7));
        var paths=YardInspection.reachable(layout,clear::contains);
        for (var c:plan.work().values()) {
            var f=c.feet();
            var point=layout.at(f[0],f[1],f[2]);
            check(paths.contains(point),"alternative route "+c.label());
            var target=c.target();
            var dest=layout.at(target[0],target[1],target[2]);
            var side=Direction.byName(c.side());
            for (int i=0;i<turn;i++) side=side.getClockWise();
            check(point.equals(dest.relative(side)),"rotated contact "+c.label());
        }
        for (int x=0;x<15;x++) clear.remove(layout.at(x,1,7));
        check(!YardInspection.reachable(layout,clear::contains).contains(layout.at(6,1,9)),"closed aisle");
        for (int x=-8;x<8;x++) for (int z=-8;z<8;z++) {
            var site=new TradePost.Layout(new BlockPos(x,64,z),front);
            var chunks=new HashSet<ChunkPos>();
            for (int i=0;i<15;i++) for (int k=0;k<15;k++) chunks.add(new ChunkPos(site.at(i,0,k)));
            check(YardInspection.missing(site,p->true).isEmpty(),"loaded chunks");
            for (var missing:chunks) {
                var delayed=YardInspection.missing(site,p->!missing.equals(new ChunkPos(p)));
                check(delayed.size()==1 && new ChunkPos(delayed.getFirst().pos()).equals(missing),"unloaded corner");
            }
        }
    }

    public static void main(String[] args) throws IOException {
        var plan=YardPlan.read();
        geometry(plan);
        var full=GSON.fromJson(d0("II").get("layers"),String[][].class);
        int turn=0;
        for (var front:List.of(Direction.SOUTH,Direction.WEST,Direction.NORTH,Direction.EAST))
            rotation(plan,full,turn++,front);
        System.out.println("FRONTIER D2 OFFLINE PASS assertions="+assertions+" turns=4 offsets=1024 keep=170 delta=398 work=13");
    }
}
