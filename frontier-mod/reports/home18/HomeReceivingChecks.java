package frontier;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import static frontier.CourierChecks.*;
import static frontier.SettlementRoster.Phase.*;

/** Real chest, roster, ledger and freight codecs. NPC arrivals and departure are simulated. */
final class HomeReceivingChecks {
    private static final UUID FIRST=id(40), NEXT=id(41), SEAL=id(42);
    private final SettlementRoster roster=new SettlementRoster();
    private final SettlementRoster.Town town=roster.ensure(CORE.asLong(),OWNER);
    private final SettlementPayroll payroll=new SettlementPayroll();
    private final SettlementRoster.Vacancy job,keeper;
    private final HomeBuild.Order order;
    private final UUID shipment;
    private final long core=CORE.asLong();
    private CourierJob ledger=new CourierJob(lookup);
    private CourierOrder.Port source=chest(WORK),destination=chest(DEST);

    private HomeReceivingChecks() {
        roster.treasury(town,CORE.east().asLong());
        job=open("builder",CORE.north(),DEST,"minecraft:chest",FIRST);
        keeper=open("warehouse_keeper",CORE.south(),WORK,"tfc:wood/chest/maple",WORKER);
        var route=new CourierAccess.Binding(town.id(),OWNER,CORE,OWNER,WORKER,SettlementResidency.Form.MUNICIPAL,
                keeper.id(),WORK,DEST);
        var trip=new HomeSupply.Trip(WORKER,keeper.id(),WORK,SEAL,5,"minecraft:glass_pane",4,4);
        var supply=new HomeSupply(List.of(trip));
        shipment=supply.order(ORDER,0);
        order=new HomeBuild.Order(town.id(),OWNER,CORE,DEST,new WarehouseVisit.Call(ORDER,FIRST,job.id(),5),supply,106);
        order.stamp(box(destination));
        source.data().putUUID(WarehouseSupply.KEY,SEAL);
        source.items().setItem(5,new ItemStack(Items.GLASS_PANE,4));
        ledger.reserve(shipment,route,4,source,destination,null,null,trip.manifest(ORDER,FIRST,job.id()));
    }

    private SettlementRoster.Vacancy open(String role,BlockPos bed,BlockPos work,String block,UUID worker) {
        roster.addHome(town,bed.asLong());
        var v=roster.addVacancy(town,role,bed.asLong(),work.asLong(),block,128);
        roster.reserve(town,v.id(),worker,128,1);
        roster.transition(town,worker,PENDING,INVITED);
        roster.transition(town,worker,INVITED,HIRED);
        payroll.open(core,worker,1);
        payroll.advance(core,worker,1,64);
        return v;
    }

    private static ChestBlockEntity box(CourierOrder.Port port) {return (ChestBlockEntity)port.items();}

    private void verify() {
        HomeReceiving.check(town,job,payroll,order,ledger,box(source),box(destination));
    }

    private void run() {
        ledger.visit(ledger.owned(OWNER,shipment),source,destination,WORK);
        check(ledger.occupied(DEST) && ledger.owned(OWNER,shipment).phase()==CourierJob.Phase.CARRYING,"pickup");
        denied(this::verify);
        roster.transition(town,FIRST,HIRED,RETIRING);
        payroll.reason(core,FIRST,SettlementPayroll.Reason.NO_HOME);
        roster.release(town,FIRST);
        denied(this::verify);
        payroll.releaseOne(core,FIRST);
        var saved=ledger.save(new CompoundTag(),lookup);
        ledger=CourierJob.load(saved.copy(),lookup);
        source=read(WORK,save(source));
        destination=read(DEST,save(destination));
        var home=order.save();
        var beforeSource=save(source);
        var beforeDestination=save(destination);
        verify();
        denied(()->HomeReceiving.check(town,keeper,payroll,order,ledger,box(source),box(destination)));
        denied(()->HomeReceiving.check(town,job,payroll,order,ledger,box(chest(WORK)),box(destination)));
        denied(()->HomeReceiving.check(town,job,payroll,order,ledger,box(source),box(chest(DEST))));
        var forged=home.copy();
        forged.putUUID("Owner",OTHER);
        denied(()->HomeReceiving.check(town,job,payroll,HomeBuild.Order.load(forged),ledger,box(source),box(destination)));
        var wrong=home.copy();
        wrong.putUUID("Order",OTHER);
        denied(()->HomeReceiving.check(town,job,payroll,HomeBuild.Order.load(wrong),ledger,box(source),box(destination)));
        var frozen=SettlementPayroll.load(payroll.save(new CompoundTag(),lookup),lookup);
        frozen.hold(core);
        denied(()->HomeReceiving.check(town,job,frozen,order,ledger,box(source),box(destination)));
        var back=CourierJob.load(saved.copy(),lookup);
        back.cancelOwned(OWNER,shipment);
        denied(()->HomeReceiving.check(town,job,payroll,order,back,box(source),box(destination)));
        roster.reserve(town,job.id(),NEXT,128,40);
        roster.transition(town,NEXT,PENDING,INVITED);
        verify();
        roster.transition(town,NEXT,INVITED,HIRED);
        payroll.open(core,NEXT,1);
        check(!WarehouseVisit.paid(payroll.account(NEXT),core,1),"premature wage");
        payroll.advance(core,NEXT,1,64);
        check(HomeAssignment.successor(town,payroll,order,1)==null && payroll.paidTotal(core)==192
                && order.save().equals(home) && saved.equals(ledger.save(new CompoundTag(),lookup))
                && save(source).equals(beforeSource) && save(destination).equals(beforeDestination),"changed open shipment");
        ledger.visit(ledger.owned(OWNER,shipment),source,destination,DEST);
        denied(this::verify);
        check(!ledger.occupied(DEST) && ledger.owned(OWNER,shipment).phase()==CourierJob.Phase.DONE
                && source.items().isEmpty() && destination.items().countItem(Items.GLASS_PANE)==4
                && destination.matches(shipment,"Delivered"),"delivery");
        order.shipped++;
        check(HomeAssignment.successor(town,payroll,order,1).npc().equals(NEXT),"missing successor after receipt");
        System.out.println("PASS carrying recruitment after NO_HOME and reload, assigned after receipt, panes=4 paid=192");
    }

    public static void main(String[] args) {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.server.Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        new HomeReceivingChecks().run();
    }
}
