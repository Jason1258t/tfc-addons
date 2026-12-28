package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.Earthworks;
import frontier.FarmMarket;
import frontier.FieldWork;
import frontier.FreeFarmCounter;
import frontier.SettlementResidency;
import frontier.SowingJob;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.devtest.F5Test.FIRST;
import static frontier.devtest.F5Test.ORDER;
import static frontier.devtest.SupplyTest.*;

/** Two server processes. Accelerate maturity, never seed placement, loot, motion or deposit. */
@EventBusSubscriber(modid="frontier_devtest")
public final class F6Test {
    private static final BlockPos EARLY = FIRST.west().south(3);
    private static final AABB STRIP = new AABB(FIRST.above()).inflate(4,3,7);
    private static String mode, outcome="Not started";
    private static int elapsed, step, picked, seedDrops, foodDrops, motion;
    private static Vec3 previousPos;
    private static BlockPos collecting;
    private static F6Guide marketVisit;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-f6-test").requires(src -> src.hasPermission(2));
        for (var name : new String[]{"start","resume","continue"}) {
            cmd.then(Commands.literal(name).executes(c -> {
                if (mode!=null || owner!=null) return 0;
                mode=name;
                outcome="FRONTIER F6 RUNNING";
                c.getSource().sendSuccess(()->Component.literal(outcome+" "+mode),false);
                return 1;
            }));
        }
        cmd.then(Commands.literal("release").executes(c -> {
            if (!outcome.startsWith("FRONTIER F6 PASS")) return 0;
            release();
            c.getSource().sendSuccess(()->Component.literal("FRONTIER F6 RELEASED"),false);
            return 1;
        }));
        cmd.then(Commands.literal("report").executes(c -> {
            c.getSource().sendSuccess(()->Component.literal(outcome+" mode="+mode+" step="+step+" ticks="+elapsed),false);
            return 1;
        }));
        event.getDispatcher().register(cmd);
    }

    private static void chunks(boolean force) {
        for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,force);
    }
    private static void release() {
        if (marketVisit!=null) marketVisit.close();
        if (owner!=null) level.players().remove(owner);
        chunks(false);
    }
    private static void log(String text) {
        System.out.println("FRONTIER F6 "+text+" tick="+elapsed);
    }
    private static FieldWork.PlanView adopt() {
        return FieldWork.adoptSowing(owner,CORE,farmer,ORDER,true);
    }
    private static void reject(Runnable command) {
        try { command.run(); } catch (IllegalStateException|IllegalArgumentException expected) { return; }
        throw new AssertionError("unexpected handover");
    }
    private static void resume() {
        StandCalendar.set(level,3000);
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(FARM);
        level.players().add(owner);
        var independent=context().town().residences().stream()
                .filter(p->p.form()==SettlementResidency.Form.INDEPENDENT).toList();
        require(independent.size()==1,"missing resident");
        farmer=independent.getFirst().npc();
    }
    private static boolean sow() throws Exception {
        if (step==0) {
            if (context().town().independent(farmer)==null) return false;
            String work=Earthworks.plan(owner,CORE,farmer,FIRST.west(),FIRST.east().south(3),10,65,null,true);
            log("prepare="+work);
            step=1;
            return false;
        }
        if (step==1) {
            String state=Earthworks.status(owner,CORE,farmer,false);
            if (!state.contains("Готово")) {
                if (elapsed%100==0) log("waiting="+state);
                return false;
            }
            require(chest(FARM).isEmpty(),"unexpected materials");
            F5Test.harness(level);
            reject(F6Test::adopt);
            step=2;
            return false;
        }
        if (step==2) {
            if (!F5Test.observe(level)) return false;
            reject(()->FieldWork.adoptSowing(owner,CORE,farmer,UUID.randomUUID(),true));
            var plan=adopt();
            require(plan.equals(adopt()) && plan.plots().size()==12 && plan.completed()==0
                    && plan.plots().stream().allMatch(v->v.phase().equals("GROW") && v.crop().equals("cabbage")
                    && v.hydration()>=10 && v.hydration()<=65) && chest(FARM).isEmpty(),"handover "+plan);
            reject(()->FieldWork.adoptSowing(owner,CORE,farmer,ORDER,false));
            mature(EARLY.above());
            step=3;
            log("adopted=12 mature=1 seeds=0 order="+ORDER+" farmer="+farmer);
        }
        return true;
    }
    private static int ground(String id) {
        var item=item(id).getItem();
        return level.getEntitiesOfClass(ItemEntity.class,STRIP).stream()
                .map(ItemEntity::getItem).filter(s->s.is(item)).mapToInt(ItemStack::getCount).sum();
    }
    private static void partial(FieldWork.PlanView plan) {
        var crop=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:crop/cabbage")).orElseThrow();
        require(!plan.done() && plan.completed()==0 && plan.order().equals(ORDER)
                && plan.plots().size()==12 && chest(FARM).isEmpty() && ground(SEED)==0 && ground(FOOD)==0,
                "partial inventories "+plan);
        for (var v:plan.plots()) {
            if (v.soil().equals(EARLY)) {
                require(v.phase().equals("RETURN") && v.food()>0 && level.isEmptyBlock(EARLY.above()),"lost cargo "+v);
            } else {
                require(v.phase().equals("GROW") && level.getBlockState(v.soil().above()).is(crop)
                        && level.getBlockEntity(v.soil().above())!=null,"premature harvest "+v);
                var plant=level.getBlockEntity(v.soil().above());
                var tag=plant.saveWithoutMetadata(level.registryAccess()).getCompound("components")
                        .getCompound("minecraft:custom_data");
                require(tag.hasUUID("FrontierDrillOrder") && ORDER.equals(tag.getUUID("FrontierDrillOrder")),
                        "missing persisted marker "+v.soil());
            }
        }
    }
    private static void verifyDrops(FieldWork.PlanView plan) {
        for (var v:plan.plots()) {
            require(!v.phase().equals("HELD") && !v.phase().equals("SKIPPED"),"bad planting "+v);
            if (v.phase().equals("PICKUP") && collecting==null) {
                collecting=v.soil();
                seedDrops=ground(SEED);
                foodDrops=ground(FOOD);
                require(foodDrops>0,"no edible drops "+v);
            }
            if (v.phase().equals("RETURN") && collecting!=null) {
                require(collecting.equals(v.soil()) && v.seeds()==seedDrops && v.food()==foodDrops
                        && ground(SEED)==0 && ground(FOOD)==0,"pickup mismatch "+v);
                picked++;
                collecting=null;
                log("pickup="+v.soil().toShortString()+" seeds="+v.seeds()+" food="+v.food());
            }
        }
    }
    private static void finish(FieldWork.PlanView plan) {
        require(plan.completed()==12 && plan.equals(adopt()) && plan.plots().stream().allMatch(v ->
                v.phase().equals("DONE") && level.isEmptyBlock(v.soil().above())), "completion "+plan);
        var market=FarmMarket.view(level,farmer);
        if (market==null || market.free()==0) return;
        var npc=level.getEntity(farmer);
        if (npc==null || !npc.onGround()) return;
        int food=plan.plots().stream().mapToInt(FieldWork.View::food).sum();
        int seeds=plan.plots().stream().mapToInt(FieldWork.View::seeds).sum();
        int stock=chest(FARM).countItem(item(FOOD).getItem());
        var offer=FreeFarmCounter.offer(owner,farmer);
        require(offer.available()==1 && offer.price()==3 && market.free()==1 && offer.item().is(item(FOOD).getItem())
                && !offer.item().getComponentsPatch().isEmpty() && ItemStack.matches(offer.item(),market.stock())
                && seeds==chest(FARM).countItem(item(SEED).getItem()) && stock+1==food
                && ground(SEED)==0 && ground(FOOD)==0 && SowingJob.view(level,farmer).remaining()==0,
                "stock mismatch seeds="+seeds+" food="+food+" home="+stock+" offer="+offer);
        if (mode.equals("resume")) require(picked==11 && motion>10,"remaining drops or walk "+picked+"/"+motion);
        outcome="FRONTIER F6 PASS order="+ORDER+" farmer="+farmer+" harvested=12 seeds="+seeds
                +" food="+food+" home="+stock+" ground=0 carrying=0 motion="+motion+" market=1 price=3 item="
                +offer.item().save(level.registryAccess());
        log(outcome);
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (mode==null || !outcome.equals("FRONTIER F6 RUNNING")) return;
        level=event.getServer().overworld();
        try {
            if (++elapsed==1) chunks(true);
            if (elapsed<90) return;
            boolean fresh=mode.equals("start");
            if (elapsed==90) {
                if (fresh) F5Test.setup(level);
                else resume();
            }
            require(elapsed<(fresh?1150:7000),"timeout step="+step+" farm="+(farmer==null?null:FieldWork.planView(level,farmer)));
            if (fresh && !sow()) return;
            var plan=FieldWork.planView(level,farmer);
            require(plan!=null && plan.order().equals(ORDER),"lost plan");
            if (mode.equals("continue")) {
                require(plan.done(),"unfinished farm");
                // A free resident can wander during the interval between the last deposit and save.
                // Walk back to the counter before asking for the same distance-gated offer.
                var seller=(net.minecraft.world.entity.Mob)level.getEntity(farmer);
                if (seller==null) return;
                if (marketVisit==null) {
                    log("seller walking from="+seller.position()+" to="+FARM.east());
                    marketVisit=new F6Guide(level,seller,FARM);
                }
                if (!marketVisit.at(FARM.east(),600)) return;
                log("seller at counter="+seller.position());
                finish(plan);
                return;
            }
            if (!fresh && step==0) {
                partial(plan);
                require(plan.equals(adopt()),"replayed harvest changed");
                for (var v:plan.plots()) if (!v.soil().equals(EARLY)) mature(v.soil().above());
                step=4;
                log("restored cargo=1 growing=11");
            }
            var now=level.getEntity(farmer).position();
            if (previousPos!=null && previousPos.distanceToSqr(now)>0.0001) motion++;
            previousPos=now;
            if (elapsed%300==0) log("npc="+now+" completed="+plan.completed()+" "+plan.plots().stream()
                    .filter(v->!v.phase().equals("DONE") && !v.phase().equals("GROW")).toList());
            verifyDrops(plan);
            if (fresh && picked==1) {
                partial(plan);
                outcome="FRONTIER F6 CARRY order="+ORDER+" farmer="+farmer+" growing=11 ground=0 home=0 food="
                        +foodDrops+" seeds="+seedDrops;
                log(outcome);
                release();
            } else if (plan.done()) finish(plan);
        } catch (Throwable failure) {
            outcome="ASSERTFAIL F6 "+failure;
            log(outcome);
            failure.printStackTrace();
            release();
        }
    }
}
