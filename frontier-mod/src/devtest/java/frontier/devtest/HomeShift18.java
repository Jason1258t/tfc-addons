package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.storage.ServerLevelData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.HomeRequest.Action.*;
import static frontier.devtest.Home18.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable overworld. Supply both vacancies equally, then track the chest chosen by the first signature. */
@EventBusSubscriber(modid="frontier_devtest")
public final class HomeShift18 {
    private static final String PREFIX="FRONTIER HOME18 SHIFT ", HAMMER="tfc:metal/hammer/copper";
    private static final BlockPos TILL=BASE.offset(2,0,4), FIRST=BASE.offset(12,0,3), SECOND=FIRST.south(2);
    private static final HomePlan PLAN=new HomePlan(BASE.offset(15,0,3),Direction.NORTH,"oak");
    private static String result="IDLE";
    private static int clock,stage,since;
    private static BlockPos source,other,foot;
    private static UUID id,signer,substitute,job,successor;
    private static long signedAt;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-home18-shift").requires(s->s.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (!result.equals("IDLE")) return 0;
            level=c.getSource().getServer().overworld();
            result="RUNNING";
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result+" tick="+clock+" stage="+stage),true);
            return 1;
        })));
    }

    private static HomeRequest site(int index) {
        return new HomeRequest(81,HomeRequest.View.SITE,PLAN.corner(),PLAN.end(),0,0,index,REVIEW,0);
    }

    static void staff(BlockPos work,BlockPos bed,HomeRequest.Action... actions) {
        var q=new HomeRequest(81,HomeRequest.View.STAFF,work,bed,0,0,0,REVIEW,0);
        for (var action:actions) accept(offer(q,action));
    }

    static void placeBed(BlockPos at) {
        var state=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
        level.setBlock(at,state.setValue(BedBlock.PART,BedPart.FOOT),2);
        level.setBlock(at.east(),state.setValue(BedBlock.PART,BedPart.HEAD),2);
    }

    private static void employ(BlockPos work,BlockPos pillow,HomePlan plan) {
        level.setBlock(work,Blocks.CHEST.defaultBlockState(),3);
        placeBed(pillow);
        staff(pillow,pillow,HomeRequest.Action.BED);
        staff(work,pillow,OPEN,INVITE,HIRE,ADVANCE);
        var box=chest(work);
        box.setItem(0,item(HAMMER));
        int slot=2;
        for (var entry:plan.bill().entrySet()) {
            var stack=item(entry.getKey());
            int count=entry.getValue();
            while (count>0) {
                int n=Math.min(count,stack.getMaxStackSize());
                box.setItem(slot++,stack.copyWithCount(n));
                count-=n;
            }
        }
    }

    static void money(int paid) {
        var wages=SettlementPayroll.get(level);
        require(!wages.held(CORE.asLong()) && wages.paidTotal(CORE.asLong())==paid
                && SettlementService.balance(context())==256-paid,"payroll or treasury "+paid);
    }

    private static HomeRequest select(UUID npc,BlockPos workplace,HomeRequest.Action action) {
        int count=page(site(0)).getInt("Builders");
        for (int i=1;i<count;i++) {
            var q=site(i);
            var p=page(q);
            if (!npc.equals(p.getUUID("Builder"))) continue;
            require(p.getLong("BuilderWork")==workplace.asLong() && p.getLong("Work")==source.asLong()
                    && action.name().equals(p.getString("Next")),"different worker or stock "+p);
            if (action==REASSIGN) require(signer.equals(p.getUUID("Current")) && p.getBoolean("Paused"),"lost pause "+p);
            return q;
        }
        throw new AssertionError("manual choice missing "+npc+" of "+count);
    }

    static void crew(HomePlan plan) {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        level.players().add(owner);
        near(CORE);
        StandCalendar.set(level,2000);
        for (var p:BlockPos.betweenClosed(BASE.offset(0,-1,-3),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        Wave3Post.seed(level,owner,CORE);
        LandCommand.found(owner,CORE,BASE.north(3),BASE.offset(31,0,15));
        owner.containerMenu=new FactoriaCoreMenu(81,owner.getInventory(),CORE);
        level.setBlock(TILL,Blocks.CHEST.defaultBlockState(),3);
        staff(TILL,TILL,TREASURY);
        for (int i=0;i<4;i++) chest(TILL).setItem(i,item(SPUR).copyWithCount(64));
        employ(FIRST,BASE.offset(7,0,2),plan);
        employ(SECOND,BASE.offset(7,0,4),plan);
        money(128);
    }

    private static void prepare() {
        crew(PLAN);
        accept(offer(site(0),BOOK));
        id=Territory.get(level).at(PLAN.corner()).id();
        var auto=page(site(0));
        require("SIGN".equals(auto.getString("Next")) && auto.getInt("Builders")>=2,"automatic quote "+auto);
        other=BlockPos.of(auto.getLong("Work"));
        require(other.equals(FIRST) || other.equals(SECOND),"unknown chest");
        substitute=byWork(other);
        require(substitute.equals(auto.getUUID("Builder")),"automatic employee "+auto);
        source=other.equals(FIRST)?SECOND:FIRST;
        signer=byWork(source);
        job=context().town().resident(substitute).vacancy();
        foot=BlockPos.of(context().town().vacancy(job).bed()).west();
        var q=select(signer,source,SIGN);
        var stale=offer(q,SIGN);
        require(!HomeBook.page(owner,site(0).with(SIGN,stale.signature())).getBoolean("Success")
                && HomeBuild.progress(level,id)==-1,"signature reused for another index");
        signedAt=level.getGameTime();
        accept(offer(q,SIGN));
        verify(0,signer,false,0);
    }

    private static void verify(int done,UUID worker,boolean paused,int revision) {
        var p=page(site(0));
        var stamp=chest(source).getPersistentData().getCompound("FrontierHomeBuild");
        require(HomeBuild.progress(level,id)==done && p.getInt("Done")==done && p.getLong("Work")==source.asLong()
                && p.getBoolean("Paused")==paused && id.equals(p.getUUID("Booking")),"order "+p);
        if (done<106) require(worker.equals(p.getUUID("Current")) && (paused?"RESUME":"PAUSE").equals(p.getString("Next")),
                "current worker or next action "+p);
        require(id.equals(stamp.getUUID("Order")) && worker.equals(stamp.getUUID("Worker"))
                && stamp.getInt("Done")==done && stamp.getLong("Chest")==source.asLong()
                && !chest(other).getPersistentData().contains("FrontierHomeBuild"),"receipt "+stamp);
        var town=context().town();
        require(stamp.getLong("Revision")==revision && stamp.getBoolean("Paused")==paused
                && stamp.getUUID("Job").equals(town.resident(worker).vacancy()),"assignment "+stamp);
        if (revision>0) {
            var origin=stamp.getCompound("Origin");
            require(origin.getUUID("Booking").equals(id) && origin.getUUID("Worker").equals(signer)
                    && origin.getUUID("Job").equals(town.resident(signer).vacancy())
                    && origin.getLong("Start")==signedAt,"lost signature "+stamp);
        }
        materials(PLAN,106,source,other,done);
    }

    static void materials(HomePlan plan,int total,BlockPos source,BlockPos other,int done) {
        var steps=plan.steps();
        require(steps.size()==total && chest(source).getItem(0).is(item(HAMMER).getItem())
                && chest(source).getItem(0).getDamageValue()==done && chest(other).getItem(0).is(item(HAMMER).getItem())
                && chest(other).getItem(0).getDamageValue()==0,"tool wear "+done);
        plan.bill().forEach((key,n)->{
            var material=item(key).getItem();
            long used=steps.subList(0,done).stream().filter(s->key.equals(s.item())).count();
            require(chest(source).countItem(material)==n-used && chest(other).countItem(material)==n,"materials "+key);
        });
        for (var step:steps.subList(0,done)) for (var part:step.parts())
            require(level.getBlockState(part.pos())==part.state(),"world "+part.pos());
    }

    private static void run() {
        if (clock<90) return;
        if (clock==90) prepare();
        int done=HomeBuild.progress(level,id);
        if (clock%200==0) System.out.println(PREFIX+stage+" "+HomeBuild.status(context(),id));
        if (clock>12800 || stage<7 && clock-since>1400) throw new AssertionError(HomeBuild.status(context(),id));
        switch(stage) {
            case 0 -> {
                if (done<1) return;
                verify(1,signer,false,0);
                accept(offer(site(0),PAUSE));
                verify(1,signer,true,1);
            }
            case 1 -> {
                require(done==1,"progress during pause");
                if (clock-since<80) return;
                verify(1,signer,true,1);
                accept(offer(site(0),RESUME));
                verify(1,signer,false,2);
            }
            case 2 -> {
                if (done<2) return;
                verify(2,signer,false,2);
                accept(offer(site(0),PAUSE));
                accept(offer(select(substitute,other,REASSIGN),REASSIGN));
                verify(2,substitute,false,4);
            }
            case 3 -> {
                if (done<3) return;
                verify(3,substitute,false,4);
                level.setBlock(foot,Blocks.AIR.defaultBlockState(),2);
                level.setBlock(foot.east(),Blocks.AIR.defaultBlockState(),2);
            }
            case 4 -> {
                require(done==3,"continued without housing");
                var resident=context().town().resident(substitute);
                if (resident.missingSince()<0) return;
                // Advance the grace timer only. SettlementService handles both departure and release.
                ((ServerLevelData)level.getLevelData()).setGameTime(level.getGameTime()+SettlementRoles.get().homeGraceTicks);
            }
            case 5 -> {
                require(done==3,"continued before replacement");
                if (context().town().resident(substitute)!=null) return;
                var closed=SettlementPayroll.get(level).account(substitute);
                require(closed.status()==SettlementPayroll.Status.CLOSED && closed.reason()==SettlementPayroll.Reason.NO_HOME
                        && closed.paidTotal()==64 && context().town().vacancy(job).work()==other.asLong(),"departure "+closed);
                placeBed(foot);
                staff(other,foot,INVITE,HIRE);
                successor=byWork(other);
                require(!successor.equals(substitute) && !successor.equals(signer)
                        && context().town().resident(successor).vacancy().equals(job),"new contract");
            }
            case 6 -> {
                require(done==3,"unpaid worker built");
                if (clock-since<80) return;
                money(128);
                var stamp=chest(source).getPersistentData().getCompound("FrontierHomeBuild");
                require(SettlementPayroll.get(level).account(successor).paidTotal()==0
                        && stamp.getUUID("Worker").equals(substitute) && stamp.getLong("Revision")==4,
                        "inherited wages or premature handover "+stamp);
                staff(other,foot,ADVANCE);
                money(192);
            }
            case 7 -> {
                if (done<4) return;
                verify(4,successor,false,5);
            }
            default -> {
                if (done<106 || !PLAN.complete(level) || Territory.get(level).parcel(id).state()!=Territory.State.ACTIVE) return;
                verify(106,successor,false,5);
                money(192);
                for (var npc:new UUID[]{signer,substitute,successor})
                    require(SettlementPayroll.get(level).account(npc).paidTotal()==64,"wage "+npc);
                result="PASS done=106 paid=192 till=64 pausedAt=1 resumedAt=1 manualAt=2 autoAt=3 reason=NO_HOME id="+id
                        +" source="+source.asLong()+" other="+other.asLong()+" workers="+signer+","+substitute+","+successor;
            }
        }
        System.out.println(PREFIX+"stage="+stage+" done="+done+" tick="+clock);
        stage++;
        since=clock;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL stage="+stage+" "+failure;
            failure.printStackTrace();
        }
        if (owner!=null) {owner.containerMenu=owner.inventoryMenu;level.players().remove(owner);}
        for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
        org.slf4j.LoggerFactory.getLogger("frontier").info(PREFIX+result);
    }
}
