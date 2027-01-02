package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.Earthworks;
import frontier.FieldWork;
import frontier.LandCommand;
import frontier.PrivateEmployment;
import frontier.SettlementService;
import frontier.Territory;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.SupplyTest.*;

/** The two commands run in separate stand processes against one saved world. */
@EventBusSubscriber(modid="frontier_devtest")
public final class TerritoryT1 {
    private static final BlockPos SECOND=SOIL.east(3), WATER=SOIL.offset(1,0,2);
    private static String scenario,outcome="T1 not started";
    private static UUID plot;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var test=Commands.literal("frontier-t1-test").requires(src->src.hasPermission(2));
        for (String action:List.of("seed","resume")) test.then(Commands.literal(action).executes(c->{
            if (scenario!=null || ticks!=0) return 0;
            scenario=action;
            outcome="T1 START "+action;
            c.getSource().sendSuccess(()->Component.literal(outcome),false);
            return 1;
        }));
        test.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(outcome+" phase="+phase+" ticks="+ticks),false);
            return outcome.contains("PASS")?1:0;
        }));
        event.getDispatcher().register(test);
    }

    private static void denied(String probe,Runnable action) {
        try {
            action.run();
            throw new AssertionError("unexpected approval "+probe);
        } catch (IllegalArgumentException | IllegalStateException expected) {
            trace("T1 refused "+probe+" "+expected.getMessage());
        }
    }

    private static boolean seed() throws Exception {
        var land=Territory.get(level);
        var town=context().town().id();
        if (phase==0) {
            if (context().town().independent(farmer)==null) return false;
            if (!land.bounded(town)) land.found(town,BASE,BASE.offset(31,0,15));
            plot(SOIL);
            Earthworks.plan(owner,CORE,farmer,SOIL,SOIL,0,100,null,true);
            plot=land.at(SOIL).id();
            denied("maintenance",()->LandCommand.demolish(owner,CORE,plot));
            phase=1;
        }
        if (phase==1) {
            if (!Earthworks.status(owner,CORE,farmer,false).contains("Готово")) return false;
            chest(FARM).setItem(1,item(SEED));
            FieldWork.assign(owner,CORE,farmer,SOIL,FIELD);
            denied("active crop",()->LandCommand.demolish(owner,CORE,plot));
            phase=2;
        }
        var view=FieldWork.view(level,farmer);
        require(!view.phase().equals("HELD"),"field held "+view);
        if (phase==2 && view.phase().equals("GROW") && ++wait>=22) {
            mature(SOIL.above());
            phase=3;
        }
        if (!view.phase().equals("DONE")) return false;
        int food=chest(FARM).countItem(item(FOOD).getItem());
        require(phase==3 && food>0 && food==view.food() && level.isEmptyBlock(SOIL.above()),"crop tally "+view);
        Earthworks.status(owner,CORE,farmer,true);
        require(plot.equals(land.at(SOIL).id()),"stop released land");
        denied("storage after harvest",()->land.chest(town,OWNER,SOIL.above(),true));

        // A simulated outside actor removes the tilled block. Nothing now prevents a chest physically.
        level.setBlock(SOIL,Blocks.DIRT.defaultBlockState(),3);
        level.setBlock(WATER.below(),Blocks.STONE.defaultBlockState(),3);
        level.setBlock(WATER,Blocks.WATER.defaultBlockState(),3);
        level.setBlock(SECOND,Blocks.DIRT.defaultBlockState(),3);
        level.setBlock(SECOND.below(),Blocks.STONE.defaultBlockState(),3);
        require(plot.equals(land.field(town,OWNER,farmer,List.of(SOIL),WATER,true)),"field changed");
        var other=land.field(town,OWNER,farmer,List.of(SECOND),WATER,true);
        var order=LandCommand.demolish(owner,CORE,other);
        require(land.at(WATER).kind()==Territory.Kind.WATER && land.at(SECOND).order().equals(order),"separate channel");
        outcome="FRONTIER T1 SEED PASS field="+plot+" food="+food+" stopped=true busy=blocked secondOrder="+order+SurveyProbe.seed();
        return true;
    }

    private static void resume() {
        StandCalendar.set(level,1200);
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(SOIL.above());
        level.players().add(owner);
        var c=context();
        var town=c.town().id();
        var land=Territory.get(level);
        var field=land.at(SOIL);
        var water=land.at(WATER);
        var order=land.at(SECOND).order();
        require(field.state()==Territory.State.ACTIVE && field.kind()==Territory.Kind.FIELD
                && order!=null && water.kind()==Territory.Kind.WATER,"missing land after restart");
        require(FieldWork.view(level,field.operator()).phase().equals("DONE")
                && chest(FARM).countItem(item(FOOD).getItem())>0,"order and food");
        denied("stopped job",()->Earthworks.status(owner,CORE,field.operator(),false));
        var target=SOIL.above();
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST,2));
        denied("real placement",()->PrivateEmployment.placeChest(c,target));
        denied("foundation",()->land.reserve(town,OWNER,Territory.Kind.STORAGE,List.of(SOIL.below())));
        denied("access",()->land.reserve(town,OWNER,Territory.Kind.STORAGE,List.of(target.west(),target,WATER)));
        require(land.at(target.west())==null && owner.getMainHandItem().getCount()==2
                && level.isEmptyBlock(target) && SettlementService.balance(c)==0,"side effects on denial");
        LandCommand.finish(owner,CORE,order);
        var id=LandCommand.demolish(owner,CORE,field.id());
        denied("decree alone",()->land.chest(town,OWNER,target,true));
        LandCommand.cancel(owner,CORE,id);
        denied("cancel replay",()->LandCommand.finish(owner,CORE,id));
        require(land.at(SOIL).state()==Territory.State.ACTIVE,"cancel lost field");
        var free=target.west(3);
        near(free);
        PrivateEmployment.placeChest(c,free);
        require(chest(free)!=null && owner.getMainHandItem().getCount()==1,"move to free land");
        var release=LandCommand.demolish(owner,CORE,field.id());
        LandCommand.finish(owner,CORE,release);
        near(target);
        PrivateEmployment.placeChest(c,target);
        denied("old order on new parcel",()->LandCommand.finish(owner,CORE,release));
        require(chest(target)!=null && owner.getMainHandItem().isEmpty()
                && land.at(target).kind()==Territory.Kind.STORAGE && !land.at(target).id().equals(field.id())
                && water.equals(land.at(WATER)) && level.getBlockState(WATER).is(Blocks.WATER)
                && land.at(SECOND)==null,"title or channel lost");
        outcome="FRONTIER T1 RESUME PASS field="+field.id()+" secondOrder="+order
                +" placement=blocked spentOnDenial=0 moved=1 released=1 replay=blocked water=intact"+SurveyProbe.verify();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (scenario==null || ticks<0) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            if (ticks<90) return;
            if (scenario.equals("seed")) {
                if (ticks==90) start();
                require(ticks<1600,"seed timeout "+phase+" "+FieldWork.view(level,farmer));
                if (!seed()) return;
            } else resume();
        } catch(Throwable failure) {
            outcome="ASSERTFAIL T1 "+scenario+" "+failure;
            failure.printStackTrace();
        }
        trace(outcome);
        ticks=-1;
        level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
