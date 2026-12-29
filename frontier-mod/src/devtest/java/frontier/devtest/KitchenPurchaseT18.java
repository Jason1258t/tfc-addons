package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** The flat-world fixtures provide housing, ingredients and coins. The book, F2, the kitchen
 * purse and the walking NPC handle all reservations, transfers and receipts. */
@EventBusSubscriber(modid="frontier_devtest")
public final class KitchenPurchaseT18 {
    private static final String LOG="FRONTIER PURCHASE18 ",WITNESS="FrontierPurchase18Witness";
    private static final BlockPos STORE=TARGET.east(3),POT=STORE.north(4),WORK=BASE.offset(12,0,6),
            HOUSE=BASE.offset(17,0,8);
    private static final int MENU=63;
    private static String mode,result;
    private static UUID cook,order,lot;
    private static long date,signature;
    private static NetworkBookF16 book;
    private static Vec3 lastPos;
    private static double distance;
    private static int steps;
    private static boolean stocked,withCoins,cancelling,refunded,bought,full,expired;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-kitchen-purchase18-test").requires(src->src.hasPermission(4));
        for (String action:new String[]{"start","fund","resume","expire"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null || ticks!=0) return 0;
            mode=action;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(LOG+"START "+action),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(LOG+result+" ticks="+ticks),false);
            return result!=null && (result.startsWith("FUNDED") || result.contains("PASS reserved="))?1:0;
        })));
    }

    private static void setup() throws Exception {
        var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        calendar.getClass().getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
        calendar.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(calendar,true);
        calendar.getClass().getMethod("skipForwardBy",long.class).invoke(calendar,24000L);
        start();
        var c=context();
        c.core().setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        for (int i=0;i<3;i++) chest(CITY).setItem(i,item(SPUR).copyWithCount(64));
        level.setBlock(WORK,Blocks.CHEST.defaultBlockState(),3);
        var keeper=SettlementService.vacancy(c,"warehouse_keeper",BED,WORK);
        worker=SettlementService.invite(c,keeper.id());
        SettlementService.hire(c,worker);
        bed(HOUSE);
        level.setBlock(POT.above(4),Blocks.STONE.defaultBlockState(),3);
        level.setBlock(POT,BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:pot")).orElseThrow().defaultBlockState(),3);
        near(STORE);
        owner.getInventory().selected=7;
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
        PrivateEmployment.placeChest(context(),STORE);
        var vacancy=SettlementService.vacancy(c,"cook",HOUSE,POT);
        cook=SettlementService.invite(c,vacancy.id());
        SettlementService.hire(c,cook);
        near(FARM);
        date=(long)calendar.getClass().getMethod("getTicks").invoke(calendar)-1200;
        require(date>=0,"date fixture");
    }

    private static void stock() throws Exception {
        near(STORE);
        DiningRoom.configure(owner,context().town().id(),cook,STORE,DiningRoom.revision(level),true);
        near(FARM);
        owner.containerMenu=new FactoriaCoreMenu(MENU,owner.getInventory(),CORE);
        MunicipalAdvance.issue(context(),cook,64);
        MunicipalAdvance.issue(context(),worker,64);
        chest(STORE).setItem(20,item(SPUR).copyWithCount(12));
        var vegetables=item(FOOD).copyWithCount(4);
        Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                .getMethod("setCreationDate",ItemStack.class,long.class).invoke(null,vegetables,date);
        require(FreightL4Test.creation(vegetables.copyWithCount(1))==date,"wrong date on offer");
        chest(FARM).setItem(0,vegetables);
        stocked=true;
    }

    private static CompoundTag page(LandBook.Action action,UUID id,long revision,int count,boolean ok) throws Exception {
        return book.page(new LandBook.Request(MENU,action,STORE,STORE,POT,id,revision,count),ok);
    }
    private static CompoundTag list() throws Exception {return page(FARM_LIST,LandBook.NONE,0,0,true);}
    private static CompoundTag stamp() {return chest(STORE).getPersistentData().getCompound("FrontierKitchenPurchase");}
    private static int till() {return chest(STORE).countItem(item(SPUR).getItem());}
    private static int food() {return chest(STORE).countItem(item(FOOD).getItem());}

    private static void check(int reserved,int spent,int delivered,int cash) {
        var market=FarmMarket.view(level,farmer);
        var payroll=SettlementPayroll.get(level);
        require(market!=null && market.lot().equals(lot) && market.reserved()==reserved
                && market.free()==4-reserved-spent/3 && market.balance()==spent && market.revenue()==spent
                && till()==cash && food()==delivered && chest(FARM).getItem(0).isEmpty()
                && chest(WORK).isEmpty() && owner.getInventory().countItem(item(SPUR).getItem())==0
                && owner.getInventory().countItem(item(FOOD).getItem())==0 && SettlementService.balance(context())==64
                && payroll.account(worker).paidTotal()==64 && payroll.account(cook).paidTotal()==64,
                "balances "+market+" till="+till()+" food="+food());
    }

    private static void status(String phase,boolean mayCancel) throws Exception {
        var card=list();
        require(card.getUUID("Order").equals(order) && card.getBoolean("Cancellable")==mayCancel
                && card.getString("Status").contains(phase) && card.getString("Status").contains("капуста")
                && CourierJob.pending(level,worker),"wrong purchase status "+card);
        System.out.println(LOG+"order="+order+" "+card.getString("Status")+" npc="+lastPos+" steps="+steps+" distance="+distance);
    }

    private static void sign() throws Exception {
        var offers=list().getList("Offers",Tag.TAG_COMPOUND);
        var row=offers.getCompound(0);
        require(offers.size()==1 && row.getUUID("Farmer").equals(farmer) && row.getLong("Work")==FARM.asLong()
                && row.getLong("Date")==date && row.getString("Item").equals(FOOD) && row.getInt("Available")==4,
                "farm listing "+offers);
        lot=row.getUUID("Lot");
        check(0,0,0,12);
        var preview=page(FARM_QUOTE,farmer,0,2,true);
        var quote=preview.getCompound("Quote");
        signature=preview.getLong("Signature");
        require(signature!=0 && quote.getUUID("Lot").equals(lot) && quote.getInt("Count")==2 && quote.getLong("Unit")==3,
                "wrong quote "+preview);
        check(0,0,0,12);
        var prior=order;
        order=page(FARM_BUY,farmer,signature,2,true).getUUID("Order");
        require(!order.equals(prior) && stamp().getUUID("Worker").equals(worker) && stamp().getUUID("Order").equals(order),
                "missing or reused receipt");
        page(FARM_BUY,farmer,signature,2,false);
        if (prior!=null) page(FARM_CANCEL,prior,0,0,false);
        check(2,0,0,12);
        reset();
        status("Бронь",true);
    }

    private static void reset() {
        lastPos=level.getEntity(worker).position();
        distance=0;
        steps=0;
    }

    private static void walk() throws Exception {
        var npc=level.getEntity(worker);
        require(npc!=null && npc.isAlive() && !npc.isPassenger(),"keeper unavailable");
        var pos=npc.position();
        double shift=pos.distanceTo(lastPos);
        require(shift<2,"keeper jumped "+lastPos+" → "+pos);
        if (shift>.001) {distance+=shift;steps++;}
        lastPos=pos;
        if (ticks%200==0) System.out.println(LOG+"tick="+ticks+" npc="+lastPos+" "+list().getString("Status"));
    }

    private static void arrived(BlockPos at,double minimum) {
        require(lastPos.distanceToSqr(Vec3.atCenterOf(at))<=2.25 && distance>=minimum && (minimum==0 || steps>=10),
                "missing walk to "+at+" npc="+lastPos+" distance="+distance+" steps="+steps);
    }

    // Only the expected identifiers live on this unrelated control chest, never money or goods.
    private static void checkpoint() {
        var t=new CompoundTag();
        t.putUUID("Order",order);
        t.putUUID("Keeper",worker);
        t.putUUID("Cook",cook);
        t.putUUID("Farmer",farmer);
        t.putUUID("Lot",lot);
        t.putLong("Signature",signature);
        t.putLong("Date",date);
        chest(TARGET).getPersistentData().put(WITNESS,t);
        chest(TARGET).setChanged();
        result="FUNDED reserved=2 inTransit=6 order="+order;
    }

    private static void resume() throws Exception {
        StandCalendar.set(level,(int)Math.floorMod(level.getDayTime(),24000L));
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(FARM);
        owner.containerMenu=new FactoriaCoreMenu(MENU,owner.getInventory(),CORE);
        var t=chest(TARGET).getPersistentData().getCompound(WITNESS);
        order=t.getUUID("Order");
        worker=t.getUUID("Keeper");
        cook=t.getUUID("Cook");
        farmer=t.getUUID("Farmer");
        lot=t.getUUID("Lot");
        signature=t.getLong("Signature");
        date=t.getLong("Date");
        check(2,0,0,6);
        require(stamp().getUUID("Order").equals(order) && stamp().getBoolean("Funded"),"lost purse");
        level.players().add(owner);
        page(FARM_BUY,farmer,signature,2,false);
        reset();
        withCoins=stocked=true;
        status("Идёт к фермеру",true);
    }

    private static Object component(ItemStack stack) throws Exception {
        require(stack.is(item(FOOD).getItem()),"wrong product "+stack);
        return Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                .getMethod("get",ItemStack.class).invoke(null,stack);
    }

    private static void rotten(ItemStack stack) throws Exception {
        var food=component(stack);
        var type=Class.forName("net.dries007.tfc.common.component.food.IFood");
        require((boolean)type.getMethod("isRotten").invoke(food)
                && (long)type.getMethod("getCreationDate").invoke(food)==-4L,"not rotten "+stack);
    }

    private static void expire(CompoundTag receipt) throws Exception {
        require(!receipt.getBoolean("Bought") && food()==0,"unexpected sale "+receipt);
        if (!expired) {
            require(receipt.getBoolean("Funded") && receipt.getBoolean("Reserved"),"lost reservation");
            if (lastPos.distanceToSqr(Vec3.atCenterOf(STORE))<49) return;
            check(2,0,0,6);
            var stack=FarmMarket.view(level,farmer).stock();
            require(FreightL4Test.creation(stack.copyWithCount(1))==date,"date changed before expiry");
            var product=component(stack);
            long end=(long)Class.forName("net.dries007.tfc.common.component.food.IFood")
                    .getMethod("getRottenDate").invoke(product);
            var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
            var type=calendar.getClass();
            long now=(long)type.getMethod("getTicks").invoke(calendar);
            require(end>now && end-now<100000000L,"bad expiry "+end+" at "+now);
            // ServerCalendar.skipForwardBy adds delta/rate player ticks. Advance food time
            // while moving the payroll clock by only one tick of the same working day.
            long day=level.getDayTime();
            type.getMethod("setCalendarTickRate",float.class).invoke(calendar,1f/(end-now+256L));
            try { type.getMethod("skipForwardBy",long.class).invoke(calendar,1L); }
            finally { type.getMethod("setCalendarTickRate",float.class).invoke(calendar,0f); }
            long after=(long)type.getMethod("getTicks").invoke(calendar);
            require(after>end && level.getDayTime()==day+1 && day/24000==(day+1)/24000,"wrong clock "+after);
            var current=FarmMarket.view(level,farmer);
            rotten(current.stock());
            check(2,0,0,6);
            System.out.println(LOG+"expired in transit order="+order+" oldDate="+date+" deadline="+end
                    +" now="+after+" reserved="+current.reserved()+" keeper="+lastPos);
            expired=true;
            return;
        }
        if (!cancelling) {
            if (!receipt.getBoolean("Cancelled")) return;
            require(receipt.getBoolean("Funded") && !receipt.getBoolean("Reserved") && till()==6,
                    "automatic release lost coins "+receipt);
            status("Возвращает деньги",false);
            cancelling=true;
            reset();
        }
        if (!refunded && receipt.getBoolean("Delivered")) {
            arrived(STORE,4);
            require(!receipt.getBoolean("Funded") && receipt.getBoolean("Cancelled") && till()==12,
                    "cash not returned "+receipt);
            refunded=true;
        }
        if (!refunded || ticks%20!=0) return;
        var market=FarmMarket.view(level,farmer);
        require(market.reserved()==0 && market.revenue()==0 && market.balance()==0,"paid expired "+market);
        if (market.lot()!=null) return; // Normal FreeFarmCounter.tick must perform RECALL itself.
        var farm=chest(FARM);
        require(market.stock().isEmpty() && market.free()==0 && farm.getItem(0).isEmpty()
                && farm.getItem(1).isEmpty() && farm.countItem(item(FOOD).getItem())==4,"missing recall "+market);
        for (int i=2;i<farm.getContainerSize();i++) if (!farm.getItem(i).isEmpty()) rotten(farm.getItem(i));
        page(FARM_CANCEL,order,0,0,false);
        page(FARM_BUY,farmer,signature,2,false);
        var card=list();
        var payroll=SettlementPayroll.get(level);
        require(!card.hasUUID("Order") && card.getList("Offers",Tag.TAG_COMPOUND).isEmpty()
                && card.getString("Status").startsWith("Отменено") && !CourierJob.pending(level,worker)
                && till()==12 && food()==0 && chest(WORK).isEmpty() && SettlementService.balance(context())==64
                && payroll.account(worker).paidTotal()==64 && payroll.account(cook).paidTotal()==64
                && owner.getInventory().countItem(item(SPUR).getItem())==0
                && owner.getInventory().countItem(item(FOOD).getItem())==0,"wrong expired outcome "+card);
        result="EXPIRE PASS reserved=0 paid=0 refund=6 recalled=4 replay=blocked order="+order+" date="+date;
    }

    private static void observe() throws Exception {
        walk();
        var receipt=stamp();
        require(order.equals(receipt.getUUID("Order")) && worker.equals(receipt.getUUID("Worker"))
                && !receipt.getBoolean("Changing"),"torn purchase "+receipt);
        if (mode.equals("expire")) {expire(receipt);return;}
        if (!withCoins) {
            if (!receipt.getBoolean("Funded")) return;
            arrived(STORE,refunded?0:5);
            check(2,0,0,6);
            status("Идёт к фермеру",true);
            withCoins=true;
            reset();
            if (mode.equals("fund")) checkpoint();
            return;
        }
        if (mode.equals("start") && !refunded) {
            if (!cancelling) {
                if (lastPos.distanceToSqr(Vec3.atCenterOf(STORE))<49) return;
                page(FARM_CANCEL,order,0,0,true);
                page(FARM_CANCEL,order,0,0,false);
                check(0,0,0,6);
                status("Возвращает деньги",false);
                cancelling=true;
                reset();
            } else if (receipt.getBoolean("Delivered")) {
                arrived(STORE,4);
                check(0,0,0,12);
                require(receipt.getBoolean("Cancelled") && !list().hasUUID("Order"),"refund did not close");
                System.out.println(LOG+"refunded=6 returned="+distance);
                refunded=true;
                withCoins=false;
                sign();
            }
            return;
        }
        if (!bought) {
            if (!receipt.getBoolean("Bought")) return;
            arrived(FARM,8);
            check(0,6,0,6);
            status("Везёт покупку",false);
            page(FARM_CANCEL,order,0,0,false);
            bought=true;
            if (mode.equals("start")) {
                var store=chest(STORE);
                for (int i=0;i<store.getContainerSize();i++) if (store.getItem(i).isEmpty()) store.setItem(i,new ItemStack(Items.STONE));
                full=true;
            }
            reset();
            return;
        }
        if (full) {
            if (ticks%20!=0 || !list().getString("Status").contains("Освободите")) return;
            arrived(STORE,8);
            check(0,6,0,6);
            page(FARM_CANCEL,order,0,0,false);
            chest(STORE).setItem(5,ItemStack.EMPTY);
            System.out.println(LOG+"full=blocked paid=6 noRefund=true");
            full=false;
            return;
        }
        if (!receipt.getBoolean("Delivered")) return;
        arrived(STORE,8);
        check(0,6,2,6);
        page(FARM_CANCEL,order,0,0,false);
        page(FARM_BUY,farmer,signature,2,false);
        var card=list();
        var store=chest(STORE);
        var goods=ItemStack.EMPTY;
        for (int i=0;i<store.getContainerSize();i++) if (store.getItem(i).is(item(FOOD).getItem())) goods=store.getItem(i);
        require(!card.hasUUID("Order") && card.getString("Status").startsWith("Доставлено") && !CourierJob.pending(level,worker)
                && goods.getCount()==2 && FreightL4Test.creation(goods.copyWithCount(1))==date,"wrong receipt "+card);
        check(0,6,2,6);
        result=(refunded?"PASS reserved=2 paid=6 delivered=2 refund=6":"RESUME PASS reserved=2 paid=6 delivered=2")
                +" replay=blocked order="+order+" date="+date;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(result)) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) {
                book=new NetworkBookF16(level,FARM);
                book.force();
            }
            if (ticks<90) return;
            if (ticks==90) {
                if (mode.equals("resume") || mode.equals("expire")) resume(); else setup();
            }
            if (ticks<130 && order==null) return;
            require(ticks<800 || context().town().independent(farmer)!=null,"farmer settlement timed out");
            if (context().town().independent(farmer)==null) return;
            if (ticks>=5200) throw new AssertionError("timeout "+lastPos+" "+list());
            if (!stocked) stock();
            else if (order==null) {
                if (FarmMarket.view(level,farmer)==null) {
                    require(ticks<800,"farmer did not offer surplus");
                    return;
                }
                sign();
            } else observe();
            if ("RUNNING".equals(result)) return;
        } catch (Throwable ex) {
            result="ASSERTFAIL ticks="+ticks+" "+ex;
            ex.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        if (book!=null) book.close();
        System.out.println(LOG+result+" ticks="+ticks);
    }
}
