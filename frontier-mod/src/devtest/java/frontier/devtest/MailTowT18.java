package frontier.devtest;

import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

import static frontier.devtest.MailBagT18.*;
import static frontier.devtest.MailJourneyT18.*;
import static frontier.devtest.PizzaCounterT18.*;
import static frontier.devtest.PizzaOrderT18.click;
import static frontier.devtest.PizzaOrderT18.count;
import static frontier.devtest.SupplyTest.*;

/** Disposable worlds only. Astikor controls the hitch and movement. Cargo stays in MailRoutes. */
final class MailTowT18 {
    private static final String PROOF_KEY="FrontierTowFixture", XP="FrontierMailDelivered";
    private static UUID cart;
    private static String handover;
    private static Vec3 loadedCart, loadedMob, previousCart;
    private static int motion;

    private static boolean gate(Entity vehicle,Mob mob,String name) throws Exception {
        var base=Class.forName("com.jusipat.astikorcartsredux.entity.AbstractDrawnEntity");
        var predicate=base.getDeclaredMethod(name,Entity.class);
        predicate.setAccessible(true);
        return (boolean)predicate.invoke(vehicle,mob);
    }

    private static void trace(String stage,Entity vehicle,Mob mob) throws Exception {
        var nifty=Class.forName("com.jusipat.astikorcartsredux.util.NiftyWorld");
        var world=nifty.getMethod("get",net.minecraft.world.level.Level.class).invoke(null,level);
        var back=(java.util.Optional<?>)nifty.getMethod("getDrawn",Entity.class).invoke(world,mob);
        var puller=vehicle.getClass().getMethod("getPulling").invoke(vehicle);
        System.out.println(LOG+"tow state="+stage+" pulling="+(puller==mob)+" drawn="+(back.orElse(null)==vehicle)
                +" mobLookup="+(level.getEntity(worker)==mob)+" cartLookup="+(level.getEntity(cart)==vehicle)
                +" mobAlive="+mob.isAlive()+" cartAlive="+vehicle.isAlive()
                +" passenger="+vehicle.hasPassenger(mob)+" d2="+vehicle.distanceToSqr(mob)
                +" inventory="+(vehicle instanceof Container c?c.getContainerSize()+"/empty="+c.isEmpty():"absent")
                +" kit="+MailKitT18.inspect(mob)+" tick="+ticks);
    }

    private static Mob linked() throws Exception {
        var mob=(Mob)level.getEntity(worker);
        var vehicle=level.getEntity(cart);
        require(mob!=null,"missing worker "+worker);
        require(vehicle!=null,"missing cart "+cart);
        require(mob.isAlive(),"dead worker");
        require(vehicle.isAlive(),"dead cart");
        require(vehicle instanceof Container,"cart without inventory");
        var inv=(Container)vehicle;
        require(inv.getContainerSize()==10,"cart size "+inv.getContainerSize());
        require(inv.isEmpty(),"occupied cart");
        boolean forward=vehicle.getClass().getMethod("getPulling").invoke(vehicle)==mob;
        var kit=MailKitT18.inspect(mob);
        if (!forward || ticks==155 || ticks%200==0) trace("linked",vehicle,mob);
        require(forward,"missing forward hitch tick="+ticks);
        require(MailKitT18.capacity(kit,"HAND_CART")==640,"insufficient cart capacity");
        return mob;
    }

    private static void verifyConfig(Entity vehicle) throws Exception {
        var file=net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("astikorcartsredux-common.toml");
        var digest=java.security.MessageDigest.getInstance("SHA-256").digest(java.nio.file.Files.readAllBytes(file));
        var sha=java.util.HexFormat.of().formatHex(digest);
        var config=vehicle.getClass().getMethod("getConfig").invoke(vehicle);
        var entry=config.getClass().getField("pullEntities").get(config);
        var allowed=entry.getClass().getMethod("get").invoke(entry);
        System.out.println(LOG+"tow config="+file.getFileName()+" sha256="+sha+" pull_animals="+allowed);
        require(sha.equals("311625af2a2b7fd3a519951d5c2911ecadced5c169bc9b7f9361afa4274e4965")
                && java.util.List.of("minecraft:player").equals(allowed),"not the ordinary 6dff hand cart policy");
    }

