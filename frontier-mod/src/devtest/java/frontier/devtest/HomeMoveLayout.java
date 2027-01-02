package frontier.devtest;

import frontier.TradePost;
import frontier.HomePlan;

import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Scene-only furniture. Check the actual starter post before placing any block. */
public record HomeMoveLayout(BlockPos till,BlockPos pillow,BlockPos first,BlockPos second,HomePlan plan) {
    public static HomeMoveLayout at(BlockPos book,TradePost.Layout post) {
        var setup=new HomeMoveLayout(book.offset(8,-1,-7),book.offset(5,-1,-6),
                book.offset(6,-1,-2),book.offset(8,-1,-2),new HomePlan(book.offset(4,-1,4),Direction.NORTH,"oak"));
        setup.validate(book,post);
        return setup;
    }

    public void validate(BlockPos book,TradePost.Layout post) {
        var occupied=new HashSet<BlockPos>();
        for (int x=0;x<7;x++) for (int z=0;z<7;z++) occupied.add(post.at(x,0,z));
        for (var p:List.of(till,pillow,pillow.west(),first,second)) {
            if (!occupied.add(p)) throw new AssertionError("occupied fixture "+p);
            inside(book,p);
        }
        if (first.distManhattan(second)<=1 || first.distManhattan(till)<=1 || second.distManhattan(till)<=1)
            throw new AssertionError("merged work chest");
    }

    public static void inside(BlockPos book,BlockPos p) {
        if (Math.abs(book.getX()-p.getX())>9 || Math.abs(book.getZ()-p.getZ())>9)
            throw new AssertionError("outside starter territory "+p);
    }
}
