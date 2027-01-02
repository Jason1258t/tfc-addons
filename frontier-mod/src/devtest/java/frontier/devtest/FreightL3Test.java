package frontier.devtest;

import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.devtest.SupplyTest.*;

/** Disposable stand world only. No NPC or vehicle position is written after spawning. */
@EventBusSubscriber(modid="frontier_devtest")
public final class FreightL3Test {
    static final BlockPos WORK=BASE.offset(14,0,7), BOX=BASE.offset(15,0,10), DOCK=WORK.north(3);
    private static String result="NOT_STARTED", info="";
    private static int clock, stage, loaded, moving, walking;
    private static AbstractHorse horse;
    private static Entity cart;
    private static Vec3 axle, keeper;
    private static String manifest;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-l3-test").requires(s -> s.hasPermission(4))
                .then(Commands.literal("start").executes(c -> {
                    var src=c.getSource();
                    if (!result.equals("NOT_STARTED") || !SettlementRoster.get(src.getServer().overworld()).towns().isEmpty()) {
                        src.sendFailure(Component.literal("FRONTIER L3 fresh world required"));
                        return 0;
                    }
                    level=src.getServer().overworld();
                    result="RUNNING";
                    src.sendSuccess(()->Component.literal("FRONTIER L3 START"),true);
                    return 1;
                }))
                .then(Commands.literal("report").executes(c -> {
                    c.getSource().sendSuccess(()->Component.literal("FRONTIER L3 "+result+" "+info),true);
                    return "PASS".equals(result)?1:0;
                })));
    }

    private static void trace(String message) {
        info="tick="+clock+" stage="+stage+" "+message;
        System.out.println("FRONTIER L3 "+result+" "+info);
    }

    record Rig(AbstractHorse horse, Entity cart) {}

    static Rig spawn() throws Exception {
        var time=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        var now=(long)time.getClass().getMethod("getTicks").invoke(time);
        var horse=(AbstractHorse)BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("tfc:horse")).orElseThrow().create(level);
        horse.getClass().getMethod("setBirthTick",long.class).invoke(horse,now-10000000L);
        horse.getClass().getMethod("setFamiliarity",float.class).invoke(horse,0.5f);
        horse.setPos(Vec3.atBottomCenterOf(DOCK.east(2)));
        var cart=BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("tfcastikorcarts:supply_cart/maple")).orElseThrow().create(level);
        cart.setPos(Vec3.atBottomCenterOf(DOCK));
        require(level.addFreshEntity(horse) && level.addFreshEntity(cart),"spawn failed");
        require(((Container)cart).getContainerSize()==45,"unexpected cart slots");
        return new Rig(horse,cart);
    }

    static void hire() {
        for (var p:new BlockPos[]{WORK,BOX}) {
            near(p);
            owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
            PrivateEmployment.placeChest(context(),p);
        }
        near(WORK);
        worker=PrivateEmployment.sign(context(),BED,WORK,BOX);
        chest(BOX).setItem(0,item(SPUR).copyWithCount(8));
        require(PrivateEmployment.canWork(level,worker,OWNER),"wrong contract");
    }

    private static String image(ItemStack stack) { return stack.saveOptional(level.registryAccess()).toString(); }

    static long checkSeal(ItemStack cargo) {
        var data=cargo.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        var seal=data.getCompound("FrontierFreightSeal");
        require(data.size()==1 && seal.size()==2 && ORDER.equals(seal.getUUID("Order"))
                && seal.contains("Created",4),"freight seal "+data);
        return seal.getLong("Created");
    }

    private static boolean matchesBill(ItemStack cargo) {
        long packed=checkSeal(cargo);
        var plain=cargo.copy();
        plain.remove(DataComponents.CUSTOM_DATA);
        return packed==FreightL4Test.creation(plain) && manifest.equals(image(plain));
    }

    private static CourierJob.View hitch() {
        return FreightOrder.hitch(owner,ORDER,horse.getUUID(),cart.getUUID());
    }

    private static boolean run() throws Exception {
        if (clock==90) {
            start();
            trace("fresh outpost, employer="+owner.getUUID()+" farmer="+farmer);
        }
        if (clock<90) return false;
        if (stage==0) {
            if (context().town().independent(farmer)==null) return false;
            chest(FARM).setItem(0,item(FOOD));
            stage=1;
            return false;
        }
        if (stage==1) {
            var v=FarmMarket.view(level,farmer);
            if (v==null || v.free()!=1) return false;
            hire();
            owner.setPos(1610.75,200,1605.75);
            owner.getInventory().setItem(3,item(SPUR).copyWithCount(3));
            var sale=SupplyOrder.request(owner,CORE,ORDER,worker,TARGET,FOOD,1,3);
            require(sale.phase()==CourierJob.Phase.RESERVED && FarmMarket.view(level,farmer).balance()==3
                    && owner.getInventory().countItem(item(SPUR).getItem())==0,"F2 sale");
            manifest=image(chest(WORK).getItem(0));
            require(manifest.contains("creation_date") && manifest.contains(FOOD),"dated stack "+manifest);
            var rig=spawn();
            horse=rig.horse();
            cart=rig.cart();
            axle=cart.position();
            keeper=level.getEntity(worker).position();
            owner.setPos(1613.5,200,1609.5);
            require(hitch().phase()==CourierJob.Phase.RESERVED && hitch().phase()==CourierJob.Phase.RESERVED
                    && HorseTeam.attached(horse,cart),"hitch");
            trace("worker="+worker+" cart="+cart.getUUID()+" horse="+horse.getUUID()+" sale=3 manifest="+manifest);
            stage=2;
            return false;
        }
        var v=CourierJob.status(owner,ORDER);
        var inventory=(Container)cart;
        var mob=level.getEntity(worker).position();
        if (axle.distanceToSqr(cart.position())>.0001) moving++;
        if (keeper.distanceToSqr(mob)>.0001) walking++;
        axle=cart.position();
        keeper=mob;
        if (clock%40==0 || stage==2 && v.phase()==CourierJob.Phase.CARRYING)
            trace("job="+v+" actor="+mob+" horse="+horse.position()+" cart="+axle+" load="+image(inventory.getItem(0)));
        require(v.cargo().isEmpty() && v.phase()!=CourierJob.Phase.HELD,"cargo copied or held "+v);
        if (stage==2) {
            if (v.phase()==CourierJob.Phase.RESERVED) return false;
            require(v.phase()==CourierJob.Phase.CARRYING && matchesBill(inventory.getItem(0))
                    && chest(WORK).isEmpty() && chest(TARGET).isEmpty(),"load");
            for (int i=0;i<27;i++) chest(TARGET).setItem(i,new ItemStack(Items.STONE,64));
            loaded=clock;
            stage=3;
            return false;
        }
        if (stage==3) {
            require(v.phase()==CourierJob.Phase.CARRYING && matchesBill(inventory.getItem(0))
                    && axle.distanceToSqr(Vec3.atBottomCenterOf(DOCK))<1,"full destination");
            if (clock-loaded<20) return false;
            require(v.reason().contains("места"),"blocked reason "+v);
            chest(TARGET).clearContent();
            trace("fullReceiverWait=20 cargoOnlyInCart=true");
            stage=4;
            return false;
        }
        if (v.phase()==CourierJob.Phase.CARRYING) {
            require(matchesBill(inventory.getItem(0)) && chest(WORK).isEmpty()
                    && chest(TARGET).isEmpty() && HorseTeam.attached(horse,cart),"in transit");
            return false;
        }
        double distance=axle.distanceTo(Vec3.atBottomCenterOf(DOCK));
        require(v.phase()==CourierJob.Phase.DONE && hitch().phase()==CourierJob.Phase.DONE
                && manifest.equals(image(chest(TARGET).getItem(0))) && chest(TARGET).countItem(item(FOOD).getItem())==1
                && chest(WORK).isEmpty() && inventory.isEmpty() && !HorseTeam.attached(horse,cart)
                && moving>20 && walking>15 && distance>10 && FarmMarket.view(level,farmer).balance()==3,
                "destination "+v+" distance="+distance+" cartTicks="+moving+" keeperTicks="+walking);
        result="PASS";
        trace("distance="+distance+" cartTicks="+moving+" keeperTicks="+walking+" paid=3 replay=DONE fullWait=20 source=0 cart=0 receiver=1 "+manifest);
        return true;
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post e) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            require(clock<700,"timeout "+info);
            if (!run()) return;
        } catch (Throwable failure) {
            result="FAIL";
            trace(failure.toString());
            failure.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
