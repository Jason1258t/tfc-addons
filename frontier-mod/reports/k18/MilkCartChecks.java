package frontier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** Two JVMs. Stand-in barrel component with the real BarrelComponent CODEC shape, no live TFC. */
final class MilkCartChecks {
    static final UUID OWNER=new UUID(18,1), HORSE=new UUID(18,2), CART=new UUID(18,3), ORDER=new UUID(18,4);
    static final BlockPos TAP=new BlockPos(1614,200,1607), RECEIVER=TAP.east(11);
    static Item oak;
    static DataComponentType<CompoundTag> barrel;
    static RegistryAccess lookup;
    static int checks;
    static void test(boolean ok) {
        if (!ok) throw new AssertionError("case "+checks);
        checks++;
    }
    static void reject(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException|IllegalStateException bad) {checks++;return;}
        throw new AssertionError("accepted "+checks);
    }
    static void setup() {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        var items=BuiltInRegistries.ITEM;
        var components=BuiltInRegistries.DATA_COMPONENT_TYPE;
        ((MappedRegistry<?>)items).unfreeze();
        ((MappedRegistry<?>)components).unfreeze();
        oak=Registry.register(items,ResourceLocation.parse("tfc:wood/barrel/oak"),new Item(new Item.Properties()));
        barrel=Registry.register(components,ResourceLocation.parse("tfc:barrel"),
                DataComponentType.<CompoundTag>builder().persistent(CompoundTag.CODEC).build());
        components.freeze();
        items.freeze();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }
    static MilkCart.Plan plan(int count) {
        return new MilkCart.Plan(OWNER,TAP,RECEIVER,HORSE,CART,Direction.NORTH,count);
    }
    static void lane() {
        for (var destination:List.of(TAP,TAP.north(3),TAP.east(33),TAP.east(7).above(),TAP.east(7).north()))
            reject(()->new MilkCart.Plan(OWNER,TAP,destination,HORSE,CART,Direction.NORTH,1));
        for (int count:List.of(-1,0,4)) reject(()->plan(count));
        for (var side:List.of(Direction.EAST,Direction.WEST,Direction.UP))
            reject(()->new MilkCart.Plan(OWNER,TAP,RECEIVER,HORSE,CART,side,1));
        for (var forward:Direction.Plane.HORIZONTAL) for (int length=6;length<=32;length++) {
            var p=new MilkCart.Plan(OWNER,TAP,TAP.relative(forward,length),HORSE,CART,forward.getClockWise(),1);
            test(p.forward()==forward && p.length()==length && p.loading().relative(forward,length).equals(p.unloading()));
            for (int step=0;step<=length;step++) {
                Vec3 axle=Vec3.atBottomCenterOf(p.dock().relative(forward,step));
                Vec3 lead=Vec3.atBottomCenterOf(p.hitch().relative(forward,step));
                test(p.aligned(axle,lead) && !p.aligned(lead,axle) && !p.aligned(axle,lead.add(0,1,0)));
            }
        }
    }
    static ItemStack milk(int amount,int index) {
        var input=new ItemStack(oak);
        var fill=new CompoundTag();
        var slots=new ListTag();
        for (int i=0;i<3;i++) slots.add(new CompoundTag());
        var fluid=new CompoundTag();
        fluid.putString("id","minecraft:milk");
        fluid.putInt("amount",amount);
        fill.put("items",slots);
        fill.put("fluid",fluid);
        fill.putLong("sealedTick",7032400L+index);
        input.set(barrel,fill);
        input.set(DataComponents.MAX_STACK_SIZE,1);
        return input;
    }
    static CompoundTag entity(MilkCart m) {
        var data=new CompoundTag();
        var rack=m.save();
        rack.remove("Phase");
        data.put(MilkCart.RACK,rack);
        return data;
    }
    static void seed(Path dir,int count,int amount) throws Exception {
        var m=new MilkCart(ORDER,plan(count));
        var data=entity(m);
        var witness=data.copy();
        var cargo=new ArrayList<ItemStack>();
        for (int i=0;i<count;i++) cargo.add(milk(amount,i));
        var wrong=new ArrayList<>(cargo);
        wrong.set(0,milk(count==1?1:4000,0));
        test(!m.pack(data,wrong,lookup) && data.equals(witness));
        if (count>1) {
            wrong.set(0,wrong.get(1));
            test(!m.pack(data,wrong,lookup) && data.equals(witness));
        }
        var copy=data.copy();
        copy.getCompound(MilkCart.RACK).putUUID("Order",HORSE);
        test(!m.pack(copy,cargo,lookup));
        test(m.pack(data,cargo,lookup) && cargo.stream().allMatch(ItemStack::isEmpty));
        test(m.loaded() && !m.parked() && m.unpack(data,lookup).isEmpty());
        test(!m.pack(data,List.of(milk(amount,0)),lookup));
        NbtIo.writeCompressed(data,dir.resolve("cart.dat"));
        NbtIo.writeCompressed(m.save(),dir.resolve("order.dat"));
    }
    static void verify(Path dir,int count,int amount) throws Exception {
        var data=NbtIo.readCompressed(dir.resolve("cart.dat"),NbtAccounter.create(65536));
        var saved=NbtIo.readCompressed(dir.resolve("order.dat"),NbtAccounter.create(65536));
        var m=MilkCart.read(saved.copy());
        test(m.plan().equals(plan(count)) && m.order().equals(ORDER) && m.loaded() && m.save().equals(saved));
        for (var key:List.of("Order","Side","Items","Phase","Horse","Cart","Tap","Work","Count")) {
            var bad=saved.copy();
            bad.remove(key);
            reject(()->MilkCart.read(bad));
        }
        var consumed=saved.copy();
        consumed.putString("Phase","EMPTY");
        reject(()->MilkCart.read(consumed));
        // Fixture for completed movement. Only the server probe can verify live parking.
        saved.putString("Phase","PARKED");
        var parked=MilkCart.read(saved);
        test(parked.parked() && parked.loaded());
        test(parked.unpack(new CompoundTag(),lookup).isEmpty());
        for (var key:List.of("Order","Cart","Horse","Work","Items","Tap","Count")) {
            var other=data.copy();
            other.getCompound(MilkCart.RACK).remove(key);
            var prior=other.copy();
            test(parked.unpack(other,lookup).isEmpty() && other.equals(prior));
        }
        var changed=data.copy();
        var slot=changed.getCompound(MilkCart.RACK).getList("Items",10).getCompound(count-1);
        slot.getCompound("components").getCompound("tfc:barrel").putLong("sealedTick",0);
        test(parked.unpack(changed,lookup).isEmpty());
        var delivered=parked.unpack(data,lookup);
        test(delivered.size()==count && !parked.loaded() && data.equals(entity(parked)));
        for (int i=0;i<count;i++) test(ItemStack.matches(milk(amount,i),delivered.get(i)));
        test(MilkCart.read(parked.save()).unpack(data,lookup).isEmpty());
        test(MilkCart.read(saved).unpack(data,lookup).isEmpty());
    }
    public static void main(String[] args) throws Exception {
        setup();
        lane();
        for (int i=1;i<=3;i++) for (int amount:List.of(2000,4000,6000,8000,10000)) {
            if (i>1 && amount!=10000) continue;
            var dir=Path.of(args[1],i+"-"+amount);
            if ("seed".equals(args[0])) seed(Files.createDirectories(dir),i,amount);
            else verify(dir,i,amount);
        }
        System.out.println("PASS milk cart "+args[0]+" checks="+checks+" routes=108 loads=7");
    }
}