    private static void start() throws Exception {
        prepareRoute();
        var mob=(Mob)level.getEntity(worker);
        require(mob.getPersistentData().getInt(XP)==0,"unexpected experience");
        var type=BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("tfcastikorcarts:hand_cart/oak")).orElseThrow();
        var vehicle=type.create(level);
        verifyConfig(vehicle);
        require(BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).toString().equals("easy_npc:humanoid"),"puller type");
        boolean placed=false;
        for (var d:net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var pos=mob.blockPosition().relative(d,2);
            vehicle.setPos(Vec3.atBottomCenterOf(pos));
            if (level.noCollision(vehicle) && level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),net.minecraft.core.Direction.UP)) {
                placed=true;
                break;
            }
        }
        require(placed && level.addFreshEntity(vehicle),"cart site");
        cart=vehicle.getUUID();
        MailKitT18.capacity(MailKitT18.inspect(mob),"HANDS");
        trace("before",vehicle,mob);
        System.out.println(LOG+"tow predicates canPull="+gate(vehicle,mob,"canPull")
                +" canBePulledBy="+gate(vehicle,mob,"canBePulledBy")
                +" saddleable="+(mob instanceof net.minecraft.world.entity.Saddleable s?s.isSaddleable():"n/a")
                +" tame="+(mob instanceof net.minecraft.world.entity.TamableAnimal t?t.isTame():"n/a")
                +" mob="+mob.getClass().getName()+" type="+net.minecraft.world.entity.EntityType.getKey(mob.getType())
                +" worker="+worker+" cart="+cart);
        var hitch=vehicle.getClass().getMethod("setPulling",Entity.class);
        if (mode.equals("handover")) {
            require(!gate(vehicle,mob,"canPull"),"unsigned courier allowed");
            // Give the foreign actor the real cart first so an ownership failure cannot be
            // explained by checking a cart already in use by someone else.
            guest().setPos(mob.position());
            hitch.invoke(vehicle,guest());
            require(vehicle.getClass().getMethod("getPulling").invoke(vehicle)==guest(),"guest attach");
            var preview=Class.forName("frontier.PostalHitch").getDeclaredMethod("preview",
                    net.minecraft.server.level.ServerPlayer.class,Mob.class,boolean.class);
            preview.setAccessible(true);
            require(preview.invoke(null,guest(),mob,true)==null,"foreign offer accepted");
            hitch.invoke(vehicle,(Object)null);
            require(vehicle.getClass().getMethod("getPulling").invoke(vehicle)==null,"guest release");
            System.out.println(LOG+"handover unsigned=blocked foreignAttached=1 foreignOffer=blocked");
            return;
        }
        hitch.invoke(vehicle,mob);
        sendPair(vehicle,mob);
    }

    private static void offer() throws Exception {
        var vehicle=level.getEntity(cart);
        var mob=(Mob)level.getEntity(worker);
        require(vehicle!=null && mob!=null,"missing pair before offer");
        owner.setPos(mob.position());
        var hitch=vehicle.getClass().getMethod("setPulling",Entity.class);
        hitch.invoke(vehicle,owner);
        require(vehicle.getClass().getMethod("getPulling").invoke(vehicle)==owner,"owner attach");
        open(owner,FROM);
        choose(owner,"staff");
        handover=button(owner,"hitch",worker);
        require(click(guest(),handover)==0,"foreign confirmation");
        hitch.invoke(vehicle,(Object)null);
        require(vehicle.getClass().getMethod("getPulling").invoke(vehicle)==null,"owner release");
        System.out.println(LOG+"handover owner=attached offered=1 released=1");
    }

    private static void confirm() throws Exception {
        var vehicle=level.getEntity(cart);
        var mob=(Mob)level.getEntity(worker);
        require(vehicle!=null && mob!=null,"missing pair before handover");
        require(click(owner,handover)==1 && click(owner,handover)==0,"owner confirmation or replay");
        require(click(owner,button(owner,"keeper",worker))==0,"role changed with attached cart");
        System.out.println(LOG+"handover confirmed=1 foreign=blocked replay=blocked transfer=blocked");
        sendPair(vehicle,mob);
    }

    private static void sendPair(Entity vehicle,Mob mob) throws Exception {
        trace("after",vehicle,mob);
        linked();
        first=ship(0);
        second=ship(1);
        require(!first.equals(second),"duplicate receipt");
        System.out.println(LOG+"tow linked worker="+worker+" cart="+cart+" receipts="+first+","+second);
    }

    private static void delivered(CompoundTag book,Mob mob) {
        require(book.getList("Trips",Tag.TAG_COMPOUND).isEmpty() && count(SPUR)==112 && cash()==64
                && mob.getPersistentData().getInt(XP)==2 && ready(first).isEmpty() && ready(second).isEmpty(),
                "unexpected settlement, XP or tray");
        for (int i=0;i<2;i++) {
            var a=address(book,i);
            require((i==0?first:second).equals(a.getUUID("Received")) && a.contains("Inbox")
                    && !a.contains("RefundTicket"),"delivery "+i);
        }
    }

    private static void restore() throws Exception {
        var proof=data().getCompound(PROOF_KEY);
        require(!PROCESS.equals(proof.getUUID("Process")),"second JVM required");
        cart=proof.getUUID("Cart");
        worker=proof.getUUID("Worker");
        first=proof.getUUID("First");
        second=proof.getUUID("Second");
        var mob=linked();
        verifyConfig(level.getEntity(cart));
        delivered(journal(),mob);
        for (int i=0;i<2;i++) {
            var guest=guests[i];
            open(guest,i==0?FIRST:SECOND);
            require(click(guests[1-i],button(guest,"receive"))==0,"foreign receipt");
            choose(guest,"receive");
            var id=i==0?first:second;
            require(guest.getInventory().items.stream().filter(x->labelled(x,id)).count()==1
                    && guest.getInventory().countItem(item(PIZZA).getItem())==1
                    && !address(journal(),i).contains("Inbox"),"issue count "+i);
        }
        require(count(SPUR)==112 && mob.getPersistentData().getInt(XP)==2,"replayed settlement");
        result="PASS tow=reload issued=2 foreign=blocked replay=blocked paid=112 xp=2 worker="+worker+" cart="+cart;
    }

    static void step() throws Exception {
        if (mode.equals("towed") || mode.equals("handback")) { restore(); return; }
        if (ticks==155) { start(); return; }
        // setPulling(null) leaves NiftyWorld's old reverse index until its next tick.
        if (mode.equals("handover") && ticks<=159) {
            if (ticks==157) offer();
            if (ticks==159) confirm();
            return;
        }
        require(ticks<2600,"tow timeout");
        var mob=linked();
        var vehicle=level.getEntity(cart);
        var book=journal();
        var trips=book.getList("Trips",Tag.TAG_COMPOUND);
        var lead=trips.getCompound(0);
        if (trips.size()==2 && "OUT".equals(lead.getString("Phase"))) {
            checkPair(lead,trips.getCompound(1));
            if (loadedCart==null) {
                loadedCart=vehicle.position();
                loadedMob=mob.position();
            }
        }
        if (loadedCart!=null && !trips.isEmpty() && previousCart!=null
                && previousCart.distanceToSqr(vehicle.position())>1e-6
                && loadedCart.distanceToSqr(vehicle.position())>=1 && loadedMob.distanceToSqr(mob.position())>=1)
            motion++;
        previousCart=vehicle.position();
        if (!trips.isEmpty()) return;
        delivered(book,mob);
        require(motion>=2,"no sustained loaded displacement");
        var proof=new CompoundTag();
        proof.putUUID("Process",PROCESS);
        proof.putUUID("Worker",worker);
        proof.putUUID("Cart",cart);
        proof.putUUID("First",first);
        proof.putUUID("Second",second);
        data().put(PROOF_KEY,proof);
        chest(TARGET).setChanged();
        result="SAVED tow=hand paired=2 paid=112 xp=2 displacedTicks="+motion+" worker="+worker+" cart="+cart;
    }
}
