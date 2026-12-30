package frontier.devtest;

import frontier.PrivateEmployment;
import frontier.SettlementPayroll;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import static frontier.devtest.MailJourneyT18.FROM;
import static frontier.devtest.MailJourneyT18.button;
import static frontier.devtest.MailJourneyT18.cash;
import static frontier.devtest.MailJourneyT18.choose;
import static frontier.devtest.MailJourneyT18.journal;
import static frontier.devtest.MailJourneyT18.open;
import static frontier.devtest.MailJourneyT18.place;
import static frontier.devtest.PizzaCounterT18.*;
import static frontier.devtest.PizzaOrderT18.click;
import static frontier.devtest.PizzaOrderT18.count;
import static frontier.devtest.SupplyTest.*;

/** The second customer must get back the entire reserve even if the first sale succeeded. */
final class MailBagT18 {
    static final BlockPos FIRST=BASE.offset(25,0,11),SECOND=BASE.offset(24,0,14);
    static final String KEY="FrontierBagFixture";
    static UUID first,second;
    static String face;
    static boolean paired;

    static void staffAction(String action) throws Exception {
        var cmd=button(owner,action,worker);
        require(click(owner,cmd)==1 && click(owner,cmd)==0,"staff action "+action);
    }

    static void role(String button,String expected) throws Exception {
        var before=PrivateEmployment.view(context(),worker);
        open(owner,FROM);
        choose(owner,"staff");
        staffAction(button);
        var p=context().town().residence(worker);
        require(expected.equals(p.profession()) && p.contract().id().equals(worker)
                && p.contract().privateChest()==CASH.asLong() && p.work()==SOURCE.asLong()
                && p.bed()==BED.east().asLong() && face.equals(BaselineRestartTest.outfit(level,worker,expected))
                && before.equals(PrivateEmployment.view(context(),worker))
                && SettlementPayroll.get(level).account(worker)==null,"private transfer "+expected);
    }

    static UUID ship(int index) throws Exception {
        var buyer=guests[index];
        near(TARGET);
        buyer.setPos(owner.position());
        buyer.getInventory().setItem(0,item(SPUR).copyWithCount(64));
        var receipt=portion(index);
        send(buyer,"pizza ship");
        require(buyer.getInventory().countItem(item(SPUR).getItem())==8 && count(SPUR)==0,"reserve "+index);
        return receipt;
    }

    static void prepareRoute() throws Exception {
        // The narrow opening west of the first address lies on the direct path to the second.
        for (int x=22;x<=31;x++) if (x!=24 && x!=25) {
            var p=BASE.offset(x,0,11);
            if (level.isEmptyBlock(p)) level.setBlockAndUpdate(p,Blocks.STONE.defaultBlockState());
        }
        bed(BED);
        hireKeeper(32);
        face=BaselineRestartTest.outfit(level,worker,"warehouse_keeper");
        place(owner,FROM);
        place(guests[0],FIRST);
        place(guests[1],SECOND);
        role("courier","courier");
    }

