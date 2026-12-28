package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.FieldWork;
import frontier.LandReview;
import frontier.LandSurvey;
import frontier.PrivateEmployment;
import frontier.SettlementResidency;
import frontier.SettlementRoster;
import frontier.SettlementService;
import frontier.Territory;
import frontier.TerritoryGuard;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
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
import static frontier.devtest.SupplyTest.*;

/** Disposable stand world only. Keep the genuine order, chest receipt and roster across restart. */
@EventBusSubscriber(modid="frontier_devtest")
public final class TerritoryT3 {
    private static final BlockPos ROAD=BASE.offset(21,0,9),UNKNOWN=BASE.offset(28,0,9);
    private static String scenario,outcome="T3 not started";
    private static UUID road,field;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var test=Commands.literal("frontier-t3-test").requires(src->src.hasPermission(2));
        for (String action:List.of("seed","resume")) test.then(Commands.literal(action).executes(c->{
            if (scenario!=null || ticks!=0) return 0;
            scenario=action;
            outcome="T3 START "+action;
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
            trace("T3 refused "+label+" "+expected.getMessage());
        }
    }

    private static void held() {
        var v=FieldWork.view(level,farmer);
        require(v.order().equals(FIELD) && v.phase().equals("PLANT") && v.crop().equals("cabbage")
                && chest(FARM).isEmpty() && level.isEmptyBlock(SOIL.above())
                && chest(FARM).getPersistentData().getString("FrontierFieldStep").equals("PLANT"),"seed in transit "+v);
    }

    private static void conserved() {
        require(chest(TARGET).countItem(Items.STICK)==7 && chest(UNKNOWN).countItem(Items.FLINT)==4
                && SettlementService.balance(context())==64 && context().town().vacancies().size()==1,"stock or wage changed");
    }

    private static boolean seed() throws Exception {
        var c=context();
        if (phase==0) {
            if (c.town().independent(farmer)==null) return false;
            plot(SOIL);
            plot(SOIL.east());
            level.setBlock(UNKNOWN,Blocks.CHEST.defaultBlockState(),3);
            chest(UNKNOWN).setItem(0,new ItemStack(Items.FLINT,4));
            chest(CITY).setItem(0,item(SPUR).copyWithCount(64));
            chest(TARGET).setItem(0,new ItemStack(Items.STICK,7));
            denied("not storage",()->SettlementService.vacancy(c,"warehouse_keeper",BED,TARGET.below()));
            denied("farm chest",()->SettlementService.vacancy(c,"warehouse_keeper",BED,FARM));
            require(c.town().vacancies().isEmpty() && c.town().freeHome(BED.east().asLong()),"bed reserved on refusal");
            SettlementService.vacancy(c,"warehouse_keeper",BED,TARGET);
            require(Territory.get(level).at(TARGET).kind()==Territory.Kind.STORAGE,"existing warehouse");
            chest(FARM).setItem(1,item(SEED));
            FieldWork.assign(owner,CORE,farmer,SOIL,FIELD);
            phase=1;
        }
        if (!FieldWork.view(level,farmer).phase().equals("PLANT")) return false;
        held();
        conserved();
        // Simulate only the missing map in a pre-T1 save. Never clear a shared map.
        var land=Territory.get(level);
        require(c.roster().towns().size()==1 && land.area(c.town().id())==512
                && land.at(SOIL).operator().equals(farmer) && land.at(TARGET).owner().equals(OWNER)
                && LandSurvey.get(level).list(c.town().id()).isEmpty(),"not a fresh T3 fixture");
        var constructor=Territory.class.getDeclaredConstructor(ServerLevel.class);
        constructor.setAccessible(true);
        var blank=constructor.newInstance(level);
        blank.setDirty();
        level.getDataStorage().set("frontier_territory",blank);
        require(!Territory.get(level).bounded(c.town().id()),"map still present");
        denied("unsurveyed order",()->TerritoryGuard.placement(owner,SOIL.above()));
        held();
        outcome="FRONTIER T3 SEED PASS farmer="+farmer+" order="+FIELD+" inTransit=1 warehouse=7 map=absent";
        return true;
    }

    private static void passage() {
        var c=context();
        var land=Territory.get(level);
        var t=c.town().id();
        road=LandReview.road(owner,CORE,ROAD,ROAD.east(2));
        require(land.at(ROAD.above()).id().equals(road) && land.parcel(road).cells().size()==9,"road height");
        denied("foundation",()->land.reserve(t,OWNER,Territory.Kind.BUILDING,List.of(ROAD.west(),ROAD.below())));
        denied("headroom",()->land.reserve(t,OWNER,Territory.Kind.STORAGE,List.of(ROAD.east().above())));
        denied("market",()->TerritoryGuard.placement(owner,CORE.west(5)));
        near(ROAD);
        owner.getInventory().selected=7;
        for (var item:List.of(Items.CHEST,Items.STONE)) {
            owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(item));
            if (item==Items.CHEST) denied("private placement",()->PrivateEmployment.placeChest(c,ROAD));
            var hit=new BlockHitResult(Vec3.atBottomCenterOf(ROAD),Direction.UP,ROAD.below(),false);
            owner.gameMode.useItemOn(owner,level,owner.getMainHandItem(),InteractionHand.MAIN_HAND,hit);
            require(level.isEmptyBlock(ROAD) && owner.getMainHandItem().is(item)
                    && owner.getMainHandItem().getCount()==1,"blocked road or lost material "+item);
        }
        owner.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
        require(land.at(ROAD.west())==null && land.at(ROAD).id().equals(road),"partial project");
        var guest=FakePlayerFactory.get(level,new GameProfile(new UUID(9,8),"FrontierGuest"));
        guest.setPos(owner.position());
        denied("foreign store",()->TerritoryGuard.placement(guest,TARGET));
        denied("foreign owner",()->LandReview.reconcile(guest,CORE,farmer,FIELD));
        denied("farm anchor",()->TerritoryGuard.placement(owner,FARM));
        near(FARM);
    }

