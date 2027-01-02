package frontier;

import com.google.gson.Gson;
import frontier.materials.BlockPalette;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

/** Frozen project B, only the addition. All game-dependent states share the shop's matrix and tag lifetime. */
record YardPlan(List<TradePost.Cell> cells,List<Contact> work) {
    record Contact(int[] feet,int[] target,String side,String key,String label) {}
    record Drawing(int revision,String[][] layers,Map<String,TradePost.Symbol> blocks,Map<String,Contact> work) {}
    static final int SIZE=15, HEIGHT=7, ADDITIONS=398;
    private static final Map<ServerLevel,Map<Direction,YardPlan>> CACHE=new WeakHashMap<>();

    static synchronized void invalidate() { CACHE.clear(); }

    static Drawing read() {
        try (var reader=new InputStreamReader(Objects.requireNonNull(YardPlan.class.getResourceAsStream(
                "/data/frontier/construction/yard.json")),StandardCharsets.UTF_8)) {
            var drawing=new Gson().fromJson(reader,Drawing.class);
            if (drawing.revision!=TradePost.REVISION || drawing.layers.length!=HEIGHT || drawing.work.size()!=13)
                throw new IllegalArgumentException("Неверная редакция двора");
            return drawing;
        } catch (IOException e) {
            throw new IllegalStateException("Нет плана двора",e);
        }
    }

    static String role(String key,int y) {
        return switch (key) {
            case "o","s","b" -> y==0?"floor":y>=4?"roof":"wall";
            case "x","y" -> "frame";
            case "^","V" -> "roof";
            case "C" -> "storage";
            case "c","g" -> y==0?"foundation":"wall";
            case "v" -> "window";
            case "t","w" -> "trim";
            default -> throw new IllegalArgumentException("Неизвестный материал двора "+key);
        };
    }

    static synchronized YardPlan get(ServerLevel level,Direction front) {
        var cache=CACHE.computeIfAbsent(level,l->new EnumMap<>(Direction.class));
        if (cache.containsKey(front)) return cache.get(front);
        var drawing=read();
        var matrix=BlockPalette.load(level);
        var rotation=TradePost.rotation(front);
        var variants=new HashMap<String,Set<BlockState>>();
        var cells=new ArrayList<TradePost.Cell>();
        for (int y=0;y<HEIGHT;y++) for (int z=0;z<SIZE;z++) for (int x=0;x<SIZE;x++) {
            var key=drawing.layers[y][z].substring(x,x+1);
            if ("_.+?~".contains(key)) continue;
            if (x<7 && z<7) throw new IllegalArgumentException("Пристройка затрагивает пост I");
            String role=role(key,y);
            var variantsForCell=variants.computeIfAbsent(key+role,k->
                    TradePost.allowed(matrix,drawing.blocks.get(key),role,rotation));
            cells.add(new TradePost.Cell(x,y,z,key,variantsForCell));
        }
        if (cells.size()!=ADDITIONS) throw new IllegalArgumentException("Неполная схема двора");
        var plan=new YardPlan(List.copyOf(cells),List.copyOf(drawing.work.values()));
        cache.put(front,plan);
        return plan;
    }
}
