package frontier;

import frontier.devtest.HomeMoveLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public final class HomeMoveLayoutChecks {
    public static void main(String[] args) {
        var book=new BlockPos(20996,86,-11629);
        var post=TradePost.Layout.fromBook(book,Direction.SOUTH);
        var setup=HomeMoveLayout.at(book,post);
        var occupied=new java.util.HashSet<>(LandFoundation.footprint(post));
        for (var cell:setup.plan().layout()) {
            if (!occupied.add(cell.pos())) throw new AssertionError("post/house overlap "+cell.pos());
            HomeMoveLayout.inside(book,cell.pos());
        }
        for (var p:java.util.List.of(setup.first(),setup.second(),setup.till(),setup.pillow(),setup.pillow().west()))
            if (!occupied.add(p)) throw new AssertionError("house/fixture overlap "+p);
        var old=book.offset(4,-1,-2);
        if (!old.equals(new BlockPos(21000,85,-11631))) throw new AssertionError("wrong stand coordinates");
        try {
            new HomeMoveLayout(setup.till(),setup.pillow(),old,setup.second(),setup.plan()).validate(book,post);
        } catch (AssertionError expected) {
            if (!expected.getMessage().equals("occupied fixture "+old)) throw expected;
            System.out.println("PASS MOVE 20261229-160034-0501 collision="+old+" first="+setup.first()+" second="+setup.second());
            return;
        }
        throw new AssertionError("post overwritten");
    }
}