    static void setup() throws Exception {
        prepareRoute();
        role("keeper","warehouse_keeper");
        role("courier","courier");
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.BUNDLE));
        open(owner,FROM);
        choose(owner,"staff");
        staffAction("equip");
        require(owner.getMainHandItem().isEmpty(),"gear not debited");
        staffAction("unequip");
        require(owner.getMainHandItem().is(Items.BUNDLE),"gear not returned");
        staffAction("equip");
        require(owner.getMainHandItem().isEmpty(),"duplicate gear");
        first=ship(0);
        second=ship(1);
        require(!first.equals(second) && journal().getList("Trips",Tag.TAG_COMPOUND).size()==2,"distinct tickets");
    }

    static CompoundTag address(CompoundTag book,int n) {
        for (var entry:book.getList("Addresses",Tag.TAG_COMPOUND)) {
            var a=(CompoundTag)entry;
            if (a.getUUID("Owner").equals(guests[n].getUUID())) return a;
        }
        throw new AssertionError("no address "+n);
    }

    static void check(CompoundTag book) {
        var a=address(book,0);
        var b=address(book,1);
        var sale=data().getCompound("FrontierLastPizza");
        require(book.getList("Trips",Tag.TAG_COMPOUND).isEmpty()
                && a.contains("Inbox") && first.equals(a.getUUID("Received"))
                && first.equals(sale.getUUID("Receipt")) && worker.equals(sale.getUUID("Courier"))
                && "PRIVATE".equals(sale.getString("Carrier")) && count(SPUR)==56 && cash()==64
                && !b.contains("Inbox") && second.equals(b.getCompound("RefundTicket").getUUID("Receipt"))
                && !b.getList("Refund",Tag.TAG_COMPOUND).isEmpty() && !a.contains("RefundTicket")
                && ready(first).isEmpty() && ready(second).isEmpty(),"sale or refund mismatch");
    }

    static void restore() throws Exception {
        var proof=data().getCompound(KEY);
        require(!PROCESS.equals(proof.getUUID("Process")),"missing restart");
        worker=proof.getUUID("Courier");
        first=proof.getUUID("First");
        second=proof.getUUID("Second");
        check(journal());
        // The new fake player does not retain its purse. Remove the counter fixture coins first.
        guests[1].getInventory().setItem(0,ItemStack.EMPTY);
        require(guests[1].getInventory().countItem(item(SPUR).getItem())==0,"initial purse");
        open(guests[0],FIRST);
        choose(guests[0],"receive");
        open(guests[1],SECOND);
        require(click(guests[0],button(guests[1],"refund"))==0,"wrong refund owner");
        choose(guests[1],"refund");
        var book=journal();
        require(guests[1].getInventory().countItem(item(SPUR).getItem())==56
                && guests[0].getInventory().items.stream().anyMatch(x->labelled(x,first))
                && guests[1].getInventory().countItem(item(PIZZA).getItem())==0
                && !address(book,1).contains("RefundTicket") && !address(book,0).contains("Inbox")
                && count(SPUR)==56 && cash()==64,"refund or replay");
        result="PASS bag=reload first=issued second=refunded refund=56 kitchen=56 city=0 replay=blocked";
    }

    static void checkPair(CompoundTag lead,CompoundTag tail) {
        require(first.equals(lead.getUUID("Id")) && second.equals(tail.getUUID("Id"))
                && worker.equals(lead.getUUID("Worker")) && worker.equals(lead.getUUID("Job"))
                && !tail.hasUUID("Worker") && tail.hasUUID("Follows") && first.equals(tail.getUUID("Follows"))
                && lead.contains("Cargo") && tail.contains("Cargo") && count(SPUR)==0,"missing second stop "+tail.getString("Phase"));
        require("OUT".equals(lead.getString("Phase")) && "OUT".equals(tail.getString("Phase"))
                && !tail.hasUUID("Job") && !tail.contains("RetryAt") && !tail.contains("Recovery")
                && ready(first).isEmpty() && ready(second).isEmpty() && cash()==64,"two active deliveries");
        for (var entry:new CompoundTag[]{lead,tail}) {
            var cargo=ItemStack.parse(level.registryAccess(),entry.getCompound("Cargo")).orElseThrow();
            require(labelled(cargo,entry.getUUID("Id")) && !entry.getList("Coins",Tag.TAG_COMPOUND).isEmpty(),
                    "cargo or reserve changed");
        }
    }

    static void step() throws Exception {
        if (mode.equals("loss")) { restore(); return; }
        if (ticks==155) { setup(); return; }
        if (ticks>=2600) throw new AssertionError("bag timeout "+MailJourneyT18.status(first)+" / "+MailJourneyT18.status(second));
        var trips=journal().getList("Trips",Tag.TAG_COMPOUND);
        var lead=trips.getCompound(0);
        if (ticks%200==0) System.out.println(LOG+"bag tick="+ticks+" worker="+level.getEntity(worker).blockPosition()
                +" status="+MailJourneyT18.status(first)+" phase="+lead.getString("Phase"));
        if (trips.size()==2 && "OUT".equals(lead.getString("Phase"))) {
            var tail=trips.getCompound(1);
            checkPair(lead,tail);
            paired=true;
        } else if (trips.size()==1) {
            require(paired && second.equals(lead.getUUID("Id")) && worker.equals(lead.getUUID("Worker"))
                    && !lead.hasUUID("Follows") && count(SPUR)==56 && cash()==64,"first payment or promotion");
            var courier=level.getEntity(worker);
            require(courier.getPersistentData().getInt("FrontierMailDelivered")==1,"first delivery XP");
            courier.kill(); // Real LivingDeathEvent, forced generic kill, never an ambient accident.
            require(!courier.isAlive(),"death cancelled");
            check(journal());
            var proof=new CompoundTag();
            proof.putUUID("Process",PROCESS);
            proof.putUUID("Courier",worker);
            proof.putUUID("First",first);
            proof.putUUID("Second",second);
            data().put(KEY,proof);
            chest(TARGET).setChanged();
            result="SAVED bag=2 private=true gear=returned promotion=true first=56 death=forced refunds=1";
        }
    }
}
