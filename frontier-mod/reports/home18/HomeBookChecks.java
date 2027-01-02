package frontier;

import com.google.gson.JsonParser;
import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import static frontier.HomeRequest.Action.*;

public final class HomeBookChecks {
    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static HomeRequest request(BlockPos from, BlockPos to) {
        return new HomeRequest(81,HomeRequest.View.STAFF,from,to,0,0,0,REVIEW,0);
    }
    private static HomeStaff.Terms terms(BlockPos from,BlockPos to,long before,long after) {
        return new HomeStaff.Terms(REBIND,"",to,null,null,null,from.asLong(),null,before,64,64,null,null,after);
    }
    private static void rebind() {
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
        System.out.println("PASS rebind: offer, address, balances, occupied bed and treasury claims");
    }

    private static void withdraw() {
        var roster=new SettlementRoster();
        var core=new BlockPos(0,70,0);
        var work=core.east(4);
        var bed=core.south(2);
        var town=roster.ensure(core.asLong(),new UUID(33,1));
        roster.treasury(town,core.north().asLong());
        roster.addHome(town,bed.asLong());
        var q=new HomeRequest(81,HomeRequest.View.WITHDRAW,work,bed,0,0,0,REVIEW,0);
        var hiring=new HomeRequest(81,HomeRequest.View.STAFF,work,bed,0,0,0,REVIEW,0);
        for (String role:java.util.List.of("builder","artisan","cook")) {
            var job=roster.addVacancy(town,role,bed.asLong(),work.asLong(),"minecraft:chest",64);
            check((HomeStaff.unfilled(roster,town,work)!=null)==!role.equals("cook"),"vacancy scope");
            var close=new HomeBook.Offer(town.id(),q,95,500,CLOSE_JOB,null,null,null,null,null,job);
            check(close.matches(q.with(CLOSE_JOB,95),town.id(),1)
                    && !close.matches(hiring.with(CLOSE_JOB,95),town.id(),1)
                    && !close.matches(q.with(CANCEL,95),town.id(),1)
                    && !close.matches(q.with(INVITE,95),town.id(),1)
                    && !close.matches(q.with(CLOSE_JOB,95),town.id(),500),"close scope");
            roster.closeVacancy(town,job.id());
            check(town.freeHome(bed.asLong()) && roster.claimed(bed.asLong()) && !roster.claimed(work.asLong())
                    && town.treasury()==core.north().asLong(),"close released wrong claim");
        }
        var job=roster.addVacancy(town,"artisan",bed.asLong(),work.asLong(),"minecraft:chest",64);
        var npc=new UUID(33,2);
        roster.reserve(town,job.id(),npc,64,1);
        for (var phase:java.util.List.of(SettlementRoster.Phase.values())) {
            if (phase!=SettlementRoster.Phase.PENDING) roster.transition(town,npc,town.resident(npc).phase(),phase);
            check(HomeStaff.unfilled(roster,town,work)==null && !town.freeHome(bed.asLong()),"occupied "+phase);
            try { roster.closeVacancy(town,job.id()); throw new AssertionError("closed "+phase); }
            catch (IllegalArgumentException expected) {}
        }
        roster.release(town,npc);
        check(job.equals(HomeStaff.unfilled(roster,town,work)) && !town.freeHome(bed.asLong()),"after departure");
        roster.closeVacancy(town,job.id());
        var replacement=roster.addVacancy(town,"artisan",bed.asLong(),work.asLong(),"minecraft:chest",64);
        check(!job.equals(HomeStaff.unfilled(roster,town,work)) && !replacement.id().equals(job.id()),"vacancy replay");
        System.out.println("PASS vacant job, all resident phases protected, bed retained, new identity");
    }

