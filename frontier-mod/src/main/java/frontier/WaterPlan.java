package frontier;

import java.util.List;

/** Enumerate at most 3^8 recipes twice. All percentages are TFC integers, the mean is never rounded for acceptance. */
final class WaterPlan {
    enum Layer {
        DRAIN, SOIL, CLAY;
        int moisture(int rain, boolean wet) {
            int value = rain + (wet ? 40 : 0);
            return Math.min(100, switch (this) {
                case DRAIN -> value / 2;
                case SOIL -> value;
                case CLAY -> value * 2;
            });
        }
    }

    record Cell(int rain, Layer current, boolean wet, boolean inReach, boolean editable) {}
    record Design(List<Layer> layers, boolean water, int sum, int edits) {
        double mean() { return (double)sum / layers.size(); }
    }

    private final List<Cell> cells;
    private final int low, high;
    private final int[] stock;
    private final Layer[] choice;
    private Design best;

    private WaterPlan(List<Cell> cells, int min, int max, int[] stock) {
        if (min < 0 || min > max || max > 100 || cells.isEmpty() || cells.size() > 8)
            throw new IllegalArgumentException("Проверьте площадь поля и границы влажности от 0 до 100");
        this.cells = cells;
        low = min * cells.size();
        high = max * cells.size();
        this.stock = stock.clone();
        choice = new Layer[cells.size()];
    }

    static Design solve(List<Cell> cells, int min, int max, int[] stock, boolean allowWater) {
        var p = new WaterPlan(cells, min, max, stock);
        p.visit(0, 0, 0, false);
        if (allowWater) p.visit(0, 0, 2, true);
        return p.best;
    }

    private void visit(int i, int sum, int cost, boolean water) {
        if (sum > high || sum + 100 * (cells.size() - i) < low || best != null && cost >= best.edits) return;
        if (i == cells.size()) {
            best = new Design(List.of(choice), water, sum, cost);
            return;
        }
        var c = cells.get(i);
        boolean wet = c.wet || water && c.inReach;
        choice[i] = c.current;
        visit(i+1, sum+c.current.moisture(c.rain, wet), cost, water);
        if (!c.editable) return;
        for (var layer : Layer.values()) {
            int slot = layer.ordinal();
            if (layer == c.current || stock[slot] <= 0) continue;
            stock[slot]--;
            choice[i] = layer;
            visit(i+1, sum+layer.moisture(c.rain, wet), cost+1, water);
            stock[slot]++;
        }
    }
}
