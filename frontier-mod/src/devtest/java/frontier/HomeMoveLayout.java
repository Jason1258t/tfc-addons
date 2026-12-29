package frontier;

import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Scene-only furniture. Check the actual starter post and full approach before placing any block. */
public record HomeMoveLayout(BlockPos till,BlockPos pillow,BlockPos first,BlockPos second,HomePlan plan) {
    public static HomeMoveLayout at(BlockPos book,TradePost.Layout post) {
        var setup=new HomeMoveLayout(book.offset(8,-1,-7),book.offset(5,-1,-6),
                book.offset(6,-1,-2),book.offset(8,-1,-2),new HomePlan(book.offset(4,-1,4),Direction.NORTH,"oak"));
        setup.validate(book,post);
        return setup;
    }

    private void validate(BlockPos book,TradePost.Layout post) {
        var occupied=new HashSet<>(LandFoundation.footprint(post));
        for (var cell:plan.layout()) {
            if (!occupied.add(cell.pos())) throw new AssertionError("post/house overlap "+cell.pos());
            inside(book,cell.pos());
        }
        for (var p:List.of(till,pillow,pillow.west(),first,second)) {
            if (!occupied.add(p)) throw new AssertionError("occupied fixture "+p);
            inside(book,p);
        }
        if (first.distManhattan(second)<=1 || first.distManhattan(till)<=1 || second.distManhattan(till)<=1)
            throw new AssertionError("merged work chest");
    }

    private static void inside(BlockPos book,BlockPos p) {
        if (Math.abs(book.getX()-p.getX())>9 || Math.abs(book.getZ()-p.getZ())>9)
            throw new AssertionError("outside starter territory "+p);
    }

    public static void main(String[] args) {
        var book=new BlockPos(20996,86,-11629);
        var post=TradePost.Layout.fromBook(book,Direction.SOUTH);
        var setup=at(book,post);
        var old=book.offset(4,-1,-2);
        if (!old.equals(new BlockPos(21000,85,-11631))) throw new AssertionError("wrong stand coordinates");
        try {
            new HomeMoveLayout(setup.till,setup.pillow,old,setup.second,setup.plan).validate(book,post);
        } catch (AssertionError expected) {
            if (!expected.getMessage().equals("occupied fixture "+old)) throw expected;
            System.out.println("PASS MOVE 20261229-160034-0501 collision="+old+" first="+setup.first+" second="+setup.second);
            return;
        }
        throw new AssertionError("post overwritten");
    }
}