    private static void protocol() throws Exception {
        var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        var town=new UUID(18,99);
        var plan=new HomePlan(new BlockPos(-102,79,63),Direction.NORTH,"oak");
        check(HomeRequest.View.SITE.ordinal()==0 && HomeRequest.View.STAFF.ordinal()==1,"legacy views");
        check(ADVANCE.ordinal()==10 && PAUSE.ordinal()==11 && RESUME.ordinal()==12 && REASSIGN.ordinal()==13 && RECALL.ordinal()==14 && RESTORE.ordinal()==15 && WRITE_OFF.ordinal()==16
                && CLOSE_JOB.ordinal()==17 && HomeRequest.View.WITHDRAW.ordinal()==5
                && RELEASE_HOME.ordinal()==18 && HomeRequest.View.RELEASE.ordinal()==6
                && REHOUSE.ordinal()==19 && HomeRequest.View.REHOUSE.ordinal()==7,
                "append-only crew controls");
        int count=0;
        try {
            for (var view:HomeRequest.View.values()) for (var action:HomeRequest.Action.values())
                for (int facing=0;facing<4;facing++) for (int wood=0;wood<2;wood++) {
                    var q=new HomeRequest(81,view,plan.corner(),plan.head(),facing,wood,12,action,Long.MIN_VALUE);
                    HomeRequest.CODEC.encode(buf,q);
                    check(q.equals(HomeRequest.CODEC.decode(buf)) && !buf.isReadable(),"codec "+q);
                    count++;
                }
        } finally {buf.release();}
        int roads=0;
        for (int facing=0;facing<4;facing++) for (int wood=0;wood<2;wood++) for (boolean pane:new boolean[]{false,true}) {
            var face=Direction.fromYRot(facing*90+180);
            for (int length=3;length<=12;length++) {
                var wanted=new HomePlan(plan.corner(),face,wood==0?"oak":"birch",pane,length);
                var view=HomeRequest.View.project(pane,true);
                var road=new HomeRequest(81,view,wanted.corner(),wanted.end(),facing,wood,0,REVIEW,0);
                check(HomeBook.project(road).equals(wanted),"road "+road);
                var bid=new HomeBook.Offer(town,road,89,500,BOOK,null,wanted,null,null,null,null);
                check(!bid.matches(new HomeRequest(81,view,road.a(),road.b().relative(face),facing,wood,0,BOOK,89),town,4)
                        && !bid.matches(new HomeRequest(81,HomeRequest.View.project(pane,false),road.a(),road.b(),facing,wood,0,BOOK,89),town,4)
                        && bid.matches(road.with(BOOK,89),town,4),"road replay");
                roads++;
            }
        }
        System.out.println("PASS "+roads+" road drafts, corners, endpoint binding, no downgrade");
        var read=new HomeRequest(81,HomeRequest.View.SITE,plan.corner(),plan.head(),0,0,0,REVIEW,0);
        var offer=new HomeBook.Offer(town,read,89,500,SIGN,null,plan,new UUID(21,2),null,null,null);
        var sign=read.with(SIGN,89);
        var decree=new HomeRequest(81,HomeRequest.View.RELEASE,plan.corner(),plan.head(),0,0,0,REVIEW,0);
        var ask=new HomeRequest(81,HomeRequest.View.REHOUSE,plan.corner(),plan.head(),0,0,0,REVIEW,0);
        var alternate=new HomeRequest(81,ask.view(),ask.a(),ask.b(),0,0,1,REVIEW,0);
        var agree=new HomeBook.Offer(town,ask,96,500,REHOUSE,null,plan,new UUID(21,2),null,null,null);
        check(agree.matches(ask.with(REHOUSE,96),town,12)
                && !agree.matches(ask.with(REHOUSE,96),town,500)
                && !agree.matches(ask.with(MOVE,96),town,12)
                && !agree.matches(ask.with(RELEASE_HOME,96),town,12)
                && !agree.matches(alternate.with(REHOUSE,96),town,12)
                && !agree.matches(read.with(REHOUSE,96),town,12),"relocation consent scope");
        for (int mask=0;mask<8;mask++) for (int trip:new int[]{-1,15,16,17})
            check(HomeRelocation.accepts((mask&1)>0,(mask&2)>0,(mask&4)>0,16,trip)
                    ==(mask==3 && (trip==15 || trip==16)),"resident reply");
        var release=new HomeBook.Offer(town,decree,87,500,RELEASE_HOME,null,plan,new UUID(21,2),null,null,null);
        check(release.matches(decree.with(RELEASE_HOME,87),town,499)
                && !release.matches(decree.with(CANCEL,87),town,499)
                && !release.matches(read.with(RELEASE_HOME,87),town,499)
                && !release.matches(decree.with(RELEASE_HOME,87),town,500)
                && !release.matches(decree.with(RELEASE_HOME,87),new UUID(3,5),499)
                && !offer.matches(read.with(RELEASE_HOME,89),town,499),"house decree scope");
        check(offer.matches(sign,town,499) && offer.matches(read.with(CANCEL,89),town,499),"review");
        check(!offer.matches(new HomeRequest(81,HomeRequest.View.PANES,read.a(),read.b(),0,0,0,SIGN,89),town,4),
                "different glazing on signed offer");
        check(!offer.matches(sign,town,500) && !offer.matches(sign,new UUID(1,2),100)
                && !offer.matches(sign.with(SIGN,90),town,4) && !offer.matches(sign.with(MOVE,89),town,4)
                && !offer.matches(new HomeRequest(82,read.view(),read.a(),read.b(),0,0,0,SIGN,89),town,4)
                && !offer.matches(new HomeRequest(81,read.view(),read.a(),read.b(),1,0,0,SIGN,89),town,4)
                && !offer.matches(new HomeRequest(81,read.view(),read.a(),read.b(),0,1,0,SIGN,89),town,4)
                && !offer.matches(new HomeRequest(81,read.view(),read.a(),read.b().north(),0,0,0,SIGN,89),town,4)
                && !offer.matches(new HomeRequest(81,read.view(),read.a().above(),read.b(),0,0,0,SIGN,89),town,4)
                && !offer.matches(new HomeRequest(81,read.view(),read.a(),read.b(),0,0,1,SIGN,89),town,4),"scope");
        var staff=new HomeRequest(81,HomeRequest.View.STAFF,plan.corner(),plan.head(),0,0,1,REVIEW,0);
        var other=new HomeRequest(81,HomeRequest.View.STAFF,plan.corner(),plan.head(),0,0,0,REVIEW,0);
        check(HomeStaff.profession(staff.index()).equals("artisan") && HomeStaff.profession(other.index()).equals("builder"),
                "signed profession");
        for (int bad:new int[]{-1,2,Integer.MAX_VALUE}) {
            try { HomeStaff.profession(bad); throw new AssertionError("unlisted profession"); }
            catch (IllegalArgumentException expected) {}
        }
        for (var action:java.util.List.of(OPEN,INVITE,HIRE,ADVANCE)) {
            var hiring=new HomeBook.Offer(town,staff,94,500,action,null,null,null,null,null,null);
            check(hiring.matches(staff.with(action,94),town,12)
                    && !hiring.matches(other.with(action,94),town,12)
                    && !hiring.matches(staff.with(action,94),town,500)
                    && !hiring.matches(staff.with(CANCEL,94),town,12),"profession substitution "+action);
        }
        System.out.println("PASS builder and artisan signatures, invalid professions denied");
        var change=new HomeAssignment.Change(REASSIGN,2,new UUID(20,1),new UUID(20,2),new UUID(20,3),
                null,11,56,"hammer");
        var selected=new HomeRequest(81,read.view(),read.a(),read.b(),0,0,1,REVIEW,0);
        var swap=new HomeBook.Offer(town,selected,88,500,REASSIGN,null,plan,new UUID(21,2),null,null,null,change,null,null);
        check(swap.matches(selected.with(REASSIGN,88),town,12)
                && !swap.matches(selected.with(CANCEL,88),town,12) && !swap.matches(selected.with(RESUME,88),town,12)
                && !swap.matches(selected.with(PAUSE,88),town,12) && !swap.matches(read.with(REASSIGN,88),town,12)
                && !swap.matches(selected.with(REASSIGN,88),town,500),"manual signature substitution");
        var recall=new HomeBook.Offer(town,read,91,500,RECALL,null,plan,new UUID(21,2),null,null,null,null,
                new HomeDelivery.Recall(new UUID(22,1),CourierJob.Phase.RESERVED,null),null);
        check(recall.matches(read.with(RECALL,91),town,12)
                && !recall.matches(selected.with(RECALL,91),town,12) && !recall.matches(read.with(CANCEL,91),town,12)
                && !recall.matches(read.with(PAUSE,91),town,12) && !offer.matches(read.with(RECALL,89),town,12),
                "recall limited to reviewed shipment");
        var repair=new HomeBook.Offer(town,read,92,500,RESTORE,null,plan,new UUID(21,2),null,null,null,null,null,
                new HomeRepair.Offer(null,new CompoundTag(),null,null,null));
        check(repair.matches(read.with(RESTORE,92),town,12)
                && !repair.matches(selected.with(RESTORE,92),town,12) && !repair.matches(read.with(RESTORE,92),town,500)
                && !repair.matches(read.with(CANCEL,92),town,12) && !repair.matches(read.with(RECALL,92),town,12)
                && !repair.matches(read.with(RESUME,92),town,12) && !recall.matches(read.with(RESTORE,91),town,12),
                "restore bound to offer, owner and current worker");
        var writeOff=new HomeBook.Offer(town,read,93,500,WRITE_OFF,null,plan,new UUID(21,2),null,null,null,null,null,
                new HomeRepair.Offer(null,new CompoundTag(),CourierJob.Phase.CARRYING,new UUID(22,1),null));
        check(writeOff.matches(read.with(WRITE_OFF,93),town,12)
                && !writeOff.matches(selected.with(WRITE_OFF,93),town,12) && !writeOff.matches(read.with(WRITE_OFF,93),town,500)
                && !writeOff.matches(read.with(RESTORE,93),town,12) && !writeOff.matches(read.with(RECALL,93),town,12)
                && !writeOff.matches(read.with(CANCEL,93),town,12) && !repair.matches(read.with(WRITE_OFF,92),town,12)
                && !recall.matches(read.with(WRITE_OFF,91),town,12),"separate loss confirmation");
        var glass=MarketCatalog.bundled().plan(VisitorRules.ROLE_TRADER_SUPPLIER,0).lots().stream()
                .filter(lot->!lot.buyback() && lot.result().item().equals("tfc:poured_glass")).findFirst().orElseThrow();
        check(glass.result().count()==4 && glass.price()==24 && glass.payments().equals(java.util.List.of(
                new MarketCatalog.StackSpec("numismatics:sprocket",1),new MarketCatalog.StackSpec("numismatics:bevel",1))),
                "opening supplier offer for glazing");
        for (String lang:new String[]{"ru_ru","en_us"}) {
            var entries=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/frontier/lang/"+lang+".json"))).getAsJsonObject();
            for (var key:java.util.List.of("role_builder","role_artisan","switch_role","artisan_help",
                    "glass_lot","ask","ask_help","relocate","relocate_help","to_bed","from_bed",
                    "rebind_help","confirm_open_artisan","confirm_hire_artisan","withdraw","withdraw_help","decree","decree_help","confirm_stop_home"))
                check(entries.has("frontier.home."+key),lang+key);
            for (var action:HomeRequest.Action.values()) if (action!=REVIEW) {
                var key=action.name().toLowerCase(java.util.Locale.ROOT);
                check(entries.has("frontier.home."+(action==OPEN?"open_job":key)) && entries.has("frontier.home.confirm_"+key),lang+key);
            }
        }
        System.out.println("PASS home requests="+count+" signatures, stale, swapped, two locales");
    }

