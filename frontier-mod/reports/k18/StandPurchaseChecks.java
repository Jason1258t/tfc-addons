package frontier;

import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.dries007.tfc.common.component.food.FoodCapability;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import static frontier.FarmMarket.Action.*;
import static frontier.TradeChecks.*;

/** Read the original stand receipts through the current multi-lot, auto-purchase code.
 * The world is never opened for writing. The item registry and expiry condition are fixtures. */
public final class StandPurchaseChecks {
    private static void read(Path queue,String job,int reserved,int free,int paid,String phases) throws Exception {
        var path=queue.resolve("20261229-"+job).resolve("world/data");
        Path file;
        try (var files=Files.list(path)) {
            var ledgers=files.filter(p->p.getFileName().toString().startsWith("frontier_farm_")).toList();
            test(ledgers.size()==1);
            file=ledgers.getFirst();
        }
        byte[] before=Files.readAllBytes(file);
        CompoundTag n;
        try (var in=new DataInputStream(Files.newInputStream(file))) {
            in.readInt(); // Verified independently by FarmStore below.
            n=NbtIo.read(in,NbtAccounter.create(1<<20));
        }
        // The expiry branch passed date 7037707 + 440000 before checkout.
        FoodCapability.expiredBefore=job.equals("112900-4ecf")?7037708L:0;
        var id=n.getUUID("Owner");
        var market=new FarmStore(file,"minecraft:overworld",id,lookup,Restaurant::denomination);
        var history=n.getList("History",Tag.TAG_COMPOUND);
        var source=chest(market.work());
        var proof=source.getPersistentData();
        proof.putUUID("FrontierFarmOwner",id);
        proof.putUUID("FrontierFarmWork",history.getCompound(history.size()-1).getUUID("Id"));
        var port=new FarmStore.Port(source,proof,()->{throw new AssertionError("read-only");});
        var view=market.view(port);
        test(view.balance()==paid && view.revenue()==paid && view.reserved()==reserved && view.free()==free
                && view.rateBps()==1000 && market.views(port).size()==(free+reserved>0?1:0));
        if (!phases.isEmpty()) {
            var journal=path.resolve("frontier_kitchen_purchase.dat");
            byte[] ordersBefore=Files.readAllBytes(journal);
            var original=NbtIo.readCompressed(journal,NbtAccounter.create(1<<20)).getCompound("data");
            var loaded=KitchenPurchase.load(original.copy(),lookup);
            test(!loaded.quarantined());
            var orders=loaded.encode(new CompoundTag()).getList("Orders",Tag.TAG_COMPOUND);
            var expected=phases.split(",");
            test(orders.size()==expected.length && orders.equals(original.get("Orders")));
            for (int i=0;i<orders.size();i++) {
                var row=orders.getCompound(i);
                var image=row.getCompound("Wallet");
                var w=KitchenTrade.read(image,lookup);
                test(w.order().equals(row.getUUID("Order")) && image.getString("Phase").equals(expected[i]));
                var action=w.bought()?BUY:w.cancelled()?CANCEL:RESERVE;
                var r=market.checkKitchen(w.point().town(),w.quote().work(),w.actor(),w.port(),w.request(RESERVE),
                        action==RESERVE?null:w.request(action),false);
                test(r.action()==action && r.count()==2 && r.spur()==(action==BUY?6:0));
            }
            test(Arrays.equals(ordersBefore,Files.readAllBytes(journal)));
        }
        test(Arrays.equals(before,Files.readAllBytes(file)));
        System.out.println("PASS "+job+" free="+free+" reserved="+reserved+" farm="+paid+" phases="+phases);
    }

    public static void main(String[] args) throws Exception {
        bootstrap();
        var queue=Path.of(args[0]);
        read(queue,"112711-9137",0,5,3,"");
        read(queue,"112717-b8e9",0,2,6,"CANCELLED,DELIVERED");
        read(queue,"112849-6794",2,2,0,"FUNDED");
        read(queue,"112855-9019",0,2,6,"DELIVERED");
        read(queue,"112900-4ecf",0,0,0,"CANCELLED");
        System.out.println("PASS legacy stand purchase journals checks="+checks);
    }
}
