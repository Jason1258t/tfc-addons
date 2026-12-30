package frontier;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import static frontier.HomeRequest.Action.*;

final class RebindChecks {
    private static void check(boolean value,String label) {
        if (!value) throw new AssertionError(label);
    }
    private static HomeRequest request(BlockPos from, BlockPos to) {
        return new HomeRequest(81,HomeRequest.View.STAFF,from,to,0,0,0,REVIEW,0);
    }
    private static HomeStaff.Terms terms(BlockPos from,BlockPos to,long before,long after) {
        return new HomeStaff.Terms(REBIND,"",to,null,null,null,from.asLong(),null,before,64,64,null,null,after);
    }
    public static void main(String[] args) throws Exception {
        HomeBookChecks.main(args);
        var roster=new SettlementRoster();
        var core=new BlockPos(0,70,0);
        var old=core.east();
        var target=core.west();
        var occupied=core.north();
        var town=roster.ensure(core.asLong(),new UUID(1205,3));
        roster.treasury(town,old.asLong());
        roster.addHome(town,occupied.asLong());
        var q=request(old,target);
        var terms=terms(old,target,128,64);
        var offer=new HomeBook.Offer(town.id(),q,712,1300,REBIND,terms,null,null,null,null,null);
        var signed=q.with(REBIND,712);
        check(REBIND.ordinal()==20 && offer.matches(signed,town.id(),1299),"new action");
        check(!offer.matches(signed,town.id(),1300) && !offer.matches(signed,new UUID(4,5),100),"expired or foreign");
        check(!offer.matches(q.with(TREASURY,712),town.id(),100) && !offer.matches(q.with(REBIND,713),town.id(),100),"wrong action or token");
        check(!offer.matches(request(target,old).with(REBIND,712),town.id(),100)
                && !offer.matches(request(old,occupied).with(REBIND,712),town.id(),100),"swapped or redirected");
        check(!terms.equals(terms(old,target,64,64)) && !terms.equals(terms(old,target,128,65)),"stale balance");
        try {
            roster.treasury(town,occupied.asLong());
            throw new AssertionError("occupied");
        } catch (IllegalArgumentException expected) {
            check(town.treasury()==old.asLong() && roster.claimed(old.asLong()),"lost old treasury");
        }
        roster.treasury(town,target.asLong());
        check(town.treasury()==target.asLong() && roster.claimed(target.asLong())
                && !roster.claimed(old.asLong()) && roster.claimed(occupied.asLong()),"wrong claims");
        System.out.println("PASS rebind draft: offer, address, balances, occupied bed and treasury claims");
    }
}
