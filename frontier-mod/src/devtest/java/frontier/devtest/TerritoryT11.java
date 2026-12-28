package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import frontier.LandSurvey;
import frontier.SettlementRoster;
import frontier.Territory;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.LandBook.Action.*;
import static frontier.LandBook.NONE;
import static frontier.devtest.SupplyTest.*;

/** Disposable world. All plans, bookings, releases and survey edits go through the signed-in book. */
@EventBusSubscriber(modid="frontier_devtest")
public final class TerritoryT11 {
    private static final BlockPos A=BASE.offset(20,0,4),B=A.east(5),EDGE=B.west(),BARREL=EDGE.south(5);
    private static int clock,blocked;
    private static boolean running;
    private static String outcome="T11 idle";
    private static UUID neighbor,previous;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-t11-test").requires(s->s.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (running || clock!=0) return 0;
            level=c.getSource().getServer().overworld();
            if (!SettlementRoster.get(level).towns().isEmpty()) return 0;
            running=true;
            outcome="T11 START";
            c.getSource().sendSuccess(()->Component.literal(outcome),false);
            return 1;
        }));
        cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(outcome+" ticks="+clock),false);
            return outcome.contains("PASS")?1:0;
        }));
        e.getDispatcher().register(cmd);
    }

    private static CompoundTag page(LandBook.Action action,BlockPos a,BlockPos b,UUID id,long revision,int choice,
                                    boolean success) throws Exception {
        var before=owner.containerMenu;
        var ledger=Territory.get(level);
        var map=LandSurvey.get(level);
        var land=success?null:ledger.save(new CompoundTag(),level.registryAccess());
        var survey=success?null:map.save(new CompoundTag(),level.registryAccess());
        try {
            var menu=new FactoriaCoreMenu(38,owner.getInventory(),CORE);
            owner.containerMenu=menu;
            require(menu.stillValid(owner),"book closed");
            var method=Class.forName("frontier.LandLedger").getDeclaredMethod("page",
                    ServerPlayer.class,BlockPos.class,LandBook.Request.class);
            method.setAccessible(true);
            var q=new LandBook.Request(menu.containerId,action,a,a,b,id,revision,choice);
            var reply=(CompoundTag)method.invoke(null,owner,CORE,q);
            require(reply.getBoolean("Success")==success && reply.contains("Error")!=success,
                    "book "+action+" at "+a+" facing "+choice+" "+reply.getString("Message")+" "+reply.getString("Error"));
            if (!success) {
                require(land.equals(ledger.save(new CompoundTag(),level.registryAccess()))
                        && survey.equals(map.save(new CompoundTag(),level.registryAccess())),"partial change "+action);
                blocked++;
            }
            return reply;
        } finally { owner.containerMenu=before; }
    }

    private static CompoundTag plan(BlockPos p,int turn) throws Exception {
        return page(PLAN,p,p,NONE,0,turn,true);
    }
    private static void book(BlockPos p,int turn,boolean success) throws Exception {
        page(BOOK,p,p,NONE,0,turn,success);
    }
    private static void release(BlockPos p) throws Exception {
        for (var action:new LandBook.Action[]{DEMOLISH,FINISH}) {
            var f=Territory.get(level).at(p);
            page(action,p,p,f.id(),f.version(),0,true);
        }
        require(Territory.get(level).at(p)==null,"not released");
    }

    private static void setup() throws Exception {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(FARM);
        level.players().add(owner);
        for (var p:BlockPos.betweenClosed(BASE.offset(0,-2,-3),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        Wave3Post.seed(level,owner,CORE);
        var c=context();
        c.core().setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        level.setBlock(BARREL,Blocks.BARREL.defaultBlockState(),3);
        page(FOUND,BASE,BASE.offset(31,0,15),NONE,0,0,true);
        var land=Territory.get(level);
        for (var feet:new BlockPos[]{EDGE,B}) {
            level.setBlock(feet.below(),Blocks.DIRT.defaultBlockState(),3);
            land.field(c.town().id(),OWNER,OWNER,Set.of(feet.below()),null,true);
        }
        book(A,0,false);
        release(EDGE);
        book(B,0,false);
        // Only a label changed. The reviewed volume still protects its empty northern cell.
        for (var use:new LandSurvey.Use[]{LandSurvey.Use.PRIVATE,LandSurvey.Use.STORAGE}) {
            var f=LandSurvey.get(level).at(BARREL);
            page(REVISE,BARREL,BARREL.north(),f.id(),f.version(),use.ordinal(),true);
            require(plan(A,0).getInt("Issues")>0,"renaming granted a warehouse");
            book(A,0,false);
        }
        var f=LandSurvey.get(level).at(BARREL);
        page(REVISE,BARREL,BARREL,f.id(),f.version(),LandSurvey.Use.PRIVATE.ordinal(),true);
        require(plan(A,0).getInt("Issues")==0,"empty cell not excluded");
        book(A,0,true);
        var id=land.at(A).id();
        book(B,0,false);
        release(B);
        require(land.at(A).id().equals(id),"neighbor decree released A");
        book(B,0,true);
        neighbor=land.at(B).id();
    }

    private static BlockPos rotated(int turn,int x,int y,int z) {
        return switch (turn) {
            case 0 -> A.offset(x,y,z);
            case 1 -> A.offset(-z,y,x);
            case 2 -> A.offset(-x,y,-z);
            case 3 -> A.offset(z,y,-x);
            default -> throw new AssertionError();
        };
    }

    private static void wrong(BlockPos corner,int turn,UUID id) throws Exception {
        var q=plan(corner,turn);
        require(q.getInt("Issues")>0 && !q.hasUUID("Booking"),"offered wrong cancellation "+corner+" "+turn);
        page(WITHDRAW,corner,corner,id,0,turn,false);
    }

    private static void check(int turn) throws Exception {
        var land=Territory.get(level);
        if (turn!=0) book(A,turn,true);
        var id=land.at(A).id();
        var preview=plan(A,turn);
        require(preview.getUUID("Booking").equals(id),"no exact withdrawal");
        var expected=new HashSet<BlockPos>();
        for (int x=0;x<5;x++) for (int d=-2;d<=4;d++) {
            if (d<0 && (x==0 || x==4)) continue;
            for (int y=d<0?-1:-2;y<=(d<0?2:3);y++) expected.add(rotated(turn,x,y,d));
        }
        require(expected.size()==174 && expected.equals(land.at(A).cells())
                && expected.stream().allMatch(p->land.at(p).id().equals(id)),"rotated volume "+turn);
        var columns=new HashSet<Long>();
        for (var p:expected) columns.add(p.atY(0).asLong());
        var footprint=preview.getLongArray("Footprint");
        require(columns.size()==31 && footprint.length==31
                && java.util.Arrays.stream(footprint).allMatch(columns::remove) && columns.isEmpty(),"drawing "+turn);
        for (int j=1;j<=3;j++) wrong(A,(turn+j)%4,id);
        wrong(A.above(3),turn,id);
        wrong(A.below(2),turn,id);
        wrong(rotated(turn,1,0,0),turn,id);
        wrong(rotated(turn,2,0,-2),turn,id);
        page(WITHDRAW,A,A,neighbor,0,turn,false);
        if (previous!=null) page(WITHDRAW,A,A,previous,0,turn,false);
        page(WITHDRAW,A,A,id,0,turn,true);
        require(expected.stream().allMatch(p->land.at(p)==null)
                && land.at(B).id().equals(neighbor) && land.at(B).cells().size()==174
                && LandSurvey.get(level).at(BARREL).use()==LandSurvey.Use.PRIVATE,"crossed borders "+turn);
        previous=id;
        trace("T11 turn="+turn+" cells=174 columns=31 neighbor="+neighbor);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (!running) return;
        try {
            if (++clock==1) force(true);
            if (clock<90) return;
            if (clock==90) {setup();return;}
            if (clock<=94) {check(clock-91);return;}
            page(WITHDRAW,B,B,neighbor,0,0,true);
            outcome="FRONTIER T11 PASS turns=4 cells=174 columns=31 neighbor=intact stale=blocked refused="+blocked;
        } catch (Throwable err) {
            outcome="ASSERTFAIL T11 "+err;
            err.printStackTrace();
        }
        running=false;
        trace(outcome);
        if (owner!=null) level.players().remove(owner);
        force(false);
    }

    private static void force(boolean active) {
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,active);
    }
}
