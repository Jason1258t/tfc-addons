package frontier;

import frontier.FieldAccess.Plot;
import frontier.FieldLedger.Job;
import frontier.FieldLedger.Phase;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

/** The detached jobs below simulate outcomes of the existing F3 driver, never a Minecraft world. */
public final class FarmPlanChecks {
    static HolderLookup.Provider lookup;
    static final UUID ID = new UUID(6,1), FARMER = new UUID(6,2), OTHER = new UUID(6,3);
    static final BlockPos A = new BlockPos(1619,199,1604), B = A.east(3), WORK = new BlockPos(1607,200,1604);
    static final List<BlockPos> BOTH = List.of(A, B);

    static Plot plot(UUID order, UUID npc, BlockPos soil) {
        return new Plot(order, new UUID(6,4), new UUID(6,5), npc,
                new BlockPos(1606,201,1611), WORK, soil, true);
    }

    static void check(boolean value, String test) {
        if (!value) throw new AssertionError(test);
    }

    static void refuse(Runnable call) {
        try { call.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("unexpected plan accepted");
    }

    static ChestBlockEntity chest() {
        var c = new ChestBlockEntity(WORK, Blocks.CHEST.defaultBlockState());
        c.getPersistentData().putUUID("FrontierFarmOwner", FARMER);
        return c;
    }

    static void weather() throws Exception {
        var tomato = new CropOutlook.Range(2,31,20,85);
        var tolerant = new CropOutlook.Range(0,34,15,90);
        var spring = new CropOutlook.Sample(12,35,75);
        var frost = new CropOutlook.Sample(-1,35,75);
        var cold = new CropOutlook.Sample(1,35,75);
        var dry = new CropOutlook.Sample(18,12,52);
        long now = 9655200;
        int idle = 4*24000;
        var full = CropOutlook.project("томат",now,100,idle,tomato,tolerant,null,i->spring);
        check(full.due()==now+2400000 && full.due()>10080000,"grows across calendar boundaries");
        var late = CropOutlook.project("томат",now,100,idle,tomato,tolerant,null,i->i>=300?frost:spring);
        check(late.risk() && !late.possible() && late.note().contains("75 сут.") && late.note().contains("холод"),
                "first frost before maturity");
        var early = CropOutlook.project("томат",now,45,idle,tomato,tolerant,null,i->i>=300?frost:spring);
        check(early.due()==now+45*24000,"regrowth beats frost");
        var pause = CropOutlook.project("томат",now,2,idle,tomato,tolerant,null,i->i==2?cold:spring);
        check(pause.due()==now+60000,"both sides of tolerated pause");
        var expired = CropOutlook.project("томат",now,2,12000,tomato,tolerant,null,i->i==2?cold:spring);
        check(expired.risk() && !expired.possible(),"expiry while growth stalled");
        var off = CropOutlook.project("томат",now,2,idle,tomato,tolerant,null,i->i==0?spring:dry);
        var on = CropOutlook.project("томат",now,2,idle,tomato,tolerant,new CropOutlook.Water(20,70),i->i==0?spring:dry);
        var excess = CropOutlook.project("томат",now,2,idle,tomato,tolerant,new CropOutlook.Water(20,50),i->i==0?spring:dry);
        check(off.risk() && excess.risk() && on.possible() && on.note().contains("поливе"),"conditional irrigation only");
        var bad = CropOutlook.project("томат",now,2,idle,tomato,tolerant,null,i->new CropOutlook.Sample(Float.NaN,35,75));
        check(!bad.possible() && !bad.risk(),"missing data grants no seed and cannot end a live job");
        for (int day=1;day<=120;day++) for (int delta=-1;delta<=1;delta++) {
            int edge=day*4+delta;
            var forecast=CropOutlook.project("томат",now,day,idle,tomato,tolerant,null,i->i==edge?frost:spring);
            check(forecast.possible()==(delta>0),"bad hazard boundary "+day+" "+delta);
        }
        System.out.println("PASS local weather, 360 frost edges, first and repeat harvest, idle expiry, water and data failures");
    }

    static void limits() {
        var p = plot(ID,FARMER,A);
        var book = new FieldLedger(lookup);
        var square = FarmPlan.rectangle(B.south(), A);
        check(square.size() == 8 && square.getFirst().equals(A) && square.getLast().equals(B.south()), "rectangle");
        check(FarmPlan.rectangle(A, A.east(11).south(11)).size()==144,"full assignment");
        refuse(() -> FarmPlan.rectangle(A, A.east(144)));
        refuse(() -> FarmPlan.rectangle(A, A.above()));
        refuse(() -> FarmPlan.rectangle(A, new BlockPos(Integer.MIN_VALUE,199,Integer.MIN_VALUE)));
        refuse(() -> book.accept(p, List.of(A,A), 2));
        refuse(() -> book.accept(p, List.of(B,A), 2));
        refuse(() -> book.accept(p, BOTH, 0));
        refuse(() -> book.accept(p, BOTH, 17));
        check(book.jobs.isEmpty(), "no partial reservation");
        var root = book.accept(p, square, 16);
        check(book.accept(p,square,16) == root, "idempotent");
        refuse(() -> book.accept(p,square,15));
        refuse(() -> book.accept(p));
        refuse(() -> book.accept(plot(OTHER,OTHER,B.south())));
        refuse(() -> book.accept(plot(ID,OTHER,B.south(2))));
        check(book.jobs.size()==1, "exclusive plot");
        for (int i=0; i<128; i++) {
            var j = root.plan.next();
            j.crop = FieldCrop.CABBAGE;
            j.phase = j.deposited();
            check(root.plan.view().completed()==i+1, "progress");
        }
        check(!root.plan.runnable() && root.plan.done(), "finite plan");
        System.out.println("PASS limits, rectangle, duplicate UUID, secondary plot exclusivity, 8 x 16 complete");
    }

    static void save(Path path) throws Exception {
        var book = new FieldLedger(lookup);
        var a = book.accept(plot(ID,FARMER,A), BOTH, 2);
        var plan = a.plan;
        var b = plan.beds.getLast();
        var c = chest();
        a.stamp(c, Phase.SCOUT);
        check(plan.next()==a && a.matches(c.getPersistentData()) && b.matches(c.getPersistentData()), "initial");
        a.status="CLIMATE";
        check(plan.next()==b, "dry bed yields");
        b.status="MOVING";
        check(plan.next()==b, "walk retained");
        b.status="NO_SEED";
        check(plan.next()==a, "missing seed yields");
        b.phase=Phase.RESTOCK;
        check(plan.next()==b, "return unused seed first");
        b.phase=Phase.PICKUP;
        check(plan.next()==b, "pickup retained");
        b.phase=Phase.RETURN;
        check(plan.next()==b, "cargo retained");
        b.phase=Phase.HELD;
        check(!plan.runnable(), "uncertain cargo freezes work");
        b.crop=FieldCrop.CABBAGE;
        b.stamp(c,Phase.GROW);
        b.status="GROWING";
        check(FieldCrop.choose(true,plan.growing(FieldCrop.CABBAGE),true,plan.growing(FieldCrop.CARROT))
                ==FieldCrop.CARROT,"growing stock tie");
        a.crop=FieldCrop.CARROT;
        a.stamp(c,Phase.GROW);
        var stale=c.getPersistentData().copy();
        a.stamp(c,a.deposited());
        check(a.cycle==2 && a.crop==null && a.age==-1 && plan.view().completed()==1 && !plan.done(),"second cycle reset");
        a.crop=FieldCrop.CARROT;
        a.stamp(c,Phase.GROW);
        check(!a.matches(stale) && a.matches(c.getPersistentData()), "same phase stale cycle");
        check(b.phase==Phase.GROW && b.cycle==1 && plan.growing(FieldCrop.CARROT)==1, "one bed unchanged");
        var root = new CompoundTag();
        // Four independent 36-bed blocks, with an aisle between the blocks.
        var large=new FieldLedger(lookup);
        var soils=new java.util.ArrayList<BlockPos>();
        for (int x=0;x<2;x++) for (int z=0;z<2;z++) {
            var corner=A.east(8*x).south(8*z);
            soils.addAll(FarmPlan.rectangle(corner,corner.east(5).south(5)));
        }
        var batch=large.accept(plot(OTHER,FARMER,A),soils,16);
        var last=batch.plan.beds.getLast();
        last.crop=FieldCrop.BARLEY;
        var store=chest();
        last.stamp(store,Phase.GROW);
        var growing=new FieldLedger(lookup);
        var tomato=growing.accept(plot(ID,FARMER,A),BOTH,16);
        tomato.crop=FieldCrop.TOMATO;
        var pumpkin=tomato.plan.beds.getLast();
        pumpkin.crop=FieldCrop.PUMPKIN;
        var box=chest();
        box.setItem(1,new ItemStack(Items.STICK,4));
        check(FieldCrop.supportSlot(box,lookup)==-1,"seed reserve not a supply slot");
        box.setItem(4,new ItemStack(Items.STICK,2));
        check(FieldCrop.supportSlot(box,lookup)==4,"ordinary supports");
        var named=new ItemStack(Items.STICK);
        named.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("reserved"));
        check(!FieldCrop.support(named,lookup),"named stick");
        var image=new CompoundTag();
        image.putString("id","minecraft:stick");
        var components=new CompoundTag();
        var heat=new CompoundTag();
        components.put("tfc:heat",heat);
        image.put("components",components);
        check(SurveyFunds.coldStick(image),"empty heat from TFC");
        heat.putFloat("temperature",100f);
        check(!SurveyFunds.coldStick(image),"hot support");
        for (var bed:tomato.plan.beds) {
            bed.phase=Phase.RETURN;
            bed.food=5;
            bed.stamp(box,bed.deposited());
            check(bed.phase==Phase.GROW && bed.cycle==2 && bed.food==0 && bed.seeds==0 && bed.crop.repeating(),
                    "a new harvest does not consume another seed");
        }
        root.put("Regrowth",growing.save(new CompoundTag(),lookup));
        saveEstimate(root);
        root.put("RegrowthChest",box.saveCustomOnly(lookup));
        root.put("WholeFarm",large.save(new CompoundTag(),lookup));
        root.put("FarmChest",store.saveCustomOnly(lookup));
        root.put("Ledger", book.save(new CompoundTag(),lookup));
        root.put("Chest", c.saveCustomOnly(lookup));
        NbtIo.writeCompressed(root,path);
        System.out.println("PASS JVM1 dry and seedless yield, single route, cargo, holds, crop mix, stale receipt, cycles 2+1 saved");
    }

