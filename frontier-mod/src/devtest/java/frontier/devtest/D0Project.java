package frontier.devtest;

import com.google.gson.Gson;
import frontier.materials.Materials;
import frontier.materials.Materials.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class D0Project {
    record Symbol(String id,Map<String,String> state) {}
    record Palette(Map<String,Symbol> blocks) {}
    record Contact(int[] feet, int[] target, String side) {}
    record Drawing(String[][] layers, Map<String,Contact> work, Map<String,int[]> doors) {}
    static <T> T read(String file, Class<T> type) {
        try (var in = new InputStreamReader(Objects.requireNonNull(D0Project.class.getResourceAsStream(file),file),
                StandardCharsets.UTF_8)) {
            return new Gson().fromJson(in,type);
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    static Drawing drawing(String stage) { return read("/d0/"+stage+".json",Drawing.class); }
    static Pos rotate(int x,int y,int z,int turns) {
        int dz = -z;
        for (int i=0;i<turns;i++) { int dx = x; x = -dz; dz = dx; }
        return new Pos(x,y,dz);
    }
    static State rotate(State state,int turns) {
        var props = new TreeMap<>(state.properties());
        var compass = List.of("north","east","south","west");
        props.computeIfPresent("facing",(k,v) -> compass.get((compass.indexOf(v)+turns)%4));
        if (turns%2!=0) props.computeIfPresent("axis",(k,v) -> v.equals("x")?"z":v.equals("z")?"x":v);
        return new State(state.id(),props,null);
    }
    static List<Cell> cells(Materials matrix,String stage,int turns) {
        var palette = read("/d0/palette.json",Palette.class).blocks;
        var layers = drawing(stage).layers;
        var cells = new ArrayList<Cell>();
        for (int y=0;y<layers.length;y++) for (int z=0;z<layers[y].length;z++) {
            String row = layers[y][z];
            for (int x=0;x<row.length();x++) {
                String key = row.substring(x,x+1);
                if (".~+?_".contains(key)) continue;
                var symbol = Objects.requireNonNull(palette.get(key),key);
                var state = rotate(new State(symbol.id,symbol.state,null),turns);
                var group = matrix.group(state.id());
                String role = switch (group.shape()) {
                    case "planks" -> y==0?"floor":y>=4?"roof":"wall";
                    case "masonry" -> y==0?"foundation":"wall";
                    case "chest" -> x==3 && z==1?"cash":"storage";
                    default -> group.roles().getFirst();
                };
                String slot = role+"/"+state.id();
                cells.add(new Cell(rotate(x,y,z,turns),role,slot,state));
            }
        }
        return cells;
    }
}