    private static void review() {
        var c=context();
        var land=Territory.get(level);
        var t=c.town().id();
        var survey=LandSurvey.get(level);
        require(!land.bounded(t) && LandReview.pending(owner,CORE).size()==1,"absent old order");
        held();
        LandSurvey.scan(c,BASE.below(3),BASE.offset(31,4,15),true);
        var f=survey.at(SOIL);
        require(land.at(SOIL)==null && land.at(TARGET)==null && f!=null && f.traces().contains(SOIL.east())
                && survey.at(UNKNOWN)!=null,"auto-assignment or missing traces");
        denied("old support",()->land.reserve(t,OWNER,Territory.Kind.BUILDING,List.of(SOIL.below())));
        denied("unknown chest",()->LandReview.warehouse(owner,CORE,UNKNOWN));
        denied("old farm work",()->LandReview.warehouse(owner,CORE,FARM));
        var store=LandReview.warehouse(owner,CORE,TARGET);
        require(land.at(TARGET).id().equals(store) && land.at(TARGET).kind()==Territory.Kind.STORAGE,"warehouse title");
        denied("repeat warehouse",()->LandReview.warehouse(owner,CORE,TARGET));
        denied("wrong order",()->LandReview.reconcile(owner,CORE,farmer,ORDER));
        denied("larger survey",()->LandReview.reconcile(owner,CORE,farmer,FIELD));
        require(f.equals(survey.at(SOIL)) && land.at(SOIL)==null,"failed review removed survey");
        var privatePart=LandSurvey.revise(c,f.id(),f.version(),SOIL,SOIL,LandSurvey.Use.PRIVATE);
        var other=survey.at(SOIL.east());
        denied("manual private",()->LandReview.reconcile(owner,CORE,farmer,FIELD));
        require(privatePart.equals(survey.at(SOIL)) && other!=null && !other.id().equals(f.id()),"lost correction");
        var exact=LandSurvey.revise(c,f.id(),privatePart.version(),SOIL,SOIL,LandSurvey.Use.FIELD);
        var receipt=chest(FARM).getPersistentData();
        receipt.putString("FrontierFieldStep","FETCH");
        try { denied("bad receipt",()->LandReview.reconcile(owner,CORE,farmer,FIELD)); }
        finally { receipt.putString("FrontierFieldStep","PLANT"); }
        require(exact.equals(survey.at(SOIL)) && land.at(SOIL)==null,"failed review changed land");
        passage();
        held();
        conserved();
        field=LandReview.reconcile(owner,CORE,farmer,FIELD);
        require(land.at(SOIL).id().equals(field) && land.at(SOIL).operator().equals(farmer)
                && land.at(SOIL).cells().size()==3 && survey.at(SOIL)==null
                && other.equals(survey.at(SOIL.east())) && survey.at(UNKNOWN)!=null,"handover changed neighbours");
        denied("repeat field",()->LandReview.reconcile(owner,CORE,farmer,FIELD));
        require(LandReview.pending(owner,CORE).isEmpty(),"review repeated");
        held();
    }

    private static boolean resume() {
        if (ticks==90) {
            StandCalendar.set(level,1200);
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            near(FARM);
            level.players().add(owner);
            farmer=context().town().residences().stream().filter(p->p.form()==SettlementResidency.Form.INDEPENDENT)
                    .findFirst().orElseThrow().npc();
        }
        if (ticks<135) { held(); return false; }
        if (phase==0) { review(); phase=1; }
        var view=FieldWork.view(level,farmer);
        require(!view.phase().equals("HELD"),"field held "+view);
        if (!view.phase().equals("GROW")) return false;
        conserved();
        require(chest(FARM).isEmpty() && !level.isEmptyBlock(SOIL.above())
                && Territory.get(level).at(SOIL).id().equals(field),"seed or parcel lost");
        outcome="FRONTIER T3 RESUME PASS field="+field+" road="+road
                +" planted=1 lost=0 neighbour=protected warehouse=7 unknown=4 wages=64";
        return true;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (scenario==null || ticks<0) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            if (ticks<90) return;
            require(ticks<1200,"timeout "+phase+" "+FieldWork.view(level,farmer));
            if (scenario.equals("seed")) {
                if (ticks==90) {
                    var records=Territory.get(level).save(new CompoundTag(),level.registryAccess());
                    require(records.getList("Regions",Tag.TAG_COMPOUND).isEmpty()
                            && records.getList("Parcels",Tag.TAG_COMPOUND).isEmpty()
                            && SettlementRoster.get(level).towns().isEmpty(),"T3 requires a fresh world");
                    start();
                }
                if (!seed()) return;
            } else if (!resume()) return;
        } catch(Throwable failure) {
            outcome="ASSERTFAIL T3 "+scenario+" "+failure;
            failure.printStackTrace();
        }
        trace(outcome);
        ticks=-1;
        level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
