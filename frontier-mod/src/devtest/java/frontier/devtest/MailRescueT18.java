package frontier.devtest;

import frontier.SettlementPayroll;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import static frontier.devtest.MailBagT18.*;
import static frontier.devtest.MailJourneyT18.cash;
import static frontier.devtest.MailJourneyT18.journal;
import static frontier.devtest.MailQueueT18.backup;
import static frontier.devtest.PizzaCounterT18.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable worlds only. Damage goes through LivingDeathEvent, never through a direct rescue call. */
final class MailRescueT18 {
    static CompoundTag seal;
    static UUID marker;
    static int accident;
    static AreaEffectCloud hazard;

    // A paid keeper on the dispatch floor can take the second ticket before the private
    // courier reaches the tray. Stage the spare one floor up until both seals are on one trip.
    private static final BlockPos LANDING = BASE.offset(17, 0, 9);
    private static void standby(boolean waiting) {
        var spare = (Mob)level.getEntity(backup);
        require(spare != null && spare.isAlive() && !spare.isPassenger(), "missing backup");
        if (waiting) {
            require(!spare.isNoAi() && level.isEmptyBlock(LANDING) && level.isEmptyBlock(LANDING.above())
                    && level.isEmptyBlock(LANDING.above(2)), "standby location");
            spare.getNavigation().stop();
            spare.setNoAi(true);
            level.setBlockAndUpdate(LANDING, Blocks.STONE.defaultBlockState());
        } else {
            require(spare.isNoAi() && spare.blockPosition().equals(LANDING.above())
                    && level.getBlockState(LANDING).is(Blocks.STONE)
                    && !frontier.CourierJob.pending(level, backup), "backup already dispatched");
            level.setBlockAndUpdate(LANDING, Blocks.AIR.defaultBlockState());
        }
        var pos = waiting ? LANDING.above() : LANDING;
        spare.moveTo(pos.getX()+.5, pos.getY(), pos.getZ()+.5, 0, 0);
        spare.setDeltaMovement(0,0,0);
        if (!waiting) spare.setNoAi(false);
    }

    static void fall(UUID id) {
        var carrier=(Mob)level.getEntity(id);
        require(carrier!=null && carrier.isAlive() && carrier.getPersistentData().getInt("FrontierMailDelivered")==0,
                "invalid carrier or premature credit");
        // A protected NPC rejected hurt(fall) in the stand. Inject the death cause, not the
        // mail outcome. The actual entity must die and its normal death event must reach Frontier.
        var cause=level.damageSources().fall();
        System.out.println(LOG+mode+" forced=die(fall) tick="+ticks+" site="+carrier.blockPosition().toShortString()
                +" protected="+carrier.isInvulnerableTo(cause)+" health="+carrier.getHealth()+" worker="+id);
        carrier.setHealth(0);
        carrier.die(cause);
        require(!carrier.isAlive() && carrier.isDeadOrDying(),"injected death rejected");
    }

    static void markers(int count) {
        var found=level.getEntitiesOfClass(Display.ItemDisplay.class,new AABB(BASE).inflate(48),
                d->d.isAlive() && d.getPersistentData().hasUUID("FrontierSealedMail"));
        require(found.size()==count,"seal count "+found.size());
        if (count==1) {
            var d=found.getFirst();
            require(marker.equals(d.getUUID()) && first.equals(d.getPersistentData().getUUID("FrontierSealedMail"))
                    && d.blockPosition().equals(BlockPos.of(seal.getLong("Site"))) && d.getSlot(0).get().is(Items.CHEST),
                    "wrong display");
        }
    }

