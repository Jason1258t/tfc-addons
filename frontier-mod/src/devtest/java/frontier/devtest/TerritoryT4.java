package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.Earthworks;
import frontier.FieldWork;
import frontier.LandReview;
import frontier.LandSurvey;
import frontier.SettlementRoster;
import frontier.SettlementService;
import frontier.Territory;
import frontier.WarehousePlan;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.SupplyTest.*;

/** Real farmer, harvested field and two surviving reservations. Run only on a fresh stand world. */
@EventBusSubscriber(modid="frontier_devtest")
public final class TerritoryT4 {
    private static final BlockPos ANGLE=SOIL.above(), WATER=SOIL.east(2).north(2), ROAD=ANGLE.east().south(3),
            PRIVATE=ANGLE.east(4).south(4).above(3), FOUND=ANGLE.east(3).south(),
            FREE=BASE.offset(26,0,10), STARTED=BASE.offset(26,0,2);
    private static final Direction N=Direction.NORTH;
    private static final UUID GUEST=new UUID(10,4);
    private static String scenario,outcome="T4 not started";

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var test=Commands.literal("frontier-t4-test").requires(src->src.hasPermission(2));
        for (String action:List.of("seed","resume")) test.then(Commands.literal(action).executes(c->{
            if (scenario!=null || ticks!=0) return 0;
            scenario=action;
            outcome="T4 START "+action;
            c.getSource().sendSuccess(()->Component.literal(outcome),false);
            return 1;
        }));
        test.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(outcome+" phase="+phase+" ticks="+ticks),false);
            return outcome.contains("PASS")?1:0;
        }));
        event.getDispatcher().register(test);
    }

    private static void denied(String label,Runnable operation) {
        try {
            operation.run();
            throw new AssertionError("unexpected approval "+label);
        } catch (IllegalArgumentException | IllegalStateException expected) {
            trace("T4 refused "+label+" "+expected.getMessage());
        }
    }

    private static ServerPlayer guest() {
        var guest=FakePlayerFactory.get(level,new GameProfile(GUEST,"FrontierGuest"));
        guest.setPos(owner.position());
        return guest;
    }

    private static void conflict(WarehousePlan.Preview plan,BlockPos pos,String part,String use,UUID who) {
        require(plan.conflicts().stream().anyMatch(row->pos.equals(row.pos()) && row.part().contains(part)
                && row.use().contains(use) && java.util.Objects.equals(row.owner(),who)),
                "missing "+pos+" "+part+" "+use+" "+plan.summary());
    }

    private static int stock() {
        var harvested=FieldWork.view(level,farmer);
        int food=chest(FARM).countItem(item(FOOD).getItem());
        require(harvested.phase().equals("DONE") && harvested.food()==food && food>0
                && level.isEmptyBlock(ANGLE) && chest(FOUND).countItem(Items.STICK)==7
                && SettlementService.balance(context())==11,"changed stock, field or treasury");
        return food;
    }

    private static int refusals() {
        var land=Territory.get(level);
        var before=land.save(new CompoundTag(),level.registryAccess());
        int count=stock();
        denied("stopped care",()->Earthworks.status(owner,CORE,farmer,false));
        var all=WarehousePlan.preview(owner,CORE,ANGLE,N);
        conflict(all,SOIL,"угол","поле",OWNER);
        conflict(all,SOIL.below(),"подслой","поле",OWNER);
        conflict(all,WATER,"въезда","водозабор",OWNER);
        conflict(all,ROAD,"помещение","дорога",OWNER);
        conflict(all,PRIVATE,"крыша","личный",GUEST);
        conflict(all,FOUND,"помещение","находка",null);
        for (var row:all.conflicts()) trace("T4 conflict "+row.describe());
        denied("all conflicts",()->WarehousePlan.reserve(owner,CORE,ANGLE,N));

        var drive=ANGLE.west(2).south(2);
        var entry=WarehousePlan.preview(owner,CORE,drive,N);
        conflict(entry,ANGLE,"въезд","поле",OWNER);
        require(entry.conflicts().stream().filter(r->r.use().contains("поле")).allMatch(r->r.part().contains("въезд")),
                "field touched the building");
        denied("entry",()->WarehousePlan.reserve(owner,CORE,drive,N));
        var raised=ANGLE.above(2);
        var sub=WarehousePlan.preview(owner,CORE,raised,N);
        conflict(sub,ANGLE,"подслой","поле",OWNER);
        require(sub.conflicts().stream().filter(r->r.use().contains("поле")).count()==1,"not an isolated sublayer");
        denied("subsoil",()->WarehousePlan.reserve(owner,CORE,raised,N));
        var outside=BASE.offset(4096,0,4096);
        var unavailable=WarehousePlan.preview(owner,CORE,outside,N);
        conflict(unavailable,outside,"стена","вне границы",null);
        conflict(unavailable,outside,"стена","чанк не загружен",null);
        denied("absent chunk",()->WarehousePlan.reserve(owner,CORE,outside,N));
        require(level.getChunkSource().getChunkNow(outside.getX()>>4,outside.getZ()>>4)==null,"forced a chunk");
        denied("foreign",()->WarehousePlan.reserve(guest(),CORE,FREE,N));
        require(before.equals(land.save(new CompoundTag(),level.registryAccess())) && stock()==count,"refusal had effects");
        return all.conflicts().size();
    }

    private static boolean seed() throws Exception {
        var c=context();
        var land=Territory.get(level);
        if (phase==0) {
            if (c.town().independent(farmer)==null) return false;
            for (var p:BlockPos.betweenClosed(BASE.below(2),BASE.offset(31,-2,15)))
                level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
            plot(SOIL);
            Earthworks.plan(owner,CORE,farmer,SOIL,SOIL,0,100,null,true);
            phase=1;
        }
        if (phase==1) {
            if (!Earthworks.status(owner,CORE,farmer,false).contains("Готово")) return false;
            chest(FARM).setItem(1,item(SEED));
            FieldWork.assign(owner,CORE,farmer,SOIL,FIELD);
            phase=2;
        }
        var view=FieldWork.view(level,farmer);
        require(!view.phase().equals("HELD"),"field held "+view);
        if (phase==2 && view.phase().equals("GROW") && ++wait>=22) {
            mature(ANGLE);
            phase=3;
        }
        if (!view.phase().equals("DONE")) return false;
        require(phase==3 && view.food()>0,"missing harvest");
        Earthworks.status(owner,CORE,farmer,true);
        level.setBlock(SOIL,Blocks.DIRT.defaultBlockState(),3);
        level.setBlock(WATER,Blocks.WATER.defaultBlockState(),3);
        land.field(c.town().id(),OWNER,farmer,List.of(SOIL),WATER,true);
        LandReview.road(owner,CORE,ROAD,ROAD.east(2));
        land.register(c.town().id(),GUEST,Territory.Kind.PRIVATE,List.of(PRIVATE),true);
        level.setBlock(FOUND,Blocks.CHEST.defaultBlockState(),3);
        chest(FOUND).setItem(0,new ItemStack(Items.STICK,7));
        chest(CITY).setItem(0,item(SPUR).copyWithCount(11));
        LandSurvey.scan(c,FOUND,FOUND,false);
        int conflicts=refusals();
        var plan=WarehousePlan.preview(owner,CORE,FREE,N);
        require(plan.clear() && plan.cells().size()==174 && land.at(FREE)==null,plan.summary());
        var id=WarehousePlan.reserve(owner,CORE,FREE,N);
        denied("overlap",()->WarehousePlan.reserve(owner,CORE,FREE.west(),N));
        require(land.at(FREE.west())==null && land.at(FREE).id().equals(id)
                && land.parcel(id).cells().size()==174,"second reservation leaked");
        var second=WarehousePlan.reserve(owner,CORE,STARTED,N);
        level.setBlock(STARTED.above(),Blocks.STONE.defaultBlockState(),3);
        denied("partial build",()->WarehousePlan.cancel(owner,CORE,second));
        level.setBlock(STARTED.above(),Blocks.AIR.defaultBlockState(),3);
        require(WarehousePlan.bookings(owner,CORE).size()==2,"lost reservation");
        outcome="FRONTIER T4 SEED PASS field="+land.at(SOIL).id()+" conflicts="+conflicts
                +" booking="+id+" started="+second+" harvest="+stock();
        return true;
    }

    private static void resume() {
        StandCalendar.set(level,1200);
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(FARM);
        level.players().add(owner);
        var land=Territory.get(level);
        farmer=land.at(SOIL).operator();
        int conflicts=refusals();
        var id=land.at(FREE).id();
        var second=land.at(STARTED).id();
        require(WarehousePlan.bookings(owner,CORE).stream().anyMatch(b->b.id().equals(second) && b.touched()),
                "lost work evidence");
        denied("started after reload",()->WarehousePlan.cancel(owner,CORE,second));
        denied("foreign cancellation",()->WarehousePlan.cancel(guest(),CORE,id));
        denied("duplicate",()->WarehousePlan.reserve(owner,CORE,FREE,N));
        WarehousePlan.cancel(owner,CORE,id);
        require(WarehousePlan.preview(owner,CORE,FREE,N).clear() && land.at(FREE)==null,"cancel kept cells");
        var next=WarehousePlan.reserve(owner,CORE,FREE,N);
        denied("old cancellation",()->WarehousePlan.cancel(owner,CORE,id));
        require(!id.equals(next) && land.at(FREE).id().equals(next) && land.at(STARTED).id().equals(second),
                "cancel affected another reservation");
        outcome="FRONTIER T4 RESUME PASS field="+land.at(SOIL).id()+" conflicts="+conflicts+" released="+id
                +" replacement="+next+" started="+second+" harvest="+stock();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (scenario==null || ticks<0) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            if (ticks<90) return;
            if (scenario.equals("seed")) {
                if (ticks==90) {
                    require(SettlementRoster.get(level).towns().isEmpty(),"T4 requires a fresh world");
                    start();
                }
                require(ticks<1600,"timeout "+phase+" "+FieldWork.view(level,farmer));
                if (!seed()) return;
            } else resume();
        } catch(Throwable failure) {
            outcome="ASSERTFAIL T4 "+scenario+" "+failure;
            failure.printStackTrace();
        }
        trace(outcome);
        ticks=-1;
        level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
