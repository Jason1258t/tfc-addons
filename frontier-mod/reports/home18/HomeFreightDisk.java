package frontier;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import static frontier.HomeDiskChecks.*;
import static frontier.HomeBookChecks.read;

/** Read a normally stopped HomeFreight18 world. No game registry or live entity simulation. */
final class HomeFreightDisk {
    private static final UUID OWNER=new UUID(5,1);
    private static final BlockPos BIN=BASE.offset(27,0,7), HEAD=BASE.offset(8,0,2);
    private static final HomePlan PLAN=new HomePlan(SITE,Direction.NORTH,"oak",true);
    private static final String PANE="minecraft:glass_pane";

    private static CompoundTag bin(HomeDiskChecks disk,BlockPos p,WarehouseCertificate.Bin bin) throws Exception {
        disk.expect(p,"tfc:wood/chest/maple",Map.of("type","single","facing","north"));
        for (var raw:disk.chunk(p).getList("block_entities",Tag.TAG_COMPOUND)) {
            var box=(CompoundTag)raw;
            if (box.getInt("x")!=p.getX() || box.getInt("y")!=p.getY() || box.getInt("z")!=p.getZ()) continue;
            check("tfc:chest".equals(box.getString("id")) && WarehouseSupply.matches(bin,box.getCompound("NeoForgeData")),
                    "unknown TFC bin "+p);
            var contents=box.getList("Items",Tag.TAG_COMPOUND);
            if (p.equals(BIN)) {
                var paper=contents.getCompound(0);
                check(contents.size()==1 && paper.contains("Slot",Tag.TAG_BYTE) && paper.getByte("Slot")==0
                        && "minecraft:paper".equals(paper.getString("id")) && paper.getInt("count")==3,"source "+contents);
            } else check(contents.isEmpty(),"second bin changed");
            return box.getCompound("NeoForgeData");
        }
        throw new AssertionError("missing TFC bin "+p);
    }

    private static void stock(HomeDiskChecks disk,HomeBuild.Order order) throws Exception {
        var box=disk.chest(WORK);
        check(box.getCompound("NeoForgeData").getCompound(HomeBuild.STAMP).equals(order.save()),"work receipt");
        var expected=new HashMap<>(PLAN.bill());
        if (order.waiting()) expected.remove(PANE);
        int index=0;
        for (var step:PLAN.drawing()) {
            if (index++<order.done) {
                disk.expect(step.pos(),step.item(),step.properties());
                expected.merge(step.item(),-1,Integer::sum);
            } else check(disk.air(step.pos()),"unexpected work "+step.pos());
        }
        var actual=new HashMap<String,Integer>();
        var slots=new HashSet<Integer>();
        for (var raw:box.getList("Items",Tag.TAG_COMPOUND)) {
            var item=(CompoundTag)raw;
            int slot=item.getByte("Slot"),count=item.getInt("count");
            check(item.contains("Slot",Tag.TAG_BYTE) && slot>=0 && slot<27 && slot!=1 && slots.add(slot)
                    && count>0,"invalid work stack "+item);
            if (slot==0) check(item.getString("id").equals("tfc:metal/hammer/copper") && count==1
                    && item.getCompound("components").getInt("minecraft:damage")==order.done,"bad tool "+item);
            else actual.merge(item.getString("id"),count,Math::addExact);
        }
        check(slots.contains(0) && expected.equals(actual),"work stock "+actual+" expected "+expected);
    }