    static void step() throws Exception {
        boolean danger=mode.equals("danger");
        if (ticks==155) {
            for (int i=1;i<=2;i++) chest(KitchenK4Test.TILL).setItem(i,item(SPUR).copyWithCount(64));
            MailQueueT18.hireBackup();
            StandCalendar.set(level,1300);
            StandCalendar.set(level,1200);
            return;
        }
        if (ticks>=3000) throw new AssertionError("rescue timeout phase="+phase);
        if (phase==0) {
            if (SettlementPayroll.get(level).paidTotal(CORE.asLong())<128) return;
            require(cash()==64 && SettlementPayroll.get(level).account(backup).paidTotal()==64,"backup payroll");
            standby(true);
            MailBagT18.setup();
            phase=1;
            return;
        }
        var book=journal();
        var trips=book.getList("Trips",Tag.TAG_COMPOUND);
        var lead=trips.getCompound(0);
        if (ticks%200==0) System.out.println(LOG+mode+" tick="+ticks+" phase="+phase+" trips="+trips.size()
                +" state="+lead.getString("Phase")+" watch="+lead.getInt("Watch")+" note="+address(book,0).getString("Note"));
        if (phase==1) {
            if (!"OUT".equals(lead.getString("Phase"))) return;
            var extra=trips.getCompound(1);
            System.out.println(LOG+mode+" dispatch lead="+lead.getString("Phase")+" second="+extra.getString("Phase")
                    +" primary="+worker.equals(lead.getUUID("Worker"))+" linked="+extra.hasUUID("Follows")
                    +" separate="+extra.hasUUID("Worker"));
            checkPair(lead,extra);
            standby(false);
            fall(worker);
            accident=ticks;
            book=journal();
            trips=book.getList("Trips",Tag.TAG_COMPOUND);
            lead=trips.getCompound(0);
            seal=lead.getCompound("Recovery");
            require("RESCUE".equals(lead.getString("Phase")) && worker.equals(seal.getUUID("Lost"))
                    && "minecraft:fall".equals(seal.getString("Cause")) && lead.getInt("Watch")==0,
                    "no fall seal state="+lead.getString("Phase")+" note="+address(book,0).getString("Note"));
            System.out.println(LOG+mode+" sealed site="+BlockPos.of(seal.getLong("Site")).toShortString()
                    +" backup="+level.getEntity(backup).blockPosition().toShortString());
            marker=seal.getUUID("Marker");
            markers(1);
            phase=2;
        }
        if (trips.isEmpty()) {
            require(phase==3 && danger && ticks-accident<60 && hazard.isAlive()
                    && address(book,0).getString("Note").contains("небезопасен"),"unexpected return");
            hazard.discard();
            markers(0);
            MailHoldT18.refunds(8);
            result="PASS danger=cloud seals=1 takeover=0 refunds=56+56 paid=0 replay=blocked forced=die(fall)";
            return;
        }
        var tail=trips.getCompound(1);
        require(trips.size()==2 && first.equals(lead.getUUID("Id")) && second.equals(tail.getUUID("Id"))
                && first.equals(tail.getUUID("Follows")) && !tail.contains("Worker") && !tail.contains("Recovery")
                && seal.equals(lead.get("Recovery")) && !lead.getBoolean("Risk"),"split bag or changed seal");
        for (var entry:new CompoundTag[]{lead,tail}) {
            var stack=net.minecraft.world.item.ItemStack.parse(level.registryAccess(),entry.getCompound("Cargo")).orElseThrow();
            require(labelled(stack,entry.getUUID("Id")) && !entry.getList("Coins",Tag.TAG_COMPOUND).isEmpty(),
                    "cargo or reserve changed");
        }
        int watch=lead.getInt("Watch");
        if (lead.hasUUID("Worker")) {
            require(!danger && watch>=60 && backup.equals(lead.getUUID("Worker"))
                    && MailQueueT18.backupJob.equals(lead.getUUID("Job")),"early or wrong substitute");
        }
        if ("RESCUE".equals(lead.getString("Phase"))) {
            markers(1);
            if (danger && phase==2 && watch>=10) {
                var site=BlockPos.of(seal.getLong("Site"));
                hazard=new AreaEffectCloud(level,site.getX()+3.5,site.getY(),site.getZ()+.5);
                hazard.setDuration(200);
                require(level.addFreshEntity(hazard),"missing hazard");
                phase=3;
            }
            return;
        }
        require(!danger && "OUT".equals(lead.getString("Phase")) && backup.equals(lead.getUUID("Worker")),
                "failed pickup");
        markers(0);
        fall(backup);
        require(address(journal(),0).getString("Note").contains("Сменщик погиб"),"second pickup permitted");
        markers(0);
        MailHoldT18.refunds(8);
        result="PASS rescue=fall seals=1 quiet=60 takeover=1 second=blocked refunds=56+56 paid=0 replay=blocked forced=die(fall)";
    }
}
