package tfc.destroy.extras.separation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

/** Численные входы заданы здесь, ожидаемые результаты передаёт Gradle из независимых таблиц. */
public final class FractionMathCheck {
    private static void cuts(List<String> rows, String id, int ports, double... keys) {
        var groups = FractionMath.groups(keys, ports);
        var value = groups.stream().map(indices -> indices.stream().map(i -> "" + (char)('A'+i))
            .collect(Collectors.joining())).collect(Collectors.joining("/"));
        rows.add(id + "=" + value);
    }

    private static void volume(List<String> rows, String id, int total, double... weights) {
        rows.add(id + "=" + Arrays.stream(FractionMath.allocate(total, weights)).mapToObj(Integer::toString)
            .collect(Collectors.joining(",")));
    }

    public static void main(String[] expected) {
        var rows = new ArrayList<String>();
        cuts(rows,"D1",2,2,9,8,1);
        cuts(rows,"D2",2,5,5,5);
        cuts(rows,"D3",2,2,4,6,8);
        cuts(rows,"D4",2,7,2,7,3,7);
        cuts(rows,"D5",2,1,8,9,4,2,3);
        cuts(rows,"T1",5,20,40,30);
        cuts(rows,"T2",5,8,8,2,2);
        cuts(rows,"T3",5,11,2,12,30,22,4,3);
        cuts(rows,"T4",5,7,7,7);
        cuts(rows,"T5",5,9,8,7,6,5,4);
        volume(rows,"R1",100,1,1,1);
        volume(rows,"R2",251,1,3);
        volume(rows,"R3",1000,4,2,1);
        volume(rows,"R4",17,2,2,2,2,2);
        volume(rows,"R5",250,5,3,2);
        if (!rows.equals(List.of(expected))) throw new AssertionError(rows + " vs " + Arrays.toString(expected));

        var random = new Random(1219);
        for (int n=0; n<10000; n++) {
            int length = 2 + random.nextInt(4);
            int total = length + random.nextInt(1001-length);
            var weights = random.doubles(length,-20,20).map(Math::exp).toArray();
            int[] amounts = FractionMath.allocate(total,weights);
            if (Arrays.stream(amounts).sum()!=total || Arrays.stream(amounts).min().orElseThrow()<1)
                throw new AssertionError(Arrays.toString(amounts));
        }
        System.out.println("FractionMath PASS · " + rows + " + 10000 volumes");
    }
}
