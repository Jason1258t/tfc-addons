package frontier.devtest;

import com.google.gson.Gson;
import frontier.materials.Materials;
import frontier.materials.Materials.*;
import java.nio.file.*;
import java.util.*;

/** Standalone planning adapter. Effective registry checks belong to BlockPalette on a running server. */
public final class Resolve {
    record Request(String stage, int degrees, Rules rules, Map<String,Integer> stock, List<Existing> built, Map<String,List<Pos>> sections) {}
    record Existing(Pos pos, State state) {}
    public static void main(String[] args) throws Exception {
        var gson = new Gson();
        Request request = gson.fromJson(Files.readString(Path.of(args[0])), Request.class);
        if (!Set.of("I","II","III").contains(request.stage) || !Set.of(0,90,180,270).contains(request.degrees))
            throw new IllegalArgumentException("Проверьте ступень и угол");
        var matrix = new Materials(List.of(D0Project.read("/data/frontier/materials/matrix.json",Group[].class)),
                (tag,id) -> !id.startsWith("copycats:"));
        var built = new HashMap<Pos,State>();
        for (var entry : request.built)
            if (built.put(entry.pos,entry.state)!=null) throw new IllegalArgumentException("Повтор " + entry.pos);
        var cells = D0Project.cells(matrix,request.stage,request.degrees/90);
        // Optional per-position slots use rotated offsets, just like built and the printed plan.
        var assigned = new HashMap<Pos,String>();
        if (request.sections != null) request.sections.forEach((slot,points) -> {
            for (var point : points) if (assigned.put(point,slot)!=null)
                throw new IllegalArgumentException("Пересечение участков " + point);
        });
        var covered = new HashSet<Pos>();
        cells.replaceAll(c -> {
            covered.add(c.pos());
            return new Cell(c.pos(),c.role(),assigned.getOrDefault(c.pos(),c.slot()),c.source());
        });
        if (!covered.containsAll(assigned.keySet()) || !covered.containsAll(built.keySet()))
            throw new IllegalArgumentException("Вне обязательных позиций");
        if (request.stock.values().stream().anyMatch(n -> n<0))
            throw new IllegalArgumentException("Отрицательный запас");
        var plan = matrix.preview("B-1/"+request.stage+"/"+request.degrees,cells,request.rules,built,request.stock);
        System.out.println(gson.toJson(plan));
    }
}
