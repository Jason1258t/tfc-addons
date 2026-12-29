package frontier;

import java.nio.file.Path;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;

import static frontier.HomeDiskChecks.*;

/** Read one stopped relay world. The job log establishes motion, the on-disk snapshot establishes the exact prefix. */
final class HomeRelayDisk {
    private static final UUID OWNER=new UUID(5,1);
    private static final HomePlan PLAN=new HomePlan(BASE.offset(15,0,6),Direction.NORTH,"oak",false,6);

    private static void stock(HomeDiskChecks disk,Territory land,HomeBuild.Order order,int done) throws Exception {
        var parcel=land.parcel(order.id());
        var occupied=new HashSet<BlockPos>();
        var needed=new TreeMap<String,Integer>();
        var drawing=PLAN.drawing();
        check(drawing.size()==115,"unexpected drawing");
        for (int i=0;i<drawing.size();i++) {
            var step=drawing.get(i);
            if (i>=done) {
                needed.merge(step.item(),1,Integer::sum);
                continue;
            }
            var p=step.pos();
            check(occupied.add(p),"duplicate "+p);
            disk.expect(p,step.item(),step.properties());
            if (p.equals(PLAN.door()) || step.item().equals("minecraft:white_bed")) {
                var other=p.equals(PLAN.door())?p.above():PLAN.head();
                check(occupied.add(other),"duplicate other half "+other);
                var props=new HashMap<>(step.properties());
                if (p.equals(PLAN.door())) props.put("half","upper"); else props.put("part","head");
                disk.expect(other,step.item(),props);
            }
        }
        for (var cell:PLAN.layout()) {
            var p=cell.pos();
            check(land.at(p)==parcel,"missing title "+p);
            if (!occupied.remove(p)) disk.expect(p,p.getY()<BASE.getY()?"minecraft:stone":"minecraft:air",Map.of());
        }
        check(occupied.isEmpty(),"work outside title");
        var box=disk.chest(order.chest);
        check(box.getCompound("NeoForgeData").getCompound(HomeBuild.STAMP).equals(order.save()),"receipt mismatch");
        var amounts=new TreeMap<String,Integer>();
        var slots=new HashSet<Integer>();
        for (var tag:box.getList("Items",Tag.TAG_COMPOUND)) {
            var stack=(CompoundTag)tag;
            int slot=stack.getByte("Slot"),count=stack.getInt("count");
            check(stack.contains("Slot",Tag.TAG_BYTE) && slot>=0 && slot<27 && slot!=1 && slots.add(slot)
                    && count>0,"invalid stock "+stack);
            if (slot==0) check(stack.getString("id").equals("tfc:metal/hammer/copper") && count==1
                    && stack.getCompound("components").getInt("minecraft:damage")==done,"wrong hammer "+stack);
            else amounts.merge(stack.getString("id"),count,Math::addExact);
        }
        check(slots.contains(0) && amounts.equals(needed),"remaining stock "+amounts+" expected "+needed);
    }

