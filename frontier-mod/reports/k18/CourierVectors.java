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

    private static char bag(String[] r) {
        var first = new MailBag.Load(Integer.parseInt(r[0]), Long.parseLong(r[2]));
        var next = new MailBag.Load(Integer.parseInt(r[1]), Long.parseLong(r[3]));
        return MailBag.fits(first, next, Integer.parseInt(r[4])) ? 'Y' : 'N';
    }

    private static boolean cash(String[] r) {
        var book = MailChecks.base();
        var kitchen = new SimpleContainer(27);
        var town = new SimpleContainer(27);
        var bevel = InboxChecks.dish().purse.getFirst().getItem();
        int a = Integer.parseInt(r[0]), b = Integer.parseInt(r[1]);
        if (a % 8 != 0 || b % 8 != 0) throw new AssertionError("Fixture denomination");
        if (a != 0) kitchen.setItem(0, new ItemStack(bevel, a / 8));
        if (b != 0) town.setItem(0, new ItemStack(bevel, b / 8));
        int refunded = 0;
        for (int i = 2; i < 4; i++) {
            var dest = book.boxes.get(PizzaOrderChecks.id(39+i));
            var ticket = new PizzaTicket(PizzaOrderChecks.id(910+i), dest.owner,
                    PizzaOrderChecks.id(920+i), PizzaOrderChecks.menu);
            var meal = new ItemStack(PizzaOrderChecks.pizza);
            PizzaSale.stamp(meal, ticket);
            var trip = new MailRoutes.Trip(ticket.receipt(), null, dest.seal, ticket, InboxChecks.dish().purse, meal);
            trip.phase = MailRoutes.Phase.OUT;
            trip.worker = PizzaOrderChecks.id(600);
            trip.job = PizzaOrderChecks.id(601);
            book.add(trip);
            if ("X".equals(r[i])) {
                MailRescue.refund(book, trip, "loss");
                if (!ticket.equals(dest.refundTicket)) throw new AssertionError("Wrong refund");
                refunded += dest.refund.stream().mapToInt(s -> s.getCount()*8).sum();
            } else {
                var credit = MailFunds.proceeds(kitchen, "G".equals(r[i]) ? town : null, trip.purse,
                        ticket.menu().price(), PizzaOrderChecks.lookup);
                trip.phase = MailRoutes.Phase.HELD;
                credit.apply();
                MailCourier.handover(book, trip, dest, null);
            }
        }
        int earned = kitchen.countItem(bevel)*8, received = town.countItem(bevel)*8;
        return book.trips.isEmpty() && earned + received + refunded == a + b + 112
                && earned == Integer.parseInt(r[4]) && received == Integer.parseInt(r[5]);
    }

    public static void main(String[] args) throws Exception {
        MailChecks.bootstrap();
        var lines = Files.readAllLines(Path.of(args[1]));
        if (lines.size() != ("cash-05".equals(args[0]) ? 8 : 12)) throw new AssertionError("Wrong row count");
        var differences = new java.util.ArrayList<Integer>();
        for (int i = 0; i < lines.size(); i++) {
            var fields = lines.get(i).split(" ");
            if ("cash-05".equals(args[0])) {
                if (!cash(fields)) differences.add(i+1);
                continue;
            }
            char decision = switch (args[0]) {
                case "bag-04" -> bag(fields);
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
