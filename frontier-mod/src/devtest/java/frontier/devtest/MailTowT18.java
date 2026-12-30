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

/** Disposable variant only. Astikor controls the hitch and movement. Cargo stays in MailRoutes. */
final class MailTowT18 {
    private static final String PROOF_KEY="FrontierTowFixture", XP="FrontierMailDelivered";
    private static UUID cart;
    private static Vec3 loadedCart, loadedMob;
    private static int motion;

    private static Mob linked() throws Exception {
        var mob=(Mob)level.getEntity(worker);
        var vehicle=level.getEntity(cart);
        require(mob!=null && mob.isAlive() && vehicle instanceof Container inv && inv.isEmpty()
                && vehicle.isAlive() && inv.getContainerSize()==10
                && vehicle.getClass().getMethod("getPulling").invoke(vehicle)==mob,"lost or occupied hand cart");
        // inspect also checks NiftyWorld.getDrawn, distance, item filters and the precise TFC cart kind.
        require(MailKitT18.capacity(MailKitT18.inspect(mob),"HAND_CART")==640,"missing reverse hitch");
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
        require(sha.equals("a2014ad69701a7f6ee01ec804da8cfd1f0b72dcf92c01fff8512d0523ed96c91")
                && java.util.List.of("minecraft:player","easy_npc:humanoid").equals(allowed),"wrong Astikor variant");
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
        vehicle.getClass().getMethod("setPulling",Entity.class).invoke(vehicle,mob);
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
        if (mode.equals("towed")) { restore(); return; }
        if (ticks==155) { start(); return; }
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
        if (loadedCart!=null && !trips.isEmpty() && loadedCart.distanceToSqr(vehicle.position())>=1
                && loadedMob.distanceToSqr(mob.position())>=1) motion++;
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
