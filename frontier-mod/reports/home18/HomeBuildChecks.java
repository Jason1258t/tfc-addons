package frontier;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import static frontier.CourierChecks.*;

/** Offline: real territory, job, chest and order codecs. Simulated arrivals, no loaded TFC or NPC. */
public final class HomeBuildChecks {
    private static final UUID BUILDER=id(41), JOB=id(42), SEAL=id(43);
    private static final HomeSupply.Trip TRIP=new HomeSupply.Trip(WORKER,VACANCY,WORK,SEAL,3,"minecraft:glass",4,6);
    private static final HomeSupply SUPPLY=new HomeSupply(List.of(TRIP));

    static void reach() {
        check(WarehouseWalk.destination(WORK.north(),DEST,WORK).equals("к рабочему сундуку")
                && WarehouseWalk.destination(DEST,DEST,WORK).equals("к месту установки")
                && WarehouseWalk.destination(DEST.north(),DEST,WORK).equals("к месту установки")
                && WarehouseWalk.destination(DEST,DEST,null).equals("к навесу"),"specific route explanation");
        int tested=0,pairs=0,roads=0;
        for (var face:Direction.Plane.HORIZONTAL) for (int length=3;length<=12;length++) {
            var plan=new HomePlan(CORE,face,"oak",true,length);
            var stands=HomeBuild.perimeter(plan);
            var open=new HashSet<>(stands);
            check(open.size()==stands.size() && open.remove(plan.approach()),"duplicated cells or missing approach");
            var queue=new ArrayDeque<BlockPos>();
            queue.add(plan.approach());
            while (!queue.isEmpty()) {
                var point=queue.removeFirst();
                for (var dir:Direction.Plane.HORIZONTAL) if (open.remove(point.relative(dir))) queue.add(point.relative(dir));
            }
            check(open.isEmpty(),"disconnected builder perimeter "+face+" "+length+" "+open);
            for (var piece:plan.drawing()) {
                var p=piece.pos();
                var parts=new ArrayList<HomePlan.Part>();
                parts.add(new HomePlan.Part(p,Blocks.STONE.defaultBlockState()));
                if (piece.item().equals("minecraft:white_bed")) parts.add(new HomePlan.Part(plan.head(),Blocks.STONE.defaultBlockState()));
                if (p.equals(plan.door())) parts.add(new HomePlan.Part(plan.door().above(),Blocks.STONE.defaultBlockState()));
                var step=new HomePlan.Step(piece.item(),parts,piece.face());
                check(parts.stream().noneMatch(part->stands.contains(part.pos().atY(CORE.getY()))),"stand inside construction");
                check(stands.stream().anyMatch(pos->HomeBuild.safeStop(Vec3.atBottomCenterOf(pos).add(0,1.60,0),step)),
                        "no stand covers click and all parts "+face+" "+length+" "+piece);
                var support=p.relative(piece.face().getOpposite());
                check(HomeBuild.hitPoint(step).equals(Vec3.atCenterOf(support).relative(piece.face(),.5)),"wrong face");
                tested++;
                if (parts.size()>1) pairs++;
            }
            check(HomeBuild.total(plan)==106+3*(length-3) && plan.bill().get("tfc:wood/planks/oak")==69+3*(length-3),
                    "road labor and material totals");
            roads++;
        }
        System.out.println("PASS reach: "+roads+" connected perimeters, "+tested+" placements including "+pairs+
                " double fixtures at eye height 1.60 with 0.4+0.01 walk tolerance");
    }

