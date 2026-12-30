package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.PizzaOrders;
import frontier.SettlementService;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.devtest.PizzaOrderT18.action;
import static frontier.devtest.PizzaOrderT18.click;
import static frontier.devtest.PizzaOrderT18.count;
import static frontier.devtest.SupplyTest.*;

/** Storage after baking. Synthetic cooked portions, real orders, packing, menu, ledger and payment. */
@EventBusSubscriber(modid="frontier_devtest")
public final class PizzaCounterT18 {
    static final String LOG="FRONTIER COUNTER18 ", ACTIVE="FrontierPizzaOrder", STORED="FrontierPizzaStored",
            PROOF="FrontierCounterFixture", PIZZA="firmalife:food/cooked_pizza", LABEL="FrontierPizzaReceipt";
    static String mode,result;
    static final ServerPlayer[] guests=new ServerPlayer[10];

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-counter18-test").requires(s->s.hasPermission(4));
        for (String name:new String[]{"park","claim","shelf","cold","thaw","mail","returns","bag","loss","hold","unblock","queue","kit","tow","towed","handover","handback","rescue","danger"}) cmd.then(Commands.literal(name).executes(c->{
            if (mode!=null || ticks!=0) return 0;
            level=c.getSource().getServer().overworld();
            mode=name;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(LOG+"START "+mode),false);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(LOG+result+" ticks="+ticks),false);
            return result!=null && (result.startsWith("SAVED") || result.startsWith("PASS"))?1:0;
        })));
    }

    static CompoundTag data() { return chest(TARGET).getPersistentData(); }
    static CompoundTag ready(UUID receipt) { return data().getCompound(STORED).getCompound(receipt.toString()); }
    static UUID receipt(CompoundTag run) { return run.getCompound("Ticket").getUUID("Receipt"); }
    static boolean labelled(ItemStack dish,UUID receipt) {
        var label=dish.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        return dish.is(item(PIZZA).getItem()) && dish.getCount()==1 && label.hasUUID(LABEL) && receipt.equals(label.getUUID(LABEL));
    }

    static void send(ServerPlayer who,String key) throws Exception {
        require(click(who,action(who,key))==1,"rejected "+key);
    }

    static UUID order(int index) throws Exception {
        var buyer=guests[index];
        send(buyer,"pizza order");
        var run=data().getCompound(ACTIVE);
        require(run.getCompound("Ticket").getUUID("Buyer").equals(buyer.getUUID())
                && run.getString("Phase").equals("PICKUP"),"order "+index);
        return receipt(run);
    }

    // Isolate the serving boundary. Never ship this helper in main or install it on a live world.
    // The accepted oven scenario covers baking. Build the equivalent RETURN witness before
    // invoking the real delivery code. Leave tray validation and the sale journal untouched.
    static UUID portion(int index) throws Exception {
        return portion(index,-1L);
    }

    static UUID portion(int index,long creation) throws Exception {
        UUID id=order(index);
        var get=PizzaOrders.class.getDeclaredMethod("get",ServerLevel.class);
        var at=PizzaOrders.class.getDeclaredMethod("at",BlockPos.class);
        get.setAccessible(true);
        at.setAccessible(true);
        var orders=get.invoke(null,level);
        var run=at.invoke(orders,TARGET);
        var box=chest(TARGET);
        var consistent=PizzaOrders.class.getDeclaredMethod("consistent",ChestBlockEntity.class);
        consistent.setAccessible(true);
        require((boolean)consistent.invoke(orders,box),"stale pickup "+index);
        var cargo=run.getClass().getDeclaredField("cargo");
        cargo.setAccessible(true);
        var slot=Class.forName("frontier.PizzaCargo$Slot");
        var dish=slot.getDeclaredField("DISH");
        dish.setAccessible(true);
        var put=cargo.getType().getDeclaredMethod("put",slot,ItemStack.class);
        put.setAccessible(true);
        var cooked=new GoudaMenuT18(level).fresh(PIZZA);
        if (creation>=0) Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                .getMethod("setCreationDate",ItemStack.class,long.class).invoke(null,cooked,creation);
        put.invoke(cargo.get(run),dish.get(null),cooked);
        require(!(boolean)consistent.invoke(orders,box),"unrecorded cargo accepted");
        var peel=slot.getDeclaredField("PEEL");
        peel.setAccessible(true);
        var tool=item("firmalife:peel").getItem();
        int atSlot=0;
        while (atSlot<box.getContainerSize() && !box.getItem(atSlot).is(tool)) atSlot++;
        require(atSlot<box.getContainerSize() && box.countItem(tool)==1,"missing peel "+index);
        put.invoke(cargo.get(run),peel.get(null),box.removeItemNoUpdate(atSlot));
        var phase=run.getClass().getDeclaredField("phase");
        phase.setAccessible(true);
        var returning=phase.getType().getDeclaredField("RETURN");
        returning.setAccessible(true);
        phase.set(run,returning.get(null));
        var validate=run.getClass().getDeclaredMethod("validate");
        validate.setAccessible(true);
        validate.invoke(run);
        var deliver=run.getClass().getDeclaredMethod("deliver",ServerLevel.class,ChestBlockEntity.class);
        var save=run.getClass().getDeclaredMethod("saveTo",ChestBlockEntity.class);
        deliver.setAccessible(true);
        save.setAccessible(true);
        save.invoke(run,box);
        var active=data().getCompound(ACTIVE);
        require("RETURN".equals(active.getString("Phase")) && id.equals(receipt(active))
                && (boolean)consistent.invoke(orders,box) && box.countItem(tool)==0,"return witness "+index);
        deliver.invoke(run,level,box);
        save.invoke(run,box);
        validate.invoke(run);
        require((boolean)consistent.invoke(orders,box) && box.countItem(tool)==1,"return not settled "+index);
        require(!data().contains(ACTIVE) && ready(id).getString("Phase").equals("READY"),"delivery "+index);
        return id;
    }

    static void park() throws Exception {
        var box=chest(TARGET);
        box.setItem(25,KitchenVesselF7.pack());
        UUID first=portion(0);
        var saved=ready(first).copy();
        require(saved.getBoolean("Vessel") && saved.getInt("Slot")==25,"TFC vessel not used");
        // Pre-multiple-receipt worlds used the active witness for the single ready order.
        data().remove(STORED);
        data().put(ACTIVE,saved.copy());
        box.setChanged();
        UUID second=portion(1);
        require(saved.equals(ready(first)) && !ready(second).getBoolean("Vessel")
                && ready(second).getInt("Slot")!=25,"legacy migration or slot collision");
        UUID third=order(2);
        var proof=new CompoundTag();
        proof.putUUID("First",first);
        proof.putUUID("Second",second);
        proof.putUUID("Third",third);
        proof.putUUID("Process",PROCESS);
        data().put(PROOF,proof);
        box.setChanged();
        check(proof);
        require(count(SPUR)==0,"premature debit");
        result="SAVED ready=2 vessel=1 legacy=migrated active=1 paid=0";
    }

    static final UUID PROCESS=UUID.randomUUID();
    static void check(CompoundTag proof) {
        UUID a=proof.getUUID("First"),b=proof.getUUID("Second");
        var box=chest(TARGET);
        require(data().getCompound(STORED).size()==2 && ready(a).getBoolean("Vessel")
                && ready(a).getInt("Slot")==25 && !ready(b).getBoolean("Vessel")
                && ready(b).getInt("Slot")!=25 && labelled(box.getItem(ready(b).getInt("Slot")),b)
                && labelled(KitchenVesselF7.vessel(box.getItem(25)).getStackInSlot(0),a)
                && receipt(data().getCompound(ACTIVE)).equals(proof.getUUID("Third")),"receipt mapping");
    }

    static void sell(int index,UUID id,int total) throws Exception {
        var buyer=guests[index];
        var cmd=action(buyer,"pizza collect");
        require(click(owner,cmd)==0 && count(SPUR)==total-48,"foreign claim");
        require(click(buyer,cmd)==1 && click(buyer,cmd)==0,"sale/replay "+index);
        var inv=buyer.getInventory();
        var last=data().getCompound("FrontierLastPizza");
        require(count(SPUR)==total && last.getUUID("Receipt").equals(id) && last.getInt("Paid")==48
                && inv.countItem(item(SPUR).getItem())==0 && inv.countItem(item(PIZZA).getItem())==1
                && inv.items.stream().anyMatch(x->labelled(x,id)) && ready(id).isEmpty(),"payment "+index);
    }

    static void claim() throws Exception {
        var proof=data().getCompound(PROOF);
        require(!PROCESS.equals(proof.getUUID("Process")),"restart required");
        check(proof);
        var box=chest(TARGET);
        var active=data().getCompound(ACTIVE).copy();
        require(!active.getString("Phase").equals("HELD"),"third on hold");
        UUID first=proof.getUUID("First"),second=proof.getUUID("Second");
        int slot=ready(second).getInt("Slot");
        var original=box.getItem(slot);
        var wrong=original.copy();
        CustomData.update(DataComponents.CUSTOM_DATA,wrong,n->n.putUUID(LABEL,first));
        var cmd=action(guests[1],"pizza collect");
        box.setItem(slot,wrong);
        require(click(guests[1],cmd)==0 && count(SPUR)==0 && labelled(box.getItem(slot),first)
                && guests[1].getInventory().countItem(item(SPUR).getItem())==48,"swapped label");
        box.setItem(slot,original);
        sell(1,second,48);
        require(labelled(KitchenVesselF7.vessel(box.getItem(25)).getStackInSlot(0),first),"lost first");
        sell(0,first,96);
        var empty=KitchenVesselF7.vessel(box.getItem(25));
        for (int i=0;i<4;i++) require(empty.getStackInSlot(i).isEmpty(),"vessel residue");
        require(!data().contains(STORED) && active.equals(data().get(ACTIVE))
                && SettlementService.balance(context())==64,"third or payroll changed");
        result="PASS reload=true reverse=true vessel=empty swap=blocked replay=blocked paid=96 active=1";
    }

    static void chunks(boolean force) {
        // The safety check surveys a twelve-block margin around every point on the route.
        boolean margin=mode.equals("rescue") || mode.equals("danger");
        for (int x=margin?99:100;x<=(margin?102:101);x++)
            for (int z=99;z<=(margin?101:100);z++) level.setChunkForced(x,z,force);
    }

    static void run() throws Exception {
        boolean freshWorld=!java.util.Set.of("claim","thaw","returns","loss","unblock","towed","handback").contains(mode);
        if (++ticks==1) chunks(true);
        if (ticks<90) return;
        if (ticks==90) {
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            level.players().add(owner);
            if (freshWorld) {
                StandCalendar.set(level,1200);
                PizzaOrderT18.setup();
            }
            near(TARGET);
            for (int i=0;i<guests.length;i++) {
                var guest=FakePlayerFactory.get(level,new GameProfile(new UUID(120,i+1),"Counter"+i));
                guests[i]=guest;
                guest.setPos(owner.position());
                guest.getInventory().setItem(0,item(SPUR).copyWithCount(48));
            }
        }
        if (ticks<155) return;
        if (ticks==155 && freshWorld) {
            send(owner,"open");
            send(owner,"pizza post");
        }
        switch (mode) {
            case "mail","returns" -> MailJourneyT18.step();
            case "bag","loss" -> MailBagT18.step();
            case "hold","unblock" -> MailHoldT18.step();
            case "queue" -> MailQueueT18.step();
            case "kit" -> MailKitT18.step();
            case "tow","towed","handover","handback" -> MailTowT18.step();
            case "rescue","danger" -> MailRescueT18.step();
            case "park" -> park();
            case "claim" -> claim();
            default -> PizzaStorageT18.step();
        }
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(result)) return;
        try { run(); }
        catch (Throwable problem) {
            result="ASSERTFAIL "+problem;
            problem.printStackTrace();
        }
        if (!"RUNNING".equals(result)) {
            System.out.println(LOG+result);
            if (owner!=null) level.players().remove(owner);
            chunks(false);
        }
    }
}
