package frontier.materials;

import java.util.*;
import java.util.function.BiPredicate;

/** Pure planner. Coordinates and states are already rotated. No inventory or world writes. */
public final class Materials {
    public record Group(String family, String shape, List<String> roles, String tag, List<String> ids, List<String> fill) {}
    public record Pos(int x, int y, int z) implements Comparable<Pos> {
        public int compareTo(Pos b) {
            int c = Integer.compare(y,b.y);
            if (c == 0) c = Integer.compare(z,b.z);
            return c == 0 ? Integer.compare(x,b.x) : c;
        }
    }
    public record State(String id, Map<String,String> properties, String fill) {
        public State {
            properties = Collections.unmodifiableMap(new TreeMap<>(properties));
            Objects.requireNonNull(id);
        }
    }
    public record Cell(Pos pos, String role, String slot, State source) {}
    public record Rules(Map<String,String> slots, Map<String,String> sources, Map<String,String> preferred,
                        Set<String> mix) {
        public Rules {
            slots = Map.copyOf(slots);
            sources = Map.copyOf(sources);
            preferred = Map.copyOf(preferred);
            mix = Set.copyOf(mix);
        }
        public static final Rules AUTO = new Rules(Map.of(),Map.of(),Map.of(),Set.of());
    }
    public record Placement(Cell cell, State state, boolean keep) {}
    public record Plan(String revision, Rules rules, List<Placement> layout, Map<String,Integer> bill) {
        public Plan {
            layout = List.copyOf(layout);
            bill = Collections.unmodifiableMap(new TreeMap<>(bill));
        }
        public Map<String,Integer> shortage(Map<String,Integer> stock) {
            var need = new TreeMap<String,Integer>();
            bill.forEach((id,n) -> {
                int missing = n - stock.getOrDefault(id,0);
                if (missing > 0) need.put(id,missing);
            });
            return need;
        }
        public Plan confirm(Map<String,Integer> stock) {
            var missing = shortage(stock);
            if (!missing.isEmpty()) throw new IllegalStateException("Не хватает " + missing);
            return this;
        }
    }

    private final Map<String,Group> index = new TreeMap<>();
    private final BiPredicate<String,String> member;
    public Materials(List<Group> groups, BiPredicate<String,String> member) {
        this.member = member;
        for (var g : groups) for (String id : g.ids)
            if (index.put(id,g) != null) throw new IllegalArgumentException("Повтор " + id);
    }
    public Group group(String id) { return Objects.requireNonNull(index.get(id),id); }

    /** Palette candidates are the intersection of audited shapes and effective server tags. */
    private List<String> candidates(Cell c) {
        var g = group(c.source.id);
        var fill = c.source.fill;
        if (!g.roles.contains(c.role) || (fill == null ? !g.fill.isEmpty()
                : !g.fill.contains(fill) || !member.test(group(fill).tag,fill)))
            throw new IllegalArgumentException("Назначение или наполнение " + c);
        return g.ids.stream().filter(id -> member.test(g.tag,id)).sorted().toList();
    }

    private record Lot(String key, List<Cell> cells, List<String> options, String fixed,
                       String preference, Map<String,Integer> standing, boolean mixed) {
        int count() { return cells.stream().mapToInt(Materials::cost).sum(); }
        List<String> rank(Map<String,Integer> left) {
            if (!mixed && !standing.isEmpty()) {
                if (standing.size() != 1 || fixed != null && !standing.containsKey(fixed))
                    throw new IllegalArgumentException("Запрещено смешение на участке " + key);
                return List.copyOf(standing.keySet());
            }
            if (fixed != null) return List.of(fixed);
            return options.stream().sorted(Comparator.<String>comparingInt(id -> id.equals(preference) ? 0 : 1)
                .thenComparingInt(id -> -standing.getOrDefault(id,0))
                .thenComparingInt(id -> -left.getOrDefault(id,0)).thenComparing(id -> id)).toList();
        }
    }
    private static int cost(Cell c) {
        if ("upper".equals(c.source.properties.get("half"))) return 0;
        return "double".equals(c.source.properties.get("type")) ? 2 : 1;
    }