    private static void shipment(String mode,Path data,HomeDiskChecks disk,HomeBuild.Order order,
                                 HomeSupply.Trip trip,UUID canopy,CompoundTag source) throws Exception {
        var journal=read(data,"courier");
        SettlementData.header(journal);
        var orders=SettlementData.rows(journal,"Orders",1);
        check(orders.size()==1,"missing shipment");
        var row=orders.getCompound(0);
        UUID id=order.supply.order(order.id(),0);
        var manifest=trip.manifest(order.id(),order.origin.worker(),order.origin.job()).write();
        boolean carrying=mode.equals("carry"),cancel=mode.equals("cancel"),loss=mode.equals("loss");
        String expected=carrying?"CARRYING":cancel || loss?"CANCELLED":"DONE";
        check(row.getUUID("Order").equals(id) && row.getUUID("Town").equals(order.town)
                && row.getUUID("Owner").equals(OWNER) && row.getUUID("Founder").equals(OWNER)
                && row.getLong("Core")==CORE.asLong() && row.getLong("Source")==BIN.asLong()
                && row.getLong("Receiver")==WORK.asLong() && row.getUUID("Job").equals(trip.job())
                && row.getUUID("Worker").equals(trip.keeper()) && row.getString("Form").equals("MUNICIPAL")
                && expected.equals(row.getString("Phase")) && row.getInt("Count")==4
                && manifest.equals(row.getCompound("Irrigation")) && !row.contains("Reserved") && !row.contains("Supply")
                && !row.contains("Freight") && row.contains("Cargo")==carrying,"courier ledger "+row);
        if (loss) {
            check(row.contains("HomeLoss",Tag.TAG_BYTE) && row.getByte("HomeLoss")==1 && order.waiting()
                    && !row.contains("Manifest") && !row.contains("ReturnedRotten"),"missing loss marker "+row);
            var repaired=disk.chest(WORK).getCompound("NeoForgeData");
            check(repaired.size()==1 && repaired.getCompound(HomeBuild.STAMP).equals(order.save()),
                    "old receiving stamp or missing restored order "+repaired);
        }
        if (carrying) {
            var cargo=row.getCompound("Cargo");
            check(cargo.getString("id").equals(PANE) && cargo.getInt("count")==4
                    && cargo.getCompound("components").isEmpty(),"wrong detached stack "+cargo);
        }
        var witness=disk.chest(BASE.offset(2,0,6)).getCompound("NeoForgeData").getCompound("FrontierFreight18Witness");
        var first=new HomeBuild.Order(order.town,OWNER,CORE,WORK,order.origin,order.supply,106);
        check(witness.getUUID("Canopy").equals(canopy) && witness.getCompound("Receipt").equals(first.save())
                && witness.getLong("Signature")!=0,"wrong original order");
        manifest.putUUID("Keeper",trip.keeper());
        manifest.putUUID("KeeperJob",trip.job());
        manifest.putLong("Source",BIN.asLong());
        manifest.putInt("Count",4);
        var from=source.getCompound(CourierOrder.KEY);
        var to=disk.chest(WORK).getCompound("NeoForgeData").getCompound(CourierOrder.KEY);
        for (var endpoint:Set.of("From","To")) {
            boolean pickup=endpoint.equals("From");
            var stamp=witness.getCompound(endpoint);
            check(stamp.getUUID("Order").equals(id) && stamp.getString("Step").equals(pickup?"Taken":"Open")
                    && stamp.getCompound("Irrigation").equals(manifest),"checkpoint "+stamp);
            var actual=pickup?from:to;
            if (loss && !pickup) check(actual.isEmpty(),"delivery into a lost chest "+actual);
            else if (carrying || pickup!=cancel) check(actual.equals(stamp),"unchanged endpoint "+actual);
            else check(actual.getUUID("Order").equals(id) && actual.getString("Step").equals(cancel?"Returned":"Delivered")
                    && !actual.contains("Irrigation"),"closed endpoint "+actual);
        }
    }

    private static void wages(HomeDiskChecks disk,SettlementJournal journal,SettlementRoster.Town town,
                              HomeBuild.Order order,HomeSupply.Trip trip) throws Exception {
        var book=journal.book;
        long core=CORE.asLong();
        int n=order.waiting()?2:3;
        var original=order.origin.worker();
        var gone=book.account(original);
        var npcs=disk.entities();
        check(town.vacancies().size()==2 && town.residents().size()==n-1 && town.resident(original)==null
                && !npcs.containsKey(original) && gone.status()==SettlementPayroll.Status.CLOSED
                && gone.reason()==SettlementPayroll.Reason.NO_HOME && gone.lastPaidRev()==1
                && !book.held(core) && book.paidTotal(core)==64L*n && book.writtenOff(core)==0
                && book.accounts(core).size()==n && disk.coins(TILL)==256-n*64,"payroll or contracts");
        var job=town.vacancy(order.origin.job());
        check(job.role().equals("builder") && job.work()==WORK.asLong() && job.bed()==HEAD.asLong()
                && town.municipal(trip.keeper(),trip.job()) && town.vacancy(trip.job()).work()==BIN.asLong()
                && town.vacancy(trip.job()).role().equals("warehouse_keeper"),"work anchors");
        disk.bed(HEAD.south(2));
        if (order.waiting()) check(disk.air(HEAD) && disk.air(HEAD.west()),"old bed still present");
        else {
            disk.bed(HEAD);
            check(!order.worker().equals(original) && town.municipal(order.worker(),job.id())
                    && order.call.start()-order.origin.start()>=SettlementRoles.get().homeGraceTicks,"successor");
        }
        for (var pay:book.accounts(core)) {
            check(pay.paidTotal()==64 && pay.advance()==64 && pay.advancePending() && pay.settledDay()==gone.settledDay()
                    && pay.unpaidTotal()==0 && pay.owed()==0,"advance "+pay);
            if (pay.npc().equals(original)) continue;
            boolean keeper=pay.npc().equals(trip.keeper());
            check((keeper || pay.npc().equals(order.worker())) && pay.lastPaidRev()==(keeper?2:3)
                    && pay.status()==SettlementPayroll.Status.OPEN && pay.reason()==SettlementPayroll.Reason.NONE,"debit "+pay);
            var npc=npcs.get(pay.npc());
            check(npc!=null,"missing employee "+pay.npc());
            var home=npc.getCompound("Navigation").getCompound("Home");
            var at=new BlockPos(home.getInt("X"),home.getInt("Y"),home.getInt("Z"));
            check(at.distManhattan(keeper?HEAD.south(2):HEAD)==1 && at.getY()==HEAD.getY(),"employee home "+at);
            location(npcs,pay.npc(),at);
        }
        var proof=TreasuryReceipts.read(disk.chunk(TILL).getCompound("neoforge:attachments")
                .getCompound("frontier:payroll_receipt"),core);
        check(proof!=null && proof.equals(journal.evidence(town).save().getCompound("Proof"))
                && book.compatible(core,SettlementPayroll.readSnapshot(proof)) && proof.getLong("Treasury")==TILL.asLong(),
                "journal or cash receipt mismatch");
        var debit=PayrollEvidence.Intent.load(proof.getCompound("Debit"));
        check(debit.advance() && debit.due()==64 && debit.contract().equals(order.waiting()?trip.keeper():order.worker())
                && debit.vacancy().equals(order.waiting()?trip.job():job.id()),"last cash debit "+debit);
    }

