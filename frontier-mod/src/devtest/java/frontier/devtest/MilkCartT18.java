package frontier.devtest;

import frontier.*;
import com.mojang.authlib.GameProfile;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;

import static frontier.devtest.SupplyTest.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

/** Fresh flat server. The isolated start drives the route, book only assigns and observes.
 * No NPC, horse or cart position is written after spawning. */
@EventBusSubscriber(modid="frontier_devtest")
public final class MilkCartT18 {
    private static final String LOG="FRONTIER MILKCART18 ";
    private static final BlockPos TAP=FreightL3Test.WORK, STATION=TAP.west(2), WALL=FreightL3Test.DOCK.east(8);
    private static final UUID ID=new UUID(18,9307);
    private static String result="IDLE",motion="";
    private static NetworkBookF16 book;
    private static FreightL3Test.Rig rig;
    private static VisitorIdentity identity;
    private static MilkCart trip;
    private static Class<?> carrier;
    private static Object source,destination;
    private static int clock,stage,blocked,steps,axleSteps,pose,close;
    private static Vec3 lastAxle,lastWorker,halt;
    private static List<ItemStack> barrels=new ArrayList<>();
    private static List<Tag> manifests;
    private static boolean byBook;
    private static LandBook.Request quote,recall;
    private static UUID order,parking;
    private static CompoundTag released;
    private static LandBook.Request oldCancel;
    private static Vec3 lastHorse;
    private static List<Tag> emptyRack;
    private static int rounds,unloadedAt;
    private static final List<String> PHASES=List.of("PICKUP","DRAW","HAUL","BACK","DONE");
    private static int completed;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-milk-cart18-test").requires(s->s.hasPermission(4))
                .then(Commands.literal("start").executes(c->{
                    begin(c.getSource().getServer().overworld());
                    c.getSource().sendSuccess(()->Component.literal(LOG+"START"),true);
                    return 1;
                })).then(Commands.literal("book").executes(c->{
                    begin(c.getSource().getServer().overworld());
                    byBook=true;
                    c.getSource().sendSuccess(()->Component.literal(LOG+"BOOK"),true);
                    return 1;
                })).then(Commands.literal("report").executes(c->{
                    c.getSource().sendSuccess(()->Component.literal(LOG+result),true);
                    return result.startsWith("PASS ")?1:0;
                })));
    }

    private static void begin(ServerLevel world) {
        require(result.equals("IDLE") && SettlementRoster.get(world).towns().isEmpty(),"fresh world required");
        level=world;
        book=new NetworkBookF16(level,TAP);
        book.force();
        result="RUNNING";
    }
    static void scene(ServerLevel world) {begin(world);pose=150;close=200;}
    static Entity cart() {return rig==null?null:rig.cart();}

    // Test the production package-private adapters without exposing them as player actions.
    private static Object call(Object target,String name,Object... arguments) throws Exception {
        var type=target instanceof Class<?> c ? c : target.getClass();
        for (var method:type.getDeclaredMethods()) {
            if (!method.getName().equals(name) || method.getParameterCount()!=arguments.length) continue;
            method.setAccessible(true);
            return method.invoke(target instanceof Class<?>?null:target,arguments);
        }
        throw new NoSuchMethodException(type.getName()+"."+name);
    }

    private static Object build(BlockPos p) throws Exception {
        var block=Frontier.MILK_VAT.get();
        require(level.isEmptyBlock(p) && level.setBlockAndUpdate(p,block.defaultBlockState()),"tap "+p);
        block.setPlacedBy(level,p,level.getBlockState(p),owner,Frontier.MILK_VAT_ITEM.get().getDefaultInstance());
        for (var q:BlockPos.betweenClosed(p,p.offset(1,2,1))) if (!q.equals(p))
            require(level.isEmptyBlock(q) && level.setBlockAndUpdate(q.immutable(),
                    Frontier.MILK_VAT_SECTION.get().defaultBlockState()),"section "+q);
        var endpoint=call(Class.forName("frontier.DairyDestination"),"at",context(),p);
        require(endpoint!=null && ((MilkVat)level.getBlockEntity(p)).capacity()==60000,"assembly "+p);
        return endpoint;
    }
    private static int amount(BlockPos p) {
        return ((MilkVat)level.getBlockEntity(p)).tank().getFluidInTank(0).getAmount();
    }

    private static void setup() throws Exception {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        // The separate client demo uses disposable TFC terrain instead of the flat stand.
        if (pose>0) for (var p:BlockPos.betweenClosed(BASE.north(3),BASE.offset(31,10,15)))
            if (!level.isEmptyBlock(p)) level.setBlock(p,Blocks.AIR.defaultBlockState(),2);
        book.post();
        var c=context();
        c.core().setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        for (var p:new BlockPos[]{HOME,HOME.east(),CITY,STATION})
            require(level.isEmptyBlock(p) && level.isEmptyBlock(p.above()),"occupied "+p);
        level.setBlockAndUpdate(CITY,Blocks.CHEST.defaultBlockState());
        for (int i=0;i<3;i++) chest(CITY).setItem(i,item(SPUR).copyWithCount(64));
        SettlementService.bindTreasury(c,CITY);
        bed(HOME);
        level.setBlockAndUpdate(STATION,Blocks.CHEST.defaultBlockState());
        for (int i=4;i<7;i++) chest(STATION).setItem(i,item("tfc:wood/barrel/oak"));
        carrier=Class.forName("frontier.MilkCarrier");
        source=build(TAP);
        destination=build(TARGET);
        var milk=BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse("minecraft:milk")).orElseThrow();
        owner.setPos(Vec3.atBottomCenterOf(TAP.north(2)));
        var hit=new BlockHitResult(Vec3.atCenterOf(TAP).add(0,0,-.5),Direction.NORTH,TAP,false);
        var bucket=item("tfc:wooden_bucket");
        for (int i=0;i<(byBook?60:30);i++) {
            require(bucket.getCapability(Capabilities.FluidHandler.ITEM).fill(new FluidStack(milk,1000),EXECUTE)==1000,"bucket "+i);
            owner.setItemInHand(InteractionHand.MAIN_HAND,bucket);
            require(owner.gameMode.useItemOn(owner,level,bucket,InteractionHand.MAIN_HAND,hit).consumesAction()
                    && amount(TAP)==(i+1)*1000,"bucket click "+i);
            bucket=owner.getMainHandItem();
        }
        owner.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
        near(FARM);
        require(amount(TARGET)==0,"destination");
        var vacancy=SettlementService.vacancy(c,"cheesemaker",HOME,STATION);
        worker=SettlementService.invite(c,vacancy.id());
        SettlementService.hire(c,worker);
        MunicipalAdvance.issue(c,worker,64);
        require(c.town().municipal(worker,vacancy.id()) && SettlementService.balance(c)==128,"hiring");
        identity=new VisitorIdentity(worker,OWNER,level.dimension().location().toString(),CORE);
        rig=FreightL3Test.spawn();
        lastWorker=level.getEntity(worker).position();
        lastAxle=cart().position();
        if (byBook) {
            lastHorse=rig.horse().position();
            level.players().add(owner);
            sign();
            return;
        }
        var plan=call(MilkCart.class,"quote",c,TAP,TARGET,3);
        var inventory=(Container)cart();
        inventory.setItem(1,new ItemStack(Items.STICK));
        try {
            call(MilkCart.class,"claim",c,ID,plan);
            throw new AssertionError("accepted foreign cargo");
        } catch (InvocationTargetException expected) {
            require((expected.getCause() instanceof IllegalArgumentException || expected.getCause() instanceof IllegalStateException)
                    && inventory.getItem(1).is(Items.STICK) && !HorseTeam.attached(rig.horse(),cart()),"changed quote "+expected.getCause());
        }
        inventory.removeItemNoUpdate(1);
        trip=(MilkCart)call(MilkCart.class,"claim",c,ID,plan);
        require((boolean)call(trip,"reserved") && (boolean)call(trip,"ready",c),"reservation");
        System.out.println(LOG+"hired="+worker+" cart="+cart().getUUID()+" foreign=blocked source="+amount(TAP));
    }

    private static CompoundTag reply(LandBook.Request request) throws Exception {
        var page=book.page(request,true);
        if (rounds>0) require(page.hasUUID("Parking") && parking.equals(page.getUUID("Parking")),
                "lost rack identity in "+page);
        return page;
    }

    private static CompoundTag list() throws Exception {
        return reply(LandBook.milkList(owner.containerMenu.containerId,CORE,worker));
    }

    private static boolean listed(CompoundTag page,String key,BlockPos p,int milk) {
        for (var tag:page.getList(key,Tag.TAG_COMPOUND)) {
            var row=(CompoundTag)tag;
            if (row.getLong("Pos")==p.asLong() && row.getBoolean("Vat") && row.getInt("Capacity")==60000
                    && row.getInt("Milk")==milk) return true;
        }
        return false;
    }

    private static LandBook.Request review() throws Exception {
        var offer=LandBook.milkApproval(quote,reply(quote));
        require(offer!=null && offer.choice()==7,"signed offer");
        return offer;
    }

    private static CompoundTag assign() throws Exception {
        var approve=review();
        var page=reply(approve);
        require(LandBook.milkResult(quote,page,true) && page.getString("Phase").equals("PICKUP")
                && HorseTeam.attached(rig.horse(),cart()) && MilkCart.barrelCount(cart())==(rounds==0?0:3),"assignment "+page);
        book.page(approve,false);
        return page;
    }

    private static void sign() throws Exception {
        var first=list();
        require(first.getString("Phase").equals("FREE") && listed(first,"Sources",TAP,60000)
                && listed(first,"Receivers",TARGET,0),"missing taps "+first);
        int menu=owner.containerMenu.containerId;
        quote=LandBook.milkQuote(menu,CORE,worker,TAP,TARGET,30000,true);
        var stale=review();
        var inventory=(Container)cart();
        inventory.setItem(1,new ItemStack(Items.STICK));
        book.page(stale,false);
        require(!HorseTeam.attached(rig.horse(),cart()) && inventory.removeItemNoUpdate(1).is(Items.STICK),"foreign stack");
        book.page(stale,false);
        dispatch();
    }

    private static void dispatch() throws Exception {
        var candidate=assign();
        var cancel=LandBook.milkCancel(quote.menu(),CORE,worker,candidate);
        require(cancel!=null && LandBook.milkCancelled(cancel,worker,reply(cancel)),"cancel failed");
        book.page(cancel,false);
        if (rounds==0) {
            require(!HorseTeam.attached(rig.horse(),cart()) && !cart().getPersistentData().contains("FrontierMilkRack"),
                    "cancel retained new harness");
            // setPulling(null) detaches immediately. NiftyWorld drops the reverse link on its tick.
            // A second player click is a new request. Keep the stale signature and test it again.
            released=candidate;
            oldCancel=cancel;
            System.out.println(LOG+"detached tick="+clock+" order="+candidate.getUUID("Order"));
            return;
        } else {
            require(!parking.equals(candidate.getUUID("Order")),"cancel used parking id");
            var after=list();
            require(after.getString("Phase").equals("CANCELLED") && amount(TAP)==30000 && amount(TARGET)==30000,
                    "cancelled rebooking "+after);
            parked(after);
            System.out.println(LOG+"retained tick="+clock+" parked=3 cycle=0 milk=30000+30000");
        }
        rebook(candidate,cancel);
    }

    private static void rebook(CompoundTag candidate,LandBook.Request cancel) throws Exception {
        var page=assign();
        order=page.getUUID("Order");
        recall=LandBook.milkCancel(quote.menu(),CORE,worker,page);
        require(recall!=null && !order.equals(candidate.getUUID("Order")) && !order.equals(parking),"reused order");
        if (rounds==0) parking=order;
        book.page(cancel,false);
        book.page(quote,false);
        stage=steps=axleSteps=completed=0;
        manifests=null;
        monitor();
    }

    private static CompoundTag seal(Tag item) {
        return ((CompoundTag)item).getCompound("components").getCompound("tfc:barrel");
    }

    // TFC stamps each fill. Draining preserves that stamp and the three empty barrels must
    // survive the return, a cancelled rebooking and the next pickup without a chest refill.
    private static void rack(boolean full) throws Exception {
        var rack=cart().getPersistentData().getCompound("FrontierMilkRack");
        var items=rack.getList("Items",Tag.TAG_COMPOUND);
        require(HorseTeam.attached(rig.horse(),cart()) && parking.equals(rack.getUUID("Order"))
                && rig.horse().getUUID().equals(rack.getUUID("Horse")) && cart().getUUID().equals(rack.getUUID("Cart"))
                && MilkCart.barrelCount(cart())==3 && items.size()==3,"wrong rack "+rack);
        // takeHome increments the long counter only on the second DRAW -> HAUL.
        // Cancellation at the dock and the subsequent PICKUP must keep the original empty rack.
        boolean reused=rounds==1 && stage>=PHASES.indexOf("HAUL");
        require(reused ? rack.contains("Cycle",Tag.TAG_LONG) && rack.getLong("Cycle")==1L
                        : !rack.contains("Cycle"), "wrong rack cycle at "+rounds+"/"+stage+" "+rack.getLong("Cycle"));
        var previous=full?manifests:emptyRack;
        if (previous!=null) {
            require(previous.equals(items),"cargo changed "+items);
            return;
        }
        for (int i=0;i<3;i++) {
            var stack=ItemStack.parse(level.registryAccess(),items.getCompound(i).copy()).orElseThrow();
            var component=seal(items.get(i));
            require(component.contains("sealedTick",Tag.TAG_LONG) && component.getLong("sealedTick")>=0
                    && (full ? (boolean)call(carrier,"loaded",stack,10000)
                             : (boolean)call(carrier,"empty",stack)
                                && component.getLong("sealedTick")==seal(manifests.get(i)).getLong("sealedTick")),
                    "wrong barrel "+i+" "+component);
        }
        if (full) {
            manifests=items.stream().map(Tag::copy).toList();
            emptyRack=null;
        } else emptyRack=items.stream().map(Tag::copy).toList();
    }

    private static void parked(CompoundTag page) throws Exception {
        rack(false);
        require(chest(STATION).isEmpty() && cart().distanceToSqr(Vec3.atBottomCenterOf(FreightL3Test.DOCK))<1
                && rig.horse().distanceToSqr(Vec3.atBottomCenterOf(FreightL3Test.DOCK.east(2)))<1,"missing team at tap");
        for (var entry:page.getList("Sources",Tag.TAG_COMPOUND)) {
            var row=(CompoundTag)entry;
            if (row.getLong("Pos")!=TAP.asLong()) continue;
            require(row.getInt("Parked")==3 && parking.equals(row.getUUID("Parking"))
                    && row.getLong("Destination")==TARGET.asLong() && row.getBoolean("Vat")
                    && row.getInt("Capacity")==60000 && row.contains("Milk",Tag.TAG_INT)
                    && row.getInt("Milk")==amount(TAP),"parking "+row);
            return;
        }
        throw new AssertionError("parking not listed "+page);
    }

    // Only read the book and observe actual endpoints and entities. All movement and transfers
    // in this mode belong to ResidentRoutines and MilkRun on the normal server clock.
    private static void monitor() throws Exception {
        require(rig.horse().isAlive() && rig.horse().distanceToSqr(lastHorse)<4,"horse jumped");
        lastHorse=rig.horse().position();
        var page=list();
        var current=page.getString("Phase");
        int index=PHASES.indexOf(current);
        require(index>=stage && index<=stage+1 && order.equals(page.getUUID("Order"))
                && quote.equals(LandBook.milkRoute(quote.menu(),CORE,page)) && !page.getString("Status").isBlank(),
                "unexpected receipt "+page);
        if (clock==90 || index!=stage || clock%160==0)
            System.out.println(LOG+"book tick="+clock+" order="+order+" phase="+current+" status="+page.getString("Status")
                    +" worker="+lastWorker+" cart="+lastAxle+" "+ResidentRoutines.status(context()));
        if (index==1 && stage==0) book.page(recall,false);
        if (index==3 && stage==2) {
            require(axleSteps>40 && cart().distanceToSqr(Vec3.atBottomCenterOf(TARGET.north(3)))<1
                    && lastWorker.distanceToSqr(Vec3.atCenterOf(TARGET))<=9,"unload away from receiver");
            unloadedAt=axleSteps;
        }
        stage=index;
        var station=chest(STATION);
        var stamp=station.getPersistentData();
        require(order.equals(stamp.getUUID("FrontierMilkRun")) && current.equals(stamp.getString("FrontierMilkStep")),
                "station receipt");
        require((stage==0)==(LandBook.milkCancel(quote.menu(),CORE,worker,page)!=null),"recall availability");
        for (var p:List.of(TAP,TARGET)) {
            var receipt=level.getBlockEntity(p).components().getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
            require(order.equals(receipt.getUUID("FrontierMilkRun")),"stale receipt "+p);
        }
        int delivered=30000*rounds;
        require(amount(TAP)==60000-delivered-(stage>=2?30000:0) && amount(TARGET)==delivered+(stage>=3?30000:0)
                && HorseTeam.attached(rig.horse(),cart()),"milk or team at "+current);
        if (stage>=2 || rounds>0) rack(stage==2);
        else require(MilkCart.barrelCount(cart())==0,"premature load");
        if (stage==0 && rounds==0) {
            for (int i=4;i<7;i++) require((boolean)call(carrier,"empty",station.getItem(i)),"initial barrel "+i);
        } else require(station.isEmpty(),"unexpected chest transfer "+current);
        if (stage!=4) return;
        parked(page);
        if (++completed<24) return;
        require(steps>10 && axleSteps-unloadedAt>40 && SettlementService.balance(context())==128
                && SettlementPayroll.get(level).account(worker).paidTotal()==64,"travel, return or wages");
        if (rounds==0) {
            require(listed(page,"Receivers",TARGET,30000),"missing receiver "+page);
            rounds++;
            // The first DONE is not a phase of the next quote. dispatch inspects the
            // cancelled reservation before rebook starts monitoring the next order.
            stage=PHASES.indexOf("PICKUP");
            dispatch();
            return;
        }
        result="PASS book=verified trips=2 barrels=3 milk=60000 cargo=rack inventory=empty stale=blocked replay=blocked"
                +" returned=3 reused=3 dock=tap tick="+clock+" walked="+steps+" axle="+axleSteps+" cancel=released,retained";
    }

    private static boolean approach(Entity actor,BlockPos p) {
        if (actor.onGround() && actor.distanceToSqr(Vec3.atBottomCenterOf(p))<=.64) return true;
        if (clock%4==0) motion=EasyNpcBridge.requestRoutine(identity,level,p,48).name()+" to "+p;
        return false;
    }

    private static void load(Entity actor) throws Exception {
        var c=context();
        require((boolean)call(trip,"ready",c),"not ready "+call(trip,"reason"));
        for (var barrel:barrels) require((boolean)call(carrier,"take",level,TAP,OWNER,source,10000,barrel),"withdraw");
        manifests=barrels.stream().map(s->s.save(level.registryAccess())).toList();
        require(amount(TAP)==0 && (boolean)call(trip,"load",c,actor,barrels),"load "+call(trip,"reason")+" "+manifests);
        require(barrels.stream().allMatch(ItemStack::isEmpty) && MilkCart.barrelCount(cart())==3
                && !(boolean)call(trip,"release",level),"copies or early release");
        require(!cart().hurt(level.damageSources().generic(),1000f) && cart().isAlive(),"cart vulnerable");
        trip=(MilkCart)call(MilkCart.class,"read",call(trip,"save"));
        require(ID.equals(call(trip,"order")) && (boolean)call(trip,"loaded"),"journal reload");
        require(level.isEmptyBlock(WALL) && level.setBlockAndUpdate(WALL,Blocks.STONE.defaultBlockState()),"temporary obstacle");
        System.out.println(LOG+"loaded at "+actor.position()+" rack="+MilkCart.barrelCount(cart())+" first="+manifests.getFirst());
    }

    private static void travel(Entity actor) throws Exception {
        require(amount(TAP)==0 && amount(TARGET)==0 && MilkCart.barrelCount(cart())==3
                && HorseTeam.attached(rig.horse(),cart()),"in transit");
        if (pose>0) {pose--;return;}
        var p=(BlockPos)call(trip,"escort",level);
        boolean arrived=approach(actor,p);
        boolean docked=(boolean)call(trip,"advance",context(),actor);
        if (blocked<20 && ((String)call(trip,"reason")).startsWith("Освободите прямую полосу")) {
            if (halt==null) halt=cart().position();
            require(axleSteps>5 && cart().getX()<WALL.getX() && halt.distanceToSqr(cart().position())<.05,"obstacle");
            if (++blocked==20) require(level.removeBlock(WALL,false),"clear lane");
        }
        if (docked && arrived && p.equals(TARGET.north())) unload(actor);
    }

    @SuppressWarnings("unchecked")
    private static void unload(Entity actor) throws Exception {
        var c=context();
        require((boolean)call(trip,"parked") && blocked==20 && steps>10 && axleSteps>40,"travel evidence");
        barrels=(List<ItemStack>)call(trip,"unload",c,actor);
        require(barrels.size()==3 && manifests.equals(barrels.stream().map(s->s.save(level.registryAccess())).toList())
                && ((List<?>)call(trip,"unload",c,actor)).isEmpty() && MilkCart.barrelCount(cart())==0,"unload "+call(trip,"reason"));
        for (var barrel:barrels) require((boolean)call(carrier,"store",level,TARGET,OWNER,destination,barrel)
                && (boolean)call(carrier,"empty",barrel),"store");
        require((boolean)call(trip,"release",level) && !HorseTeam.attached(rig.horse(),cart())
                && !cart().getPersistentData().contains("FrontierMilkRack") && amount(TARGET)==30000,"release");
        stage=3;
    }

    private static void move() throws Exception {
        var actor=level.getEntity(worker);
        require(actor!=null && actor.isAlive() && actor.distanceToSqr(lastWorker)<4,"worker jumped");
        require(cart().isAlive() && cart().distanceToSqr(lastAxle)<4 && ((Container)cart()).isEmpty(),"cart jumped or inventory changed");
        if (actor.distanceToSqr(lastWorker)>.0001) steps++;
        if (cart().distanceToSqr(lastAxle)>.0001) axleSteps++;
        lastWorker=actor.position();
        lastAxle=cart().position();
        if (byBook) {
            if (released!=null) {
                require(!HorseTeam.attached(rig.horse(),cart()) && MilkCart.barrelCount(cart())==0
                        && amount(TAP)==60000 && amount(TARGET)==0,"changed while detached");
                System.out.println(LOG+"rebook tick="+clock);
                rebook(released,oldCancel);
                released=null;
                oldCancel=null;
            } else monitor();
            return;
        }
        if (clock%160==0)
            System.out.println(LOG+"tick="+clock+" stage="+stage+" npc="+lastWorker+" cart="+lastAxle+" "+motion+" "+call(trip,"reason"));
        switch(stage) {
            case 0 -> {
                if (!approach(actor,STATION.north())) return;
                for (int i=4;i<7;i++) barrels.add(chest(STATION).removeItem(i,1));
                require(chest(STATION).isEmpty(),"pickup");
                stage++;
            }
            case 1 -> {
                if (!approach(actor,TAP.north())) return;
                load(actor);
                stage++;
            }
            case 2 -> travel(actor);
            case 3 -> {
                if (!approach(actor,STATION.north())) return;
                require(chest(STATION).isEmpty() && amount(TAP)==0 && amount(TARGET)==30000,"final balance");
                for (int i=0;i<3;i++) chest(STATION).setItem(4+i,barrels.get(i));
                require(chest(STATION).countItem(item("tfc:wood/barrel/oak").getItem())==3,"returned barrels");
                result="PASS barrels=3 milk=30000 cargo=rack inventory=empty damage=blocked obstacle=stopped release=true"
                        +" tick="+clock+" walked="+steps+" axle="+axleSteps+" returned=3";
            }
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) {
            if (close>0 && --close==0) book.close();
            return;
        }
        try {
            if (++clock<90) return;
            if (clock>=(byBook?5400:2400)) throw new AssertionError("timeout "+(byBook?list():motion+" "+call(trip,"reason")));
            if (clock==90) setup(); else move();
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="FAIL ASSERTFAIL tick="+clock+" stage="+stage+" worker="+lastWorker+" cart="+lastAxle+" "+failure;
            failure.printStackTrace();
        }
        if (byBook) level.players().remove(owner);
        System.out.println(LOG+result);
        if (close==0) book.close();
    }
}
