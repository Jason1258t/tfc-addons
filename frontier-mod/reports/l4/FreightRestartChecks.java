package frontier;

import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import static frontier.CourierChecks.*;
import static frontier.CourierJob.Phase.*;
import static frontier.ResidentRoutinePolicy.Activity.*;
import static frontier.ResidentRoutinePolicy.Activity.WORK;

/** Real order/receipt codecs, vanilla chests and detached cart. No claim about in-world movement. */
public final class FreightRestartChecks {
    private static void road() {
        int points=0;
        for (int length=6;length<=32;length++) {
            for (int quarter=0;quarter<=length*4;quarter++) {
                double axle=quarter*.25;
                double lead=axle+2;
                var ahead=FreightOrder.span(CARRYING,length,axle,lead);
                var back=FreightOrder.span(RETURNING,length,axle,lead);
                check(back.first()>=-1 && ahead.last()<=length+4,"docks");
                check(ahead.last()==back.last()+1 && back.first()==Math.max(-1,ahead.first()-1),"direction");
                for (var s:List.of(ahead,back)) {
                    check(s.first()<=Math.round(axle)-1 && s.last()>=Math.round(lead)+1,"floor under rig");
                }
                points++;
            }
        }
        check(FreightOrder.span(CARRYING,11,4.5,6.6).last()==9
                && FreightOrder.span(RETURNING,11,4.5,6.6).last()==8,"stand obstacle");
        System.out.println("PASS L4 "+points+" positions, lengths 6..32, stop before obstacle and back away");
    }

    private static void replay(FreightChecks.Trip trip,CourierJob.Phase phase) {
        var v=trip.book.supply(OWNER,CORE,ORDER,WORKER,DEST,4,"minecraft:carrot",3,
                ()->{ throw new AssertionError("second sale"); });
        check(v.phase()==phase && v.cargo().isEmpty(),"wrong replay "+v);
    }

    private static void resume(CompoundTag snapshot,boolean back) {
        var trip=new FreightChecks.Trip();
        trip.reload(snapshot.copy());
        check(trip.o().onDuty(FOOD) && trip.o().onDuty(WORK) && !trip.o().onDuty(REST),"loaded schedule");
        replay(trip,CARRYING);
        if (back) {
            for (int i=0;i<2;i++) trip.book.cancelOwned(OWNER,ORDER);
            trip.reload(trip.image());
            check(trip.o().onDuty(FOOD) && !trip.o().onDuty(LEISURE),"return schedule");
            trip.source.items().setItem(0,new ItemStack(Items.STONE,64));
        }
        for (int i=0;i<27;i++) trip.target.items().setItem(i,new ItemStack(Items.STONE,64));
        for (int i=0;i<20;i++) {
            trip.move();
            replay(trip,back?RETURNING:CARRYING);
        }
        check(trip.cart.countItem(Items.CARROT)==4 && trip.target.items().countItem(Items.STONE)==27*64,
                "destination overwritten");
        if (back) trip.source.items().setItem(0,goods(2));
        else trip.target.items().clearContent();
        trip.move();
        trip.reload(trip.image());
        for (int i=0;i<20;i++) {
            replay(trip,back?CANCELLED:DONE);
            trip.move();
        }
        trip.counts(back?6:2,0,back?0:4);
        check(!trip.o().onDuty(FOOD) && !trip.o().onDuty(WORK),"released keeper");
        if (back) check(trip.target.items().countItem(Items.STONE)==27*64,"unrelated goods");
        System.out.println("PASS L4 "+trip.o().phase()+" during FOOD, occupied slot, replay x20, no second sale");
    }

    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        road();
        var foot=new Scene();
        foot.reserve();
        foot.visit(CourierChecks.WORK);
        check(foot.o().phase()==CARRYING && !foot.o().onDuty(FOOD) && foot.o().onDuty(WORK),"walking unchanged");
        var t=new FreightChecks.Trip();
        t.reserve();
        check(!t.o().onDuty(FOOD) && t.o().onDuty(WORK),"no dispatch in FOOD");
        // Seed an existing receipt only. F2 payment is exercised separately by supplyChecks and the live fixture.
        t.o().purchase=new SupplyOrder.Purchase(id(40),id(41),"minecraft:carrot",3,3);
        t.move();
        var saved=t.image();
        resume(saved,false);
        resume(saved,true);
    }
}