    static void material() {
        var box=(ChestBlockEntity)chest(DEST).items();
        denied(()->HomeBuild.hammer(box));
        var axe=new ItemStack(Items.IRON_AXE);
        box.setItem(0,axe);
        denied(()->HomeBuild.hammer(box));
        axe.setDamageValue(axe.getMaxDamage());
        denied(()->HomeBuild.hammer(box));
        axe.setDamageValue(0);
        box.setItem(1,new ItemStack(Items.GLASS,30));
        box.setItem(2,new ItemStack(Items.GLASS,3));
        box.setItem(3,new ItemStack(Items.GLASS_PANE,8));
        box.setItem(4,new ItemStack(Items.GLASS));
        box.getItem(4).set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("reserved"));
        var drawing=java.util.Collections.nCopies(6,new HomePlan.Step("minecraft:glass",List.of(),Direction.UP));
        check(HomeBuild.shortage(box,drawing,0).equals(Map.of("minecraft:glass",3)),"wrong slot, type or components");
        check(HomeBuild.shortage(box,drawing,2).equals(Map.of("minecraft:glass",1)),"two already installed");
        check(HomeBuild.shortage(box,drawing,4).isEmpty(),"unused glass remains in chest");
        for (int n:new int[]{1,3}) {
            box.setItem(2,new ItemStack(Items.GLASS,n));
            var cost=new HomeBuild.Withdrawal(box,2,axe);
            var held=box.removeItem(2,1);
            cost.verify(box);
            denied(()->cost.refund(box,new ItemStack(Items.GLASS_PANE)));
            axe.setDamageValue(1);
            denied(()->cost.verify(box));
            axe.setDamageValue(0);
            box.setItem(0,axe.copy());
            denied(()->cost.verify(box));
            box.setItem(0,axe);
            cost.refund(box,held);
            check(held.isEmpty() && box.getItem(2).getCount()==n && axe.getDamageValue()==0,"clean refusal");
            denied(()->cost.refund(box,held));
            check(box.getItem(2).getCount()==n && box.getItem(1).getCount()==30,"no double refund");
        }
        var orders=new ArrayList<HomeSupply.Trip>();
        var plan=new HomePlan(CORE,Direction.NORTH,"oak",false,12);
        for (var piece:plan.drawing()) {
            int i=orders.size();
            orders.add(new HomeSupply.Trip(WORKER,VACANCY,WORK.east(i/18),id(90+i/18),i%18,piece.item(),1,1));
        }
        var supply=new HomeSupply(orders);
        check(supply.count()==133 && HomeSupply.read(supply.save()).equals(supply),"all 133 single-piece trips");
        var offer=new HomeBuild.Bid(ORDER,BUILDER,JOB,DEST,box,LandBook.NONE,"sample",2,133,1,
                SettlementRoles.get().dailyWageSpur,Map.of("minecraft:white_bed",1),SUPPLY);
        check(offer.local()==128 && offer.delivery()==4 && offer.deficit()==1 && offer.wage()==64
                && offer.summary().contains("Доплата 0") && offer.summary().contains("133 установок"),"bill balance");
        denied(()->new HomeBuild.Bid(ORDER,BUILDER,JOB,DEST,box,LandBook.NONE,"sample",2,133,1,64,
                Map.of("minecraft:white_bed",1),supply));
        System.out.println("PASS costs: 128 local + 4 shipping + 1 missing, shift 64, surcharge 0, refunds once, wrong tool refused");
    }

    static void contract() {
        var t=new Territory(null);
        t.found(TOWN,CORE.offset(-16,0,-16),CORE.offset(28,0,20));
        var home=new HomePlan(CORE.offset(2,0,2),Direction.NORTH,"oak");
        var id=t.reserveHome(TOWN,OWNER,home);
        var call=new WarehouseVisit.Call(id,BUILDER,JOB,101);
        var r=new HomeBuild.Order(TOWN,OWNER,CORE,DEST,call,SUPPLY,106);
        t.homeOrder(id,r);
        denied(()->t.homeOrder(id,r));
        denied(()->t.cancelHome(id,OWNER));
        denied(()->HomeBuild.checkVacancyRelease(t,TOWN,JOB));
        denied(()->t.acceptHome(id,OWNER));
        var wrong=r.save();
        wrong.putInt("Done",1);
        denied(()->HomeBuild.Order.load(wrong));
        denied(()->new HomeSupply(List.of(TRIP,TRIP)));
        denied(()->new HomeSupply.Trip(WORKER,VACANCY,WORK,SEAL,3,"minecraft:diamond",1,1));
        r.shipped=1;
        r.done=2;
        var image=t.save(new CompoundTag(),lookup);
        var resumed=Territory.load(null,image.copy());
        var next=resumed.homeOrder(id);
        check(next.done()==2 && next.worker().equals(BUILDER) && !next.waiting() && !next.complete()
                && next.save().equals(r.save()) && image.equals(resumed.save(new CompoundTag(),lookup)),"order reload");
        check(HomeRepair.protectedChest(resumed,DEST,new CompoundTag())
                && !HomeRepair.protectedChest(resumed,DEST.north(),new CompoundTag()),"protected address");
        var paused=HomeAssignment.pause(next,true);
        resumed.replaceHomeOrder(next,paused);
        check(HomeRepair.protectedChest(resumed,DEST,new CompoundTag()),"manual pause protects original chest");
        restore(HomeBuild.Order.load(paused.save()));
        var spare=chest(DEST);
        spare.data().putUUID(HomeRepair.KEY,id);
        var fresh=(ChestBlockEntity)spare.items();
        var prior=HomeRepair.inspect(paused,fresh,false,null);
        var handed=HomeAssignment.reassign(paused,id(71),id(72),110);
        var taken=Territory.load(null,resumed.save(new CompoundTag(),lookup));
        taken.replaceHomeOrder(taken.homeOrder(id),handed);
        var switched=Territory.load(null,taken.save(new CompoundTag(),lookup));
        denied(()->HomeBuild.checkVacancyRelease(switched,TOWN,JOB));
        denied(()->HomeBuild.checkVacancyRelease(switched,TOWN,id(72)));
        HomeBuild.checkVacancyRelease(switched,TOWN,id(74));
        var successor=HomeBuild.Order.load(HomeAssignment.reassign(handed,id(73),id(72),120).save());
        var current=HomeRepair.inspect(successor,fresh,false,null);
        denied(()->HomeRepair.restore(successor,prior,current));
        check(spare.data().hasUUID(HomeRepair.KEY) && !spare.data().contains(HomeBuild.STAMP),"stale proof consumed replacement");
        HomeRepair.restore(successor,current,HomeRepair.inspect(successor,fresh,false,null));
        HomeAssignment.verifyReceipt(successor,spare.data());
        check(successor.origin.save().equals(call.save()) && successor.chest.equals(DEST) && successor.done()==2
                && successor.worker().equals(id(73)) && successor.call.job().equals(id(72))
                && successor.shipped==1 && successor.revision==3 && !successor.paused && fresh.isEmpty(),
                "restored a former assignment or a second load");
        System.out.println("PASS restored original chest after two handovers, former signature denied, manifest retained");
        resumed.replaceHomeOrder(paused,HomeAssignment.pause(paused,false));
        next=resumed.homeOrder(id);
        next.done=106;
        denied(()->resumed.acceptHome(id,OTHER));
        resumed.acceptHome(id,OWNER);
        denied(()->resumed.acceptHome(id,OWNER));
        var finished=Territory.load(null,resumed.save(new CompoundTag(),lookup));
        HomeBuild.checkVacancyRelease(finished,TOWN,JOB);
        System.out.println("PASS original and current vacancy protected after handover and reload, free after completion");
        check(!HomeRepair.protectedChest(finished,DEST,new CompoundTag()),"finished chest released");
        check(finished.homeOrder(id).complete() && finished.parcel(id).state()==Territory.State.ACTIVE,"title accepted once");
        System.out.println("PASS order: duplicate/foreign/cancel/incomplete refused, progress 2/106 roundtrip, simulated completion 106/106");
    }

    static void restore(HomeBuild.Order r) {
        var before=r.save();
        var original=chest(r.chest);
        var box=(ChestBlockEntity)original.items();
        denied(()->HomeRepair.inspect(r,box,false,null)); // Missing receipt alone proves nothing.
        original.data().putUUID(HomeRepair.KEY,OTHER);
        denied(()->HomeRepair.inspect(r,box,false,null));
        original.data().putUUID(HomeRepair.KEY,r.id());
        original.data().put(HomeBuild.STAMP,before.copy());
        denied(()->HomeRepair.inspect(r,box,false,null));
        original.data().remove(HomeBuild.STAMP);
        original.data().putUUID(CourierOrder.KEY,OTHER);
        denied(()->HomeRepair.inspect(r,box,false,null));
        original.data().remove(CourierOrder.KEY);
        denied(()->HomeRepair.inspect(r,box,true,null));
        for (var phase:CourierJob.Phase.values()) if (phase!=CourierJob.Phase.CANCELLED)
            denied(()->HomeRepair.inspect(r,box,false,phase));
        var unpacked=read(r.chest,save(original));
        var replacement=(ChestBlockEntity)unpacked.items();
        var wrong=(ChestBlockEntity)read(r.chest.east(),save(original)).items();
        denied(()->HomeRepair.inspect(r,wrong,false,null));
        var first=HomeRepair.inspect(r,box,false,null);
        var review=HomeRepair.inspect(r,replacement,false,null);
        denied(()->HomeRepair.restore(r,first,review)); // same NBT, different live chest
        denied(()->HomeRepair.restore(r,review,HomeRepair.inspect(r,replacement,false,CourierJob.Phase.CANCELLED)));
        replacement.setItem(1,new ItemStack(Items.GLASS));
        denied(()->HomeRepair.restore(r,review,review));
        check(replacement.getItem(1).is(Items.GLASS),"must not empty a replacement");
        replacement.removeItemNoUpdate(1);
        r.installing=true;
        denied(()->HomeRepair.inspect(r,replacement,false,null));
        r.installing=false;
        r.done++;
        denied(()->HomeRepair.restore(r,review,HomeRepair.inspect(r,replacement,false,null)));
        r.done--;
        check(before.equals(r.save()) && !unpacked.data().contains(HomeBuild.STAMP),"failed restore wrote receipt");
        r.entrance=WORK;
        r.goal=DEST;
        HomeRepair.restore(r,review,HomeRepair.inspect(r,replacement,false,null));
        denied(()->HomeRepair.restore(r,review,review));
        var after=read(r.chest,save(unpacked));
        HomeAssignment.verifyReceipt(r,after.data());
        check(after.items().isEmpty() && after.data().size()==1 && before.equals(r.save()) && r.paused
                && r.entrance==null && r.goal==null && r.done==2,"no stock, debit, reassignment, lost pause or movement");
        System.out.println("PASS restored empty same-site chest, unchanged paused order at 2/106, conflicts and replay refused");
    }

    static void secondHome() {
        var land=new Territory(null);
        land.found(TOWN,CORE.offset(-16,0,-16),CORE.offset(28,0,20));
        var home=new HomePlan(CORE.offset(2,0,2),Direction.NORTH,"oak");
        var longer=new HomePlan(CORE.offset(13,0,2),Direction.NORTH,"birch",true,12);
        var first=land.reserveHome(TOWN,OWNER,home);
        var second=land.reserveHome(TOWN,OWNER,longer);
        var worker2=id(70);
        var job2=id(71);
        var port=chest(DEST);
        var box=(ChestBlockEntity)port.items();
        var order=new HomeBuild.Order(TOWN,OWNER,CORE,DEST,new WarehouseVisit.Call(first,BUILDER,JOB,101),SUPPLY,106);
        check(HomeBuild.previous(land,TOWN,OWNER,CORE,box).equals(LandBook.NONE),"first use");
        land.homeOrder(first,order);
        order.shipped=1;
        order.done=64;
        order.stamp(box);
        denied(()->HomeBuild.previous(land,TOWN,OWNER,CORE,box));
        var snapshot=land.save(new CompoundTag(),lookup);
        var partial=Territory.load(null,snapshot.copy());
        check(!partial.quarantined() && partial.homeOrder(first).done()==64,"active first home");
        var empty=new HomeSupply(List.of());
        // Each candidate shares just one protected resource. Check normal assignment and a forged save separately.
        for (var duplicate:List.of(
                new HomeBuild.Order(TOWN,OWNER,CORE,DEST.north(),new WarehouseVisit.Call(second,BUILDER,job2,202),empty,133),
                new HomeBuild.Order(TOWN,OWNER,CORE,DEST.north(),new WarehouseVisit.Call(second,worker2,JOB,202),empty,133),
                new HomeBuild.Order(TOWN,OWNER,CORE,DEST,new WarehouseVisit.Call(second,worker2,job2,202),empty,133),
                new HomeBuild.Order(TOWN,OTHER,CORE,DEST.north(),new WarehouseVisit.Call(second,worker2,job2,202),empty,133))) {
            denied(()->partial.homeOrder(second,duplicate));
            var forged=snapshot.copy();
            var parcels=forged.getList("Parcels",net.minecraft.nbt.Tag.TAG_COMPOUND);
            for (var tag:parcels) {
                var parcel=(CompoundTag)tag;
                if (parcel.getUUID("Id").equals(second)) parcel.put("HomeOrder",duplicate.save());
            }
            var invalid=Territory.load(null,forged.copy());
            check(invalid.quarantined() && invalid.save(new CompoundTag(),lookup).equals(forged),"forged order released or overwritten");
        }
        check(partial.save(new CompoundTag(),lookup).equals(snapshot),"partial edit on refusal");
        var original=partial.homeOrder(first);
        original.done=106;
        partial.acceptHome(first,OWNER);
        original.stamp(box);
        var prior=save(port);
        var finished=Territory.load(null,partial.save(new CompoundTag(),lookup));
        var work=(ChestBlockEntity)read(DEST,prior.copy()).items();
        check(HomeBuild.previous(finished,TOWN,OWNER,CORE,work).equals(first),"receipt reload");
        denied(()->HomeBuild.previous(finished,TOWN,OTHER,CORE,work));
        denied(()->HomeBuild.previous(finished,OTHER,OWNER,CORE,work));
        denied(()->HomeBuild.previous(finished,TOWN,OWNER,CORE.north(),work));
        denied(()->HomeBuild.previous(finished,TOWN,OWNER,CORE,(ChestBlockEntity)read(DEST.north(),prior.copy()).items()));
        var changed=(ChestBlockEntity)read(DEST,prior.copy()).items();
        changed.getPersistentData().getCompound(HomeBuild.STAMP).putUUID("Job",job2);
        denied(()->HomeBuild.previous(finished,TOWN,OWNER,CORE,changed));
        denied(()->HomeRelease.erase(original,changed.getPersistentData()));
        check(HomeRelease.erase(original,work.getPersistentData()),"current receipt");
        var freed=(ChestBlockEntity)read(DEST,prior.copy()).items();
        freed.getPersistentData().remove(HomeBuild.STAMP);
        check(HomeBuild.previous(finished,TOWN,OWNER,CORE,freed).equals(LandBook.NONE),"stock free after decree");

        var next=new HomeBuild.Order(TOWN,OWNER,CORE,DEST,new WarehouseVisit.Call(second,BUILDER,JOB,202),empty,133);
        finished.homeOrder(second,next);
        next.done=56;
        next.stamp(work);
        check(!HomeRelease.erase(original,work.getPersistentData()),"second receipt must survive");
        denied(()->HomeRelease.erase(next,new CompoundTag()));
        var active=Territory.load(null,finished.save(new CompoundTag(),lookup));
        var current=(ChestBlockEntity)read(DEST,save(new CourierOrder.Port(work))).items();
        check(active.home(second).equals(longer) && active.homeOrder(first).complete()
                && active.homeOrder(second).done()==56 && active.homeOrder(second).worker().equals(BUILDER)
                && current.getPersistentData().getCompound(HomeBuild.STAMP).equals(active.homeOrder(second).save()),
                "long road progress and physical receipt");
        denied(()->active.homeOrder(second,next));
        denied(()->HomeBuild.previous(active,TOWN,OWNER,CORE,current));
        active.homeOrder(second).done=133;
        active.acceptHome(second,OWNER);
        active.homeOrder(second).stamp(current);
        var saved=active.save(new CompoundTag(),lookup);
        var reopened=Territory.load(null,saved.copy());
        check(reopened.homeOrder(first).complete() && reopened.homeOrder(second).complete()
                && reopened.homeOrder(first).save().equals(original.save())
                && reopened.homeOrder(second).done()==133 && reopened.home(second).road()==12
                && HomeBuild.previous(reopened,TOWN,OWNER,CORE,current).equals(second)
                && reopened.save(new CompoundTag(),lookup).equals(saved),"second acceptance changed first receipt");
        System.out.println("PASS two homes: 106/106 then 56/133 then 133/133, same worker/job/chest. Concurrent worker, job, chest and foreign owner refused including reload");
    }

    static void progressBill() {
        var plan=new HomePlan(CORE,Direction.NORTH,"oak",true,6);
        var order=new HomeBuild.Order(TOWN,OWNER,CORE,DEST,new WarehouseVisit.Call(ORDER,BUILDER,JOB,101),
                new HomeSupply(List.of()),115);
        order.done=56;
        var box=(ChestBlockEntity)chest(DEST).items();
        box.setItem(1,new ItemStack(Items.GLASS_PANE,1));
        box.setItem(2,new ItemStack(Items.GLASS_PANE,2));
        var bill=new net.minecraft.nbt.ListTag();
        plan.bill().forEach((item,count)->{
            var row=new CompoundTag();
            row.putString("Item",item);
            row.putInt("Count",count);
            bill.add(row);
        });
        HomeDelivery.remaining(HomeBuild.Order.load(HomeAssignment.pause(order,true).save()),plan,box,null,bill);
        int stock=0,missing=0;
        for (var tag:bill) {
            var row=(CompoundTag)tag;
            var item=row.getString("Item");
            check(row.getInt("Remaining")==plan.drawing().stream().skip(56).filter(t->item.equals(t.item())).count()
                    && row.getInt("Transit")==0 && row.getInt("Count")==plan.bill().get(item),"progress "+row);
            stock+=row.getInt("Stock");
            missing+=row.getInt("Missing");
        }
        check(stock==2 && missing==57,"slot 2 excluded, 59 remaining");
        System.out.println("PASS paused bill after reload 56/115, remaining=59 stock=2 missing=57");
    }

    static void loss(HomeBuild.Order order,CompoundTag saved,CourierOrder.Port source,
                     net.minecraft.world.item.Item glass,boolean returning) {
        var before=order.save();
        var id=order.supply.order(order.id(),order.shipped);
        var ledger=CourierJob.load(saved.copy(),lookup);
        var shipment=ledger.owned(OWNER,id);
        var bin=read(WORK,save(source));
        var origin=(ChestBlockEntity)bin.items();
        var spare=chest(DEST);
        var replacement=(ChestBlockEntity)spare.items();
        denied(()->HomeRepair.loss(order,ledger,replacement,origin));
        spare.data().putUUID(HomeRepair.KEY,order.id());
        var first=HomeRepair.loss(order,ledger,replacement,origin);
        if (returning) {
            ledger.cancelOwned(OWNER,id);
            denied(()->HomeRepair.writeOff(order,ledger,first,HomeRepair.loss(order,ledger,replacement,origin)));
        }
        var offer=HomeRepair.loss(order,ledger,replacement,origin);
        var raw=ledger.save(new CompoundTag(),lookup);
        var taken=bin.data().getCompound(CourierOrder.KEY);
        var proof=taken.copy();
        taken.putString("Step","Returned");
        denied(()->HomeRepair.writeOff(order,ledger,offer,offer));
        taken.putString("Step","Taken");
        taken.getCompound("Irrigation").putInt("Count",3);
        denied(()->HomeRepair.writeOff(order,ledger,offer,offer));
        bin.data().put(CourierOrder.KEY,proof);
        var other=(ChestBlockEntity)read(DEST,save(spare)).items();
        denied(()->HomeRepair.writeOff(order,ledger,offer,HomeRepair.loss(order,ledger,other,origin)));
        denied(()->ledger.writeOffHome(OTHER,id,offer.phase(),bin));
        denied(()->HomeRepair.restore(order,offer,offer));
        replacement.setItem(2,new ItemStack(glass));
        denied(()->HomeRepair.writeOff(order,ledger,offer,offer));
        replacement.removeItemNoUpdate(2);
        check(raw.equals(ledger.save(new CompoundTag(),lookup)) && ledger.occupied(DEST) && ledger.occupied(WORK),
                "loss refusal mutated shipment");
        var forged=raw.copy();
        forged.getList("Orders",net.minecraft.nbt.Tag.TAG_COMPOUND).getCompound(0).putBoolean("HomeLoss",true);
        check(CourierJob.load(forged,lookup).quarantined(),"open loss marker accepted");
        HomeRepair.writeOff(order,ledger,offer,HomeRepair.loss(order,ledger,replacement,origin));
        denied(()->HomeRepair.writeOff(order,ledger,offer,offer));
        ledger.visit(shipment,bin,spare,WORK);
        ledger.visit(shipment,bin,spare,DEST);
        check(!ledger.occupied(WORK) && !ledger.occupied(DEST) && shipment.homeLoss()
                && shipment.phase()==CourierJob.Phase.CANCELLED && shipment.view(OWNER).cargo().isEmpty()
                && spare.data().hasUUID(HomeRepair.KEY) && !spare.data().contains(HomeBuild.STAMP)
                && save(source).equals(save(bin)) && before.equals(order.save()),"write-off changed stock, stamp or assignment");
        var closed=CourierJob.load(ledger.save(new CompoundTag(),lookup),lookup);
        var receipt=HomeDelivery.shipment(order,closed);
        check(receipt.homeLoss() && !receipt.pending() && receipt.view(OWNER).cargo().isEmpty()
                && !closed.occupied(WORK) && !closed.occupied(DEST),"reopened written-off cargo");
        denied(()->closed.writeOffHome(OWNER,id,offer.phase(),bin));
        denied(()->closed.reserve(id,B,4,bin,spare,null,null,receipt.supply));
        var restore=HomeRepair.inspect(order,replacement,closed.occupied(DEST),receipt.phase());
        denied(()->HomeRepair.restore(order,offer,restore));
        HomeRepair.restore(order,restore,HomeRepair.inspect(order,replacement,false,receipt.phase()));
        HomeAssignment.verifyReceipt(order,spare.data());
        check(replacement.isEmpty() && before.equals(order.save()) && order.waiting() && save(source).equals(save(bin)),
                "lost cargo was replaced or automatically acknowledged");
        var bill=new net.minecraft.nbt.ListTag();
        var row=new CompoundTag();
        row.putString("Item",receipt.supply.material());
        bill.add(row);
        var plan=new HomePlan(CORE,Direction.NORTH,"oak",glass==Items.GLASS_PANE);
        HomeDelivery.remaining(order,plan,replacement,receipt.phase(),bill);
        check(row.getInt("Missing")==4 && row.getInt("Transit")==0,"loss counted as supply");
        replacement.setItem(2,new ItemStack(glass,4));
        HomeDelivery.remaining(order,plan,replacement,receipt.phase(),bill);
        check(row.getInt("Missing")==0 && row.getInt("Stock")==4,"manual coverage ignored");
        System.out.println("PASS "+receipt.supply.material()+" "+offer.phase()+" loss persisted, 2/0/0, manual +4, no replay");
    }

    static void splitLoss() {
        var glass=Items.GLASS_PANE;
        var first=new HomeSupply.Trip(WORKER,VACANCY,WORK,SEAL,3,"minecraft:glass_pane",2,2);
        var second=new HomeSupply.Trip(WORKER,VACANCY,WORK,SEAL,4,first.item(),2,2);
        var supply=new HomeSupply(List.of(first,second));
        var order=new HomeBuild.Order(TOWN,OWNER,CORE,DEST,new WarehouseVisit.Call(ORDER,BUILDER,JOB,101),supply,106);
        var bin=chest(WORK);
        bin.data().putUUID(WarehouseSupply.KEY,SEAL);
        bin.items().setItem(3,new ItemStack(glass,2));
        bin.items().setItem(4,new ItemStack(glass,2));
        var original=chest(DEST);
        order.stamp((ChestBlockEntity)original.items());
        var lost=supply.order(ORDER,0);
        var ledger=new CourierJob(lookup);
        ledger.reserve(lost,B,2,bin,original,null,null,first.manifest(ORDER,BUILDER,JOB));
        ledger.visit(ledger.owned(OWNER,lost),bin,original,WORK);
        var fresh=chest(DEST);
        var box=(ChestBlockEntity)fresh.items();
        fresh.data().putUUID(HomeRepair.KEY,ORDER);
        var signature=HomeRepair.loss(order,ledger,box,(ChestBlockEntity)bin.items());
        HomeRepair.writeOff(order,ledger,signature,signature);
        var saved=CourierJob.load(ledger.save(new CompoundTag(),lookup),lookup);
        var receipt=HomeDelivery.shipment(order,saved);
        var restore=HomeRepair.inspect(order,box,saved.occupied(DEST),receipt.phase());
        HomeRepair.restore(order,restore,restore);
        var bill=new net.minecraft.nbt.ListTag();
        var row=new CompoundTag();
        row.putString("Item",first.item());
        bill.add(row);
        var plan=new HomePlan(CORE,Direction.NORTH,"oak",true);
        HomeDelivery.remaining(order,plan,box,receipt.phase(),bill,false,receipt.homeLoss());
        check(row.getInt("Missing")==2 && row.getInt("Transit")==2 && bin.items().countItem(glass)==2,
                "loss cancelled the other slot");
        box.setItem(2,new ItemStack(glass,2));
        check(supply.uncoveredAfter(0,4-box.countItem(glass))==0,"manual replacement");
        order.shipped++;
        order.stamp(box);
        var next=supply.order(ORDER,1);
        saved.reserve(next,B,2,bin,fresh,null,null,second.manifest(ORDER,BUILDER,JOB));
        var active=HomeDelivery.current(order,box,saved);
        saved.visit(active,bin,fresh,WORK);
        for (int i=0;i<3;i++) saved.visit(active,bin,fresh,DEST);
        check(active.phase()==CourierJob.Phase.DONE && saved.owned(OWNER,lost).homeLoss()
                && bin.items().isEmpty() && box.countItem(glass)==4 && fresh.matches(next,"Delivered"),
                "second slot not delivered exactly once");
        System.out.println("PASS two slots after reload: first 2 written off, manual +2, second 2 delivered once");
    }

    static void freight(boolean panes) {
        var glass=panes?Items.GLASS_PANE:Items.GLASS;
        var wrong=panes?Items.GLASS:Items.GLASS_PANE;
        var trip=new HomeSupply.Trip(WORKER,VACANCY,WORK,SEAL,3,BuiltInRegistries.ITEM.getKey(glass).toString(),4,6);
        var supply=new HomeSupply(List.of(trip));
        check(!HomeSupply.allowed("tfc:poured_glass"),"unfinished glass");
        check(!HomeSupply.plain(new ItemStack(wrong),trip.item()),"wrong glass");
        var call=new WarehouseVisit.Call(ORDER,BUILDER,JOB,101);
        var order=new HomeBuild.Order(TOWN,OWNER,CORE,DEST,call,supply,106);
        var source=chest(WORK);
        var dest=chest(DEST);
        source.data().putUUID(WarehouseSupply.KEY,SEAL);
        source.items().setItem(3,new ItemStack(glass,6));
        dest.items().setItem(0,new ItemStack(Items.IRON_AXE));
        order.stamp((ChestBlockEntity)dest.items());
        var manifest=trip.manifest(ORDER,BUILDER,JOB);
        var legacy=new CourierOrder.Supply(ORDER,BUILDER,JOB,SEAL,3,true);
        check(!legacy.write().contains("Material") && legacy.equals(CourierOrder.Supply.read(legacy.write())),"legacy codec");
        check(manifest.equals(CourierOrder.Supply.read(manifest.write())) && !legacy.stamped(source.data(),dest.data(),B),
                "separate contracts");
        var id=supply.order(ORDER,0);
        var ledger=new CourierJob(lookup);
        denied(()->ledger.reserve(id,B,3,source,dest,null,null,manifest));
        denied(()->ledger.reserve(OTHER,B,4,source,dest,null,null,manifest));
        HomeRelease.stopped(order,ledger);
        ledger.reserve(id,B,4,source,dest,null,null,manifest);
        denied(()->HomeRelease.stopped(order,ledger));
        var box=(ChestBlockEntity)dest.items();
        var reserved=HomeDelivery.recall(HomeDelivery.current(order,box,ledger),box);
        check(reserved!=null && reserved.id().equals(id) && reserved.phase()==CourierJob.Phase.RESERVED,"reserved offer");
        var wrongBox=chest(DEST);
        denied(()->HomeDelivery.current(order,(ChestBlockEntity)wrongBox.items(),ledger));
        var receipt=dest.data().getCompound(CourierOrder.KEY);
        var signed=receipt.getCompound("Irrigation").copy();
        receipt.getCompound("Irrigation").putInt("Count",5);
        denied(()->HomeDelivery.current(order,box,ledger));
        receipt.put("Irrigation",signed);
        source.items().removeItem(3,1);
        ledger.visit(ledger.owned(OWNER,id),source,dest,WORK);
        check(ledger.owned(OWNER,id).phase()==CourierJob.Phase.RESERVED,"stock changed");
        source.items().setItem(3,new ItemStack(glass,6));
        ledger.visit(ledger.owned(OWNER,id),source,dest,WORK);
        check(ledger.owned(OWNER,id).phase()==CourierJob.Phase.CARRYING && source.items().countItem(glass)==2,"pickup");
        denied(()->HomeRelease.stopped(order,ledger));
        var carrying=HomeDelivery.recall(HomeDelivery.current(order,box,ledger),box);
        check(carrying!=null && !carrying.equals(reserved),"pickup invalidates reserved offer");
        var plan=new HomePlan(CORE,Direction.NORTH,"oak",panes);
        var bill=new net.minecraft.nbt.ListTag();
        var row=new CompoundTag();
        row.putString("Item",trip.item());
        bill.add(row);
        HomeDelivery.remaining(order,plan,box,carrying.phase(),bill);
        check(row.getInt("Transit")==4 && row.getInt("Stock")==0 && row.getInt("Missing")==0,"signed delivery");
        var saved=ledger.save(new CompoundTag(),lookup);
        loss(order,saved,source,glass,false);
        loss(order,saved,source,glass,true);
        var loaded=CourierJob.load(saved,lookup);
        // An external loss after pickup is different from cancelling an uncollected reservation.
        var lost=CourierJob.load(saved.copy(),lookup);
        var origin=read(WORK,save(source));
        var empty=chest(DEST);
        empty.data().putUUID(HomeRepair.KEY,order.id());
        var spare=(ChestBlockEntity)empty.items();
        var pending=lost.owned(OWNER,id);
        denied(()->HomeDelivery.current(order,spare,lost));
        denied(()->HomeRepair.inspect(order,spare,lost.occupied(DEST),pending.phase()));
        lost.visit(pending,origin,empty,DEST);
        check(pending.phase()==CourierJob.Phase.CARRYING && pending.view(OWNER).cargo().getCount()==4,"lost receipt delivered");
        // Even a direct cancellation in the journal cannot prove that the old receiver never accepted the load.
        lost.cancelOwned(OWNER,id);
        denied(()->HomeRelease.stopped(order,lost));
        for (int n=0;n<3;n++) lost.visit(pending,origin,empty,WORK);
        denied(()->HomeRepair.inspect(order,spare,lost.occupied(DEST),pending.phase()));
        check(pending.phase()==CourierJob.Phase.RETURNING && pending.view(OWNER).cargo().getCount()==4
                && lost.occupied(DEST) && origin.items().countItem(glass)==2 && spare.isEmpty(),"unverified cargo moved");
        System.out.println("PASS "+trip.item()+" missing receiver after reload: source=2 cargo=4 spare=0 returning held");
        var returning=CourierJob.load(saved.copy(),lookup);
        var backFrom=read(WORK,save(source));
        var backTo=read(DEST,save(dest));
        check(!returning.returningHome(B,manifest,id),"moving cargo cannot use a return permit");
        returning.cancelOwned(OWNER,id);
        check(HomeDelivery.recall(HomeDelivery.current(order,box,returning),box)==null,"no double recall");
        HomeDelivery.remaining(order,plan,box,CourierJob.Phase.RETURNING,bill);
        check(row.getInt("Transit")==0 && row.getInt("Missing")==4,"return is not supply");
        returning=CourierJob.load(returning.save(new CompoundTag(),lookup),lookup);
        check(returning.returningHome(B,manifest,id) && !returning.returningHome(B,manifest,OTHER)
                && !returning.returningHome(B,legacy,id)
                && !returning.returningHome(B,trip.manifest(ORDER,OTHER,JOB),id),"return scope after restart");
        for (int n=0;n<3;n++) returning.visit(returning.owned(OWNER,id),backFrom,backTo,WORK);
        check(returning.owned(OWNER,id).phase()==CourierJob.Phase.CANCELLED && !returning.returningHome(B,manifest,id)
                && backFrom.items().getItem(3).is(glass) && backFrom.items().getItem(3).getCount()==6
                && backTo.items().countItem(glass)==0 && backTo.data().getCompound(HomeBuild.STAMP).equals(order.save()),
                "cancel returned material exactly once, no change of employer");
        HomeRelease.stopped(order,returning);
        System.out.println("PASS decree denied during reservation, transit and return, allowed after return");
        System.out.println("PASS "+trip.item()+" return 6→2+4→6+0, reloaded return bound to job, keeper and manifest");
        var a=read(WORK,save(source));
        var b=read(DEST,save(dest));
        var o=loaded.owned(OWNER,id);
        check(o.phase()==CourierJob.Phase.CARRYING && o.view(OWNER).cargo().getCount()==4,"cargo reload");
        for (int i=0;i<5;i++) loaded.visit(o,a,b,DEST);
        check(o.phase()==CourierJob.Phase.DONE && a.items().countItem(glass)==2 && b.items().getItem(2).is(glass) && b.items().getItem(2).getCount()==4
                && b.items().getItem(0).is(Items.IRON_AXE) && b.items().getItem(1).isEmpty()
                && b.data().getCompound(HomeBuild.STAMP).equals(order.save()),"receipt, slots and replay");
        var received=(ChestBlockEntity)b.items();
        check(HomeDelivery.recall(HomeDelivery.current(order,received,loaded),received)==null,"no recall after receipt");
        HomeDelivery.remaining(order,plan,received,o.phase(),bill);
        check(row.getInt("Stock")==4 && row.getInt("Transit")==0 && row.getInt("Missing")==0,"stock counted once");
        System.out.println("PASS courier "+trip.item()+": 6→2+4, warehouse slot 4 to work slot 3, tamper refused, NBT while carrying, 5 visits, legacy stamp isolated");
    }

    public static void main(String[] args) {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.minecraft.server.Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        reach();
        material();
        contract();
        secondHome();
        progressBill();
        HomeRemainingChecks.run();
        splitLoss();
        freight(false);
        freight(true);
    }
}