    public static void main(String[] args) throws Exception {
        check(args.length==2 && Set.of("carry","receive","cancel","loss").contains(args[0]),"carry|receive|cancel|loss world/data");
        String mode=args[0];
        boolean carrying=mode.equals("carry"),initial=carrying || mode.equals("loss");
        var data=Path.of(args[1]).toAbsolutePath();
        var disk=new HomeDiskChecks(data.getParent());
        var raw=read(data,"territory");
        String dim=raw.getString("Dimension");
        check(dim.equals("minecraft:overworld"),"wrong dimension");
        raw.putString("Dimension","offline");
        var land=Territory.load(null,raw);
        var journal=new SettlementJournal(data.resolve("frontier_settlement_journal.dat"),dim,
                SettlementRoster.decode(read(data,"settlement_roster"),dim),SettlementPayroll.load(read(data,"settlement_payroll"),null));
        var town=journal.roster.town(CORE.asLong());
        var core=disk.blockEntity(CORE,"frontier:factoria_core");
        check(!land.quarantined() && !journal.roster.quarantined() && !journal.book.quarantined() && town!=null
                && journal.consistent(town) && town.owner().equals(OWNER) && town.treasury()==TILL.asLong()
                && core.getLong("Turnover")==8 && core.getUUID("Owner").equals(OWNER),"town, books or sales");
        var parcel=land.at(SITE);
        var order=land.homeOrder(parcel.id());
        check(land.homeOrders().size()==1 && PLAN.equals(land.home(order.id())) && parcel.state()==Territory.State.RESERVED
                && order.town.equals(town.id()) && order.owner.equals(OWNER) && order.core.equals(CORE) && order.chest.equals(WORK)
                && !order.installing && !order.complete && order.paused!=initial && order.revision==(initial?0:2)
                && order.total==106 && order.done==(initial?0:1) && order.shipped==order.done
                && order.supply.trips().size()==1 && order.call.job().equals(order.origin.job()),"home contract");
        var trip=order.supply.trips().getFirst();
        var canopy=land.at(BIN);
        var cert=land.certificate(canopy.id());
        check(canopy.town().equals(town.id()) && canopy.owner().equals(OWNER) && cert.bins().getFirst().equals(BIN)
                && cert.first().enabled() && !cert.second().enabled() && cert.inspector().equals(order.origin.worker())
                && cert.vacancy().equals(order.origin.job()) && trip.seal().equals(cert.first().seal())
                && trip.from().equals(BIN) && trip.count()==4 && trip.stock()==4 && trip.slot()==5
                && trip.item().equals(PANE),"canopy or trip");
        var source=bin(disk,BIN,cert.first());
        bin(disk,BIN.east(2),cert.second());
        shipment(mode,data,disk,order,trip,canopy.id(),source);
        stock(disk,order);
        wages(disk,journal,town,order,trip);
        System.out.println("PASS freight "+mode+" order="+order.id()+" trip="+order.supply.order(order.id(),0)
                +" cargo="+(carrying?4:0)+" stock="+(initial?0:4)+" done="+order.done+" paid="+journal.book.paidTotal(CORE.asLong()));
    }
}
