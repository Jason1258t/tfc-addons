package frontier;

import frontier.DiningRoom.Counter;
import frontier.LunchLedger.Phase;
import frontier.ResidentDining.Need;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

public final class DiningChecks {
    private static final UUID OWNER=id(1),TOWN=id(2),COOK=id(3),JOB=id(4),SEAL=id(5);
    private static final BlockPos STORE=new BlockPos(25,70,7),POT=STORE.north(4);
    private static int checked;
    private static UUID id(int n) {return new UUID(14,n);}
    private static void test(boolean ok) {
        if (!ok) throw new AssertionError("Dining test "+checked);
        checked++;
    }
    private static void refuse(Runnable op) {
        try { op.run(); } catch (IllegalStateException|IllegalArgumentException denied) {checked++;return;}
        throw new AssertionError("Unexpected change at "+checked);
    }
    public static void main(String[] args) throws Exception {
        var c=new Counter(TOWN,OWNER,COOK,JOB,POT,STORE,SEAL);
        var rooms=new DiningRoom();
        var original=rooms.save(new CompoundTag(),null);
        rooms.start(c,0);
        var saved=rooms.save(new CompoundTag(),null);
        test(saved.getLong("Revision")==1);
        test(!saved.equals(original));
        refuse(()->rooms.start(c,0));
        refuse(()->rooms.start(new Counter(TOWN,OWNER,COOK,JOB,POT,STORE.east(),id(6)),1));
        refuse(()->rooms.start(new Counter(TOWN,OWNER,id(8),id(7),POT.east(),STORE,id(6)),1));
        refuse(()->rooms.stop(TOWN,id(42),COOK,STORE,1));
        refuse(()->rooms.stop(TOWN,OWNER,COOK,STORE,0));
        test(saved.equals(rooms.save(new CompoundTag(),null)));
        var loaded=DiningRoom.load(saved.copy());
        test(!loaded.quarantined() && loaded.save(new CompoundTag(),null).equals(saved));
        loaded.stop(TOWN,OWNER,COOK,STORE,1);
        refuse(()->loaded.start(c,0));
        refuse(()->loaded.stop(TOWN,OWNER,COOK,STORE,1));
        test(loaded.save(new CompoundTag(),null).getList("Counters",Tag.TAG_COMPOUND).isEmpty());
        var broken=saved.copy();
        broken.getList("Counters",Tag.TAG_COMPOUND).add(c.write());
        var bad=DiningRoom.load(broken);
        test(bad.quarantined() && bad.save(new CompoundTag(),null).equals(broken));
        refuse(()->bad.start(c,1));
        var empty=LunchLedger.EMPTY;
        test(ResidentDining.need(empty,1,5)==Need.SHORT);
        test(ResidentDining.need(empty,1,6)==Need.HUNGRY);
        var walk=empty.begin(id(11),id(12),24001,6,12,true);
        test(ResidentDining.need(walk,1,12)==Need.ORDERED && walk.spent()==0);
        test(ResidentDining.need(walk.cancel(),1,12)==Need.HUNGRY);
        var pay=walk.defer(48002).advance(Phase.PAYING,new CompoundTag());
        test(ResidentDining.need(pay,2,6)==Need.ORDERED && pay.spent()==6);
        var dish=new CompoundTag();
        dish.putInt("Fixture",1);
        var eaten=pay.advance(Phase.PAID,dish).advance(Phase.EATING,new CompoundTag())
                .advance(Phase.EATEN,new CompoundTag());
        test(ResidentDining.need(eaten,2,6)==Need.ORDERED);
        var done=LunchLedger.read(eaten.advance(Phase.DONE,new CompoundTag()).write());
        test(ResidentDining.need(done,2,6)==Need.FED);
        test(ResidentDining.need(done,1,12)==Need.FED);
        test(ResidentDining.need(done,3,6)==Need.HUNGRY);
        test(ResidentDining.need(done,3,5)==Need.SHORT);
        var m=new frontier.materials.Materials(java.util.List.of(
                new frontier.materials.Materials.Group("wood","beam",java.util.List.of("frame"),"logs",java.util.List.of("tfc:wood/log/oak","tfc:wood/log/maple"),java.util.List.of()),
                new frontier.materials.Materials.Group("wood","planks",java.util.List.of("roof"),"roof",java.util.List.of("tfc:wood/planks/oak","tfc:wood/planks/maple"),java.util.List.of()),
                new frontier.materials.Materials.Group("wood","chest",java.util.List.of("storage"),"bins",java.util.List.of("tfc:wood/chest/oak","tfc:wood/chest/maple"),java.util.List.of())
        ),(tag,id)->true);
        var pack=java.util.Map.of("tfc:wood/log/maple",12,"tfc:wood/planks/maple",25,"tfc:wood/chest/maple",1);
        var woods=java.util.List.of("oak","maple");
        test(WarehouseCanopy.choose(woods,pack,"").equals("maple"));
        test(WarehouseCanopy.choose(woods,pack,"tfc:wood/log/oak").equals("oak"));
        refuse(()->WarehouseCanopy.choose(woods,pack,"tfc:wood/log/unknown"));
        for (var dir:net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var plan=WarehouseCanopy.plan(m,STORE,dir,"maple",pack,java.util.Map.of());
            test(plan.layout().size()==39 && plan.shortage(pack).equals(java.util.Map.of("tfc:wood/chest/maple",1)));
            var cells=WarehousePlan.layout(STORE,dir).stream().map(WarehousePlan.Cell::pos).toList();
            for (var placed:plan.layout()) {
                var p=frontier.materials.BlockPalette.at(STORE,placed.cell().pos());
                test(cells.contains(p) && !p.equals(WarehousePlan.at(STORE,dir,2,0,0)));
            }
        }
        var routine=ResidentRoutinePolicy.get();
        for (long tick:new long[]{0,999,1000,5499,5500,6499,24000,29499})
            test(routine.acceptsMeal(routine.phase(tick)));
        for (long tick:new long[]{6500,6700,9499,9500,10500,11001,23999,30500})
            test(!routine.acceptsMeal(routine.phase(tick)));
        canopy();
        refunds();
        System.out.println("FRONTIER DINING PASS checks="+checked+" stale=blocked paid=6 nextDay=hungry reload=fed");
    }
    private static void canopy() {
        var face=net.minecraft.core.Direction.NORTH;
        var cells=WarehousePlan.layout(STORE,face);
        var samples=cells.stream().map(p->{
            var tag=new CompoundTag();
            tag.putString("Name",p.pos().getY()<STORE.getY()?"minecraft:stone":"minecraft:air");
            return tag;
        }).toList();
        var t=new Territory(null);
        t.found(TOWN,STORE.offset(-5,0,-5),STORE.offset(10,0,10));
        var id=t.reserveWarehouse(TOWN,OWNER,new WarehouseReservation(STORE,face,samples));
        var offer=new WarehouseAgreement.Offer(TOWN,id,STORE,face,"oak",null,37,1200);
        var request=new LandBook.Request(1,LandBook.Action.PERMIT_CANOPY,STORE,STORE,STORE,id,37,0);
        test(WarehouseAgreement.matches(offer,request,TOWN,1199));
        test(!WarehouseAgreement.matches(offer,request,TOWN,1201));
        test(!WarehouseAgreement.matches(offer,request,OWNER,1199));
        test(!WarehouseAgreement.matches(offer,new LandBook.Request(1,LandBook.Action.ACCEPT_CANOPY,STORE,
                STORE,STORE,id,37,0),TOWN,1199));
        for (int turn:new int[]{1,2,3})
            test(!WarehouseAgreement.matches(offer,new LandBook.Request(1,request.action(),STORE,
                    STORE,STORE,id,37,turn),TOWN,1199));
        refuse(()->t.signWarehouse(TOWN,OWNER,id,"../oak",samples));
        refuse(()->t.signWarehouse(TOWN,OWNER,id,"oak",samples.subList(1,samples.size())));
        t.signWarehouse(TOWN,OWNER,id,"oak",samples);
        refuse(()->t.signWarehouse(TOWN,OWNER,id,"maple",samples));
        refuse(()->t.cancelWarehouse(TOWN,OWNER,id,samples));
        var call=new WarehouseVisit.Call(id,id(8),JOB,101);
        t.dispatch(call);
        refuse(()->t.dispatch(call));
        t.touched(STORE);
        var saved=t.save(new CompoundTag(),null);
        var invalid=saved.copy();
        invalid.getList("Parcels",Tag.TAG_COMPOUND).getCompound(0).getCompound("Warehouse")
                .getCompound("Agreement").putString("Drawing","unknown");
        test(Territory.load(null,invalid).quarantined());
        var bad=saved.copy();
        bad.getList("Inspections",Tag.TAG_COMPOUND).add(call.save());
        test(Territory.load(null,bad).quarantined());
        var land=Territory.load(null,saved.copy());
        var appointment=land.visit(id);
        test(land.inspecting(id(8)) && appointment.save().equals(call.save()));
        test(land.warehouse(TOWN,OWNER,id).wood().equals("oak") && land.warehouse(TOWN,OWNER,id).started());
        refuse(()->land.activate(id,OWNER));
        var ready=new WarehouseBuildInspection.Report(39,0,0,0,174,java.util.List.of());
        refuse(()->land.acceptWarehouse(TOWN,OWNER,call,"oak",ready));
        refuse(()->land.acceptWarehouse(TOWN,OWNER,appointment,"maple",ready));
        refuse(()->land.acceptWarehouse(TOWN,OWNER,appointment,"oak",
                new WarehouseBuildInspection.Report(38,0,0,1,174,java.util.List.of())));
        refuse(()->land.acceptWarehouse(TOWN,OWNER,appointment,"oak",
                new WarehouseBuildInspection.Report(39,0,0,0,173,java.util.List.of())));
        land.acceptWarehouse(TOWN,OWNER,appointment,"oak",ready);
        refuse(()->land.acceptWarehouse(TOWN,OWNER,appointment,"oak",ready));
        test(land.inspections().isEmpty() && land.warehouses(TOWN,OWNER).isEmpty()
                && land.at(STORE).version()==2 && land.at(STORE).state()==Territory.State.ACTIVE
                && cells.stream().allMatch(c->land.at(c.pos()).id().equals(id)));
        var after=land.save(new CompoundTag(),null);
        var certificate=Territory.load(null,after.copy()).certificate(id);
        test(certificate.inspector().equals(id(8)) && certificate.vacancy().equals(JOB));
        test(certificate.wood().equals("oak") && certificate.bins().equals(java.util.List.of(
                STORE.east().south(3),STORE.east(3).south(3))));
        after.getList("Parcels",Tag.TAG_COMPOUND).getCompound(0).getCompound("Canopy")
                .putLong("Corner",STORE.above().asLong());
        test(Territory.load(null,after).quarantined());
        test(LunchChoice.eligible("builder","minecraft:chest"));
        for (int paid:new int[]{0,6,63,64}) {
            var wages=new SettlementPayroll.Account(id(8),25,2,0,0,paid,0,1,1,SettlementPayroll.Status.OPEN,
                    SettlementPayroll.Reason.NONE,paid,paid==0?-1:2);
            test(WarehouseVisit.paid(wages,25,2)==(paid==64));
            test(!WarehouseVisit.paid(wages,25,3) && !WarehouseVisit.paid(wages,26,2));
        }
    }

