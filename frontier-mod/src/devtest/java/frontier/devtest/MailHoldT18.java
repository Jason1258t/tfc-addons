package frontier.devtest;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

import static frontier.devtest.MailBagT18.*;
import static frontier.devtest.MailJourneyT18.button;
import static frontier.devtest.MailJourneyT18.cash;
import static frontier.devtest.MailJourneyT18.choose;
import static frontier.devtest.MailJourneyT18.journal;
import static frontier.devtest.MailJourneyT18.open;
import static frontier.devtest.MailJourneyT18.status;
import static frontier.devtest.PizzaCounterT18.*;
import static frontier.devtest.PizzaOrderT18.click;
import static frontier.devtest.PizzaOrderT18.count;
import static frontier.devtest.SupplyTest.*;

/** Stop the actual two-order trip after pickup. Keep the doors closed across a server restart. */
final class MailHoldT18 {
    static final String PROOF_KEY="FrontierHoldFixture";
    static long deadline;
    static boolean opened;

    static void blockApproach(boolean close) {
        // The east side is part of the permanent wall built by MailBagT18.
        require(level.getBlockState(FIRST.east()).is(Blocks.STONE),"missing east wall");
        for (var p:new BlockPos[]{FIRST.west(),FIRST.north(),FIRST.south()}) {
            require(close?level.isEmptyBlock(p):level.getBlockState(p).is(Blocks.STONE),"gate changed "+p);
            require(level.setBlockAndUpdate(p,(close?Blocks.STONE:Blocks.AIR).defaultBlockState()),"gate "+p);
        }
    }

    static void save(long due) {
        var proof=new CompoundTag();
        proof.putUUID("Process",PROCESS);
        proof.putUUID("Courier",worker);
        proof.putUUID("First",first);
        proof.putUUID("Second",second);
        proof.putString("Face",MailBagT18.face);
        proof.putLong("Retry",due);
        data().put(PROOF_KEY,proof);
        chest(TARGET).setChanged();
        result="SAVED hold=2 blocked=after-pickup retry=200 kitchen=0 city=0";
    }

    static void restore() {
        var proof=data().getCompound(PROOF_KEY);
        require(!PROCESS.equals(proof.getUUID("Process")),"restart required");
        worker=proof.getUUID("Courier");
        first=proof.getUUID("First");
        second=proof.getUUID("Second");
        require(!first.equals(second) && proof.getLong("Retry")>0
                && proof.getString("Face").equals(BaselineRestartTest.outfit(level,worker,"courier")),
                "courier face or saved receipts changed");
        for (int i=0;i<2;i++) {
            var inv=guests[i].getInventory();
            inv.setItem(0,ItemStack.EMPTY);
            require(inv.countItem(item(SPUR).getItem())==0,"purse at restart");
        }
    }

    static void refundBoth() throws Exception {
        var courier=level.getEntity(worker);
        require(courier!=null && courier.isAlive() && courier.getPersistentData().getInt("FrontierMailDelivered")==0,
                "delivery before reopening");
        courier.kill();
        require(!courier.isAlive(),"forced death");
        refunds(0);
        result="PASS hold=reload pair=retained retry=200 early=blocked death=forced refunds=56+56 paid=0 replay=blocked";
    }

    static void refunds(int purse) throws Exception {
        var book=journal();
        require(book.getList("Trips",Tag.TAG_COMPOUND).isEmpty()
                && !data().contains("FrontierLastPizza"),"forced loss before first sale");
        for (int i=0;i<2;i++) {
            var a=address(book,i);
            UUID id=i==0?first:second;
            require(!a.contains("Inbox") && id.equals(a.getCompound("RefundTicket").getUUID("Receipt"))
                    && !a.getList("Refund",Tag.TAG_COMPOUND).isEmpty(),"refund ticket "+i);
        }
        for (int i=1;i>=0;i--) {
            var buyer=guests[i];
            open(buyer,i==0?FIRST:SECOND);
            require(click(guests[1-i],button(buyer,"refund"))==0,"foreign refund "+i);
            choose(buyer,"refund");
            var after=address(journal(),i);
            require(!after.contains("RefundTicket") && after.getList("Refund",Tag.TAG_COMPOUND).isEmpty()
                    && buyer.getInventory().countItem(item(SPUR).getItem())==purse+56
                    && buyer.getInventory().countItem(item(PIZZA).getItem())==0,"refund or replay "+i);
        }
        require(count(SPUR)==0 && cash()==64 && !data().contains("FrontierLastPizza"),"sale after death");
    }

    static void step() throws Exception {
        boolean resume=mode.equals("unblock");
        if (ticks==155) {
            if (!resume) { MailBagT18.setup(); return; }
            restore();
        }
        if (ticks>=(resume?850:2600)) throw new AssertionError("hold timeout "+status(first));
        var trips=journal().getList("Trips",Tag.TAG_COMPOUND);
        require(trips.size()==2,"lost trip while waiting");
        var lead=trips.getCompound(0);
        if (!resume && !paired && "WAIT".equals(lead.getString("Phase"))) return;
        checkPair(lead,trips.getCompound(1));
        long due=lead.getLong("RetryAt"),now=level.getGameTime();
        if (!resume) {
            if (!paired) {
                require(due==0,"pickup already blocked");
                blockApproach(true);
                paired=true;
            } else if (due!=0) {
                require(due==now+200 && status(first).contains("прохода к ящику"),"initial retry");
                save(due);
            }
            return;
        }
        // The server can tick before the second command arrives. Observe a complete new interval.
        if (deadline==0) {
            require(due>now && due-now<=200,"missing gate after restart");
            deadline=due;
        } else if (now<deadline) {
            require(due==deadline,"early retry");
        } else if (!opened) {
            require(now==deadline && due==now+200 && status(first).contains("прохода к ящику"),"retry interval");
            blockApproach(false);
            opened=true;
            deadline=due;
        } else {
            require(now==deadline && due==0 && status(first).isEmpty(),"route failed to resume");
            refundBoth();
        }
    }
}
