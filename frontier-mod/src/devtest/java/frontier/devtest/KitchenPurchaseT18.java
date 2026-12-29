package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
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
import net.neoforged.neoforge.network.connection.ConnectionType;

import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** The flat-world fixtures provide housing, ingredients and coins. The book, F2, the kitchen
 * purse and the walking NPC handle all reservations, transfers and receipts. */
@EventBusSubscriber(modid="frontier_devtest")
public final class KitchenPurchaseT18 {
    private static final String LOG="FRONTIER PURCHASE18 ",WITNESS="FrontierPurchase18Witness";
    static final BlockPos STORE=TARGET.east(3),POT=STORE.north(4),WORK=BASE.offset(12,0,6),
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
    private static UUID pausedOrder;
    private static Tag loose,vessel;
    private static int pausedUntil,settled;

    private static boolean auto() {return mode.startsWith("auto");}
    private static boolean paired() {return mode.startsWith("pair");}

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-kitchen-purchase18-test").requires(src->src.hasPermission(4));
        for (String action:new String[]{"start","fund","resume","expire","auto","auto-resume","pair","pair-resume"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null || ticks!=0) return 0;
            mode=action;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(LOG+"START "+action),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(LOG+result+" ticks="+ticks),false);
            return result!=null && (result.startsWith("FUNDED") || result.contains("PASS reserved=")
                    || result.startsWith("AUTO FUNDED") || result.startsWith("AUTO PASS")
                    || result.startsWith("PAIR SAVED") || result.startsWith("PAIR PASS"))?1:0;
        })));
    }

    static UUID setup() throws Exception {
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
        return cook;
    }

    private static void stock() throws Exception {
        near(STORE);
        DiningRoom.configure(owner,context().town().id(),cook,STORE,DiningRoom.revision(level),true);
        near(FARM);
        owner.containerMenu=new FactoriaCoreMenu(MENU,owner.getInventory(),CORE);
        MunicipalAdvance.issue(context(),cook,64);
        MunicipalAdvance.issue(context(),worker,64);
        chest(STORE).setItem(20,item(SPUR).copyWithCount(paired()?18:12));
        var vegetables=item(FOOD).copyWithCount(4);
        var setDate=Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                .getMethod("setCreationDate",ItemStack.class,long.class);
        setDate.invoke(null,vegetables,date);
        if (auto()) {
            var carrots=item("tfc:food/carrot").copyWithCount(4);
            var pair=item("tfc:food/carrot").copyWithCount(2);
            setDate.invoke(null,carrots,date);
            setDate.invoke(null,pair,date-100);
            chest(STORE).setItem(18,carrots);
            chest(STORE).setItem(19,KitchenVesselF7.pack(pair));
            loose=image(18);
            vessel=image(19);
        }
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

    private static void listing() throws Exception {
        var offers=list().getList("Offers",Tag.TAG_COMPOUND);
        var row=offers.getCompound(0);
        require(offers.size()==1 && row.getUUID("Farmer").equals(farmer) && row.getLong("Work")==FARM.asLong()
                && row.getLong("Date")==date && row.getString("Item").equals(FOOD) && row.getInt("Available")==4,
                "farm listing "+offers);
        lot=row.getUUID("Lot");
        check(0,0,0,12);
    }

    private static void sign() throws Exception {
        listing();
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

    private static CompoundTag target() throws Exception {
        return page(FARM_TARGET_VIEW,LandBook.NONE,0,0,true);
    }

    // Encode NBT only on a detached stack. TFC may sanitize nested food in place during save.
    private static Tag image(int slot) {return image(chest(STORE).getItem(slot));}

    static Tag image(ItemStack stack) {
        var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),level.registryAccess(),ConnectionType.NEOFORGE);
        try {
            ItemStack.STREAM_CODEC.encode(buf,stack);
            return ItemStack.STREAM_CODEC.decode(buf).save(level.registryAccess());
        } finally {buf.release();}
    }

    private static void policy(CompoundTag card,boolean enabled,boolean paused,int spent,int reserved,int delivered) {
        require(loose.equals(image(18)) && vessel.equals(image(19)),"stock or vessel changed");
        boolean view=card.getString("Action").equals(FARM_TARGET_VIEW.name());
        require(card.getLong("Store")==STORE.asLong() && card.getLong("Pot")==POT.asLong()
                && (view?card.getLong("Signature")!=0:!card.contains("Signature"))
                && card.contains("Period",Tag.TAG_LONG) && card.getLong("Period")==level.getGameTime()/24000L
                && card.contains("Batches",Tag.TAG_INT) && card.getInt("Batches")==(enabled?3:0)
                && card.contains("Limit",Tag.TAG_INT) && card.getInt("Limit")==(enabled?6:0)
                && card.contains("Paused",Tag.TAG_BYTE) && card.getBoolean("Paused")==paused
                && card.contains("Spent",Tag.TAG_LONG) && card.getLong("Spent")==spent
                && card.contains("Reserved",Tag.TAG_LONG) && card.getLong("Reserved")==reserved
                && card.getInt("Carrots")==6 && card.contains("Cabbages",Tag.TAG_INT)
                && card.getInt("Cabbages")==delivered && card.contains("Status",Tag.TAG_STRING),
                "target "+card);
        System.out.println(LOG+"target="+card);
    }

    private static void configure(CompoundTag view,boolean enabled,int spent,int reserved,int delivered) throws Exception {
        signature=view.getLong("Signature");
        int choice=enabled?LandBook.targetChoice(3,6):LandBook.targetChoice(0,0);
        var receipt=page(FARM_TARGET_SET,LandBook.NONE,signature,choice,true);
        policy(receipt,enabled,false,spent,reserved,delivered);
        page(FARM_TARGET_SET,LandBook.NONE,signature,choice,false);
        policy(target(),enabled,false,spent,reserved,delivered);
    }

    // Only the target is signed. Both reservations must originate from the server's automatic checks.
    private static void automatic() throws Exception {
        if (lot==null) {
            listing();
            var view=target();
            policy(view,false,false,0,0,0);
            configure(view,true,0,0,0);
            require(!stamp().hasUUID("Order") && !CourierJob.pending(level,worker),"purchase during signature");
            return;
        }
        var receipt=stamp();
        if (pausedUntil!=0) {
            require(pausedOrder.equals(receipt.getUUID("Order")) && receipt.getBoolean("Cancelled")
                    && !CourierJob.pending(level,worker),"extra purchase during pause "+receipt);
            if (ticks<pausedUntil) return;
            check(0,0,0,12);
            var view=target();
            policy(view,true,true,0,0,0);
            configure(view,true,0,0,0);
            pausedUntil=0;
            return;
        }
        if (!receipt.hasUUID("Order") || receipt.getUUID("Order").equals(pausedOrder)) return;
        order=receipt.getUUID("Order");
        var quote=receipt.getCompound("Quote");
        require(receipt.getInt("Target")==3 && receipt.getUUID("Worker").equals(worker)
                && receipt.getBoolean("Reserved") && !receipt.getBoolean("Funded")
                && quote.getUUID("Farmer").equals(farmer) && quote.getUUID("Lot").equals(lot)
                && quote.getInt("Count")==2 && quote.getLong("Unit")==3 && quote.getLong("Date")==date
                && FOOD.equals(quote.getString("Item")),"automatic reservation "+receipt);
        check(2,0,0,12);
        reset();
        status("Бронь",true);
        policy(target(),true,false,0,6,0);
        if (pausedOrder!=null) return;
        page(FARM_CANCEL,order,0,0,true);
        page(FARM_CANCEL,order,0,0,false);
        check(0,0,0,12);
        policy(target(),true,true,0,0,0);
        pausedOrder=order;
        pausedUntil=ticks+210;
        order=null;
    }

    private static void noExtraTrip() throws Exception {
        var receipt=stamp();
        require(order.equals(receipt.getUUID("Order")) && receipt.getBoolean("Delivered")
                && !CourierJob.pending(level,worker),"extra trip "+receipt);
        if (ticks-settled<210) return;
        check(0,6,2,6);
        var view=target();
        policy(view,true,false,6,0,2);
        // Same lot, money, farmer and keeper. The same one-cabbage quote must work with the limit off.
        var refused=page(FARM_QUOTE,farmer,0,1,false);
        require(view.getString("Status").contains("лимита") && refused.getString("Error").contains("лимита"),
                "manual quote failed for a different reason "+refused);
        configure(target(),false,6,0,2);
        var control=page(FARM_QUOTE,farmer,0,1,true).getCompound("Quote");
        require(control.getUUID("Lot").equals(lot) && control.getInt("Count")==1
                && !list().hasUUID("Order"),"manual control "+control);
        check(0,6,2,6);
        result="AUTO PASS paid=6 delivered=2 limit=blocked manual=blocked stop=ok replay=blocked extra=0"
                +" pause=210 watch=210 carrots=4+2 order="+order+" date="+date;
    }

    // One cook, one farmer with two concurrent lots. The later (fresher) carrot lot should
    // be picked first, even though its cabbage neighbour was stocked first.
    private static final class Pair {
        static final String CARROT="tfc:food/carrot";
        static UUID carrots,firstOrder;

        private static long created(ItemStack stack) {
            var n=(CompoundTag)stack.copyWithCount(1).save(level.registryAccess());
            var food=n.getCompound("components").getCompound("tfc:food");
            require(food.contains("creation_date",Tag.TAG_LONG),"missing food date "+n);
            return food.getLong("creation_date");
        }

        private static void offer(FarmMarket.View view,UUID id,String product,long start,int left,int held,int paid) {
            require(id.equals(view.lot()) && view.stock().is(item(product).getItem())
                    && created(view.stock())==start && view.stock().getCount()==left
                    && view.free()==left-held && view.reserved()==held
                    && view.revenue()==paid && view.balance()==paid,"wrong lot "+view);
        }

        private static void balances(int paid,int reserved,boolean funded,int trips) throws Exception {
            var lots=FarmMarket.views(level,farmer);
            require(lots.size()==2 && !lot.equals(carrots),"expected two lots "+lots);
            offer(lots.getFirst(),lot,FOOD,date,paid==9?3:4,reserved==3?1:0,paid);
            offer(lots.getLast(),carrots,CARROT,date+600,paid>=6?3:5,reserved==6?2:0,paid);
            int roots=trips>=1?2:0,heads=trips==2?1:0;
            var pantry=chest(STORE);
            var view=target();
            require(view.getInt("Batches")==1 && view.getInt("Limit")==18 && !view.getBoolean("Paused")
                    && view.getLong("Spent")==paid && view.getLong("Reserved")==reserved
                    && view.getInt("Carrots")==roots && view.getInt("Cabbages")==heads
                    && pantry.countItem(item(CARROT).getItem())==roots && food()==heads
                    && till()==18-paid-(funded?reserved:0) && chest(FARM).isEmpty()
                    && chest(WORK).isEmpty() && SettlementService.balance(context())==64,
                    "pair balance "+view+" till="+till());
            for (int i=0;i<pantry.getContainerSize();i++) {
                var s=pantry.getItem(i);
                if (s.is(item(CARROT).getItem())) require(created(s)==date+600,"changed carrot date");
                if (s.is(item(FOOD).getItem())) require(created(s)==date,"changed cabbage date");
            }
            System.out.println(LOG+"pair trips="+trips+" paid="+paid+" reserved="+reserved
                    +" funded="+funded+" till="+till()+" status="+view.getString("Status"));
        }

        private static void listing(int roots,int heads) throws Exception {
            var page=list();
            var offers=page.getList("Offers",Tag.TAG_COMPOUND);
            require(!page.hasUUID("Order") && offers.size()==2,"pair listing "+page);
            boolean seen=false;
            for (int i=0;i<2;i++) {
                var row=offers.getCompound(i);
                boolean carrot=row.getUUID("Lot").equals(carrots);
                require((i==0 || seen!=carrot) && row.getUUID("Farmer").equals(farmer)
                        && row.getLong("Work")==FARM.asLong() && row.getUUID("Lot").equals(carrot?carrots:lot)
                        && row.getString("Item").equals(carrot?CARROT:FOOD) && row.getLong("Unit")==3
                        && row.getLong("Date")==date+(carrot?600:0) && row.getInt("Available")==(carrot?roots:heads),
                        "pair offer "+row);
                seen=carrot;
            }
        }

        private static void stockSecond() throws Exception {
            if (!chest(FARM).getItem(0).isEmpty()) {
                require(ticks<900,"counter did not take "+chest(FARM).getItem(0));
                return;
            }
            var lots=FarmMarket.views(level,farmer);
            if (lot==null) {
                require(lots.size()==1,"missing first lot "+lots);
                lot=lots.getFirst().lot();
                offer(lots.getFirst(),lot,FOOD,date,4,0,0);
                var second=item(CARROT).copyWithCount(5);
                Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                        .getMethod("setCreationDate",ItemStack.class,long.class).invoke(null,second,date+600);
                require(created(second)==date+600,"carrot fixture");
                chest(FARM).setItem(0,second);
                return;
            }
            require(lots.size()==2,"first lot replaced "+lots);
            carrots=lots.getLast().lot();
            listing(5,4);
            var view=target();
            require(view.getInt("Batches")==0 && view.getInt("Carrots")==0 && view.getInt("Cabbages")==0,
                    "not an empty kitchen "+view);
            signature=view.getLong("Signature");
            page(FARM_TARGET_SET,LandBook.NONE,signature,LandBook.targetChoice(1,18),true);
            page(FARM_TARGET_SET,LandBook.NONE,signature,LandBook.targetChoice(1,18),false);
            balances(0,0,false,0);
        }

        static void resume(CompoundTag t) throws Exception {
            carrots=t.getUUID("Carrots");
            firstOrder=order;
            order=null;
            stocked=true;
            level.players().add(owner);
            require(firstOrder.equals(stamp().getUUID("Order")) && stamp().getBoolean("Delivered")
                    && !CourierJob.pending(level,worker),"lost first delivery");
            page(FARM_TARGET_SET,LandBook.NONE,signature,LandBook.targetChoice(1,18),false);
            balances(6,0,false,1);
        }

        static void step() throws Exception {
            if (carrots==null) {stockSecond();return;}
            var r=stamp();
            if (settled!=0) {
                require(order.equals(r.getUUID("Order")) && r.getBoolean("Delivered")
                        && !CourierJob.pending(level,worker),"extra purchase "+r);
                if (ticks-settled<210) return;
                balances(9,0,false,2);
                listing(3,3);
                result="PAIR PASS lots=2 trips=2 carrots=2 cabbages=1 paid=9 extra=0 left=3+3 till=9"
                        +" dates="+(date+600)+","+date+" orders="+firstOrder+","+order;
                return;
            }
            boolean first=firstOrder==null;
            int prior=first?0:6,cost=first?6:3,trips=first?0:1;
            if (order==null) {
                if (!r.hasUUID("Order") || r.getUUID("Order").equals(firstOrder)) return;
                order=r.getUUID("Order");
                var q=r.getCompound("Quote");
                require(r.getInt("Target")==1 && r.getBoolean("Reserved") && CourierJob.pending(level,worker)
                        && q.getUUID("Farmer").equals(farmer) && q.getUUID("Lot").equals(first?carrots:lot)
                        && q.getString("Item").equals(first?CARROT:FOOD) && q.getLong("Date")==date+(first?600:0)
                        && q.getLong("Unit")==3 && q.getInt("Count")==cost/3,"wrong automatic trip "+r);
                reset();
                System.out.println(LOG+"pair departure="+lastPos+" order="+order+" ticks="+ticks);
                if (!r.getBoolean("Funded")) balances(prior,cost,false,trips);
            }
            require(order.equals(r.getUUID("Order")) && worker.equals(r.getUUID("Worker"))
                    && !r.getBoolean("Changing") && !r.getBoolean("Cancelled"),"trip changed "+r);
            walk();
            if (!withCoins) {
                if (!r.getBoolean("Funded")) return;
                arrived(STORE,first?5:0);
                balances(prior,cost,true,trips);
                withCoins=true;
                reset();
            } else if (!bought) {
                if (!r.getBoolean("Bought")) return;
                arrived(FARM,8);
                balances(prior+cost,0,false,trips);
                bought=true;
                reset();
            } else if (r.getBoolean("Delivered")) {
                arrived(STORE,8);
                require(!CourierJob.pending(level,worker),"keeper still on duty");
                balances(prior+cost,0,false,trips+1);
                if (first) checkpoint();
                else settled=ticks;
            }
        }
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

    // Only identifying data and serialized comparison images live on this unrelated control chest.
    private static void checkpoint() {
        var t=new CompoundTag();
        t.putUUID("Order",order);
        t.putUUID("Keeper",worker);
        t.putUUID("Cook",cook);
        t.putUUID("Farmer",farmer);
        t.putUUID("Lot",lot);
        t.putLong("Signature",signature);
        t.putLong("Date",date);
        if (paired()) t.putUUID("Carrots",Pair.carrots);
        if (auto()) {
            t.putUUID("PausedOrder",pausedOrder);
            t.put("Loose",loose);
            t.put("Vessel",vessel);
        }
        chest(TARGET).getPersistentData().put(WITNESS,t);
        chest(TARGET).setChanged();
        result=paired()?"PAIR SAVED lots=2 trips=1 carrots=2 paid=6 order="+order
                :auto()?"AUTO FUNDED reserved=2 inTransit=6 limit=6 pause=210 order="+order
                :"FUNDED reserved=2 inTransit=6 order="+order;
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
        require(t.hasUUID("Carrots")==paired(),"wrong pair save");
        if (paired()) {Pair.resume(t);return;}
        check(2,0,0,6);
        require(stamp().getUUID("Order").equals(order) && stamp().getBoolean("Funded"),"lost purse");
        level.players().add(owner);
        require(t.hasUUID("PausedOrder")==auto(),"wrong saved kitchen mode");
        if (auto()) {
            require(!order.equals(t.getUUID("PausedOrder")),"cancelled order resumed");
            loose=t.getCompound("Loose");
            vessel=t.getCompound("Vessel");
            page(FARM_TARGET_SET,LandBook.NONE,signature,LandBook.targetChoice(3,6),false);
            var view=target();
            policy(view,true,false,0,6,0);
            page(FARM_TARGET_SET,LandBook.NONE,view.getLong("Signature"),LandBook.targetChoice(3,5),false);
            configure(target(),false,0,6,0);
            check(2,0,0,6);
        } else page(FARM_BUY,farmer,signature,2,false);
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
            if (auto()) policy(target(),true,false,0,6,0);
            if (mode.equals("fund") || auto()) checkpoint();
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
            if (auto()) {
                require(receipt.getInt("Target")==3 && receipt.contains("PaidPeriod",Tag.TAG_LONG)
                        && receipt.getLong("PaidPeriod")==level.getGameTime()/24000L,"purchase period "+receipt);
                policy(target(),false,false,6,0,0);
            }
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
        if (auto()) {
            var view=target();
            policy(view,false,false,6,0,2);
            configure(view,true,6,0,2);
            settled=ticks;
            return;
        }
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
                if (mode.equals("resume") || mode.equals("expire") || mode.endsWith("-resume")) resume(); else setup();
            }
            if (ticks<130 && !stocked) return;
            require(ticks<800 || context().town().independent(farmer)!=null,"farmer settlement timed out");
            if (context().town().independent(farmer)==null) return;
            if (ticks>=5200) throw new AssertionError("timeout "+lastPos+" "+list());
            if (!stocked) stock();
            else if (paired()) Pair.step();
            else if (order==null) {
                if (FarmMarket.view(level,farmer)==null) {
                    require(ticks<800,"farmer did not offer surplus");
                    return;
                }
                if (auto()) automatic(); else sign();
            } else if (settled!=0) noExtraTrip();
            else observe();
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