    private static void refunds() throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.Map.of());
        net.minecraft.server.Bootstrap.bootStrap();
        var lookup=net.minecraft.core.RegistryAccess.fromRegistryOfRegistries(net.minecraft.core.registries.BuiltInRegistries.REGISTRY);
        var chest=new net.minecraft.world.SimpleContainer(5);
        var coins=net.minecraft.world.item.Items.EMERALD;
        var big=net.minecraft.world.item.Items.DIAMOND;
        java.util.function.ToIntFunction<net.minecraft.world.item.ItemStack> money=s->s.is(coins)?5:s.is(big)?4:-1;
        var seller=new FarmStore.Port(chest,new CompoundTag(),chest::setChanged);
        var receipt=new RefundJournal(java.nio.file.Files.createTempDirectory("frontier-payback"),id(200));
        var credited=new java.util.concurrent.atomic.AtomicInteger();
        var signature="same till, sale and original customer";
        Runnable credit=()->credited.addAndGet(6);
        chest.setItem(0,new net.minecraft.world.item.ItemStack(coins,5));
        chest.setItem(1,new net.minecraft.world.item.ItemStack(big,2));
        test(!RefundTill.settle(receipt,signature,seller,lookup,money,credit));
        test(receipt.locked() && !receipt.held() && credited.get()==0 && chest.countItem(coins)==5);
        chest.setItem(3,new net.minecraft.world.item.ItemStack(coins,4));
        refuse(()->RefundTill.settle(receipt,"another buyer",seller,lookup,money,credit));
        var loaded=new RefundJournal(receipt.folder(),receipt.receipt());
        test(RefundTill.settle(loaded,signature,seller,lookup,money,credit));
        test(chest.countItem(coins)==3 && chest.countItem(big)==2 && credited.get()==6 && loaded.held());
        refuse(()->RefundTill.settle(loaded,signature,seller,lookup,money,credit));
        var split=new RefundJournal(receipt.folder(),id(201));
        chest.setItem(0,new net.minecraft.world.item.ItemStack(coins,6));
        refuse(()->RefundTill.settle(split,signature,seller,lookup,money,()->{throw new IllegalStateException("before credit");}));
        refuse(()->RefundTill.settle(split,signature,seller,lookup,money,credit));
        test(chest.countItem(coins)==3 && chest.countItem(big)==2 && credited.get()==6 && split.held());
    }
}
