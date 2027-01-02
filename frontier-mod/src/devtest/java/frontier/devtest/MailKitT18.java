package frontier.devtest;

import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.items.IItemHandler;

import static frontier.devtest.MailJourneyT18.*;
import static frontier.devtest.PizzaCounterT18.*;
import static frontier.devtest.SupplyTest.*;

/** Measure an actual inventory separately from Astikor's decision to allow this particular puller. */
final class MailKitT18 {
    static Object inspect(Mob courier) throws Exception {
        var inspect=Class.forName("frontier.MailKit").getDeclaredMethod("inspect",Mob.class,ItemStack.class,ItemStack.class);
        inspect.setAccessible(true);
        return inspect.invoke(null,courier,new ItemStack(Items.STICK,3),new ItemStack(Items.PAPER,2));
    }

    static int capacity(Object observed,String expected) throws Exception {
        var kind=field(observed,observed.getClass(),"kind");
        var units=(int)field(observed,observed.getClass(),"units");
        require(expected.equals(kind.toString()) && (expected.equals("HANDS")?units==0:units>0),
                "capacity "+observed+" expected "+expected);
        return units;
    }

    static void wear(ItemStack stack) throws Exception {
        require(owner.getMainHandItem().isEmpty(),"occupied hand");
        owner.setItemInHand(InteractionHand.MAIN_HAND,stack);
        open(owner,FROM);
        choose(owner,"staff");
        choose(owner,"equip");
        require(owner.getMainHandItem().isEmpty(),"gear not debited");
    }

    static ItemStack removeGear() throws Exception {
        choose(owner,"unequip");
        var stack=owner.getMainHandItem();
        require(!stack.isEmpty(),"gear lost");
        owner.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
        return stack;
    }

    static int pack(Mob courier) throws Exception {
        var stack=item("sophisticatedbackpacks:backpack");
        var type=Class.forName("net.p3pp3rf1y.sophisticatedbackpacks.backpack.wrapper.BackpackWrapper");
        var wrapper=type.getMethod("fromStack",ItemStack.class).invoke(null,stack);
        var slots=(IItemHandler)type.getMethod("getInventoryHandler").invoke(wrapper);
        var id=(Optional<?>)type.getMethod("getContentsUuid").invoke(wrapper);
        require(id.isPresent() && slots.getSlots()>=2,"uninitialized backpack");
        var before=stack.save(level.registryAccess()).copy();
        wear(stack);
        var units=capacity(inspect(courier),"BACKPACK");
        require(units==64*slots.getSlots(),"unexpected empty backpack units "+units);
        for (int i=0;i<slots.getSlots();i++) require(slots.getStackInSlot(i).isEmpty(),"backpack copy");
        var taken=removeGear();
        var after=type.getMethod("fromStack",ItemStack.class).invoke(null,taken);
        require(before.equals(taken.save(level.registryAccess())) && id.equals(type.getMethod("getContentsUuid").invoke(after)),
                "changed backpack identity");
        return slots.getSlots();
    }

    static boolean cart(Mob courier,String name,String kind,int slots) throws Exception {
        var type=BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("tfcastikorcarts:"+name)).orElseThrow();
        var vehicle=type.create(level);
        require(vehicle instanceof Container,"missing cart inventory "+name);
        vehicle.setPos(Vec3.atBottomCenterOf(courier.blockPosition().south(2)));
        require(level.addFreshEntity(vehicle),"spawn "+name);
        var hitch=vehicle.getClass().getMethod("setPulling",Entity.class);
        var puller=vehicle.getClass().getMethod("getPulling");
        try {
            var inv=(Container)vehicle;
            require(inv.getContainerSize()==slots && inv.isEmpty(),"cart size "+name);
            var kit=Class.forName("frontier.MailKit");
            var klass=Class.forName("frontier.MailKit$Kind");
            var method=kit.getDeclaredMethod("cart",klass,Container.class,ItemStack.class,ItemStack.class);
            method.setAccessible(true);
            var value=klass.getDeclaredField(kind);
            value.setAccessible(true);
            int units=capacity(method.invoke(null,value.get(null),inv,new ItemStack(Items.STICK,3),
                    new ItemStack(Items.PAPER,2)),kind);
            require(units==64*slots,"usable slots "+name+" "+units);
            capacity(inspect(courier),"HANDS");
            hitch.invoke(vehicle,courier);
            var actual=puller.invoke(vehicle);
            var nifty=Class.forName("com.jusipat.astikorcartsredux.util.NiftyWorld");
            var world=nifty.getMethod("get",Level.class).invoke(null,level);
            var drawn=(Optional<?>)nifty.getMethod("getDrawn",Entity.class).invoke(world,courier);
            boolean attached=actual==courier;
            require(attached?drawn.isPresent() && drawn.get()==vehicle:actual==null && drawn.isEmpty(),"one-sided hitch");
            require(capacity(inspect(courier),attached?kind:"HANDS")==(attached?units:0) && inv.isEmpty(),"phantom capacity");
            System.out.println(LOG+"kit cart="+name+" slots="+slots+" units="+units+" npc="+(attached?"attached":"denied"));
            return attached;
        } finally {
            if (puller.invoke(vehicle)==courier) hitch.invoke(vehicle,(Object)null);
            vehicle.discard();
        }
    }

    static void step() throws Exception {
        bed(BED);
        hireKeeper(32);
        MailBagT18.face=BaselineRestartTest.outfit(level,worker,"warehouse_keeper");
        place(owner,FROM);
        MailBagT18.role("courier","courier");
        var courier=(Mob)level.getEntity(worker);
        owner.getInventory().selected=3;
        capacity(inspect(courier),"HANDS");
        wear(new ItemStack(Items.BUNDLE));
        require(capacity(inspect(courier),"BAG")==64 && removeGear().is(Items.BUNDLE),"bundle");
        int slots=pack(courier);
        boolean hand=cart(courier,"hand_cart/oak","HAND_CART",10);
        boolean supply=cart(courier,"supply_cart/maple","SUPPLY_CART",45);
        capacity(inspect(courier),"HANDS");
        require(journal().getList("Trips",10).isEmpty() && courier.getPersistentData().getInt("FrontierMailDelivered")==0,
                "unexpected delivery");
        result="PASS kit=capacity hands=0 bag=64 carts=10,45 copies=0 backpack="+slots
                +" handAttached="+hand+" supplyAttached="+supply;
    }
}
