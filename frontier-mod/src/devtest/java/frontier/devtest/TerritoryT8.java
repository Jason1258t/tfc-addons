package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import frontier.LandBook.Action;
import frontier.LandSurvey.Use;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** The book's real server handler, with a FakePlayer in an isolated stand world. No network or GUI emulation. */
@EventBusSubscriber(modid="frontier_devtest")
public final class TerritoryT8 {
    private static final BlockPos LOW=BASE.north(3), HIGH=BASE.offset(31,0,15);
    private static final BlockPos ROW=BASE.offset(28,0,4), LATE=ROW.south(2), FIRST=ROW.south(9);
    private static final BlockPos ANGLE=SOIL.above(), WATER=SOIL.south(2), SECOND=SOIL.east(3);
    private static final String WITNESS="FrontierT8Fixture";
    private static final int SOUTH=2;
    private static String scenario,outcome="T8 not started";
    private static int blocked;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var test=Commands.literal("frontier-t8-test").requires(src->src.hasPermission(4));
        for (String action:List.of("seed","resume")) test.then(Commands.literal(action).executes(c->{
            if (scenario!=null || ticks!=0) return 0;
            level=c.getSource().getServer().overworld();
            if (SettlementRoster.get(level).towns().isEmpty()!=action.equals("seed")) return 0;
            scenario=action;
            outcome="T8 START "+action;
            c.getSource().sendSuccess(()->Component.literal(outcome),false);
            return 1;
        }));
        test.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(outcome+" phase="+phase+" ticks="+ticks),false);
            return outcome.contains("PASS")?1:0;
        }));
        event.getDispatcher().register(test);
    }

    private static CompoundTag page(Action action,BlockPos a,BlockPos b,UUID id,long version,int choice,boolean accept)
            throws Exception {
        var land=Territory.get(level);
        var map=LandSurvey.get(level);
        var before=accept?null:land.save(new CompoundTag(),level.registryAccess());
        var survey=accept?null:map.save(new CompoundTag(),level.registryAccess());
        var previous=owner.containerMenu;
        var menu=new FactoriaCoreMenu(38,owner.getInventory(),CORE);
        owner.containerMenu=menu;
        try {
            require(menu.stillValid(owner),"book out of range");
            var method=Class.forName("frontier.LandLedger").getDeclaredMethod("page",
                    ServerPlayer.class,BlockPos.class,LandBook.Request.class);
            method.setAccessible(true);
            var q=new LandBook.Request(menu.containerId,action,a,a,b,id,version,choice);
            var reply=(CompoundTag)method.invoke(null,owner,menu.corePos(),q);
            require(reply.getBoolean("Success")==accept && reply.contains("Error")!=accept,
                    "book "+action+" expected="+accept+" got="+reply.getString("Message")+" "+reply.getString("Error"));
            if (!accept) {
                require(before.equals(land.save(new CompoundTag(),level.registryAccess()))
                        && survey.equals(map.save(new CompoundTag(),level.registryAccess())),"partial change "+action);
                trace("T8 refused "+action+" "+reply.getString("Error"));
                blocked++;
            }
            return reply;
        } finally { owner.containerMenu=previous; }
    }

    private static CompoundTag inspect(BlockPos p) throws Exception {
        return page(INSPECT,p,p,LandBook.NONE,0,0,true);
    }
    private static void revise(CompoundTag card,BlockPos a,BlockPos b,Use use,boolean allow) throws Exception {
        page(REVISE,a,b,card.getUUID("Finding"),card.getLong("Version"),use.ordinal(),allow);
    }
    private static void decree(Action action,CompoundTag card,boolean allow) throws Exception {
        page(action,ANGLE,ANGLE,card.getUUID("Parcel"),card.getLong("Version"),0,allow);
    }
    private static void blockedSite() throws Exception {
        var plan=page(PLAN,ANGLE,ANGLE,LandBook.NONE,0,SOUTH,true);
        require(plan.getInt("Issues")>0 && plan.hasUUID("Holder") && plan.getUUID("Holder").equals(OWNER)
                && plan.getString("Message").contains("поле"),"missing field conflict "+plan.getString("Message"));
        page(BOOK,ANGLE,ANGLE,LandBook.NONE,0,SOUTH,false);
    }

    private static CompoundTag privateTag() throws Exception {
        var marker=PrivateEmployment.class.getDeclaredMethod("marker",UUID.class,UUID.class,long.class);
        marker.setAccessible(true);
        return (CompoundTag)marker.invoke(null,context().town().id(),OWNER,FIRST.asLong());
    }

    private static void setup() throws Exception {
        for (var p:BlockPos.betweenClosed(LOW.below(2),HIGH.below()))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        near(FARM);
        Wave3Post.seed(level,owner,CORE);
        context().core().setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        for (var p:BlockPos.betweenClosed(ROW.west(),ROW.east())) level.setBlock(p,Blocks.BARREL.defaultBlockState(),3);
        // Pre-map fixture with an existing title, not a new claim through the survey.
        level.setBlock(FIRST,Blocks.CHEST.defaultBlockState(),3);
        chest(FIRST).getPersistentData().put("FrontierPrivate",privateTag());
        chest(FIRST).setItem(0,new ItemStack(Items.STICK,7));
        chest(FIRST).setChanged();
        var preview=page(PREVIEW,LOW,HIGH,LandBook.NONE,0,0,true);
        require(preview.getInt("Area")==0 && LandSurvey.get(level).at(FIRST)==null,"preview claimed property");
        var found=page(FOUND,LOW,HIGH,LandBook.NONE,0,0,true);
        require(found.getInt("Area")==608,"wrong boundary");
        var initial=inspect(FIRST);
        require(initial.getInt("Use")==Use.STORAGE.ordinal(),"unrecognised chest");
        revise(initial,FIRST,FIRST.above(),Use.PRIVATE,true);
        var barrels=inspect(ROW);
        require(barrels.getLong("First")==ROW.west().asLong() && barrels.getLong("Last")==ROW.east().asLong(),
                "barrels not grouped");
        revise(barrels,ROW,FIRST,Use.MILL,false);
        revise(barrels,ROW,ROW.east(4),Use.MILL,false);
        // This chest appeared after founding. It was never part of the three original traces.
        level.setBlock(LATE,Blocks.CHEST.defaultBlockState(),3);
        chest(LATE).setItem(0,new ItemStack(Items.PAPER,9));
        chest(LATE).setChanged();
        require(LandSurvey.get(level).at(LATE)==null,"unexpected earlier survey");
        revise(barrels,LATE.above(),ROW,Use.MILL,true);
        revise(barrels,ROW,ROW,Use.ROAD,false);
        page(SCAN,ROW.west(),LATE.east().above(),LandBook.NONE,0,0,true);
        checkContour();

        bed(HOME);
        level.setBlock(CITY,Blocks.CHEST.defaultBlockState(),3);
        level.setBlock(FARM,Blocks.CHEST.defaultBlockState(),3);
        SettlementService.bindTreasury(context(),CITY);
        chest(CITY).setItem(0,item(SPUR).copyWithCount(11));
        FreeFarmCounter.rate(owner,CORE,1000);
        farmer=SettlementService.approveFarm(context(),HOME,FARM);
    }

    private static void checkContour() throws Exception {
        var map=LandSurvey.get(level);
        var main=map.at(ROW);
        require(main.reviewed() && main.use()==Use.MILL && main.version()==2 && main.equals(map.at(LATE))
                && main.equals(map.at(LATE.above())) && main.traces().equals(java.util.Set.of(ROW))
                && !map.at(ROW.west()).reviewed() && !map.at(ROW.east()).reviewed()
                && !map.at(ROW.west()).id().equals(map.at(ROW.east()).id()),"split or reviewed volume lost");
        var card=inspect(LATE);
        require(card.getUUID("Finding").equals(main.id()) && card.getLong("Version")==2
                && card.getInt("Use")==Use.MILL.ordinal() && card.getLong("First")==ROW.asLong()
                && card.getLong("Last")==LATE.above().asLong(),"incorrect saved card");
        goods();
    }

    private static void goods() throws Exception {
        require(chest(FIRST).countItem(Items.STICK)==7 && chest(LATE).countItem(Items.PAPER)==9
                && privateTag().equals(chest(FIRST).getPersistentData().get("FrontierPrivate"))
                && chest(LATE).getPersistentData().isEmpty() && LandSurvey.get(level).at(FIRST).use()==Use.PRIVATE
                && Territory.get(level).at(FIRST)==null && Territory.get(level).at(LATE)==null,
                "survey altered inventories or title");
    }

    private static CompoundTag proof(int food) {
        var map=LandSurvey.get(level);
        var land=Territory.get(level);
        var row=new CompoundTag();
        row.putUUID("Town",context().town().id());
        row.putUUID("Finding",map.at(ROW).id());
        row.putUUID("Left",map.at(ROW.west()).id());
        row.putUUID("Right",map.at(ROW.east()).id());
        row.putUUID("Private",map.at(FIRST).id());
        row.putUUID("Field",land.at(SOIL).id());
        row.putUUID("Water",land.at(WATER).id());
        row.putUUID("Neighbour",land.at(SECOND).id());
        row.putUUID("Decree",land.at(SOIL).order());
        row.putInt("Food",food);
        return row;
    }

    private static boolean seed() throws Exception {
        var c=context();
        var land=Territory.get(level);
        if (phase==0) {
            if (c.town().independent(farmer)==null) return false;
            plot(SOIL);
            Earthworks.plan(owner,CORE,farmer,SOIL,SOIL,0,100,null,true);
            decree(DEMOLISH,inspect(ANGLE),false);
            phase=1;
        }
        if (phase==1) {
            if (!Earthworks.status(owner,CORE,farmer,false).contains("Готово")) return false;
            chest(FARM).setItem(1,item(SEED));
            FieldWork.assign(owner,CORE,farmer,SOIL,FIELD);
            decree(DEMOLISH,inspect(ANGLE),false);
            phase=2;
        }
        var view=FieldWork.view(level,farmer);
        require(!view.phase().equals("HELD"),"field held "+view);
        if (phase==2 && view.phase().equals("GROW") && ++wait>=22) {
            mature(ANGLE);
            phase=3;
        }
        if (!view.phase().equals("DONE")) return false;
        int food=chest(FARM).countItem(item(FOOD).getItem());
        require(phase==3 && food>0 && food==view.food() && level.isEmptyBlock(ANGLE),"crop tally "+view);
        Earthworks.status(owner,CORE,farmer,true);
        level.setBlock(SOIL,Blocks.DIRT.defaultBlockState(),3);
        level.setBlock(WATER,Blocks.WATER.defaultBlockState(),3);
        level.setBlock(SECOND,Blocks.DIRT.defaultBlockState(),3);
        land.field(c.town().id(),OWNER,farmer,List.of(SOIL),WATER,true);
        land.field(c.town().id(),OWNER,farmer,List.of(SECOND),WATER,true);
        blockedSite();
        revise(inspect(ROW),ROW,SOIL,Use.STORAGE,false);
        var field=inspect(ANGLE);
        decree(FINISH,field,false);
        decree(DEMOLISH,field,true);
        decree(DEMOLISH,field,false);
        // Simulate an out-of-band obstruction. The decree cannot clear the chest or its goods.
        level.setBlock(ANGLE,Blocks.CHEST.defaultBlockState(),3);
        chest(ANGLE).setItem(0,new ItemStack(Items.FLINT,3));
        chest(ANGLE).setChanged();
        decree(FINISH,inspect(ANGLE),false);
        var witness=level.getBlockEntity(ROW.west());
        var ids=proof(food);
        witness.getPersistentData().put(WITNESS,ids);
        witness.setChanged();
        outcome="FRONTIER T8 SEED PASS "+ids+" blocked="+blocked+" width=3 late=covered";
        return true;
    }

    private static void narrow() throws Exception {
        checkContour();
        var map=LandSurvey.get(level);
        var old=inspect(ROW);
        revise(old,ROW,ROW,Use.WORKSHOP,true);
        // Crucially, inspect before doing another scan. This was an unprotected gap before T8.
        var late=map.at(LATE);
        require(late!=null && !late.reviewed() && late.use()==Use.STORAGE && late.traces().equals(java.util.Set.of(LATE))
                && !late.id().equals(map.at(ROW).id()) && map.at(LATE.above())==null
                && map.at(ROW.south())==null && map.at(ROW).use()==Use.WORKSHOP,
                "narrowing lost new chest or retained empty space");
        revise(old,ROW,LATE,Use.STORAGE,false);
        revise(inspect(ROW),ROW,LATE,Use.STORAGE,false);
        var card=inspect(LATE);
        require(card.getUUID("Finding").equals(late.id()) && card.getLong("Version")==1,"missing new card");
        revise(card,LATE,LATE.above(),Use.PRIVATE,true);
        page(STORE,LATE,LATE,LandBook.NONE,0,0,false);
        page(SCAN,ROW.west(),LATE.east().above(),LandBook.NONE,0,0,true);
        require(map.at(ROW).version()==3 && map.at(LATE).reviewed() && map.at(LATE).use()==Use.PRIVATE
                && map.at(LATE).id().equals(late.id()) && map.at(LATE).version()==2,"rescan changed corrections");
        goods();
    }

    private static void resume() throws Exception {
        var c=context();
        var land=Territory.get(level);
        var ids=level.getBlockEntity(ROW.west()).getPersistentData().getCompound(WITNESS);
        int food=chest(FARM).countItem(item(FOOD).getItem());
        farmer=land.at(SOIL).operator();
        require(food>0 && ids.equals(proof(food)) && FieldWork.view(level,farmer).phase().equals("DONE")
                && land.area(c.town().id())==608 && land.at(SOIL).state()==Territory.State.CLEARING,
                "restart changed titles, survey, decree or harvest");
        narrow();
        var signed=inspect(ANGLE);
        require(signed.getUUID("Decree").equals(ids.getUUID("Decree")),"wrong decree");
        blockedSite();
        page(STORE,ANGLE,ANGLE,LandBook.NONE,0,0,false);
        decree(FINISH,signed,false);
        require(chest(ANGLE).countItem(Items.FLINT)==3,"finish consumed goods");
        decree(CANCEL,signed,true);
        decree(FINISH,signed,false);
        // Only this fixture removes the obstacle, moving the entire contents to the treasury chest.
        chest(CITY).setItem(1,chest(ANGLE).removeItem(0,3));
        level.setBlock(ANGLE,Blocks.AIR.defaultBlockState(),3);
        require(land.at(ANGLE).state()==Territory.State.ACTIVE && land.at(ANGLE).id().equals(ids.getUUID("Field")),
                "removal or cancellation released title");
        near(ANGLE);
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
        owner.gameMode.useItemOn(owner,level,owner.getMainHandItem(),InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(SOIL).add(0,.5,0),Direction.UP,SOIL,false));
        require(level.isEmptyBlock(ANGLE) && owner.getMainHandItem().is(Items.CHEST)
                && owner.getMainHandItem().getCount()==1,"hand placement replaced field");
        near(FARM);
        blockedSite();
        revise(inspect(ROW),ROW,SOIL,Use.STORAGE,false);
        decree(DEMOLISH,inspect(ANGLE),true);
        decree(FINISH,signed,false);
        blockedSite();
        var fresh=inspect(ANGLE);
        require(!fresh.getUUID("Decree").equals(ids.getUUID("Decree")),"reused cancelled decree");
        decree(FINISH,fresh,true);
        var plan=page(PLAN,ANGLE,ANGLE,LandBook.NONE,0,SOUTH,true);
        require(plan.getInt("Issues")==0,"still occupied "+plan.getString("Message"));
        page(BOOK,ANGLE,ANGLE,LandBook.NONE,0,SOUTH,true);
        var booking=land.at(ANGLE);
        require(booking.kind()==Territory.Kind.STORAGE && booking.state()==Territory.State.RESERVED
                && booking.cells().size()==174 && !booking.id().equals(ids.getUUID("Field")),"missing warehouse");
        decree(FINISH,fresh,false);
        page(BOOK,ANGLE,ANGLE,LandBook.NONE,0,SOUTH,false);
        require(land.at(ANGLE).equals(booking) && land.at(WATER).id().equals(ids.getUUID("Water"))
                && land.at(SECOND).id().equals(ids.getUUID("Neighbour")) && level.getBlockState(WATER).is(Blocks.WATER)
                && chest(CITY).countItem(Items.FLINT)==3 && SettlementService.balance(c)==11
                && chest(FARM).countItem(item(FOOD).getItem())==food && owner.getMainHandItem().getCount()==1,
                "replay touched warehouse, water, other field or stock");
        goods();
        outcome="FRONTIER T8 RESUME PASS field="+ids.getUUID("Field")+" finding="+ids.getUUID("Finding")
                +" blocked="+blocked+" late=PRIVATE paper=9 sticks=7 harvest="+food+" flint=3 treasury=11"
                +" water=intact decree=renewed warehouse="+booking.id()+" cells=174 replay=blocked";
    }

    private static void force(boolean active) {
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,active);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (scenario==null || ticks<0) return;
        try {
            if (++ticks==1) force(true);
            if (ticks<90) return;
            if (ticks==90) {
                StandCalendar.set(level,1200);
                owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
                near(FARM);
                level.players().add(owner);
                if (scenario.equals("seed")) setup();
            }
            if (scenario.equals("seed")) {
                require(ticks<1650,"seed timeout "+phase+" "+FieldWork.view(level,farmer));
                if (!seed()) return;
            } else resume();
        } catch (Throwable failure) {
            outcome="ASSERTFAIL T8 "+scenario+" "+failure;
            failure.printStackTrace();
        }
        trace(outcome);
        ticks=-1;
        if (owner!=null) level.players().remove(owner);
        force(false);
    }
}
