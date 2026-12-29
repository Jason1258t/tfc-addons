package frontier;

import frontier.CourierJob.Phase;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import static frontier.CourierChecks.*;
import static frontier.SettlementRoster.Phase.*;

/** Physical stock, indivisible trips and the roster used by the home bill. No server tick simulated. */
final class HomeRemainingChecks {
    private static final UUID FIRST=id(40), NEXT=id(41), SEAL=id(42);
    private static final String PANE="minecraft:glass_pane",BED="minecraft:white_bed";
    private final HomePlan plan=new HomePlan(CORE,Direction.NORTH,"oak",true);
    private final ChestBlockEntity box=(ChestBlockEntity)chest(DEST).items();
    private final SettlementRoster roster=new SettlementRoster();
    private final SettlementRoster.Town town=roster.ensure(CORE.asLong(),OWNER);
    private final SettlementPayroll payroll=new SettlementPayroll();
    private final UUID job;

    private HomeRemainingChecks() {
        roster.treasury(town,CORE.east().asLong());
        roster.addHome(town,CORE.north().asLong());
        job=roster.addVacancy(town,"builder",CORE.north().asLong(),DEST.asLong(),"minecraft:chest",128).id();
    }

    private HomeSupply.Trip trip(int slot,String item,int count) {
        return new HomeSupply.Trip(WORKER,VACANCY,WORK,SEAL,slot,item,count,count);
    }

    private HomeBuild.Order order(HomeSupply.Trip... trips) {
        var call=new WarehouseVisit.Call(ORDER,FIRST,job,5);
        var r=new HomeBuild.Order(town.id(),OWNER,CORE,DEST,call,new HomeSupply(List.of(trips)),plan.drawing().size());
        return HomeBuild.Order.load(r.save());
    }

    private void bill(HomeBuild.Order r,Phase phase,boolean absent,int stock,int transit,int bedTransit) {
        bill(r,phase,absent,stock,transit,bedTransit,false);
    }

    private void bill(HomeBuild.Order r,Phase phase,boolean absent,int stock,int transit,int bedTransit,boolean writtenOff) {
        var before=r.save();
        var bill=new ListTag();
        var panes=new CompoundTag();
        panes.putString("Item",PANE);
        bill.add(panes);
        var bed=new CompoundTag();
        bed.putString("Item",BED);
        bill.add(bed);
        HomeDelivery.remaining(r,plan,box,phase,bill,absent,writtenOff);
        check(panes.getInt("Remaining")==4 && panes.getInt("Stock")==stock && panes.getInt("Transit")==transit
                && panes.getInt("Missing")==4-stock-transit,"panes "+phase+" "+panes);
        check(bed.getInt("Remaining")==1 && bed.getInt("Transit")==bedTransit && bed.getInt("Missing")==1-bedTransit,
                "independent bed "+phase+" "+bed);
        check(r.save().equals(before) && box.countItem(Items.GLASS_PANE)==stock,"bill changed order or chest");
    }

    private void split() {
        var r=order(trip(0,PANE,3),trip(1,BED,1),trip(2,PANE,1));
        for (int stock=0;stock<=4;stock++) {
            box.setItem(2,new ItemStack(Items.GLASS_PANE,stock));
            bill(r,null,false,stock,stock==0?4:stock==1?3:0,1);
        }
        box.setItem(2,new ItemStack(Items.GLASS_PANE,3));
        bill(r,Phase.RESERVED,false,3,1,1);
        bill(r,Phase.CARRYING,false,3,1,1);
        bill(r,Phase.DONE,false,3,1,1);
        box.clearContent();
        for (var phase:List.of(Phase.CANCELLED,Phase.RETURNING,Phase.HELD)) bill(r,phase,false,0,0,1);
        box.setItem(2,new ItemStack(Items.GLASS_PANE,2));
        var prefix=order(trip(0,PANE,1),trip(1,PANE,2),trip(2,PANE,1),trip(3,BED,1));
        bill(prefix,null,false,2,1,1);
        bill(prefix,Phase.CARRYING,false,2,1,1);
        var split=order(trip(0,PANE,2),trip(1,BED,1),trip(2,PANE,2));
        for (int stock=0;stock<=4;stock++) {
            box.setItem(2,new ItemStack(Items.GLASS_PANE,stock));
            bill(split,Phase.CANCELLED,false,stock,0,1); // ordinary recall remains manual
            bill(split,Phase.CANCELLED,false,stock,stock<=2?2:0,1,true);
            bill(split,Phase.CANCELLED,true,stock,0,0,true);
            check(split.supply.uncoveredAfter(0,4-stock)==(stock<=2?2-stock:4-stock),"manual split "+stock);
        }
        check(prefix.supply.uncoveredAfter(0,2)==0 && prefix.supply.uncoveredAfter(0,1)==1,
                "cannot skip an oversized signed trip after a loss");
        box.setItem(2,new ItemStack(Items.GLASS_PANE,2));
        var lostBed=order(trip(0,BED,1),trip(1,PANE,3),trip(2,PANE,1));
        bill(lostBed,Phase.CANCELLED,false,2,0,0);
        box.clearContent();
    }

    private void hire(UUID vacancy,UUID worker) {
        roster.reserve(town,vacancy,worker,128,40);
        roster.transition(town,worker,PENDING,INVITED);
        roster.transition(town,worker,INVITED,HIRED);
        payroll.open(town.core(),worker,1);
    }

    private void succession() {
        var r=order(trip(0,PANE,3),trip(1,PANE,1),trip(2,BED,1));
        hire(job,FIRST);
        payroll.advance(town.core(),FIRST,1,64);
        check(!HomeAssignment.needsReceiver(town,payroll,r,1),"present signer");
        roster.transition(town,FIRST,HIRED,RETIRING);
        payroll.reason(town.core(),FIRST,SettlementPayroll.Reason.NO_HOME);
        roster.release(town,FIRST);
        payroll.releaseOne(town.core(),FIRST);
        roster.addHome(town,CORE.south().asLong());
        var other=roster.addVacancy(town,"builder",CORE.south().asLong(),DEST.east(3).asLong(),"minecraft:chest",128);
        hire(other.id(),OTHER);
        payroll.advance(town.core(),OTHER,1,64);
        boolean absent=HomeAssignment.needsReceiver(town,payroll,r,1);
        check(absent,"different vacancy received supply");
        bill(r,null,absent,0,0,0);
        hire(job,NEXT);
        check(HomeAssignment.needsReceiver(town,payroll,r,1),"unpaid replacement");
        payroll.advance(town.core(),NEXT,1,64);
        absent=HomeAssignment.needsReceiver(town,payroll,r,1);
        check(!absent && HomeAssignment.successor(town,payroll,r,1)==null,"paid receiver before handover");
        bill(r,null,absent,0,4,1);
        r.shipped=r.supply.trips().size();
        check(HomeAssignment.successor(town,payroll,r,1).npc().equals(NEXT),"handover after supply");
    }

    static void run() {
        var checks=new HomeRemainingChecks();
        checks.split();
        checks.succession();
        System.out.println("PASS indivisible [3,1] and [1,2,1], [2,2] write-off vs recall, separate bed, paid receiver on original job");
    }

    public static void main(String[] args) {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.server.Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        run();
    }
}