    static void saveEstimate(CompoundTag root) {
        var book = new FieldLedger(lookup);
        var a = book.accept(plot(ID,FARMER,A), BOTH, 3);
        var b = a.plan.beds.getLast();
        var box = chest();
        a.crop = FieldCrop.CARROT;
        a.stamp(box,a.deposited());
        a.crop = FieldCrop.TOMATO;
        a.harvestDue = 10080000;
        a.stamp(box,Phase.GROW);
        b.crop = FieldCrop.PUMPKIN;
        b.harvestDue = 12240000;
        b.stamp(box,Phase.GROW);
        for (int i=0;i<20;i++) {
            var stale = box.getPersistentData().copy();
            a.stamp(box,Phase.RETURN);
            a.stamp(box,a.deposited());
            check(a.canStop() && a.phase==Phase.GROW && a.harvests==i+1 && a.cycle==2
                    && a.completed()==i+2 && !a.matches(stale),"repeat delivery "+i);
        }
        a.forecast="томат · до зрелости около 15 сут.";
        // Persist a stop while the drop is still a world entity. The snapshot cannot mint cargo.
        var evidence = new CompoundTag();
        evidence.putString("id","tfc:food/pumpkin");
        b.drops.add(new FieldLedger.Drop(OTHER,evidence));
        b.stamp(box,Phase.PICKUP);
        var earlier = box.getPersistentData().copy();
        b.finishHarvest(box,"STOPPED");
        check(!b.matches(earlier) && !b.canStop() && b.phase==Phase.PICKUP && b.completed()==0
                && a.plan.next()==b && a.plan.view().completed()==21,"pending pickup after stop");
        root.put("Estimate",book.save(new CompoundTag(),lookup));
        root.put("EstimateChest",box.saveCustomOnly(lookup));
    }

