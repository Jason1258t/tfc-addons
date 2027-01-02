package frontier;

import frontier.TradePost.Layout;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import static frontier.YardPlan.*;

/** Read-only structural evidence. This does not create a town, claim land, attach a chest or award a tier. */
public final class YardInspection {
    private YardInspection() {}
    public record Defect(BlockPos pos,String message) {}
    public record Report(Layout layout,boolean pending,int matched,List<Defect> defects) {
        public Report { defects=List.copyOf(defects); }
        public boolean valid() { return !pending && matched==ADDITIONS && defects.isEmpty(); }
    }

    // Above the office paving and the two lanes belonging to II, reserve all the way to III's roof.
    static int top(int x,int z) {
        return x>=7 && x<=12 && z<=6 || x>=13 && z<=8 ? 10 : HEIGHT-1;
    }
    public static List<BlockPos> extension(Layout layout) {
        var result=new ArrayList<BlockPos>();
        for (int x=0;x<SIZE;x++) for (int z=0;z<SIZE;z++) {
            for (int y=x<7 && z<7?6:0;y<=top(x,z);y++) result.add(layout.at(x,y,z));
        }
        return List.copyOf(result);
    }

    // Only the known shop exit and its outside apron connect the yard. Allow alternative unobstructed paths.
    static Set<BlockPos> reachable(Layout layout,Predicate<BlockPos> clear) {
        var open=new HashSet<BlockPos>();
        for (int x=0;x<SIZE;x++) for (int z=0;z<SIZE;z++) {
            if (x<7 && z<6) continue;
            var p=layout.at(x,1,z);
            if (clear.test(p)) open.add(p);
        }
        var seen=new HashSet<BlockPos>();
        var next=new ArrayDeque<BlockPos>();
        var exit=layout.at(5,1,6);
        if (open.contains(exit)) next.add(exit);
        while (!next.isEmpty()) {
            var p=next.remove();
            if (!seen.add(p)) continue;
            for (var d:Direction.Plane.HORIZONTAL) {
                var q=p.relative(d);
                if (open.contains(q) && !seen.contains(q)) next.add(q);
            }
        }
        return seen;
    }

    // A 15-block span touches at most two chunks on each axis.
    static List<Defect> missing(Layout layout,Predicate<BlockPos> loaded) {
        var missing=new ArrayList<Defect>();
        var chunks=new HashSet<ChunkPos>();
        for (int x:List.of(0,14)) for (int z:List.of(0,14)) {
            var p=layout.at(x,0,z);
            if (chunks.add(new ChunkPos(p)) && !loaded.test(p))
                missing.add(new Defect(p,"Чанк не загружен"));
        }
        return missing;
    }

    private static Report error(Layout layout,BlockPos pos,String why) {
        return new Report(layout,false,0,List.of(new Defect(pos,why)));
    }

    public static Report inspect(ServerPlayer owner,BlockPos book) {
        var level=owner.serverLevel();
        if (!owner.isAlive() || owner.isSpectator() || owner.distanceToSqr(Vec3.atCenterOf(book))>64
                || !level.hasChunkAt(book) || !(level.getBlockEntity(book) instanceof FactoriaCoreBlockEntity core)
                || !owner.getUUID().equals(core.owner()))
            throw new IllegalArgumentException("Подойдите к собственной книге фактории на расстояние до восьми блоков");
        return structure(level,core);
    }

    static Report structure(ServerLevel level,FactoriaCoreBlockEntity core) {
        var book=core.getBlockPos();
        var layout=core.postLayout();
        if (layout==null) throw new IllegalArgumentException("Сначала завершите проверку поста I");
        // No world reads outside the book before verifying all four corners.
        for (int x:List.of(0,14)) for (int z:List.of(0,14)) {
            var p=layout.at(x,0,z);
            if (!level.isInWorldBounds(p.below()) || !level.isInWorldBounds(p.above(10))
                    || !level.getWorldBorder().isWithinBounds(p))
                return error(layout,p,"План выходит за границы мира");
        }
        var missing=missing(layout,level::hasChunkAt);
        if (!missing.isEmpty()) return new Report(layout,true,0,missing);
        var shop=TradePost.inspect(level,layout);
        if (!shop.valid()) return error(layout,shop.fault()==null?book:shop.fault(),"Сначала восстановите пост I");
        if (!core.isActivePost() || !core.postPalette().equals(shop.palette()))
            return error(layout,book,"Дождитесь повторной проверки поста I");
        YardPlan plan;
        try {
            plan=YardPlan.get(level,layout.front());
        } catch (RuntimeException invalid) {
            org.slf4j.LoggerFactory.getLogger("frontier").error("Invalid yard blueprint or palette",invalid);
            return error(layout,book,"Проверьте схему двора и матрицу материалов сервера");
        }
        return inspectYard(level,layout,plan);
    }

    private static Report inspectYard(ServerLevel level,Layout layout,YardPlan plan) {
        var defects=new ArrayList<Defect>();
        var structure=new ArrayList<Defect>();
        int matched=0;
        for (var cell:plan.cells()) {
            var p=layout.at(cell.x(),cell.y(),cell.z());
            var state=level.getBlockState(p);
            if (TradePost.matches(level,p,cell,state)) { matched++; continue; }
            if (cell.key().equals("C")) {
                defects.add(new Defect(p,"Нужен доступный одиночный сундук лицом к фасаду"));
            } else if (cell.key().equals("c") && cell.allowed().contains(state)) {
                structure.add(new Defect(p.below(),"Нужна опора под булыжником"));
            } else {
                String role=switch (YardPlan.role(cell.key(),cell.y())) {
                    case "roof" -> "кровлю и направление ската";
                    case "frame" -> "ось и материал балки";
                    case "foundation" -> cell.key().equals("g")?"каменную кладку":"булыжник";
                    case "window" -> "стекло";
                    case "trim" -> cell.key().equals("w")?"белую шерсть":"бирюзовую шерсть";
                    default -> "доски стены";
                };
                structure.add(new Defect(p,"Проверьте "+role+". Сейчас "+BuiltInRegistries.BLOCK.getKey(state.getBlock())));
            }
        }
        var route=reachable(layout,p->TradePost.clear(level,p,false));
        for (var contact:plan.work()) {
            var v=contact.feet();
            var feet=layout.at(v[0],v[1],v[2]);
            if (!route.contains(feet)) defects.add(new Defect(feet,contact.label()+" · нет прохода из лавки"));
        }
        var board=layout.at(2,2,10);
        if (!level.isEmptyBlock(board)) defects.add(new Defect(board,"Освободите место под доску заказов"));
        for (int x=7;x<SIZE;x++) for (int z=0;z<=8;z++) {
            if (top(x,z)!=10) continue;
            for (int y=1;y<=10;y++) {
                var pos=layout.at(x,y,z);
                if (!level.isEmptyBlock(pos)) defects.add(new Defect(pos,x<13
                        ?"Оставьте место для конторы":"Освободите въезд во двор"));
            }
        }
        defects.addAll(structure);
        return new Report(layout,false,matched,defects);
    }
}
