package frontier;

import com.google.gson.Gson;
import frontier.materials.BlockPalette;
import frontier.materials.Materials;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.TagsUpdatedEvent;

/** B revision 1. Only the original shop is required, even inside the yard or office. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class TradePost {
    private TradePost() {}
    public static final int REVISION = 1;
    public record Layout(BlockPos anchor, Direction front) {
        static Layout fromBook(BlockPos book, Direction front) {
            return new Layout(book.below().relative(front).relative(front.getClockWise(),2),front);
        }
        public BlockPos at(int x,int y,int z) {
            return anchor.relative(front.getCounterClockWise(),x).above(y).relative(front.getOpposite(),z);
        }
        public BlockPos customer() { return at(2,1,0); }
        public BlockPos clerk() { return at(2,1,2); }
        public BlockPos cash() { return at(3,1,1); }
        public BlockPos stock() { return at(1,1,4); }
        boolean loaded(ServerLevel level) {
            // Each horizontal span is seven blocks. All touched chunks contain a corner.
            return level.hasChunkAt(anchor) && level.hasChunkAt(at(6,0,0))
                    && level.hasChunkAt(at(0,0,6)) && level.hasChunkAt(at(6,0,6));
        }
    }

    record Result(Layout layout, BlockPos fault, boolean pending, List<String> palette) {
        boolean valid() { return !pending && fault==null; }
        Component message() {
            if (pending) return Component.translatable("frontier.post.pending");
            if (fault!=null) return Component.translatable("frontier.post.fault",fault.toShortString());
            return Component.translatable("frontier.post.active",layout.anchor.toShortString());
        }
    }

    record Symbol(String id,Map<String,String> state) {}
    private record Drawing(int revision,String[][] layers,Map<String,Symbol> blocks) {}
    record Cell(int x,int y,int z,String key,Set<BlockState> allowed) {}
    private static final Map<ServerLevel,Map<Direction,List<Cell>>> CACHE = new WeakHashMap<>();
    @SubscribeEvent public static synchronized void tags(TagsUpdatedEvent event) { CACHE.clear(); YardPlan.invalidate(); }

    // Same-module immutable geometry. Effective pack tags can narrow the audited D0 groups.
    private static synchronized List<Cell> cells(ServerLevel level, Direction front) {
        var cache=CACHE.computeIfAbsent(level,l->new EnumMap<>(Direction.class));
        if (cache.containsKey(front)) return cache.get(front);
        try (var reader=new InputStreamReader(Objects.requireNonNull(TradePost.class.getResourceAsStream(
                "/data/frontier/construction/post.json")),StandardCharsets.UTF_8)) {
            var drawing=new Gson().fromJson(reader,Drawing.class);
            var matrix=BlockPalette.load(level);
            var rotation=rotation(front);
            var variants=new HashMap<String,Set<BlockState>>();
            var result=new ArrayList<Cell>();
            for(int y=0;y<6;y++) for(int z=0;z<7;z++) for(int x=0;x<7;x++) {
                String key=drawing.layers[y][z].substring(x,x+1);
                if (".+".contains(key)) continue;
                String role=switch(key) {
                    case "o" -> y==0?"floor":y>=4?"roof":"wall";
                    case "x","y","z" -> "frame";
                    case "<",">" -> "roof";
                    case "N" -> "cash";
                    case "C" -> "storage";
                    case "D","d" -> "entrance";
                    case "K" -> "anchor";
                    case "c" -> "foundation";
                    default -> "trim";
                };
                var allowed=variants.computeIfAbsent(key+role,k->allowed(matrix,drawing.blocks.get(key),role,rotation));
                result.add(new Cell(x,y,z,key,allowed));
            }
            if (drawing.revision!=REVISION || result.size()!=170) throw new IllegalArgumentException("post revision");
            cache.put(front,List.copyOf(result));
        } catch (IOException | RuntimeException error) {
            org.slf4j.LoggerFactory.getLogger("frontier").error("Invalid trade post palette",error);
            cache.put(front,List.of());
        }
        return cache.get(front);
    }

    static Rotation rotation(Direction front) {
        return switch(front) {
            case SOUTH -> Rotation.NONE;
            case WEST -> Rotation.CLOCKWISE_90;
            case NORTH -> Rotation.CLOCKWISE_180;
            case EAST -> Rotation.COUNTERCLOCKWISE_90;
            default -> throw new IllegalArgumentException();
        };
    }

    static Set<BlockState> allowed(Materials matrix,Symbol symbol,String role,Rotation rotation) {
        var group=matrix.group(symbol.id);
        Set<BlockState> states=new HashSet<>();
        if (!group.roles().contains(role)) return states;
        var source=BlockPalette.state(new Materials.State(symbol.id,symbol.state,null));
        for (String id:group.ids()) {
            if (!BlockPalette.member(group.tag(),id)) continue;
            var state=BlockPalette.state(new Materials.State(id,symbol.state,null));
            if (BlockPalette.compatible(source,state)) states.add(state.rotate(rotation));
        }
        return states;
    }

    static boolean fixture(ServerLevel level,Layout plan,BlockPos pos) {
        for (var cell:cells(level,plan.front)) {
            if ((cell.key.equals("C") || cell.key.equals("N")) && plan.at(cell.x,cell.y,cell.z).equals(pos))
                return matches(level,pos,cell,level.getBlockState(pos));
        }
        return false;
    }

    static Result inspect(ServerLevel level, Layout layout) {
        var far=layout.at(6,5,6);
        if (!level.isInWorldBounds(layout.anchor.below()) || !level.isInWorldBounds(far)
                || !level.getWorldBorder().isWithinBounds(layout.anchor) || !level.getWorldBorder().isWithinBounds(far))
            return new Result(layout,layout.anchor,false,List.of());
        if (!layout.loaded(level)) return new Result(layout,null,true,List.of());
        var cells=cells(level,layout.front);
        if (cells.isEmpty()) return new Result(layout,layout.anchor,false,List.of());
        var palette=new ArrayList<String>(170);
        for (Cell cell:cells) {
            var pos=layout.at(cell.x,cell.y,cell.z);
            var actual=level.getBlockState(pos);
            if (!matches(level,pos,cell,actual)) return new Result(layout,pos,false,List.of());
            palette.add(BuiltInRegistries.BLOCK.getKey(actual.getBlock()).toString());
        }
        // The entire required two-high approach stays usable. Closed wooden doors
        // may be opened by the player. Never change their state during recognition.
        for(int[] p:PASSAGE) {
            var feet=layout.at(p[0],1,p[1]);
            boolean door=p[0]==5 && (p[1]==1 || p[1]==5);
            if (!clear(level,feet,door)) return new Result(layout,feet,false,List.of());
        }
        return new Result(layout,null,false,List.copyOf(palette));
    }

    private static final int[][] PASSAGE={
        {2,0},{3,0},{4,0},{5,0},{5,1},{5,2},{5,3},{5,4},{5,5},{5,6},
        {2,2},{3,2},{4,2},{2,3},{1,3}
    };
    static boolean clear(ServerLevel level,BlockPos feet,boolean door) {
        if (!level.getBlockState(feet.below()).isFaceSturdy(level,feet.below(),Direction.UP)) return false;
        for(var p:List.of(feet,feet.above())) {
            var state=level.getBlockState(p);
            if (!state.getFluidState().isEmpty()) return false;
            if (state.getBlock() instanceof DoorBlock) {
                if (!door) return false;
                state=state.setValue(DoorBlock.OPEN,true);
            }
            var body=new AABB(.19,0,.19,.81,1,.81);
            if (state.getCollisionShape(level,p).toAabbs().stream().anyMatch(body::intersects)) return false;
        }
        return true;
    }

    static boolean matches(ServerLevel level,BlockPos pos,Cell cell,BlockState actual) {
        if (actual.getBlock() instanceof DoorBlock)
            actual=actual.setValue(DoorBlock.OPEN,false).setValue(DoorBlock.POWERED,false);
        if (actual.is(Frontier.FACTORIA_CORE.get())) actual=actual.setValue(FactoriaCoreBlock.FORMED,false);
        if (!cell.allowed.contains(actual)) return false;
        return switch(cell.key) {
            case "K" -> actual.is(Frontier.FACTORIA_CORE.get()) && level.getBlockEntity(pos) instanceof FactoriaCoreBlockEntity;
            case "D" -> {
                var upper=level.getBlockState(pos.above());
                var lower=level.getBlockState(pos);
                yield upper.is(lower.getBlock()) && lower.getValue(DoorBlock.OPEN)==upper.getValue(DoorBlock.OPEN)
                    && lower.getValue(DoorBlock.POWERED)==upper.getValue(DoorBlock.POWERED)
                    && lower.canSurvive(level,pos);
            }
            case "C","N" -> actual.getBlock() instanceof ChestBlock chest
                    && level.getBlockEntity(pos) instanceof ChestBlockEntity entity
                    && ChestBlock.getContainer(chest,actual,level,pos,false)==entity;
            case "c" -> level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP);
            default -> true;
        };
    }
}