    static void reloadEstimate(CompoundTag root) {
        var tag = root.getCompound("Estimate");
        var book = FieldLedger.load(tag,lookup);
        var a = book.jobs.get(FARMER);
        var box = chest();
        box.loadCustomOnly(root.getCompound("EstimateChest"),lookup);
        check(!book.quarantined() && a.matches(box.getPersistentData()) && a.canStop()
                && a.harvests==20 && a.harvestDue==10080000 && a.forecast.contains("15 сут.") && a.completed()==21,"estimate after JVM restart");
        var b = a.plan.next();
        check(b!=a && !b.canStop() && b.finish.equals("STOPPED") && b.harvestDue==12240000
                && b.drops.getFirst().id().equals(OTHER) && b.cargo.isEmpty(),"stopped pickup survives");
        b.drops.clear();
        b.stamp(box,Phase.RETURN);
        b.stamp(box,b.deposited());
        check(b.phase==Phase.DONE && b.harvests==1 && b.status.equals("STOPPED")
                && a.plan.next()==a && a.plan.view().completed()==22,"final delivery once, neighbour active");
        a.finishHarvest(box,"WEATHER");
        var restored = FieldLedger.load(book.save(new CompoundTag(),lookup),lookup).jobs.get(FARMER);
        check(restored.plan.done() && !restored.canStop() && restored.matches(box.getPersistentData())
                && restored.plan.view().completed()==22 && restored.status.equals("WEATHER"),"no phantom cycles");
        for (var reason:List.of("STOPPED","DEAD","LOST","WEATHER")) {
            var one = new FieldLedger(lookup);
            var j = one.accept(plot(ID,FARMER,A));
            j.crop = FieldCrop.TOMATO;
            j.harvestDue = 10080000;
            j.stamp(box,Phase.HARVEST);
            j.finishHarvest(box,reason);
            var r = FieldLedger.load(one.save(new CompoundTag(),lookup),lookup).jobs.get(FARMER);
            check(r.plan.done() && r.completed()==0 && r.status.equals(reason) && !r.canStop()
                    && r.matches(box.getPersistentData()),"single before first delivery "+reason);
        }
        for (int i=0;i<8;i++) {
            var bad = tag.copy();
            var job = bad.getList("Jobs",10).getCompound(0);
            switch (i) {
                case 0 -> job.remove("HarvestDue");
                case 1 -> job.putLong("HarvestDue",0);
                case 2 -> job.putString("Crop","BARLEY");
                case 3 -> job.putInt("Harvests",-1);
                case 4 -> job.putString("Finish","STOPPED");
                case 5 -> job.putString("Phase","DONE");
                case 6 -> job.getList("OtherBeds",10).getCompound(0).putString("Finish","INVALID");
                case 7 -> job.putLong("Harvests",3);
            }
            var invalid = FieldLedger.load(bad,lookup);
            check(invalid.quarantined() && bad.equals(invalid.save(new CompoundTag(),lookup)),"bad estimate "+i);
        }
        System.out.println("PASS JVM2 harvest estimate, 20 repeat deliveries, stopped pickup, 4 endings, 8 malformed saves");
    }