    public Plan preview(String revision, Collection<Cell> cells, Rules rules,
                        Map<Pos,State> built, Map<String,Integer> stock) {
        var positions = new TreeMap<Pos,Cell>();
        var lots = new TreeMap<String,Lot>();
        var result = new TreeMap<Pos,Placement>();
        var left = new TreeMap<>(stock);
        var slotSources = new TreeMap<String,String>();
        for (Cell c : cells) {
            if (positions.put(c.pos,c) != null) throw new IllegalArgumentException("Повтор " + c.pos);
            String source = c.source.id;
            if (!slotSources.computeIfAbsent(c.slot,k -> source).equals(source))
                throw new IllegalArgumentException("Разделите исходные материалы участка " + c.slot);
            var options = candidates(c);
            if (options.isEmpty()) throw new IllegalArgumentException("Недоступен " + c);
            String fixed = rules.slots.getOrDefault(c.slot,rules.sources.get(source));
            var lot = lots.computeIfAbsent(c.slot,k -> new Lot(k,new ArrayList<>(),options,fixed,
                    rules.preferred.get(k),new TreeMap<>(),rules.mix.contains(k)));
            State old = built.get(c.pos);
            if (old != null) {
                if (!options.contains(old.id) || !old.properties.equals(c.source.properties)
                        || !Objects.equals(old.fill,c.source.fill)) throw new IllegalArgumentException("Занято " + c.pos);
                lot.standing.merge(old.id,1,Integer::sum);
                result.put(c.pos,new Placement(c,old,true));
            } else {
                if (fixed != null && !options.contains(fixed))
                    throw new IllegalArgumentException("Недопустимая замена " + c.slot + " → " + fixed);
                lot.cells.add(c);
                if (c.source.fill != null) left.merge(c.source.fill,-1,Integer::sum);
            }
        }
        if (!slotSources.keySet().containsAll(rules.slots.keySet()) || !slotSources.keySet().containsAll(rules.mix)
                || !slotSources.values().containsAll(rules.sources.keySet()))
            throw new IllegalArgumentException("Неизвестный участок или исходный материал");
        for (var c : positions.values()) if (group(c.source.id).shape.equals("door")) {
            boolean upper = "upper".equals(c.source.properties.get("half"));
            var p = c.pos;
            Cell mate = positions.get(new Pos(p.x,p.y+(upper?-1:1),p.z));
            var props = new TreeMap<>(c.source.properties);
            props.put("half",upper?"lower":"upper");
            if (mate == null || !mate.slot.equals(c.slot) || !mate.source.properties.equals(props)
                    || built.containsKey(p) != built.containsKey(mate.pos)
                    || built.containsKey(p) && !built.get(p).id.equals(built.get(mate.pos).id))
                throw new IllegalArgumentException("Неполная дверь " + p);
        }
        var pending = lots.values().stream().filter(l -> !l.cells.isEmpty())
            .sorted(Comparator.<Lot>comparingInt(l -> l.fixed != null ? 0 : l.mixed ? 2 : 1)
                .thenComparing(Lot::key)).toList();
        for (var l : pending) {
            l.cells.sort(Comparator.comparing(Cell::pos));
            if (l.mixed && l.cells.stream().anyMatch(c -> cost(c) != 1))
                throw new IllegalArgumentException("Нельзя разделять составные блоки " + l.key);
        }
        var chosen = new HashMap<Pos,String>();
        // Backtrack whole lots first. Flexible single-item lots share identical or disjoint pools.
        if (!assign(pending,0,left,chosen,new int[]{100000},false))
            assign(pending,0,left,chosen,new int[]{100000},true);
        var bill = new TreeMap<String,Integer>();
        for (var l : pending) for (var c : l.cells) {
            String id = chosen.get(c.pos);
            var target = new State(id,c.source.properties,c.source.fill);
            result.put(c.pos,new Placement(c,target,false));
            if (cost(c)>0) bill.merge(id,cost(c),Integer::sum);
            if (target.fill != null) bill.merge(target.fill,1,Integer::sum);
        }
        return new Plan(revision,rules,List.copyOf(result.values()),bill);
    }

    private static boolean assign(List<Lot> lots, int i, Map<String,Integer> left,
                                  Map<Pos,String> chosen, int[] budget, boolean estimate) {
        if (i == lots.size()) return true;
        if (--budget[0] < 0 || i > 512) throw new IllegalArgumentException("Слишком много вариантов");
        var l = lots.get(i);
        var order = l.rank(left);
        if (l.mixed && l.fixed == null) {
            var after = new HashMap<>(left);
            int k = 0;
            for (var cell : l.cells) {
                while (k < order.size() && after.getOrDefault(order.get(k),0) <= 0) k++;
                if (k == order.size() && !estimate) return false;
                String id = k == order.size() ? order.getFirst() : order.get(k);
                chosen.put(cell.pos,id);
                after.merge(id,-1,Integer::sum);
            }
            return assign(lots,i+1,after,chosen,budget,estimate);
        }
        int n = l.count();
        for (String id : order) {
            if (!estimate && left.getOrDefault(id,0) < n) continue;
            left.merge(id,-n,Integer::sum);
            if (assign(lots,i+1,left,chosen,budget,estimate)) {
                l.cells.forEach(c -> chosen.put(c.pos,id));
                return true;
            }
            left.merge(id,n,Integer::sum);
        }
        return false;
    }
}