    private static void worker(HomeDiskChecks disk,Map<UUID,CompoundTag> npcs,SettlementRoster.Town town,
                               UUID worker,UUID job,BlockPos work) throws Exception {
        var v=town.vacancy(job);
        var head=work.equals(WORK)?BASE.offset(8,0,2):BASE.offset(8,0,4);
        check(town.municipal(worker,job) && town.resident(worker).missingSince()<0 && v!=null
                && v.work()==work.asLong() && v.workBlock().equals("minecraft:chest") && v.role().equals("builder")
                && v.bed()==head.asLong() && !town.freeHome(v.bed()),"wrong employee "+worker);
        disk.bed(head);
        var npc=npcs.get(worker);
        check(npc!=null,"missing NPC "+worker);
        var home=npc.getCompound("Navigation").getCompound("Home");
        var p=new BlockPos(home.getInt("X"),home.getInt("Y"),home.getInt("Z"));
        check(p.distManhattan(head)==1 && p.getY()==head.getY() && disk.air(p) && disk.air(p.above()),"bedside "+home);
        var pos=location(npcs,worker,p);
        check(pos.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(CORE))<40*40,"worker out of area "+pos);
    }

    private static void payroll(HomeDiskChecks disk,SettlementJournal journal,SettlementRoster.Town town,
                                HomeBuild.Order order,UUID second,long day,boolean start) throws Exception {
        var book=journal.book;
        long core=CORE.asLong();
        check(!book.held(core) && book.writtenOff(core)==0 && book.accounts(core).size()==(start?2:3)
                && book.paidTotal(core)==(start?128:192) && disk.coins(TILL)==(start?128:64),"treasury");
        var signer=order.origin.worker();
        for (var pay:book.accounts(core)) {
            boolean left=!start && pay.npc().equals(second);
            boolean replacement=!start && pay.npc().equals(order.worker());
            long debit=order.chest.equals(WORK)?1:2;
            check(pay.paidTotal()==64 && pay.advance()==64 && pay.advanceDay()==(replacement?day+1:day)
                    && pay.advancePending()==replacement && pay.settledDay()==day+1
                    && pay.lastPaidRev()==(replacement?5:pay.npc().equals(signer)?debit:3-debit)
                    && pay.owed()==0 && pay.unpaidTotal()==0
                    && pay.status()==(left?SettlementPayroll.Status.CLOSED:SettlementPayroll.Status.OPEN)
                    && pay.reason()==(left?SettlementPayroll.Reason.NO_HOME:SettlementPayroll.Reason.NONE),
                    "wrong advance "+pay);
        }
        var proof=TreasuryReceipts.read(disk.chunk(TILL).getCompound("neoforge:attachments")
                .getCompound("frontier:payroll_receipt"),core);
        check(proof!=null && proof.getLong("Treasury")==TILL.asLong()
                && proof.equals(journal.evidence(town).save().getCompound("Proof")),"receipt not in treasury chunk");
        var snapshot=SettlementPayroll.readSnapshot(proof);
        var charge=PayrollEvidence.Intent.load(proof.getCompound("Debit"));
        // The D+1 offsets change the ledger, not the physical receipt from day D.
        check(snapshot.rev()==(start?2:5) && book.compatible(core,snapshot) && snapshot.accounts().size()==2
                && snapshot.owner().equals(OWNER) && charge.advance() && charge.due()==64
                && town.municipal(charge.contract(),charge.vacancy()) && charge.period()==(start?day:day+1)
                && (start?charge.tick()<=order.origin.start():charge.contract().equals(order.worker())
                        && charge.tick()<=order.call.start() && snapshot.equals(book.snapshot(core,OWNER))),"receipt "+proof);
    }

    public static void main(String[] args) throws Exception {
        check(args.length==2,"start|change|finish world/data");
        int done=switch(args[0]) {
            case "start" -> 12;
            case "change" -> 56;
            case "finish" -> 115;
            default -> throw new AssertionError("unknown relay phase "+args[0]);
        };
        boolean start=done==12,finished=done==115;
        var data=Path.of(args[1]).toAbsolutePath().normalize();
        var disk=new HomeDiskChecks(data.getParent());
        var raw=HomeBookChecks.read(data,"territory");
        String dim=raw.getString("Dimension");
        check(dim.equals("minecraft:overworld"),"dimension");
        raw.putString("Dimension","offline");
        var land=Territory.load(null,raw);
        var journal=new SettlementJournal(data.resolve("frontier_settlement_journal.dat"),dim,
                SettlementRoster.decode(HomeBookChecks.read(data,"settlement_roster"),dim),
                SettlementPayroll.load(HomeBookChecks.read(data,"settlement_payroll"),null));
        var town=journal.roster.town(CORE.asLong());
        check(!land.quarantined() && !journal.roster.quarantined() && !journal.book.quarantined()
                && town!=null && journal.consistent(town) && land.yard(CORE)==null && OWNER.equals(town.owner())
                && Objects.equals(town.treasury(),TILL.asLong()) && town.vacancies().size()==2 && town.residents().size()==2
                && town.homes().size()==2 && town.residences().size()==2
                && OWNER.equals(disk.blockEntity(CORE,"frontier:factoria_core").getUUID("Owner")),"expected relay post");
        var parcel=land.at(PLAN.corner());
        check(parcel!=null && parcel.cells().size()==PLAN.layout().size() && parcel.owner().equals(OWNER)
                && parcel.state()==(finished?Territory.State.ACTIVE:Territory.State.RESERVED)
                && land.homes(town.id(),OWNER).equals(Map.of(parcel.id(),PLAN)),"wrong house");
        var order=land.homeOrder(parcel.id());
        check(order!=null && order.core.equals(CORE) && order.town.equals(town.id()) && order.owner.equals(OWNER)
                && order.id().equals(parcel.id()) && order.revision==(start?1:5) && order.paused==start
                && order.total==115 && order.done()==done && !order.installing && order.complete()==finished
                && order.supply.trips().isEmpty() && (order.chest.equals(WORK) || order.chest.equals(WORK.south(2))),
                "order does not match "+args[0]);
        var spare=order.chest.equals(WORK)?WORK.south(2):WORK;
        disk.untouched(spare,PLAN);
        stock(disk,land,order,done);
        var npcs=disk.entities();
        var signer=order.origin.worker();
        worker(disk,npcs,town,signer,order.origin.job(),order.chest);
        var other=town.residents().stream().filter(r->!r.npc().equals(signer)).findFirst().orElseThrow();
        worker(disk,npcs,town,other.npc(),other.vacancy(),spare);
        UUID second=other.npc();
        if (start) check(order.call.save().equals(order.origin.save()),"lost manual assignment");
        else {
            var left=journal.book.accounts(CORE.asLong()).stream().filter(a->a.status()==SettlementPayroll.Status.CLOSED).toList();
            check(left.size()==1 && order.worker().equals(other.npc()) && order.call.job().equals(other.vacancy())
                    && order.call.start()-order.origin.start()>=SettlementRoles.get().homeGraceTicks,"missing handover");
            second=left.getFirst().npc();
            check(!npcs.containsKey(second) && town.resident(second)==null,"former employee still present");
        }
        long day=journal.book.account(signer).advanceDay();
        payroll(disk,journal,town,order,second,day,start);
        System.out.println("PASS relay "+args[0]+" done="+done+" remaining="+(115-done)+" rev="+order.revision
                +" id="+order.id()+" source="+order.chest.asLong()+" other="+spare.asLong()+" signer="+signer
                +" second="+second+" job="+other.vacancy()+" successor="+(start?null:other.npc())
                +" day="+day+" signedAt="+order.origin.start()+" town="+town.id()+" firstJob="+order.origin.job());
    }
}
