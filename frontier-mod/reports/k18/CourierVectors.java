package frontier;

import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.BlockPos;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Independent dispatch decisions on supplied approach lengths and already inspected nodes. */
public final class CourierVectors {
    private static int best(String a, String b) {
        int first = Integer.parseInt(a), second = Integer.parseInt(b);
        return Math.min(first < 0 ? Integer.MAX_VALUE : first, second < 0 ? Integer.MAX_VALUE : second);
    }

    private static char route(String[] r) {
        var bag = new SimpleContainer(36);
        if (r[4].equals("0")) {
            for (int i = 0; i < 36; i++) bag.setItem(i, new ItemStack(Items.STONE, 64));
        }
        var room = MailCourier.room(bag, new ItemStack(Items.PAPER), PizzaOrderChecks.lookup);
        int hand = best(r[0], r[1]), box = best(r[2], r[3]);
        if (room != null && MailCourier.quicker(hand, box)) return 'H';
        return box == Integer.MAX_VALUE ? 'W' : 'B';
    }

    private static boolean clear(String steps) {
        int size = steps.equals("-") ? 0 : steps.length();
        var nodes = java.util.stream.IntStream.range(0, size).mapToObj(i -> new BlockPos(i, 0, 0)).toList();
        return MailRescue.clearPath(nodes, p -> steps.charAt(p.getX()) == 's');
    }

    private static char rescue(String[] r) {
        return MailRescue.possible("minecraft:" + r[0], r[1].equals("1"), r[2].equals("1"))
            && !MailRescue.exhausted(Integer.parseInt(r[3])) && (clear(r[4]) || clear(r[5])) ? 'Y' : 'N';
    }

    public static void main(String[] args) throws Exception {
        MailChecks.bootstrap();
        var lines = Files.readAllLines(Path.of(args[1]));
        if (lines.size() != 12) throw new AssertionError("Expected twelve answers");
        var differences = new java.util.ArrayList<Integer>();
        for (int i = 0; i < lines.size(); i++) {
            var fields = lines.get(i).split(" ");
            char decision = switch (args[0]) {
                case "route-02" -> route(fields);
                case "rescue-03" -> rescue(fields);
                default -> throw new IllegalArgumentException(args[0]);
            };
            if (!fields[fields.length - 1].equals(String.valueOf(decision))) differences.add(i + 1);
        }
        if (!differences.isEmpty()) throw new AssertionError("Disagreements on rows " + differences);
        System.out.println("PASS courier " + args[0] + " external decisions=" + lines.size());
    }
}
