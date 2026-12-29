package frontier.devtest;

import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

import static frontier.LandBook.Action.*;
import static frontier.devtest.KitchenPurchaseT18.POT;
import static frontier.devtest.KitchenPurchaseT18.STORE;
import static frontier.devtest.KitchenPurchaseT18.WORK;
import static frontier.devtest.SupplyTest.*;

/** Disposable overworld. Supply no cabbage, no prepared food and no pre-filled pot.
 * Follow a real drop through the farm, the signed kitchen purse and TFC's own recipe. */
@EventBusSubscriber(modid="frontier_devtest")
public final class KitchenHarvestT18 {
    private static final String LOG="FRONTIER HARVEST18 ",CARROT="tfc:food/carrot",WOOD="tfc:wood/log/oak",
            BUCKET="tfc:wooden_bucket",BOWL="tfc:ceramic/bowl",SOUP="tfc:food/vegetables_soup";
    private static final int MENU=67;
    private static final UUID MEAL=UUID.randomUUID();
    private static String result;
    private static NetworkBookF16 book;
    private static UUID cook,field,lot,order;
    private static int prepared,harvest,stock,capacity,sold;
    private static long date,signature,period,attempt;
    private static Tag unit;
    private static CompoundTag paidDish;
    private static Vec3 keeper;
    private static double distance;
    private static boolean funded,bought,delivered,loaded,boiled;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-kitchen-harvest18-test").requires(src->src.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (result!=null || ticks!=0 || !SettlementRoster.get(c.getSource().getServer().overworld()).towns().isEmpty()) return 0;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(LOG+"START"),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(LOG+result+" ticks="+ticks),false);
            return result!=null && result.startsWith("PASS")?1:0;
        })));
    }

    private static void prepare() throws Exception {
        near(STORE);
        DiningRoom.configure(owner,context().town().id(),cook,STORE,DiningRoom.revision(level),true);
        near(FARM);
        owner.containerMenu=new FactoriaCoreMenu(MENU,owner.getInventory(),CORE);
        MunicipalAdvance.issue(context(),cook,64);
        MunicipalAdvance.issue(context(),worker,64);
        var store=chest(STORE);
        require(store.isEmpty() && chest(FARM).isEmpty() && FarmMarket.view(level,farmer)==null,"initial stock");
        store.setItem(20,item(SPUR).copyWithCount(12));
        store.setItem(1,item(CARROT).copyWithCount(2));
        store.setItem(2,item(WOOD));
        store.setItem(3,item(BOWL));
        var bucket=item(BUCKET);
        require(bucket.getCapability(Capabilities.FluidHandler.ITEM).fill(new FluidStack(Fluids.WATER,1000),
                IFluidHandler.FluidAction.EXECUTE)==1000,"bucket fixture");
        store.setItem(4,bucket);
        owner.getInventory().setItem(3,item(SPUR).copyWithCount(6));
        plot(SOIL);
        chest(FARM).setItem(1,item(SEED));
        var p=FieldLayout.place(FieldLayout.code(FieldLayout.Design.BED,0,true),SOIL.north());
        var quote=book.page(new LandBook.Request(MENU,CARE_QUOTE,p.valve(),p.first(),p.last(),farmer,0,
                FieldLayout.pack(p.code(),new LandBook.Moisture(0,100).pack())),true);
        require(p.matches(quote.getLongArray("CareBeds")),"wrong bed "+quote);
        book.page(LandBook.careApproval(MENU,quote),true);
        prepared=ticks;
    }

    private static void sow() throws Exception {
        var page=book.page(new LandBook.Request(MENU,INSPECT,SOIL,SOIL,SOIL,LandBook.NONE,0,0),true);
        var quote=LandBook.plantQuote(MENU,SOIL,page,1,false,true);
        var preview=book.page(quote,true);
        var sign=LandBook.plantApproval(quote,preview);
        require(sign!=null && preview.getBoolean("Surplus") && preview.getInt("Beds")==1,"surplus consent "+preview);
        var receipt=book.page(sign,true);
        require(LandBook.plantResult(quote,receipt,true),"field order "+receipt);
        field=receipt.getUUID("Order");
        book.page(sign,false);
    }

    private static Tag image(ItemStack s) {return KitchenPurchaseT18.image(s.copyWithCount(1));}
    private static int till(String id) {return chest(STORE).countItem(item(id).getItem());}
    private static int player(String id) {return owner.getInventory().countItem(item(id).getItem());}

    private static void drops() {
        int seeds=0;
        for (var drop:level.getEntitiesOfClass(ItemEntity.class,new AABB(SOIL).inflate(4))) {
            var stack=drop.getItem();
            if (stack.is(item(SEED).getItem())) seeds+=stack.getCount();
            if (!stack.is(item(FOOD).getItem())) continue;
            if (unit==null) {
                unit=image(stack);
                var food=((CompoundTag)unit).getCompound("components").getCompound("tfc:food");
                date=food.getLong("creation_date");
                require(food.contains("creation_date",Tag.TAG_LONG) && date>=0,"undated harvest "+unit);
            }
            require(unit.equals(image(stack)),"mixed drops");
            harvest+=stack.getCount();
        }
        stock=Math.min(6,harvest-2);
        require(seeds==1 && stock>=4,"drops seeds="+seeds+" harvest="+harvest);
        System.out.println(LOG+"field="+field+" harvest="+harvest+" unit="+unit);
    }

    private static void grow() throws Exception {
        var v=FieldWork.view(level,farmer);
        require(v!=null && field.equals(v.order()) && v.soil().equals(SOIL) && !v.phase().equals("HELD"),"field "+v);
        if (!last.equals(v.phase())) {
            last=v.phase();
            System.out.println(LOG+"tick="+ticks+" "+v);
            switch (last) {
                case "GROW" -> {
                    require(chest(FARM).isEmpty() && v.crop().equals("cabbage"),"seed "+v);
                    mature(SOIL.above());
                }
                case "PICKUP" -> drops();
                case "RETURN" -> require(v.food()==harvest && v.seeds()==1 && chest(FARM).isEmpty(),"pickup "+v);
            }
        }
        if (!last.equals("DONE") || ticks%10!=0) return;
        var market=FarmMarket.view(level,farmer);
        if (market==null || market.lot()==null) return;
        require(v.food()==harvest && v.seeds()==1 && level.isEmptyBlock(SOIL.above()),"delivery "+v);
        lot=market.lot();
        period=market.period();
        attempt=market.closeAttempt();
        sign();
    }

    private static void goods(BlockPos pos,int expected) {
        var chest=chest(pos);
        require(chest.countItem(item(FOOD).getItem())==expected,"quantity "+pos+" expected="+expected);
        for (int i=0;i<chest.getContainerSize();i++) {
            var stack=chest.getItem(i);
            if (stack.is(item(FOOD).getItem())) require(unit.equals(image(stack)),"substituted "+pos+" "+stack);
        }
    }

    private static void balance(int reserved,int paid,int kitchen,int cash,boolean closed) {
        var v=FarmMarket.view(level,farmer);
        int tax=closed?1:0;
        require(v!=null && lot.equals(v.lot()) && v.reserved()==reserved && v.free()==stock-paid/3-reserved
                && v.stock().getCount()==stock-paid/3 && (v.stock().isEmpty() || unit.equals(image(v.stock())))
                && v.rateBps()==1000 && v.balance()==paid-tax && v.revenue()==(closed?0:paid)
                && v.refunds()==0 && v.expenses()==0 && v.taxDue()==0 && v.carryBps()==tax*2000
                && v.period()==period+tax && v.closeAttempt()==attempt+tax,"account "+v);
        var payroll=SettlementPayroll.get(level);
        require(SettlementService.balance(context())==64+tax && payroll.account(worker).paidTotal()==64
                && payroll.account(cook).paidTotal()==64 && till(SPUR)==cash && player(SPUR)==(sold==0?6:0)
                && player(FOOD)==0 && chest(WORK).isEmpty(),"cash or payroll "+v+" till="+till(SPUR));
        require(chest(FARM).getItem(0).isEmpty() && ItemStack.matches(chest(FARM).getItem(1),item(SEED))
                && chest(FARM).countItem(item(SEED).getItem())==1,"seed or shelf");
        goods(FARM,harvest-stock);
        goods(STORE,kitchen);
    }

    private static CompoundTag page(LandBook.Action action,UUID id,long revision,int count,boolean ok) throws Exception {
        return book.page(new LandBook.Request(MENU,action,STORE,STORE,POT,id,revision,count),ok);
    }

    // Independent confirmation of the signed kitchen budget in the player's book.
    private static void budget(int reserved,int spent,int cabbages) throws Exception {
        var view=page(FARM_TARGET_VIEW,LandBook.NONE,0,0,true);
        require(view.getLong("Period")==level.getGameTime()/24000L && view.getLong("Reserved")==reserved
                && view.getLong("Spent")==spent && view.getInt("Cabbages")==cabbages
                && view.getInt("Carrots")==2 && view.getInt("Batches")==0,"kitchen budget "+view);
    }

    private static void sign() throws Exception {
        balance(0,0,0,12,false);
        var need=KitchenReadiness.orders(owner,CORE,cook,STORE);
        require(!need.canPrepare() && need.reason().contains("капуста"),"must need cabbage "+need);
        var offers=page(FARM_LIST,LandBook.NONE,0,0,true).getList("Offers",Tag.TAG_COMPOUND);
        var row=offers.getCompound(0);
        require(offers.size()==1 && row.getUUID("Farmer").equals(farmer) && row.getUUID("Lot").equals(lot)
                && row.getLong("Work")==FARM.asLong() && row.getLong("Date")==date
                && row.getString("Item").equals(FOOD) && row.getInt("Available")==stock,"offer "+offers);
        var preview=page(FARM_QUOTE,lot,0,4,true);
        var q=preview.getCompound("Quote");
        signature=preview.getLong("Signature");
        require(signature!=0 && q.getUUID("Lot").equals(lot) && q.getUUID("Farmer").equals(farmer)
                && q.getLong("Date")==date && q.getInt("Count")==4 && q.getLong("Unit")==3,"quote "+preview);
        balance(0,0,0,12,false);
        order=page(FARM_BUY,lot,signature,4,true).getUUID("Order");
        page(FARM_BUY,lot,signature,4,false);
        require(CourierJob.pending(level,worker),"missing keeper job");
        balance(4,0,0,12,false);
        budget(12,0,0);
        keeper=level.getEntity(worker).position();
        System.out.println(LOG+"lot="+lot+" order="+order+" reserved=4 date="+date);
    }

    private static void arrived(BlockPos pos,double minimum) {
        require(keeper.distanceToSqr(Vec3.atCenterOf(pos))<=2.25 && distance>=minimum,
                "walk to "+pos+" keeper="+keeper+" distance="+distance);
        System.out.println(LOG+"tick="+ticks+" arrived="+pos+" walked="+distance);
        distance=0;
    }

    private static void carry() throws Exception {
        var npc=level.getEntity(worker);
        require(npc!=null && npc.isAlive() && !npc.isPassenger(),"keeper unavailable");
        double step=npc.position().distanceTo(keeper);
        require(step<2,"keeper jumped "+keeper+" to "+npc.position());
        keeper=npc.position();
        distance+=step;
        var stamp=chest(STORE).getPersistentData().getCompound("FrontierKitchenPurchase");
        require(order.equals(stamp.getUUID("Order")) && worker.equals(stamp.getUUID("Worker"))
                && !stamp.getBoolean("Changing") && !stamp.getBoolean("Cancelled"),"purchase "+stamp);
        if (!funded && stamp.getBoolean("Funded")) {
            arrived(STORE,0);
            balance(4,0,0,0,false);
            budget(12,0,0);
            funded=true;
        }
        if (!bought && stamp.getBoolean("Bought")) {
            require(funded,"unfunded");
            arrived(FARM,8);
            balance(0,12,0,0,false);
            budget(0,12,0);
            page(FARM_CANCEL,order,0,0,false);
            bought=true;
        }
        if (!stamp.getBoolean("Delivered")) return;
        arrived(STORE,8);
        page(FARM_BUY,lot,signature,4,false);
        var card=page(FARM_LIST,LandBook.NONE,0,0,true);
        require(bought && !card.hasUUID("Order") && card.getString("Status").startsWith("Доставлено")
                && !CourierJob.pending(level,worker),"delivery "+card);
        balance(0,12,4,0,false);
        budget(0,12,4);
        delivered=true;
        near(STORE);
        var ready=KitchenReadiness.orders(owner,CORE,cook,STORE);
        require(ready.canPrepare() && ready.route(),"after delivery "+ready);
        var time=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        time.getClass().getMethod("setCalendarTickRate",float.class).invoke(time,1f);
        time.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(time,true);
        capacity=KitchenJob.remainingOrders(level);
        var ticket=Supper.single(owner,CORE,MEAL,cook,STORE,6);
        require(ticket.phase().equals("PICKUP") && ticket.second()==null
                && ticket.equals(Supper.single(owner,CORE,MEAL,cook,STORE,6))
                && KitchenJob.remainingOrders(level)==capacity-1,"single order "+ticket);
    }

    private static void cook() throws Exception {
        var job=KitchenJob.status(owner,MEAL);
        require(!job.phase().equals("HELD"),"held "+job);
        if (!job.phase().equals(last) || ticks%240==0) System.out.println(LOG+"tick="+ticks+" "+job);
        last=job.phase();
        var pot=level.getBlockEntity(POT);
        if (!loaded && last.equals("IGNITE")) {
            var inv=(IItemHandler)pot.getClass().getMethod("getInventory").invoke(pot);
            var water=((IFluidHandler)inv).getFluidInTank(0);
            require(water.getFluid()==Fluids.WATER && water.getAmount()==1000
                    && inv.getStackInSlot(4).is(item(CARROT).getItem()) && inv.getStackInSlot(4).getCount()==1
                    && inv.getStackInSlot(5).is(item(CARROT).getItem()) && inv.getStackInSlot(5).getCount()==1
                    && unit.equals(KitchenPurchaseT18.image(inv.getStackInSlot(6)))
                    && inv.getStackInSlot(7).isEmpty() && inv.getStackInSlot(8).isEmpty(),"pot recipe "+inv);
            require(till(WOOD)+till(BUCKET)+till(CARROT)+till(BOWL)==0,"ingredients or dish not removed");
            balance(0,12,3,0,false);
            loaded=true;
        }
        if (!boiled && last.equals("COOK")) boiled=(int)pot.getClass().getMethod("getBoilingTicks").invoke(pot)>0;
        if (!last.equals("DONE")) return;
        StandCalendar.set(level,(int)Math.floorMod(level.getDayTime(),24000L));
        var inv=(IItemHandler)pot.getClass().getMethod("getInventory").invoke(pot);
        for (int i=4;i<9;i++) require(inv.getStackInSlot(i).isEmpty(),"remaining ingredient "+i);
        var ticket=Supper.status(owner,MEAL);
        require(loaded && boiled && job.served()==1 && ticket.prepared()==1 && ticket.sold()==0
                && till(SOUP)==1 && till(BUCKET)==1 && till(BOWL)==0,"serving "+ticket);
        for (int i=0;i<chest(STORE).getContainerSize();i++) {
            var stack=chest(STORE).getItem(i);
            if (stack.is(item(SOUP).getItem())) paidDish=(CompoundTag)image(stack);
            if (stack.is(item(BUCKET).getItem())) require(stack.getCapability(Capabilities.FluidHandler.ITEM)
                    .getFluidInTank(0).isEmpty(),"water duplicated");
        }
        require(paidDish!=null,"missing soup");
        var components=paidDish.getCompound("components");
        var ingredients=components.getList("tfc:ingredients",Tag.TAG_COMPOUND);
        var food=components.getCompound("tfc:food");
        require(food.contains("creation_date",Tag.TAG_LONG) && food.getLong("creation_date")>=0
                && ingredients.size()==3 && ingredients.getCompound(0).getString("id").equals(CARROT)
                && ingredients.getCompound(1).getString("id").equals(CARROT) && unit.equals(ingredients.get(2)),
                "wrong soup ingredients "+paidDish);
        var output=pot.getClass().getMethod("getOutput").invoke(pot);
        var second=(ItemStack)output.getClass().getMethod("stack").invoke(output);
        var reserve=((CompoundTag)KitchenPurchaseT18.image(second)).getCompound("components");
        require(second.getCount()==1 && second.is(item(SOUP).getItem())
                && ingredients.equals(reserve.get("tfc:ingredients")) && food.equals(reserve.get("tfc:food")),
                "wrong second serving "+reserve);
        // RestaurantCounter.label replaces the portion stamp with the paid receipt on collection.
        // Adjust only that field in the detached comparison image, keeping TFC's full food data.
        var label=components.getCompound("minecraft:custom_data");
        require(ticket.first().equals(label.getUUID("FrontierKitchenPortion")) && !label.contains("FrontierMeal"),
                "unpaid receipt "+label);
        label.remove("FrontierKitchenPortion");
        label.putUUID("FrontierMeal",ticket.first());
        System.out.println(LOG+"meal="+MEAL+" receipt="+ticket.first()+" ingredients="+ingredients);
        require("OK".equals(Supper.collect(owner,MEAL,1,6)),"purchase meal");
        sold=ticks;
        verifySale(false);
        // Approach the F2 boundary only after the actual sale. Leave the CLOSE to FreeFarmCounter.tick.
        ((ServerLevelData)level.getLevelData()).setGameTime((period+1)*24000L-40);
    }

    private static void verifySale(boolean closed) {
        require("REPLAY".equals(Supper.collect(owner,MEAL,1,6)) && player(SOUP)==1 && till(SOUP)==0,
                "collection replay");
        var plate=owner.getInventory().items.stream().filter(s->s.is(item(SOUP).getItem())).findFirst().orElseThrow();
        require(paidDish.equals(image(plate)),"changed dish "+image(plate));
        require(Supper.status(owner,MEAL).sold()==1 && Supper.remainder(owner,MEAL).equals("FRESH")
                && MEAL.equals(Supper.reserveAt(owner,CORE,cook,STORE)) && KitchenJob.remainingOrders(level)==capacity-1
                && !CourierJob.pending(level,worker),"duplicate sale or lost reserve");
        balance(0,12,3,6,closed);
    }

    private static void close() {
        if (ticks-sold<200) return;
        verifySale(true);
        result="PASS reserved=4 bought=4 paid=12 cooked=1 left=3 served=1 sold=1 tax=1 carry=2000 replay=stable"
                +" harvest="+harvest+" kept="+(harvest-stock)+" free="+(stock-4)+" date="+date+" meal="+MEAL;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(result)) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) {
                book=new NetworkBookF16(level,SOIL);
                book.force();
            }
            if (ticks<90) return;
            if (ticks==90) {
                ((ServerLevelData)level.getLevelData()).setGameTime((level.getGameTime()/24000+1)*24000+400);
                cook=KitchenPurchaseT18.setup();
            }
            if (ticks>=7800) throw new AssertionError("timeout "+last+" keeper="+keeper+" order="+order);
            if (ticks<130 || context().town().independent(farmer)==null) return;
            if (prepared==0) prepare();
            if (ticks-prepared<40) return;
            if (field==null) sow();
            if (order==null) grow();
            else if (!delivered) carry();
            else if (sold==0) cook();
            else close();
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