    static void reload(Path path) throws Exception {
        var root = NbtIo.readCompressed(path,NbtAccounter.unlimitedHeap());
        reloadEstimate(root);
        var regrowth=FieldLedger.load(root.getCompound("Regrowth"),lookup);
        var box=chest();
        box.loadCustomOnly(root.getCompound("RegrowthChest"),lookup);
        var tomato=regrowth.jobs.get(FARMER);
        check(!regrowth.quarantined() && tomato.matches(box.getPersistentData()) && tomato.crop==FieldCrop.TOMATO
                && tomato.plan.beds.getLast().crop==FieldCrop.PUMPKIN,"both live roots after restart");
        for (int cycle=2;cycle<=16;cycle++) for (var bed:tomato.plan.beds) {
            check(bed.cycle==cycle && bed.phase==Phase.GROW && bed.crop.repeating(),"wait at the same plant");
            bed.phase=Phase.RETURN;
            bed.stamp(box,bed.deposited());
        }
        check(tomato.plan.done() && tomato.plan.view().completed()==32 && !tomato.plan.runnable(),"quit after harvest limit");
        check(FieldCrop.choose(-1,-1,-1,0,1)==FieldCrop.TOMATO && FieldCrop.choose(-1,-1,-1,1,0)==FieldCrop.PUMPKIN,
                "fresh crop priorities");
        System.out.println("PASS JVM2 tomato + pumpkin 32 harvest transitions, no extra seed, no replant");
        var large=FieldLedger.load(root.getCompound("WholeFarm"),lookup);
        var store=chest();
        store.loadCustomOnly(root.getCompound("FarmChest"),lookup);
        var batch=large.jobs.get(FARMER);
        check(!large.quarantined() && batch.plan.beds.size()==144 && batch.plan.cycles==16
                && batch.matches(store.getPersistentData()) && batch.plan.beds.getLast().crop==FieldCrop.BARLEY,
                "whole farm after restart");
        for (var job:batch.plan.beds) check(batch.plan.next()==job,"one turn per bed");
        System.out.println("PASS 4 fields x 36, barley, 16 cycles, 144 turns and one matching chest after JVM restart");
        var tag = root.getCompound("Ledger");
        var book = FieldLedger.load(tag,lookup);
        var c = chest();
        c.loadCustomOnly(root.getCompound("Chest"), lookup);
        var a = book.accept(plot(ID,FARMER,A), BOTH, 2);
        var plan = a.plan;
        var b = plan.beds.getLast();
        check(!book.quarantined() && a.matches(c.getPersistentData()) && b.matches(c.getPersistentData()),"restart");
        check(a.cycle==2 && b.cycle==1 && b.plot.soil().equals(B) && a.crop==FieldCrop.CARROT && b.crop==FieldCrop.CABBAGE,
                "independent growth");
        a.stamp(c,a.deposited());
        check(!plan.done() && plan.next()==b && plan.view().completed()==2, "first bed done");
        refuse(() -> book.accept(plot(OTHER,OTHER,A)));
        b.stamp(c,b.deposited());
        check(!plan.done() && plan.next()==b && plan.view().completed()==3,"last cycle pending");
        b.crop=FieldCrop.CARROT;
        b.stamp(c,b.deposited());
        check(plan.view().done() && plan.view().completed()==4 && !plan.runnable(),"finite");
        check(book.accept(plot(ID,FARMER,A),BOTH,2)==a && plan.done(),"completed replay");
        var next=book.accept(plot(OTHER,FARMER,B));
        check(next.plan.receipt().equals("SCOUT") && next.plan.beds.size()==1,"legacy cycle after plan");
        next.crop=FieldCrop.CARROT;
        next.phase=Phase.DONE;
        refuse(() -> book.accept(plot(ID,FARMER,A),BOTH,2));
        var legacy = FieldLedger.load(book.save(new CompoundTag(),lookup),lookup);
        check(!legacy.quarantined() && legacy.jobs.get(FARMER).plan.done(), "standalone F3 persisted");
        System.out.println("PASS JVM2 chest and ledger, independent beds, replay, 4/4, released plots, retired UUID and F3 handoff");
        for (int i=0;i<8;i++) {
            var bad=tag.copy();
            var job=bad.getList("Jobs",10).getCompound(0);
            var child=job.getList("OtherBeds",10).getCompound(0);
            switch (i) {
                case 0 -> job.remove("Cycles");
                case 1 -> child.putInt("Cycle",3);
                case 2 -> child.putLong("Soil",A.asLong());
                case 3 -> child.putUUID("Owner",OTHER);
                case 4 -> child.putString("Phase","DONE");
                case 5 -> job.putInt("Cycles",17);
                case 6 -> child.putInt("Cycles",2);
                case 7 -> child.remove("Cycle");
            }
            var invalid=FieldLedger.load(bad,lookup);
            check(invalid.quarantined() && bad.equals(invalid.save(new CompoundTag(),lookup)),"quarantine "+i);
        }
        var x = new Job(plot(ID,FARMER,A));
        var y = new Job(plot(ID,FARMER,B));
        for (var j : List.of(x,y)) {
            j.phase = Phase.HELD;
            j.cargo.add(new ItemStack(Items.WHEAT_SEEDS));
        }
        refuse(() -> new FarmPlan(List.of(x,y),2));
        System.out.println("PASS 8 malformed plan snapshots quarantined and retained, two simultaneous loads rejected");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        if ("farmPlanSave".equals(args[0])) { weather(); limits(); save(Path.of(args[1])); }
        else reload(Path.of(args[1]));
    }
}
