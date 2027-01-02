package frontier;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import frontier.FieldAccess.Plot;
import frontier.FieldLedger.Phase;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.dries007.tfc.util.climate.ClimateRange;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class FieldChecks {
    static HolderLookup.Provider lookup;
    static final UUID ID = new UUID(0, 1), NPC = new UUID(0, 2), OTHER = new UUID(0, 3);
    static final BlockPos SOIL = new BlockPos(1619,199,1604);
    static Plot plot(UUID order, UUID npc, boolean market) {
        return new Plot(order, new UUID(0,4), new UUID(0,5), npc,
                new BlockPos(1606,201,1611), new BlockPos(1607,200,1604), SOIL, market);
    }
    static void check(boolean value, String test) {
        if (!value) throw new AssertionError(test);
    }
    static void refuse(Runnable call) {
        try { call.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("unexpected order accepted");
    }
    static ClimateRange range(String crop) throws Exception {
        try (var in = FieldChecks.class.getResourceAsStream("/data/tfc/tfc/climate_range/crop/" + crop + ".json")) {
            return ClimateRange.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseReader(new InputStreamReader(in))).getOrThrow();
        }
    }
    static void crops() throws Exception {
        var c = range("cabbage");
        var r = range("carrot");
        check(c.checkBoth(10,-10,false) && c.checkBoth(65,27,false) && !c.checkBoth(66,27,false), "cabbage thresholds");
        check(r.checkBoth(15,-10,false) && r.checkBoth(85,27,false) && !r.checkBoth(14,27,false), "carrot thresholds");
        check(FieldCrop.choose(c.checkBoth(40,28,false),0,r.checkBoth(40,28,false),0)==null, "heat");
        check(FieldCrop.choose(c.checkBoth(5,16,false),0,r.checkBoth(5,16,false),0)==null, "dry");
        check(FieldCrop.choose(c.checkBoth(70,16,false),0,r.checkBoth(70,16,false),8)==FieldCrop.CARROT, "wet");
        check(FieldCrop.choose(true,0,true,0)==FieldCrop.CABBAGE && FieldCrop.choose(true,3,true,1)==FieldCrop.CARROT, "deficit");
        check(FieldCrop.choose(false,0,false,0)==null && FieldCrop.choose(false,0,true,2)==FieldCrop.CARROT, "missing seed");
        check(!new FieldCrop.Stage(5,5,.9f).mature() && !new FieldCrop.Stage(4,5,1f).mature()
                && new FieldCrop.Stage(5,5,1f).mature() && new FieldCrop.Stage(4,4,1f).mature(), "age and growth");
        System.out.println("PASS TFC climate: " + c + " / " + r + " + stock, seeds, maturity");
    }
    static ItemStack meal() {
        var stack = new ItemStack(Items.CARROT, 8);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("batch F3"));
        return stack;
    }
    static boolean deposit(SimpleContainer chest, List<ItemStack> cargo, boolean market) {
        return FieldCrop.deposit(chest, lookup, cargo, market, i -> i.is(Items.WHEAT_SEEDS), i -> i.is(Items.CARROT));
    }
    static void inventory() {
        var seed = new ItemStack(Items.WHEAT_SEEDS);
        var food = meal();
        var cargo = List.of(seed, food);
        var chest = new SimpleContainer(27);
        for (int i=2;i<27;i++) chest.setItem(i,new ItemStack(Items.STONE,64));
        check(!FieldCrop.room(chest) && !deposit(chest,cargo,true) && chest.getItem(0).isEmpty()
                && chest.getItem(1).isEmpty() && food.getCount()==8 && seed.getCount()==1,"full atomic");
        chest.removeItemNoUpdate(23);
        check(FieldCrop.room(chest) && deposit(chest,cargo,true),"delivery");
        check(ItemStack.matches(chest.getItem(0),food.copyWithCount(1)) && ItemStack.matches(chest.getItem(1),seed)
                && ItemStack.matches(chest.getItem(23),food.copyWithCount(7)),"market components");
        chest = new SimpleContainer(27);
        chest.setItem(0,new ItemStack(Items.APPLE,3));
        chest.setItem(1,new ItemStack(Items.BEETROOT_SEEDS,2));
        check(deposit(chest,cargo,true) && chest.getItem(0).getCount()==3 && chest.getItem(0).is(Items.APPLE)
                && chest.getItem(1).is(Items.BEETROOT_SEEDS) && ItemStack.matches(chest.getItem(2),seed)
                && ItemStack.matches(chest.getItem(3),food),"occupied market and reserve");
        chest = new SimpleContainer(27);
        check(deposit(chest,List.of(food),false) && chest.getItem(0).isEmpty() && chest.getItem(1).isEmpty()
                && ItemStack.matches(chest.getItem(2),food),"ordinary delivery, no invented seed");
        check(deposit(chest,List.of(seed),true) && chest.getItem(0).isEmpty() && ItemStack.matches(chest.getItem(1),seed),"no seed for sale");
        System.out.println("PASS inventory: atomic refusal, market 1+7, occupied slots, components, no phantom goods");
    }
    static void save(Path path) throws Exception {
        var book = new FieldLedger(lookup);
        var j = book.accept(plot(ID,NPC,true));
        j.phase = Phase.GROW;
        j.crop = FieldCrop.CABBAGE;
        j.status = "GROWING";
        j.age = 1;
        j.hydration = 43;
        j.temperature = 18.5f;
        refuse(() -> book.accept(plot(ID,NPC,false)));
        refuse(() -> book.accept(plot(OTHER,OTHER,false)));
        refuse(() -> book.accept(plot(OTHER,NPC,false)));
        check(book.accept(plot(ID,NPC,true))==j,"replay");
        NbtIo.writeCompressed(book.save(new CompoundTag(),lookup),path);
        System.out.println("PASS JVM1: active plot exclusive, idempotent permission, GROW saved");
    }
    static void reload(Path path) throws Exception {
        var tag = NbtIo.readCompressed(path,NbtAccounter.unlimitedHeap());
        var book = FieldLedger.load(tag,lookup);
        var j = book.accept(plot(ID,NPC,true));
        check(!book.quarantined() && j.phase==Phase.GROW && j.hydration==43 && j.temperature==18.5f
                && j.age==1 && j.crop==FieldCrop.CABBAGE && j.cargo.isEmpty() && j.plot.market(),"GROW reload");
        var chest = new CompoundTag();
        chest.putUUID("FrontierFieldOrder",ID);
        chest.putString("FrontierFieldStep","GROW");
        check(!j.matches(chest),"unstamped");
        chest.putUUID("FrontierFarmOwner",OTHER);
        check(!j.matches(chest),"foreign chest");
        chest.putUUID("FrontierFarmOwner",NPC);
        check(j.matches(chest),"valid chest");
        chest.putString("FrontierFieldStep","FETCH");
        check(!j.matches(chest),"stale receipt");
        check(!FieldRoute.reached(1,false,true) && !FieldRoute.reached(4,true,true)
                && !FieldRoute.reached(1,true,false) && FieldRoute.reached(1.25,true,true),"wall / range / airborne");
        j.phase=Phase.PICKUP;
        var evidence=(CompoundTag)meal().save(lookup);
        j.drops.add(new FieldLedger.Drop(OTHER,evidence));
        var pending=FieldLedger.load(book.save(new CompoundTag(),lookup),lookup);
        var pickup=pending.jobs.get(NPC);
        check(!pending.quarantined() && pickup.phase==Phase.PICKUP && pickup.cargo.isEmpty()
                && pickup.drops.size()==1 && pickup.drops.getFirst().matches(OTHER,evidence)
                && !pickup.drops.getFirst().matches(ID,evidence)
                && !pickup.drops.getFirst().matches(OTHER,(CompoundTag) meal().copyWithCount(9).save(lookup)),
                "pending drops are evidence, not inventory");
        j.drops.clear();
        j.phase=Phase.DONE;
        check(!book.accept(plot(ID,NPC,true)).active(),"completed replay");
        var next = book.accept(plot(OTHER,NPC,false));
        next.phase=Phase.HELD;
        next.cargo.add(meal());
        var copied = FieldLedger.load(book.save(new CompoundTag(),lookup),lookup);
        check(!copied.quarantined() && ItemStack.matches(copied.jobs.get(NPC).cargo.getFirst(),meal())
                && !copied.jobs.get(NPC).active(),"disputed cargo");
        copied.jobs.get(NPC).phase=Phase.DONE;
        refuse(() -> copied.accept(plot(ID,NPC,true)));
        tag.getList("Jobs",10).getCompound(0).putString("Phase","RETURN");
        check(FieldLedger.load(tag,lookup).quarantined(),"missing cargo");
        System.out.println("PASS JVM2: restart, owner, stale chest, wall and distance gates, DONE replay, retired UUID, HELD components, corrupt input quarantined");
    }
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        if ("fieldSave".equals(args[0])) save(Path.of(args[1]));
        else { reload(Path.of(args[1])); inventory(); crops(); }
    }
}
