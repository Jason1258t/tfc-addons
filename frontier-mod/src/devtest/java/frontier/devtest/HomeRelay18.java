package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.HomeRequest.Action.*;
import static frontier.devtest.Home18.*;
import static frontier.devtest.HomeShift18.*;
import static frontier.devtest.SupplyTest.*;

/** Three normal server runs over the same world. Only the player, platform, stock and clock are fixtures. */
@EventBusSubscriber(modid="frontier_devtest")
public final class HomeRelay18 {
    private static final String PREFIX="FRONTIER HOME18 RELAY ", STAMP="FrontierHomeBuild";
    private static final HomePlan PLAN=new HomePlan(BASE.offset(15,0,6),Direction.NORTH,"oak",false,6);
    private static final BlockPos FIRST=BASE.offset(12,0,3), SECOND=FIRST.south(2);
    private static String mode,result="IDLE";
    private static int clock,stage,since,slot;
    private static long signedAt,day;
    private static UUID id,signer,substitute,job,successor;
    private static BlockPos source,other,foot;
    private static Vec3 from;
    private static double distance;
    private static ItemStack withheld;
    private static HomeRequest competing;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-home18-relay").requires(s->s.hasPermission(4));
        for (String step:new String[]{"start","change","finish"}) cmd.then(Commands.literal(step).executes(c->{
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

    private static HomeRequest site(int index) {
        return new HomeRequest(81,HomeRequest.View.ROAD,PLAN.corner(),PLAN.end(),0,0,index,REVIEW,0);
    }

    private static HomeRequest choose(UUID npc,HomeRequest.Action action) {
        int count=page(site(0)).getInt("Builders");
        for (int i=1;i<count;i++) {
            var q=site(i);
            var p=page(q);
            if (!npc.equals(p.getUUID("Builder"))) continue;
            require(p.getInt("BuilderIndex")==i && p.getLong("Work")==source.asLong()
                    && p.getLong("BuilderWork")== (npc.equals(signer)?source:other).asLong(),"builder "+p);
            return offer(q,action);
        }
        throw new AssertionError("no builder "+npc);
    }

    private static CompoundTag stamp() {return chest(source).getPersistentData().getCompound(STAMP);}
    private static Mob mob(UUID npc) {
        require(level.getEntity(npc) instanceof Mob m && m.isAlive(),"missing employee "+npc);
        return (Mob)level.getEntity(npc);
    }
    private static boolean walking(UUID npc) {
        var m=mob(npc);
        return !m.getNavigation().isDone() || m.goalSelector.getAvailableGoals().stream()
                .anyMatch(g->g.getGoal() instanceof PostRoute route && route.state()==PostRoute.State.WALKING);
    }

    private static void workers(BlockPos chest) {
        require(chest.equals(FIRST) || chest.equals(SECOND),"unexpected source "+chest);
        source=chest;
        other=source.equals(FIRST)?SECOND:FIRST;
        signer=byWork(source);
        var second=byWork(other);
        var town=context().town();
        job=town.resident(second).vacancy();
        foot=BlockPos.of(town.vacancy(job).bed()).west();
        require(!job.equals(town.resident(signer).vacancy()) && !second.equals(signer),"two jobs required");
        if (mode.equals("finish")) {
            successor=second;
            var former=SettlementPayroll.get(level).accounts(CORE.asLong()).stream()
                    .filter(a->a.status()==SettlementPayroll.Status.CLOSED).toList();
            require(former.size()==1,"unexpected closed accounts");
            substitute=former.getFirst().npc();
        } else substitute=second;
        day=SettlementPayroll.get(level).account(signer).advanceDay();
    }

    private static void verify(int done,int rev,UUID npc) {
        var land=Territory.get(level);
        var p=page(site(0));
        var s=stamp();
        boolean paused=rev==1 || rev==3;
        require(id.equals(land.at(PLAN.corner()).id()) && PLAN.equals(land.home(id))
                && land.parcel(id).state()==(done==115?Territory.State.ACTIVE:Territory.State.RESERVED)
                && HomeBuild.progress(level,id)==done && p.getInt("Done")==done && p.getInt("Total")==115
                && p.getLong("Work")==source.asLong() && id.equals(p.getUUID("Booking")),"order "+p);
        if (done<115) require(p.getBoolean("Paused")==paused && npc.equals(p.getUUID("Current"))
                && (paused?"RESUME":"PAUSE").equals(p.getString("Next")),"book "+p);
        var signerJob=context().town().resident(signer).vacancy();
        require(id.equals(s.getUUID("Order")) && npc.equals(s.getUUID("Worker"))
                && (npc.equals(signer)?signerJob:job).equals(s.getUUID("Job")) && s.getLong("Revision")==rev
                && s.getLong("Chest")==source.asLong() && s.getBoolean("Paused")==paused
                && !s.getBoolean("Installing") && s.getBoolean("Complete")== (done==115)
                && s.getInt("Done")==done && s.getInt("Total")==115
                && !chest(other).getPersistentData().contains(STAMP),"receipt "+s);
        if (rev>0) {
            var origin=s.getCompound("Origin");
            require(origin.getUUID("Booking").equals(id) && origin.getUUID("Worker").equals(signer)
                    && origin.getUUID("Job").equals(signerJob) && origin.getLong("Start")==signedAt,"original signature "+s);
        }
        materials(PLAN,115,source,other,done);
        var steps=PLAN.steps();
        for (var step:steps.subList(done,115)) for (var part:step.parts())
            require(level.isEmptyBlock(part.pos()),"unexpected partial installation "+part.pos());
    }

    private static void paid(boolean replaced) {
        var book=SettlementPayroll.get(level);
        money(replaced?192:128);
        require(book.accounts(CORE.asLong()).size()==(replaced?3:2) && book.writtenOff(CORE.asLong())==0,"contracts");
        for (var npc:new UUID[]{signer,substitute}) {
            var pay=book.account(npc);
            boolean closed=replaced && npc.equals(substitute);
            require(pay.advanceDay()==day && !pay.advancePending() && pay.settledDay()==day+1 && pay.advance()==64
                    && pay.paidTotal()==64 && pay.owed()==0 && pay.unpaidTotal()==0
                    && pay.status()==(closed?SettlementPayroll.Status.CLOSED:SettlementPayroll.Status.OPEN)
                    && pay.reason()==(closed?SettlementPayroll.Reason.NO_HOME:SettlementPayroll.Reason.NONE),"offset "+pay);
        }
        if (replaced) {
            var pay=book.account(successor);
            require(pay.advanceDay()==day+1 && pay.paidTotal()==64 && pay.advancePending() && pay.advance()==64
                    && pay.lastPaidRev()==5 && pay.owed()==0 && context().town().municipal(successor,job)
                    && context().town().resident(substitute)==null,"successor advance "+pay);
        }
    }

    private static void begin() {
        if (mode.equals("start")) {
            crew(PLAN);
            accept(offer(site(0),BOOK));
            id=Territory.get(level).at(PLAN.corner()).id();
            var quote=page(site(0));
            require("SIGN".equals(quote.getString("Next")) && quote.getLong("Signature")!=0,"automatic bid "+quote);
            var auto=site(0).with(SIGN,quote.getLong("Signature"));
            workers(BlockPos.of(quote.getLong("Work")).equals(FIRST)?SECOND:FIRST);
            require(substitute.equals(quote.getUUID("Builder")),"manual choice must differ");
            var signed=choose(signer,SIGN);
            signedAt=level.getGameTime();
            accept(signed);
            require(!HomeBook.page(owner,auto).getBoolean("Success"),"automatic bid over manual signature");
            verify(0,0,signer);
            from=mob(signer).position();
        } else {
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            level.players().add(owner);
            near(CORE);
            owner.containerMenu=new FactoriaCoreMenu(81,owner.getInventory(),CORE);
            id=Territory.get(level).at(PLAN.corner()).id();
            workers(BlockPos.of(page(site(0)).getLong("Work")));
            signedAt=stamp().getCompound("Origin").getLong("Start");
            boolean finish=mode.equals("finish");
            paid(finish);
            require(Math.floorDiv(level.getDayTime(),24000L)==day+1,"calendar after restart");
            if (finish) {
                verify(56,5,successor);
                from=mob(successor).position();
            } else verify(12,1,signer);
        }
        since=clock;
    }

    private static void next() {stage++;since=clock;}
    private static String ids() {
        return " id="+id+" source="+source.asLong()+" other="+other.asLong()+" signer="+signer+" second="+substitute
                +" job="+job+" successor="+successor+" day="+day+" signedAt="+signedAt;
    }

    private static void start(int done) {
        require(done<=12,"missed pause "+done);
        if (done<12) return;
        if (stage==0) {
            if (!walking(signer)) return;
            require(mob(signer).position().distanceTo(from)>2,"first builder did not travel");
            accept(offer(site(0),PAUSE));
            verify(12,1,signer);
            require(!walking(signer),"route still active after pause");
            StandCalendar.set(level,13000);
            StandCalendar.set(level,2000);
            next();
            return;
        }
        if (clock-since<100) return;
        paid(false);
        verify(12,1,signer);
        result="START PASS paused=12/115 rev=1 paid=128 till=128"+ids();
    }

    private static void change(int done) {
        if (stage>=2) require(done==56,"changed during handover "+done);
        switch (stage) {
            case 0 -> {
                require(done==12,"pause did not persist");
                if (clock-since<80) return;
                verify(12,1,signer);
                paid(false);
                var stale=choose(substitute,REASSIGN);
                var hammer=chest(source).removeItemNoUpdate(0);
                require(!HomeBook.page(owner,stale).getBoolean("Success"),"assigned without hammer");
                chest(source).setItem(0,hammer);
                verify(12,1,signer);
                accept(choose(substitute,REASSIGN));
                verify(12,2,substitute);
                from=mob(substitute).position();
            }
            case 1 -> {
                if (done<56) return;
                verify(56,2,substitute);
                require(mob(substitute).position().distanceTo(from)>2,"manual builder did not travel");
                level.setBlock(foot,Blocks.AIR.defaultBlockState(),2);
                level.setBlock(foot.east(),Blocks.AIR.defaultBlockState(),2);
            }
            case 2 -> {
                var old=context().town().resident(substitute);
                if (old.missingSince()<0) return;
                accept(offer(site(0),PAUSE));
                verify(56,3,substitute);
                ((ServerLevelData)level.getLevelData()).setGameTime(level.getGameTime()+SettlementRoles.get().homeGraceTicks);
            }
            case 3 -> {
                if (context().town().resident(substitute)!=null) return;
                var closed=SettlementPayroll.get(level).account(substitute);
                require(closed.status()==SettlementPayroll.Status.CLOSED && closed.reason()==SettlementPayroll.Reason.NO_HOME,
                        "departure "+closed);
                placeBed(foot);
                staff(other,foot,INVITE,HIRE);
                successor=byWork(other);
                require(!successor.equals(substitute) && !successor.equals(signer) && context().town().municipal(successor,job)
                        && SettlementPayroll.get(level).account(successor).paidTotal()==0,"transferred wage or job");
                staff(other,foot,ADVANCE);
                paid(true);
            }
            case 4 -> {
                if (clock-since<80) return;
                verify(56,3,substitute);
                // Withdraw the real receipt only during this synchronous negative check. Never edit it.
                var resume=offer(site(0),RESUME);
                var data=chest(source).getPersistentData();
                var receipt=data.getCompound(STAMP);
                data.remove(STAMP);
                try {
                    var denied=HomeBook.page(owner,resume);
                    require(!denied.getBoolean("Success") && denied.getString("Error").contains("квитанция")
                            && HomeBuild.progress(level,id)==56 && !data.contains(STAMP),"unproven resume "+denied);
                } finally {data.put(STAMP,receipt);}
                verify(56,3,substitute);
                accept(offer(site(0),RESUME));
                verify(56,4,substitute);
                var box=chest(source);
                slot=2;
                while (slot<box.getContainerSize() && box.getItem(slot).isEmpty()) slot++;
                require(slot<box.getContainerSize(),"empty stock");
                withheld=box.removeItem(slot,1);
            }
            case 5 -> {
                if (clock-since<60) return;
                require(stamp().getLong("Revision")==4 && HomeBuild.status(context(),id).contains("материалы"),
                        "unexpected shortage "+HomeBuild.status(context(),id));
                var box=chest(source);
                var rest=box.getItem(slot);
                require(rest.isEmpty() || ItemStack.isSameItemSameComponents(rest,withheld),"stock identity");
                if (!rest.isEmpty()) withheld.grow(rest.getCount());
                box.setItem(slot,withheld);
                withheld=ItemStack.EMPTY;
                verify(56,4,substitute);
                competing=choose(signer,REASSIGN);
            }
            case 6 -> {
                if (stamp().getLong("Revision")==4) return;
                require(!HomeBook.page(owner,competing).getBoolean("Success"),"stale request replaced automatic successor");
                verify(56,5,successor);
                paid(true);
                from=mob(successor).position();
            }
            case 7 -> {
                if (!walking(successor) || mob(successor).distanceToSqr(from)<.16) return;
                verify(56,5,successor);
                level.players().remove(owner);
            }
            case 8 -> {
                if (clock-since<30) return;
                require(!walking(successor) && HomeBuild.status(context(),id).contains("владельца"),"ownerless route");
                level.players().add(owner);
                verify(56,5,successor);
                from=mob(successor).position();
            }
            default -> {
                if (!walking(successor) || mob(successor).distanceToSqr(from)<.16) return;
                verify(56,5,successor);
                paid(true);
                result="CHANGE PASS in-transit=56/115 rev=5 paid=192 till=64 pos="+mob(successor).position()+ids();
            }
        }
        next();
    }

    private static void finish(int done) {
        var current=mob(successor).position();
        distance+=current.distanceTo(from);
        from=current;
        if (done<115) return;
        verify(115,5,successor);
        paid(true);
        require(PLAN.complete(level) && distance>8,"remaining work");
        result="FINISH PASS done=115/115 built=59 rev=5 paid=192 till=64 traveled="+distance+ids();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            if (clock<90) return;
            if (clock==90) begin();
            int done=HomeBuild.progress(level,id);
            if (clock%200==0) System.out.println(PREFIX+mode+" stage="+stage+" "+HomeBuild.status(context(),id));
            if (clock>12400 || stage>=2 && clock-since>1400) throw new AssertionError(HomeBuild.status(context(),id));
            switch (mode) {
                case "start" -> start(done);
                case "change" -> change(done);
                case "finish" -> finish(done);
            }
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL mode="+mode+" stage="+stage+" "+failure;
            failure.printStackTrace();
        }
        if (owner!=null) {owner.containerMenu=owner.inventoryMenu;level.players().remove(owner);}
        for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
        org.slf4j.LoggerFactory.getLogger("frontier").info(PREFIX+result);
    }
}
