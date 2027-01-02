package tfc.destroy.extras.separation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/** Индексы входа уже упорядочены по ID. Выходы идут от большего значения свойства к меньшему. */
public final class FractionMath {
    private FractionMath() {}

    public static List<List<Integer>> groups(double[] keys, int ports) {
        var order = IntStream.range(0, keys.length).boxed()
            .sorted(Comparator.<Integer>comparingDouble(i -> keys[i]).reversed()).toList();
        double[] gaps = new double[keys.length];
        for (int i = 1; i < order.size(); i++)
            gaps[i] = keys[order.get(i - 1)] - keys[order.get(i)];
        var cuts = IntStream.range(1, keys.length).filter(i -> gaps[i] > 0).boxed()
            .sorted(Comparator.<Integer>comparingDouble(i -> gaps[i]).reversed())
            .limit(ports - 1).sorted().toList();
        if (cuts.isEmpty()) return List.of();
        var result = new ArrayList<List<Integer>>();
        int start = 0;
        for (int end : cuts) {
            result.add(order.subList(start, end));
            start = end;
        }
        result.add(order.subList(start, order.size()));
        return result;
    }

    /** Наибольшие остатки. Следы получают не менее 1 мБ за счёт самой большой фракции. */
    public static int[] allocate(int total, double[] weights) {
        double sum = Arrays.stream(weights).sum();
        if (total < weights.length || !Double.isFinite(sum) || Arrays.stream(weights).anyMatch(w -> !(w > 0)))
            throw new IllegalArgumentException("Invalid volume or weights");
        int[] amounts = new int[weights.length];
        double[] remainder = new double[weights.length];
        int left = total;
        for (int i = 0; i < weights.length; i++) {
            double ideal = total * weights[i] / sum;
            amounts[i] = (int)ideal;
            remainder[i] = ideal - amounts[i];
            left -= amounts[i];
        }
        IntStream.range(0, weights.length).boxed()
            .sorted(Comparator.<Integer>comparingDouble(i -> remainder[i]).reversed())
            .limit(left).forEach(i -> amounts[i]++);
        for (int i = 0; i < amounts.length; i++) {
            if (amounts[i] > 0) continue;
            int donor = 0;
            for (int j = 1; j < amounts.length; j++) if (amounts[j] > amounts[donor]) donor = j;
            amounts[donor]--;
            amounts[i]++;
        }
        return amounts;
    }
}
