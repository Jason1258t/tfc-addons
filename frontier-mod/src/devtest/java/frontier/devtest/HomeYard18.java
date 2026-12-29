package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.HomeRequest.Action.*;
import static frontier.devtest.Home18.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable copy of D4. No edited ledger, worker position, yard, building progress or coins. */
@EventBusSubscriber(modid="frontier_devtest")
public final class HomeYard18 {
    private static final UUID YARD=UUID.fromString("1835673a-9ebf-4699-9451-2ef7319963f6");
    private static final BlockPos FIRST=BASE.offset(22,0,3), SECOND=BASE.offset(22,0,5),
            FOOT=BASE.offset(20,0,4), TILL=KitchenK4Test.TILL;
    private static final String HAMMER="tfc:metal/hammer/copper";
    private static final String PREFIX="FRONTIER HOME18 YARD ";
    private static String mode,result="IDLE";
    private static int clock,stage,since;
    private static UUID first,second,worker,tenant;
    private static final HomePlan OAK=new HomePlan(BASE.offset(26,0,2),Direction.WEST,"oak",false,6),
            BIRCH=new HomePlan(BASE.offset(30,0,9),Direction.SOUTH,"birch",true,4);

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-home18-yard").requires(s->s.hasPermission(4));
        for (String step:new String[]{"pair","reload","consent"}) cmd.then(Commands.literal(step).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            mode=step;result="RUNNING";
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result+" tick="+clock+" stage="+stage),true);
            return 1;
        })));
    }

    private static HomeRequest site(HomePlan plan,int i) {
        return new HomeRequest(81,HomeRequest.View.project(plan.panes(),true),plan.corner(),plan.end(),
                plan==OAK?3:2,plan==OAK?0:1,i,REVIEW,0);
    }
    private static void staff(BlockPos pos,HomeRequest.Action action) {
        accept(offer(new HomeRequest(81,HomeRequest.View.STAFF,pos,FOOT.east(),0,0,0,REVIEW,0),action));
    }
    private static UUID employ(BlockPos work) {
        for (var action:new HomeRequest.Action[]{OPEN,INVITE,HIRE,ADVANCE}) staff(work,action);
        var npc=byWork(work);
        require(SettlementPayroll.get(level).account(npc).paidTotal()==64,"advance");
        return npc;
    }
    private static void yard(int sales,int paid,int coins) {
        require(YARD.equals(YardLand.registered(level,CORE)) && Territory.get(level).parcel(YARD).cells().size()==1521
                && context().core().isActivePost() && LandDevelopment.limit(context())==16384,"yard changed");
        require(context().core().turnover()==sales && SettlementPayroll.get(level).paidTotal(CORE.asLong())==paid
                && SettlementService.balance(context())==coins,"turnover, payroll or cash "+sales+"/"+paid+"/"+coins);
    }

    private static void prepare() throws Exception {
        yard(2,64,64);
        StandCalendar.set(level,2000);
        for (int visit=1;visit<=3;visit++) {
            sell(false,true);
            var inv=owner.getInventory();
            var till=chest(TILL);
            int next=0;
            for (int i=0;i<inv.getContainerSize();i++) if (!inv.getItem(i).isEmpty()) {
                while (!till.getItem(next).isEmpty()) next++;
                till.setItem(next++,inv.removeItemNoUpdate(i));
            }
            yard(2+visit*5,64,64+64*visit);
        }
        for (var p:new BlockPos[]{FOOT,FOOT.east(),FIRST,SECOND}) require(level.isEmptyBlock(p),"occupied "+p);
        var bed=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
        level.setBlock(FOOT,bed.setValue(BedBlock.PART,BedPart.FOOT),2);
        level.setBlock(FOOT.east(),bed.setValue(BedBlock.PART,BedPart.HEAD),2);
        for (var p:new BlockPos[]{FIRST,SECOND}) level.setBlock(p,Blocks.CHEST.defaultBlockState(),3);
        staff(FOOT,HomeRequest.Action.BED);
        worker=employ(FIRST);
        yard(17,128,192);
        var land=Territory.get(level);
        for (var plan:new HomePlan[]{OAK,BIRCH}) {
            var q=site(plan,0);
            var terms=page(q);
            require(terms.getBoolean("Yard") && terms.getBoolean("Second") && terms.getInt("Road")==plan.road()
                    && terms.getLong("End")==plan.end().asLong(),"road to yard "+terms);
            accept(offer(q,BOOK));
            require(plan.equals(land.home(land.at(plan.corner()).id())),"deed");
        }
        first=land.at(OAK.corner()).id();
        second=land.at(BIRCH.corner()).id();
        sign(OAK,115);
        require(!"SIGN".equals(page(site(BIRCH,0)).getString("Next")),"simultaneous work");
    }

    private static void sign(HomePlan plan,int steps) {
        var box=chest(FIRST);
        require(box.isEmpty(),"stock left over");
        box.setItem(0,item(HAMMER));
        int slot=2;
        for (var e:plan.bill().entrySet()) {
            var stack=item(e.getKey());
            int count=e.getValue();
            while (count>0) {
                int n=Math.min(count,stack.getMaxStackSize());
                box.setItem(slot++,stack.copyWithCount(n));
                count-=n;
            }
        }
        var q=site(plan,0);
        var p=page(q);
        require(p.getInt("Local")==steps && p.getInt("Total")==steps && p.getInt("Wage")==64
                && p.getLong("Work")==FIRST.asLong() && p.getInt("Durability")>steps
                && p.getInt("Shipment")==0 && p.getInt("Missing")==0,"quote "+p);
        accept(offer(q,SIGN));
        yard(17,128,192);
    }

    private static void move(HomePlan plan,UUID npc) {
        int n=page(site(plan,0)).getInt("Choices");
        for (int i=0;i<n;i++) {
            var q=site(plan,i);
            if (!npc.equals(page(q).getUUID("Candidate"))) continue;
            accept(offer(q,MOVE));
            var moved=page(q);
            require(moved.getUUID("Occupant").equals(npc)
                    && Arrays.stream(moved.getLongArray("FreeBeds")).anyMatch(p->p==FOOT.east().asLong()),"bed not freed "+moved);
            return;
        }
        throw new AssertionError("no tenant "+npc);
    }

    private static void stock(BlockPos pos,int damage) {
        var box=chest(pos);
        require(box.getItem(0).is(item(HAMMER).getItem()) && box.getItem(0).getDamageValue()==damage,"wear "+pos);
        for (int i=1;i<box.getContainerSize();i++) require(box.getItem(i).isEmpty(),"unused materials "+pos);
    }
    private static void checkPair(boolean nextDay) {
        yard(17,nextDay?256:192,nextDay?64:128);
        stock(FIRST,109);
        stock(SECOND,115);
        require(context().town().freeHome(FOOT.east().asLong()) && context().town().residences().size()==3
                && HomeBuild.progress(level,first)==115 && HomeBuild.progress(level,second)==109,"households");
        HomeResidenceProbe.pair(owner,CORE,first,worker,second,tenant);
    }

    private static HomeRequest tenantPage(HomePlan plan,HomeRequest.View view) {
        return new HomeRequest(81,view,plan.corner(),plan.end(),0,0,0,REVIEW,0);
    }

    /** Branch from a copy of PAIR. One spare fixture bed and two real private chest placements. */
    private static void consent() {
        var c=context();
        var town=c.town();
        var extra=BASE.offset(23,0,8);
        var work=BASE.offset(20,0,-3);
        var cash=BASE.offset(23,0,-3);
        for (var p:new BlockPos[]{extra,extra.east(),work,cash})
            require(level.isEmptyBlock(p) && Territory.get(level).at(p)==null,"occupied fixture "+p);
        var firstContract=town.residence(worker).contract();
        var secondContract=town.residence(tenant).contract();
        accept(offer(tenantPage(OAK,HomeRequest.View.REHOUSE),REHOUSE));
        bed(extra);
        accept(offer(tenantPage(BIRCH,HomeRequest.View.REHOUSE),REHOUSE));
        require(town.residence(worker).bed()==FOOT.east().asLong() && town.residence(tenant).bed()==extra.east().asLong()
                && firstContract.equals(town.residence(worker).contract()) && secondContract.equals(town.residence(tenant).contract())
                && town.freeHome(OAK.head().asLong()) && town.freeHome(BIRCH.head().asLong()),"municipal reassignment");
        require(level.setBlock(work,Blocks.CHEST.defaultBlockState(),3),"farm fixture");
        HomeResidenceProbe.closedRoom(c,BIRCH,()->SettlementService.approveFarm(c,BIRCH.head(),work));
        var pending=SettlementService.approveFarm(c,BIRCH.head(),work);
        require(!town.freeHome(BIRCH.head().asLong()),"no farm reservation");
        var door=(DoorBlock)level.getBlockState(BIRCH.door()).getBlock();
        try {
            door.setOpen(null,level,level.getBlockState(BIRCH.door()),BIRCH.door(),false);
            require(SettlementService.status(c).lines().anyMatch(line->line.contains(pending.toString())
                    && line.contains("Откройте дверь")),"approval bypassed arrival check");
        } finally {
            door.setOpen(null,level,level.getBlockState(BIRCH.door()),BIRCH.door(),true);
        }
        SettlementService.cancelFarm(c,pending);
        require(town.freeHome(BIRCH.head().asLong()) && level.removeBlock(work,false),"farm release");
        for (var p:new BlockPos[]{work,cash}) {
            near(p);
            owner.getInventory().selected=7;
            owner.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,item("minecraft:chest"));
            PrivateEmployment.placeChest(context(),p);
        }
        near(CORE);
        HomeResidenceProbe.closedRoom(c,BIRCH,()->PrivateEmployment.sign(c,BIRCH.head(),work,cash));
        var npc=PrivateEmployment.sign(c,BIRCH.head(),work,cash);
        var before=town.residence(npc);
        var pay=PrivateEmployment.view(c,npc);
        var release=tenantPage(BIRCH,HomeRequest.View.RELEASE);
        var ask=tenantPage(BIRCH,HomeRequest.View.REHOUSE);
        require(!HomeBook.page(owner,release).getBoolean("Success") && page(site(BIRCH,0)).getBoolean("Ask"),
                "occupied house released");
        var agreement=offer(ask,REHOUSE);
        require(!HomeBook.page(owner,ask.with(RELEASE_HOME,agreement.signature())).getBoolean("Success")
                && !HomeBook.page(owner,agreement).getBoolean("Success") && before.equals(town.residence(npc)),
                "substituted consent");
        accept(offer(ask,REHOUSE));
        var after=town.residence(npc);
        var decline=page(tenantPage(OAK,HomeRequest.View.REHOUSE));
        require(!decline.contains("Signature") && decline.getString("Status").startsWith("Отказ.")
                && after.bed()==OAK.head().asLong() && after.contract().equals(before.contract())
                && after.work()==before.work() && after.since()==before.since()
                && pay.equals(PrivateEmployment.view(c,npc)) && town.freeHome(BIRCH.head().asLong()),"refusal "+decline);
        accept(offer(release,RELEASE_HOME));
        require(Territory.get(level).home(second)==null && BIRCH.complete(level)
                && npc.equals(HomeResidence.occupant(town,OAK.head())),"manual clearance");
        yard(17,256,64);
        result="CONSENT PASS municipal=2 private=1 swapped=denied longer=denied released=1 till=64 npc="+npc;
    }

    private static void run() throws Exception {
        if (clock<90) return;
        if (clock==90) {
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            level.players().add(owner);
            near(CORE);
            owner.containerMenu=new FactoriaCoreMenu(81,owner.getInventory(),CORE);
            if (mode.equals("pair")) prepare();
            else {
                first=Territory.get(level).at(OAK.corner()).id();
                second=Territory.get(level).at(BIRCH.corner()).id();
                worker=byWork(FIRST);tenant=byWork(SECOND);
                checkPair(false);
                StandCalendar.set(level,2000);
                stage=3;
            }
            since=clock;
        }
        if (stage<2) {
            var id=stage==0?first:second;
            var plan=stage==0?OAK:BIRCH;
            int steps=stage==0?115:109;
            if (clock%200==0) System.out.println(PREFIX+stage+" "+HomeBuild.status(context(),id)+" "+level.getEntity(worker).position());
            require(clock-since<14000,"build timeout "+HomeBuild.status(context(),id));
            if (HomeBuild.progress(level,id)!=steps || !plan.complete(level)
                    || Territory.get(level).parcel(id).state()!=Territory.State.ACTIVE) return;
            stock(FIRST,steps);
            yard(17,128,192);
            if (stage==0) {
                move(OAK,worker);
                chest(SECOND).setItem(0,chest(FIRST).removeItemNoUpdate(0));
                sign(BIRCH,109);
            } else {
                tenant=employ(SECOND);
                move(BIRCH,tenant);
                checkPair(false);
                StandCalendar.set(level,13000);
            }
            stage++;since=clock;
            return;
        }
        require(clock-since<1000,"route timeout "+stage);
        if (clock%20!=0 || !HomeResidenceProbe.arrived(owner,CORE,first,worker,stage!=3)
                || !HomeResidenceProbe.arrived(owner,CORE,second,tenant,stage!=3)) return;
        if (stage==3) {
            if (SettlementPayroll.get(level).paidTotal(CORE.asLong())!=256) return;
            checkPair(true);
            if ("consent".equals(mode)) {
                consent();
                return;
            }
            StandCalendar.set(level,13000);
            stage++;since=clock;
            return;
        }
        checkPair(stage==4);
        result=(stage==2?"PAIR PASS":"RELOAD PASS")+" done=115+109 sales=17 paid="+(stage==2?192:256)
                +" till="+SettlementService.balance(context())+" ids="+first+","+second+" npc="+worker+","+tenant;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL stage="+stage+" "+failure;
            failure.printStackTrace();
        }
        if (owner!=null) {owner.containerMenu=owner.inventoryMenu;level.players().remove(owner);}
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
        org.slf4j.LoggerFactory.getLogger("frontier").info(PREFIX+result);
    }
}