    static CompoundTag read(Path root,String name) throws Exception {
        return NbtIo.readCompressed(root.resolve("frontier_"+name+".dat"),NbtAccounter.create(32L<<20)).getCompound("data");
    }

    /** Read actual stopped D4 data. Substitute only the dimension label in an in-memory copy for offline Territory. */
    private static void yard(Path data) throws Exception {
        var original=read(data,"territory");
        String dim=original.getString("Dimension");
        check(dim.equals("minecraft:overworld"),"D4 dimension");
        var copy=original.copy();
        copy.putString("Dimension","offline");
        var t=Territory.load(null,copy);
        var journal=new SettlementJournal(data.resolve("frontier_settlement_journal.dat"),dim,
                SettlementRoster.decode(read(data,"settlement_roster"),dim),
                SettlementPayroll.load(read(data,"settlement_payroll"),null));
        var core=new BlockPos(1606,201,1611);
        var town=journal.roster.town(core.asLong());
        check(town!=null && journal.consistent(town) && journal.book.paidTotal(core.asLong())==64,"D4 ledger");
        var id=t.yard(core);
        var yard=t.parcel(id);
        check(yard.cells().size()==1521 && yard.town().equals(town.id()) && yard.owner().equals(town.owner()),"D4 title");
        try {
            t.reserveHome(town.id(),town.owner(),new HomePlan(t.yardLayout(id).at(5,1,10),Direction.NORTH,"oak"));
            throw new AssertionError("home on yard");
        } catch (IllegalArgumentException expected) {check(expected.getMessage().contains(id.toString()),"wrong conflict");}
        var plan=new HomePlan(new BlockPos(1626,200,1604),Direction.NORTH,"birch");
        var booking=t.reserveHome(town.id(),town.owner(),plan);
        var loaded=Territory.load(null,t.save(new CompoundTag(),null));
        check(id.equals(loaded.yard(core)) && yard.equals(loaded.parcel(id)) && plan.equals(loaded.home(booking)),"D4 continuity");
        loaded.cancelHome(booking,town.owner());
        var after=loaded.save(new CompoundTag(),null);
        after.putString("Dimension",dim);
        check(after.equals(original) && read(data,"territory").equals(original),"old map altered");
        System.out.println("PASS D4 disk id="+id+" yard=1521 hired="+town.residents().size()+" paid=64 collision=denied new=reserved/cancelled");
    }
    public static void main(String[] args) throws Exception {
        check(PrivatePayroll.privateTitle("courier").equals("Частный курьер")
                && PrivatePayroll.privateTitle(PrivatePayroll.ROLE).equals("Частный кладовщик"),"private tenant titles");
        protocol();
        rebind();
        withdraw();
        if (args.length==1) yard(Path.of(args[0]));
    }
}
