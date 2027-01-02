package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable flat world. Only the book hires and assigns. ResidentRoutines moves the NPC,
 * CheeseJob handles all materials and the live TFC barrel performs the timed transformation. */
@EventBusSubscriber(modid="frontier_devtest")
public final class CheeseWorkerT18 {
    private static final String LOG="FRONTIER CHEESEWORKER18 ",RENNET="firmalife:rennet",CLOTH="firmalife:cheesecloth";
    private static final int MENU=48;
    private static final BlockPos WORK=BASE.offset(12,0,1), BARREL=WORK.east(10);
    private static final BlockPos SALT_BARREL=BARREL.south(4), VAT=WORK.south(12).east(5);
    private static MilkVat vat;
    private static boolean milkMode,picked,drawn,poured,returned,journey;
    private static UUID milkReceipt,milkWorker;
    private static Tag returnedBarrel;
    private static final String SALT="tfc:salt_water",WHEEL="firmalife:gouda_wheel";
    private static boolean wheelMode,wheelReady,released;
    private static final BlockPos CELLAR=BASE.offset(17,0,10), FLOOR=CELLAR.below(), DOOR=CELLAR.north(2);
    private static boolean cellarMode,passedDoor,passage;
    private static boolean serviceMode,refill,manual;
    private static CheeseServiceT18 service;
    private static int placements;
    private static UUID cellarOrder;
    private static CellarF9Probe room;
    private static UUID curdOrder;
    private static BlockEntity saltBarrel;
    private static IFluidHandler saltTank;
    private static long wheelTick=-1;
    private static ItemStack sourceCurds,head;
    private static NetworkBookF16 book;
    private static String result,milkProof,cellarProof;
    private static UUID vacancy,order;
    private static Object clock;
    private static CompoundTag original;
    private static BlockEntity barrel;
    private static IFluidHandler tank;
    private static IItemHandler items;
    private static long sealed=-1,second=-1,date=-1;
    private static boolean edge,curdled,unblocked,lunch;
    private static int firstCurds,done;
    private static Tag curds;
    private static LandBook.Request signedOrder;
    private static Vec3 npc;
    private static double distance;
    private static int steps;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-cheese-worker18-test").requires(src->src.hasPermission(4));
        for (String mode:new String[]{"start","wheel","milk","cellar","service","refill","manual","journey","passage"}) cmd.then(Commands.literal(mode).executes(c->{
            boolean resume=mode.equals("refill");
            if (result!=null || ticks!=0 || resume==SettlementRoster.get(c.getSource().getServer().overworld()).towns().isEmpty()) return 0;
            refill=resume;
            passage=mode.equals("passage");
            journey=mode.equals("journey");
            manual=journey || mode.equals("manual");
            serviceMode=refill || manual || mode.equals("service");
            cellarMode=serviceMode || mode.equals("cellar");
            wheelMode=cellarMode || mode.equals("wheel");
            milkMode=journey || mode.equals("milk");
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(LOG+(passage?"START passage":journey?"START journey":serviceMode?"START "+mode:cellarMode?"START cellar":wheelMode?"START wheel":milkMode?"START milk":"START")),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            if (milkProof!=null) c.getSource().sendSuccess(()->Component.literal(milkProof),false);
            if (cellarProof!=null) c.getSource().sendSuccess(()->Component.literal(cellarProof),false);
            c.getSource().sendSuccess(()->Component.literal(LOG+result+" ticks="+ticks),false);
            return result!=null && result.startsWith("PASS ")?1:0;
        })));
    }

    private static Object read(Object object,String method) throws Exception {
        return object.getClass().getMethod(method).invoke(object);
    }
    private static long now() throws Exception {return (long)read(clock,"getTicks");}
    private static void rate(float rate,boolean online) throws Exception {
        clock.getClass().getMethod("setCalendarTickRate",float.class).invoke(clock,rate);
        clock.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(clock,online);
    }
    private static CompoundTag marker() {
        return marker(barrel);
    }
    private static CompoundTag marker(BlockEntity target) {
        return target.components().getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
    }
    private static void contents(String fluid,int amount,int rennet) {
        contents(fluid,amount,rennet==0?ItemStack.EMPTY:item(RENNET).copyWithCount(rennet));
    }
    private static void contents(String fluid,int amount,ItemStack expected) {
        var liquid=tank.getFluidInTank(0);
        var slot=items.getStackInSlot(2);
        require(level.getBlockEntity(BARREL)==barrel && !barrel.isRemoved() && liquid.getAmount()==amount
                && BuiltInRegistries.FLUID.getKey(liquid.getFluid()).toString().equals(fluid)
                && items.getStackInSlot(0).isEmpty() && items.getStackInSlot(1).isEmpty()
                && ItemStack.matches(slot,expected),
                "barrel "+liquid+" ingredient="+slot);
    }
    private static void supplies(int rennet) {
        stock(rennet,5);
        require(chest(WORK).getItem(2).isEmpty(),"early output");
    }
    private static void stock(int rennet,int cloth) {
        stock(rennet,cloth,ItemStack.EMPTY);
    }
    private static void stock(int rennet,int cloth,ItemStack fourth) {
        var box=chest(WORK);
        require(ItemStack.matches(box.getItem(0),item(RENNET).copyWithCount(rennet))
                && ItemStack.matches(box.getItem(1),item(CLOTH).copyWithCount(cloth)),"unexpected supplies "+box.getItem(0)+" "+box.getItem(1));
        require(ItemStack.matches(box.getItem(3),fourth),"fourth slot "+box.getItem(3));
        if (returnedBarrel!=null) verifyJourney();
        for (int i=returnedBarrel==null?4:5;i<box.getContainerSize();i++)
            require(box.getItem(i).isEmpty(),"unexpected output "+i);
    }
    private static LandBook.Request staff(LandBook.Action action,long signature) {
        return new LandBook.Request(MENU,action,WORK,WORK,WORK,LandBook.NONE,signature,1);
    }
    private static long review(String phase) throws Exception {
        var page=book.page(staff(DAIRY_STAFF,0),true);
        var rows=page.getList("Keepers",Tag.TAG_COMPOUND);
        var row=rows.getCompound(0);
        long nonce=row.getLong("Signature");
        require(page.getString("Role").equals("cheesemaker") && page.getLong("Pos")==WORK.asLong()
                && page.getInt("Wage")==64 && rows.size()==1 && row.getLong("Bed")==HOME.east().asLong()
                && row.getString("Phase").equals(phase) && nonce!=0 && row.getString("Reason").isBlank(),"staff "+page);
        return nonce;
    }

    private static void setup() throws Exception {
        clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        original=(CompoundTag)read(clock,"write");
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        book.post();
        var c=context();
        c.core().setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        for (var p:new BlockPos[]{HOME,HOME.east(),CITY,WORK,BARREL})
            require(level.isEmptyBlock(p) && level.isEmptyBlock(p.above()),"occupied fixture at "+p);
        for (var p:BlockPos.betweenClosed(WORK.north(),BARREL.north()))
            require(level.isEmptyBlock(p) && level.isEmptyBlock(p.above()) && level.getBlockState(p.below()).is(Blocks.STONE),
                    "no access at "+p);
        level.setBlockAndUpdate(CITY,Blocks.CHEST.defaultBlockState());
        for (int i=0;i<3;i++) chest(CITY).setItem(i,item(SPUR).copyWithCount(64));
        SettlementService.bindTreasury(c,CITY);
        bed(HOME);
        level.setBlockAndUpdate(WORK,Blocks.CHEST.defaultBlockState());
        chest(WORK).setItem(0,item(RENNET).copyWithCount(3));
        chest(WORK).setItem(1,item(CLOTH).copyWithCount(5));
        supplies(3);
        level.setBlockAndUpdate(BARREL,BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:wood/barrel/oak"))
                .orElseThrow().defaultBlockState());
        barrel=level.getBlockEntity(BARREL);
        tank=(IFluidHandler)read(barrel,"getInventory");
        items=(IItemHandler)tank;
        if (milkMode) prepareMilk();
        else {
            var milk=BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse("minecraft:milk")).orElseThrow();
            for (int i=0;i<4;i++) require(tank.fill(new FluidStack(milk,1000),IFluidHandler.FluidAction.EXECUTE)==1000,"milk "+i);
            contents("minecraft:milk",4000,0);
        }
        var open=staff(DAIRY_OPEN,review("FREE"));
        book.page(open,true);
        book.page(open,false);
        require(c.town().vacancies().size()==1 && c.town().residents().isEmpty(),"vacancy");
        vacancy=c.town().vacancies().getFirst().id();
        level.players().add(owner);
        System.out.println(LOG+"vacancy="+vacancy+" work="+WORK+" barrel="+BARREL);
    }

    private static void prepareMilk() {
        require(level.isEmptyBlock(VAT) && level.isEmptyBlock(VAT.above()) && tank.getFluidInTank(0).isEmpty(),
                "occupied milk site");
        var block=Frontier.MILK_VAT.get();
        level.setBlockAndUpdate(VAT,block.defaultBlockState());
        block.setPlacedBy(level,VAT,level.getBlockState(VAT),owner,new ItemStack(block));
        level.setBlockAndUpdate(VAT.above(),Frontier.MILK_VAT_SECTION.get().defaultBlockState());
        vat=(MilkVat)level.getBlockEntity(VAT);
        require(vat.capacity()==10000 && vat.owner().equals(OWNER),"vat assembly");
        var original=owner.position();
        var hand=InteractionHand.MAIN_HAND;
        require(owner.getItemInHand(hand).isEmpty(),"occupied hand");
        owner.setPos(Vec3.atBottomCenterOf(VAT.north(2)));
        owner.setItemInHand(hand,item("tfc:wooden_bucket"));
        var hit=new BlockHitResult(Vec3.atCenterOf(VAT),Direction.NORTH,VAT,false);
        for (int i=0;i<10;i++) {
            var held=owner.getItemInHand(hand);
            var input=new FluidStack(BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse("minecraft:milk")).orElseThrow(),1000);
            require(held.getCapability(Capabilities.FluidHandler.ITEM).fill(input,IFluidHandler.FluidAction.EXECUTE)==1000
                    && owner.gameMode.useItemOn(owner,level,held,hand,hit).consumesAction()
                    && owner.getItemInHand(hand).getCapability(Capabilities.FluidHandler.ITEM).getFluidInTank(0).isEmpty(),
                    "milk fixture "+i);
        }
        owner.setItemInHand(hand,ItemStack.EMPTY);
        owner.setPos(original);
        chest(WORK).setItem(4,item("tfc:wood/barrel/oak"));
        untouchedMilk();
    }

    private static void emptyCarrier() {
        var stack=chest(WORK).getItem(4);
        require(stack.getCount()==1 && stack.is(item("tfc:wood/barrel/oak").getItem())
                && stack.getCapability(Capabilities.FluidHandler.ITEM).getFluidInTank(0).isEmpty(),"missing empty barrel "+stack);
    }

    private static void untouchedMilk() {
        require(vat.tank().getFluidInTank(0).getAmount()==10000 && tank.getFluidInTank(0).isEmpty(),"early milk");
        emptyCarrier();
    }

    private static CompoundTag milkList() throws Exception {
        var page=book.page(LandBook.milkList(MENU,CORE,worker),true);
        require(worker.equals(page.getUUID("Worker")) && !page.contains("Signature"),"milk list "+page);
        return page;
    }

    private static boolean endpoint(CompoundTag page,String key,BlockPos pos,int milk) {
        for (var entry:page.getList(key,Tag.TAG_COMPOUND)) {
            var row=(CompoundTag)entry;
            if (row.getLong("Pos")==pos.asLong()) return row.getInt("Capacity")==(pos.equals(VAT)?10000:4000)
                    && row.contains("Milk",Tag.TAG_INT) && row.getInt("Milk")==milk && row.getBoolean("Vat")==pos.equals(VAT);
        }
        return false;
    }

    private static LandBook.Request milkSignature(LandBook.Request request) throws Exception {
        var page=book.page(request,true);
        var approval=LandBook.milkApproval(request,page);
        require(approval!=null,"wrong milk quote "+page);
        return approval;
    }

    private static UUID issueMilk(LandBook.Request request) throws Exception {
        var signed=milkSignature(request);
        var job=book.page(signed,true);
        require(LandBook.milkResult(request,job,true) && job.getString("Phase").equals("PICKUP"),"milk assignment "+job);
        book.page(signed,false);
        return job.getUUID("Order");
    }

    private static void signMilk() throws Exception {
        if (journey) rate(0f,true); // Do not advance the calendar during the added transport leg.
        var page=milkList();
        require(page.getString("Phase").equals("FREE") && !page.contains("Order")
                && endpoint(page,"Sources",VAT,10000) && endpoint(page,"Receivers",BARREL,0),"milk endpoints "+page);
        var request=LandBook.milkQuote(MENU,CORE,worker,VAT,BARREL,4000,false);
        var stale=milkSignature(request);
        var box=chest(WORK);
        var carrier=box.removeItem(4,1);
        book.page(stale,false);
        box.setItem(4,carrier);
        book.page(stale,false);
        untouchedMilk();
        var first=issueMilk(request);
        var cancel=new LandBook.Request(MENU,MILK_CANCEL,CORE,VAT,BARREL,first,0,request.choice());
        var reply=book.page(cancel,true);
        require(first.equals(reply.getUUID("Order")) && reply.getString("Phase").equals("CANCELLED"),"cancel "+reply);
        var released=milkList();
        require(first.equals(released.getUUID("Order")) && released.getString("Phase").equals("CANCELLED")
                && endpoint(released,"Sources",VAT,10000) && endpoint(released,"Receivers",BARREL,0),"released "+released);
        untouchedMilk();
        order=issueMilk(request);
        require(!first.equals(order),"reused cancelled order");
        book.page(cancel,false);
        untouchedMilk();
        restartWalk();
        System.out.println(LOG+"milk signed="+order+" cancelled="+first+" vat="+VAT);
    }

    private static void watchMilk() throws Exception {
        walk();
        var box=chest(WORK);
        require(ItemStack.matches(box.getItem(0),item(RENNET).copyWithCount(3))
                && ItemStack.matches(box.getItem(1),item(CLOTH).copyWithCount(5)),"unexpected cheese supplies");
        for (int i=2;i<box.getContainerSize();i++) if (i!=4) require(box.getItem(i).isEmpty(),"other shelf "+i);
        if (!picked && box.getItem(4).isEmpty()) {
            arrived(WORK);
            picked=true;
            restartWalk();
        }
        require(vat==level.getBlockEntity(VAT) && vat.capacity()==10000 && barrel==level.getBlockEntity(BARREL),
                "endpoint changed");
        var milk=vat.tank().getFluidInTank(0);
        if (!drawn && milk.getAmount()==6000) {
            require(picked && box.getItem(4).isEmpty(),"milk without pickup");
            walked(VAT);
            drawn=true;
        }
        require(milk.getAmount()==(drawn?6000:10000)
                && BuiltInRegistries.FLUID.getKey(milk.getFluid()).toString().equals("minecraft:milk"),"reserve "+milk);
        if (!poured && !tank.getFluidInTank(0).isEmpty()) {
            require(drawn && box.getItem(4).isEmpty(),"pour without draw");
            walked(BARREL);
            poured=true;
        }
        if (poured) contents("minecraft:milk",4000,0);
        if (picked && !returned && !box.getItem(4).isEmpty()) {
            require(poured,"premature return");
            emptyCarrier();
            walked(WORK);
            returned=true;
        }
        if (ticks%10!=0 && !returned) return;
        var page=milkList();
        var phase=page.getString("Phase");
        require(order.equals(page.getUUID("Order")) && !phase.isBlank() && !phase.equals("HELD")
                && !phase.equals("CANCELLED") && !page.getString("Status").isBlank()
                && page.getLong("Source")==VAT.asLong() && page.getLong("Receiver")==BARREL.asLong()
                && page.getInt("Amount")==4000 && !page.getBoolean("Cart"),"milk run "+page);
        if (!phase.equals(last) || ticks%200==0) System.out.println(LOG+"milk "+phase+" "+npc+" "+page.getString("Status"));
        last=phase;
        if (!phase.equals("DONE")) return;
        require(picked && drawn && poured && returned,"premature completion");
        emptyCarrier();
        available(true);
        quote();
        contents("minecraft:milk",4000,0);
        if (journey) {
            milkReceipt=order;
            milkWorker=worker;
            returnedBarrel=chest(WORK).getItem(4).save(level.registryAccess()).copy();
            milkMode=false;
            last="";
            restartWalk();
            sign(); // same worker, same receiving barrel, no second fill
            require(!milkReceipt.equals(order),"milk and curd receipts must differ");
            milkProof=LOG+"CHECKPOINT milk=4000 reserve=6000 stale=blocked cancelled=true empty=true cheese=ready"
                    +" worker="+worker+" milkOrder="+milkReceipt+" curdOrder="+order;
            System.out.println(milkProof);
        } else result="PASS milk=4000 reserve=6000 stale=blocked cancelled=true empty=true cheese=ready";
    }

    private static void verifyJourney() {
        require(milkWorker.equals(worker) && picked && drawn && poured && returned,"different milk carrier");
        emptyCarrier();
        require(returnedBarrel.equals(chest(WORK).getItem(4).save(level.registryAccess())),"carrier changed");
        var reserve=vat.tank().getFluidInTank(0);
        require(level.getBlockEntity(VAT)==vat && vat.capacity()==10000 && reserve.getAmount()==6000
                && BuiltInRegistries.FLUID.getKey(reserve.getFluid()).toString().equals("minecraft:milk"),"milk reserve changed");
        require(barrel==level.getBlockEntity(BARREL) && !barrel.isRemoved(),"changed receiving barrel");
    }

    private static boolean hire() throws Exception {
        var c=context();
        var applicant=c.roster().inhabitant(c.town(),vacancy);
        if (applicant==null || applicant.phase()==SettlementRoster.Phase.PENDING) return false;
        worker=applicant.npc();
        var entity=level.getEntity(worker);
        require(applicant.phase()==SettlementRoster.Phase.INVITED && entity!=null && entity.isAlive(),"applicant "+applicant);
        var signed=staff(DAIRY_HIRE,review("INVITED"));
        book.page(signed,true);
        book.page(signed,false);
        require(c.town().residents().size()==1 && c.town().municipal(worker,vacancy)
                && SettlementService.balance(c)==192,"contract or treasury");
        MunicipalAdvance.issue(c,worker,64);
        npc=entity.position();
        System.out.println(LOG+"hired="+worker+" npc="+npc+" tick="+ticks);
        return true;
    }

    private static CompoundTag list() throws Exception {
        var view=book.page(new LandBook.Request(MENU,CHEESE_LIST,CORE,WORK,WORK,LandBook.NONE,0,0),true);
        require(view.getLong("Work")==WORK.asLong() && worker.equals(view.getUUID("Worker")),"wrong worker "+view);
        return view;
    }
    private static LandBook.Request request(LandBook.Action action,long nonce) {
        return new LandBook.Request(MENU,action,CORE,WORK,BARREL,worker,nonce,0);
    }
    private static LandBook.Request quote() throws Exception {
        var preview=book.page(request(CHEESE_QUOTE,0),true);
        require(preview.getLong("Signature")!=0 && preview.getInt("Count")==2
                && preview.getLong("Receiver")==BARREL.asLong() && !preview.getString("Estimate").isBlank(),
                "estimate "+preview);
        return request(CHEESE_ASSIGN,preview.getLong("Signature"));
    }
    private static void available(boolean ready) throws Exception {
        var page=list();
        var rows=page.getList("Barrels",Tag.TAG_COMPOUND);
        var row=rows.getCompound(0);
        require(!page.hasUUID("Order") && rows.size()==1 && row.getLong("Pos")==BARREL.asLong() && row.getInt("Count")==2
                && row.contains("Reason",Tag.TAG_STRING) && row.getString("Reason").isBlank()==ready,"barrel list "+page);
    }
    private static void sign() throws Exception {
        available(true);
        var box=chest(WORK);
        // Each stack still covers the full recipe after the spare is taken.
        for (int slot:new int[]{0,1}) {
            var stale=quote();
            var spare=box.removeItem(slot,1);
            stock(slot==0?2:3,slot==0?5:4);
            book.page(stale,false);
            box.getItem(slot).grow(spare.getCount());
            spare.setCount(0);
            box.setChanged();
            supplies(3);
            book.page(stale,false);
        }
        var stock=box.removeItem(0,2);
        supplies(1);
        available(false);
        book.page(request(CHEESE_QUOTE,0),false);
        box.getItem(0).grow(stock.getCount());
        stock.setCount(0);
        box.setChanged();
        supplies(3);
        available(true);
        contents("minecraft:milk",4000,0);
        require(!box.getPersistentData().contains("FrontierRennetOrder") && !marker().contains("FrontierRennetOrder"),
                "unsigned stock or barrel reserved");
        signedOrder=quote();
        var receipt=book.page(signedOrder,true);
        order=receipt.getUUID("Order");
        book.page(signedOrder,false);
        require(receipt.getInt("Count")==2 && receipt.getLong("Receiver")==BARREL.asLong()
                && order.equals(marker().getUUID("FrontierRennetOrder")),"wrong receipt "+receipt);
        require(status().equals("PICKUP"),"expected pickup");
        supplies(3);
        contents("minecraft:milk",4000,0);
    }

    private static String status() throws Exception {
        var view=list();
        var box=chest(WORK).getPersistentData();
        String phase=view.getString("Phase");
        require(order.equals(view.getUUID("Order")) && !view.getString("Status").isBlank()
                && order.equals(box.getUUID("FrontierRennetOrder")) && phase.equals(box.getString("FrontierRennetStep"))
                && !phase.equals("HELD"),"disputed batch "+view+" chest="+box);
        if (phase.equals("CURDS") && curds!=null && !unblocked)
            require(view.getString("Status").contains("третью ячейку"),"missing blocked destination "+view);
        if (!phase.equals(last) || ticks%200==0)
            System.out.println(LOG+"tick="+ticks+" worker="+npc+" phase="+phase+" "+view.getString("Status"));
        return phase;
    }
    private static void walk() {
        var actor=level.getEntity(worker);
        require(actor!=null && actor.isAlive() && !actor.isPassenger(),"missing worker");
        var current=actor.position();
        double change=npc.distanceTo(current);
        require(change<2,"worker jumped "+npc+" to "+current);
        if (change>.001) {distance+=change;steps++;}
        npc=current;
    }
    private static void arrived(BlockPos target) {
        require(npc.distanceToSqr(Vec3.atCenterOf(target))<=9,"remote action "+target+" at "+npc);
    }

    private static void restartWalk() {steps=0;distance=0;}
    private static void walked(BlockPos target) {
        arrived(target);
        require(steps>=10 && distance>=5,"no walk "+distance+" steps="+steps);
        System.out.println(LOG+"walked="+distance+" steps="+steps+" arrived="+target);
        restartWalk();
    }
    private static long seal(boolean first) throws Exception {
        walked(BARREL);
        int duration=first?4000:1000;
        var id=first?"curdled_milk":"food/milk_curd";
        var recipe=level.getRecipeManager().byKey(ResourceLocation.parse("firmalife:barrel_sealed/"+id))
                .orElseThrow().value();
        long tick=(long)read(barrel,"getSealedTick");
        var proof=marker().getCompound(first?"FrontierCheese":"FrontierCheeseCurd");
        require(read(barrel,"getRecipe")==recipe && (int)read(recipe,"getDuration")==duration
                && (long)read(barrel,"getRecipeTick")==tick && order.equals(proof.getUUID("Order"))
                && proof.getLong("Sealed")==tick && proof.getInt("Amount")==4000
                && (first || proof.getLong("First")==sealed && tick>sealed+4000 && !proof.getBoolean("Collected")),
                "sealed "+proof);
        if (first) {
            supplies(1);
            contents("minecraft:milk",4000,2);
        } else {
            stock(1,1);
            contents("tfc:curdled_milk",4000,item(CLOTH).copyWithCount(4));
            require(chest(WORK).getItem(2).isEmpty(),"early output");
            // Occupied destination must hold the actual completed curds in the barrel.
            chest(WORK).setItem(2,item("minecraft:stone"));
        }
        rate(1f,true);
        long skip=tick+duration-20-now();
        require(skip>0,"time already passed "+skip);
        clock.getClass().getMethod("skipForwardBy",long.class).invoke(clock,skip);
        require(now()==tick+duration-20,"clock offset");
        edge=false;
        System.out.println(LOG+"order="+order+" sealed="+tick+" skip="+skip+" duration="+duration);
        return tick;
    }

    private static Tag fresh(ItemStack stack) {
        require(stack.is(item("firmalife:food/milk_curd").getItem()) && stack.getCount()==4,"curds "+stack);
        var image=(CompoundTag)KitchenPurchaseT18.image(stack);
        var food=image.getCompound("components").getCompound("tfc:food");
        require(food.contains("creation_date",Tag.TAG_LONG) && food.getLong("creation_date")>=0,"date "+image);
        if (date<0) date=food.getLong("creation_date");
        require(date==food.getLong("creation_date"),"changed date "+food);
        return image;
    }
    private static void age(boolean first) throws Exception {
        long tick=first?sealed:second;
        long elapsed=now()-tick;
        int duration=first?4000:1000;
        require((long)read(barrel,"getSealedTick")==tick && (long)read(barrel,"getRecipeTick")==tick,
                "changed seal or timer");
        if (elapsed<=duration) {
            if (first) contents("minecraft:milk",4000,2);
            else contents("tfc:curdled_milk",4000,item(CLOTH).copyWithCount(4));
            if (elapsed==duration) edge=true;
            return;
        }
        if (elapsed==duration+1 && items.getStackInSlot(2).is(item(first?RENNET:CLOTH).getItem())) return;
        require(edge && elapsed<=duration+2,"timer edge "+elapsed);
        if (first) {
            contents("tfc:curdled_milk",4000,0);
            curdled=true;
            rate(0f,true); // Stay in the first work window until the second seal.
        } else {
            curds=fresh(items.getStackInSlot(2));
            firstCurds=ticks;
        }
        System.out.println(LOG+"recipe="+duration+" elapsed="+elapsed+" day="+level.getDayTime()+" curds="+curds);
    }

    private static void blocked() {
        stock(1,1);
        var stone=chest(WORK).getItem(2);
        var batch=items.getStackInSlot(2);
        contents("firmalife:whey",4000,batch);
        require(curds.equals(fresh(batch)) && ItemStack.matches(stone,item("minecraft:stone"))
                && !marker().getCompound("FrontierCheeseCurd").getBoolean("Collected"),"early pickup");
        // The second skip reaches the lunch break. Observe the blockage in the next work window.
        var activity=ResidentRoutinePolicy.get().phase(level.getDayTime()).activity();
        if (activity==ResidentRoutinePolicy.Activity.FOOD) lunch=true;
        if (ticks-firstCurds<60 || Math.floorMod(level.getDayTime(),24000L)<6560) return;
        require(lunch && activity==ResidentRoutinePolicy.Activity.WORK,"missed meal break");
        require(ItemStack.matches(chest(WORK).removeItem(2,1),item("minecraft:stone")),"blocker changed");
        unblocked=true;
        System.out.println(LOG+"unblocked tick="+ticks+" day="+level.getDayTime()+" date="+date);
    }

    private static void watch() throws Exception {
        walk();
        if (sealed>=0 && !curdled) age(true);
        if (second>=0 && curds==null) age(false);
        // Resolve status after the world tick. No direct calls to the worker or barrel adapters.
        if (level.getGameTime()%20!=0) return;
        String phase=status();
        boolean entered=!phase.equals(last);
        switch (phase) {
            case "PICKUP" -> {
                supplies(3);
                contents("minecraft:milk",4000,0);
            }
            case "SEAL" -> {
                if (entered) {
                    arrived(WORK);
                    restartWalk();
                }
                supplies(1);
                contents("minecraft:milk",4000,0);
            }
            case "WAIT" -> {
                if (entered) {
                    require(last.equals("SEAL"),"missing handover");
                    sealed=seal(true);
                }
            }
            case "FINISH" -> {
                if (entered) {
                    require(curdled && last.equals("WAIT"),"missing first recipe");
                    arrived(BARREL);
                    restartWalk();
                }
                supplies(1);
                contents("tfc:curdled_milk",4000,0);
            }
            case "CLOTH" -> {
                if (entered) walked(WORK);
                stock(1,1);
                contents("tfc:curdled_milk",4000,0);
            }
            case "CURDS" -> {
                if (entered) {
                    require(last.equals("CLOTH"),"missing cloth");
                    second=seal(false);
                }
                if (curds!=null && !unblocked) blocked();
            }
            case "DELIVER" -> {
                if (entered) {
                    arrived(BARREL);
                    restartWalk();
                }
                stock(1,1);
                contents("firmalife:whey",4000,0);
                require(unblocked && chest(WORK).getItem(2).isEmpty()
                        && marker().getCompound("FrontierCheeseCurd").getBoolean("Collected"),"pickup");
            }
            case "DONE" -> {
                if (entered) {
                    require(last.equals("DELIVER"),"missing return");
                    walked(WORK);
                    done=ticks;
                    book.page(signedOrder,false);
                }
                stock(1,1);
                contents("firmalife:whey",4000,0);
                require(curds.equals(fresh(chest(WORK).getItem(2))) && SettlementService.balance(context())==128
                        && SettlementPayroll.get(level).account(worker).paidTotal()==64,"payroll or delivery");
                if (ticks-done>=100) {
                    if (wheelMode) {signWheel();return;}
                    result="PASS worker=1 stale=blocked replay=blocked milk=4000 rennet=2"
                            +" cloth=4 whey=4000 curds=4 dated=true blocked=held spare=1+1 date="+date+" order="+order;
                }
            }
            default -> throw new AssertionError("unexpected step "+phase);
        }
        last=phase;
    }

    private static LandBook.Request wheelRequest(LandBook.Action action,long nonce) {
        return new LandBook.Request(MENU,action,CORE,WORK,SALT_BARREL,worker,nonce,1);
    }
    private static void terms(CompoundTag row,boolean listed) {
        require(row.getInt("Count")==3 && row.getLong(listed?"Pos":"Receiver")==SALT_BARREL.asLong()
                && row.getLong("FirstBarrel")==BARREL.asLong() && row.getInt("SaltWater")==1000
                && row.hasUUID("CurdOrder") && row.getUUID("CurdOrder").equals(curdOrder),"wrong wheel terms "+row);
    }
    private static LandBook.Request wheelQuote() throws Exception {
        var preview=book.page(wheelRequest(CHEESE_QUOTE,0),true);
        terms(preview,false);
        require(preview.getLong("Signature")!=0 && !preview.getString("Estimate").isBlank(),"wheel estimate "+preview);
        return wheelRequest(CHEESE_ASSIGN,preview.getLong("Signature"));
    }
    private static ItemStack saltContents(int amount) {
        var fluid=saltTank.getFluidInTank(0);
        var slots=(IItemHandler)saltTank;
        require(level.getBlockEntity(SALT_BARREL)==saltBarrel && !saltBarrel.isRemoved()
                && fluid.getAmount()==amount && SALT.equals(BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString())
                && slots.getStackInSlot(0).isEmpty() && slots.getStackInSlot(1).isEmpty(),"salt water "+fluid);
        return slots.getStackInSlot(2);
    }
    private static void requireCurds(ItemStack stack,int count) throws Exception {
        require(stack.getCount()==count && ItemStack.isSameItemSameComponents(sourceCurds,stack),"lost batch "+stack);
        var food=Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                .getMethod("get",ItemStack.class).invoke(null,stack.copy());
        require(!(boolean)read(food,"isRotten") && (long)read(food,"getCreationDate")==date,"spoiled or redated "+stack);
    }
    private static void signWheel() throws Exception {
        curdOrder=order;
        sourceCurds=chest(WORK).getItem(2).copy();
        require(curds.equals(fresh(sourceCurds)),"wrong starting curds");
        require(level.isEmptyBlock(SALT_BARREL) && level.isEmptyBlock(SALT_BARREL.above())
                && level.isEmptyBlock(SALT_BARREL.north()) && level.isEmptyBlock(SALT_BARREL.north().above())
                && level.getBlockState(SALT_BARREL.below()).is(Blocks.STONE)
                && level.getBlockState(SALT_BARREL.north().below()).is(Blocks.STONE),"wheel site");
        book.page(wheelRequest(CHEESE_QUOTE,0),false);
        level.setBlockAndUpdate(SALT_BARREL,BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:wood/barrel/oak"))
                .orElseThrow().defaultBlockState());
        saltBarrel=level.getBlockEntity(SALT_BARREL);
        saltTank=(IFluidHandler)read(saltBarrel,"getInventory");
        var water=BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse(SALT)).orElseThrow();
        require(saltTank.fill(new FluidStack(water,1000),IFluidHandler.FluidAction.EXECUTE)==1000,"salt water fill");
        var view=list();
        var rows=view.getList("Barrels",Tag.TAG_COMPOUND);
        int offers=0;
        for (var entry:rows) {
            var row=(CompoundTag)entry;
            if (row.getInt("Count")!=3) continue;
            terms(row,true);
            require(row.contains("Reason",Tag.TAG_STRING) && row.getString("Reason").isBlank(),"unavailable wheel "+row);
            offers++;
        }
        require(offers==1 && "DONE".equals(view.getString("Phase")) && curdOrder.equals(view.getUUID("Order")),
                "expected one new wheel option "+view);
        var wrongMode=wheelQuote();
        book.page(new LandBook.Request(MENU,CHEESE_ASSIGN,CORE,WORK,SALT_BARREL,worker,wrongMode.revision(),0),false);
        book.page(wrongMode,false);
        var wrong=wheelQuote();
        book.page(new LandBook.Request(MENU,CHEESE_ASSIGN,CORE,WORK,BARREL,worker,wrong.revision(),1),false);
        book.page(wrong,false);
        var stale=wheelQuote();
        // Both amounts support this recipe, but a change from the signed 1 000 to 750 must invalidate consent.
        var removed=saltTank.drain(250,IFluidHandler.FluidAction.EXECUTE);
        require(removed.getAmount()==250 && saltContents(750).isEmpty(),"change salt amount");
        book.page(stale,false);
        require(saltTank.fill(removed,IFluidHandler.FluidAction.EXECUTE)==250,"restore salt water");
        book.page(stale,false);
        var blocked=wheelQuote();
        chest(WORK).setItem(3,item("minecraft:stone"));
        book.page(blocked,false);
        book.page(wheelRequest(CHEESE_QUOTE,0),false);
        require(ItemStack.matches(chest(WORK).removeItem(3,1),item("minecraft:stone")),"fourth slot changed");
        book.page(blocked,false);
        signedOrder=wheelQuote();
        stock(1,1);
        requireCurds(chest(WORK).getItem(2),4);
        contents("firmalife:whey",4000,0);
        require(!marker().contains("FrontierGoudaUsed") && !marker(saltBarrel).contains("FrontierWheelOrder")
                && saltContents(1000).isEmpty(),"preview spent curds");
        var accepted=book.page(signedOrder,true);
        terms(accepted,false);
        order=accepted.getUUID("Order");
        book.page(signedOrder,false);
        book.page(wheelRequest(CHEESE_QUOTE,0),false);
        require(!order.equals(curdOrder) && order.equals(marker(saltBarrel).getUUID("FrontierWheelOrder"))
                && status().equals("WHEEL_PICKUP"),"wheel signature "+accepted);
        requireCurds(chest(WORK).getItem(2),4);
        require(saltContents(1000).isEmpty(),"signed remotely");
        last="WHEEL_PICKUP";
        System.out.println(LOG+"wheel="+order+" origin="+curdOrder+" staleSalt=blocked blockedSlot=blocked replay=blocked");
    }
    private static void verifyPair(boolean collected) {
        var source=marker().getCompound("FrontierGoudaUsed");
        var target=marker(saltBarrel).getCompound("FrontierGouda");
        require(source.getUUID("Order").equals(curdOrder) && source.getLong("Created")==date
                && source.getLong("Source")==BARREL.asLong() && source.getLong("Barrel")==SALT_BARREL.asLong()
                && source.getLong("Sealed")==wheelTick && source.getInt("Amount")==1000 && !source.getBoolean("Collected")
                && order.equals(marker(saltBarrel).getUUID("FrontierWheelOrder")),"wheel source "+source);
        source.putBoolean("Collected",collected);
        require(source.equals(target),"unpaired wheel "+target);
    }
    private static void wheelSeal() throws Exception {
        walked(SALT_BARREL);
        var recipe=level.getRecipeManager().byKey(ResourceLocation.parse("firmalife:barrel_sealed/gouda_wheel"))
                .orElseThrow().value();
        wheelTick=(long)read(saltBarrel,"getSealedTick");
        require((long)read(saltBarrel,"getRecipeTick")==wheelTick && (int)read(recipe,"getDuration")==16000
                && read(saltBarrel,"getRecipe")==recipe,"wheel recipe");
        verifyPair(false);
        requireCurds(saltContents(1000),3);
        // Keep the worker away from completed output until we see the actual wheel and the residual water.
        chest(WORK).setItem(3,item("minecraft:stone"));
        edge=false;
        long day=level.getDayTime();
        long skip=(wheelTick+16000-20-now())/64;
        require(skip>0,"wheel timer");
        // ServerCalendar adds delta / rate to player ticks. Keep the same work shift and leave the edge to TFC.
        rate(1f/64f,true);
        clock.getClass().getMethod("skipForwardBy",long.class).invoke(clock,skip);
        rate(1f,true);
        long remaining=wheelTick+16000-now();
        require(remaining>=20 && remaining<84 && level.getDayTime()==day+skip
                && ResidentRoutinePolicy.get().phase(day).equals(ResidentRoutinePolicy.get().phase(level.getDayTime())),
                "wheel clock "+remaining+" day="+level.getDayTime());
        System.out.println(LOG+"wheel sealed="+wheelTick+" remaining="+remaining+" day="+level.getDayTime());
    }
    private static void wheelAge() throws Exception {
        long elapsed=now()-wheelTick;
        require((long)read(saltBarrel,"getSealedTick")==wheelTick && (long)read(saltBarrel,"getRecipeTick")==wheelTick,
                "wheel seal changed");
        if (elapsed<=16000) {
            requireCurds(saltContents(1000),3);
            if (elapsed==16000) edge=true;
            return;
        }
        if (elapsed==16001 && ((IItemHandler)saltTank).getStackInSlot(2).getCount()==3) return;
        var stack=saltContents(250);
        require(edge && elapsed<=16002 && stack.is(item(WHEEL).getItem()) && stack.getCount()==1
                && stack.getComponentsPatch().isEmpty(),"wheel edge "+elapsed+" item="+stack);
        head=stack.copy();
        wheelReady=true;
        rate(0f,true);
        System.out.println(LOG+"gouda edge="+elapsed+" wheel="+head+" saltWater=250");
    }
    private static void watchWheel() throws Exception {
        walk();
        if (wheelTick>=0 && !wheelReady) wheelAge();
        if (level.getGameTime()%20!=0) return;
        var phase=status();
        boolean entered=!phase.equals(last);
        require(ResidentRoutinePolicy.get().phase(level.getDayTime()).activity()==ResidentRoutinePolicy.Activity.WORK,
                "left work shift");
        contents("firmalife:whey",4000,0);
        require(curdOrder.equals(marker().getUUID("FrontierRennetOrder")),"lost source batch");
        requireCurds(chest(WORK).getItem(2),phase.equals("WHEEL_PICKUP")?4:1);
        stock(1,1,phase.equals("DONE")?head:wheelTick>=0 && !released?item("minecraft:stone"):ItemStack.EMPTY);
        switch (phase) {
            case "WHEEL_PICKUP" -> require(!entered && saltContents(1000).isEmpty(),"premature wheel");
            case "WHEEL_SEAL" -> {
                if (entered) {
                    require(last.equals("WHEEL_PICKUP"),"missing wheel pickup");
                    arrived(WORK);
                    restartWalk();
                }
                require(saltContents(1000).isEmpty() && !marker().contains("FrontierGoudaUsed"),"wheel before arrival");
            }
            case "WHEEL_WAIT" -> {
                if (entered) {
                    require(last.equals("WHEEL_SEAL"),"missing wheel handover");
                    wheelSeal();
                }
                verifyPair(false);
                if (wheelReady) {
                    require(ItemStack.matches(saltContents(250),head),"wheel lost in barrel");
                    if (!released) {
                        require(ItemStack.matches(chest(WORK).removeItem(3,1),item("minecraft:stone")),"wheel blocker");
                        released=true;
                    }
                }
            }
            case "WHEEL_DELIVER" -> {
                if (entered) {
                    require(last.equals("WHEEL_WAIT") && released,"missing wheel wait");
                    arrived(SALT_BARREL);
                    restartWalk();
                }
                verifyPair(true);
                require(saltContents(250).isEmpty(),"second wheel");
            }
            case "DONE" -> {
                if (entered) {
                    require(last.equals("WHEEL_DELIVER"),"missing wheel return");
                    walked(WORK);
                    done=ticks;
                    book.page(signedOrder,false);
                    book.page(wheelRequest(CHEESE_QUOTE,0),false);
                }
                verifyPair(true);
                require(saltContents(250).isEmpty() && ItemStack.matches(chest(WORK).getItem(3),head)
                        && SettlementService.balance(context())==128 && SettlementPayroll.get(level).account(worker).paidTotal()==64,
                        "wheel output or pay");
                if (ticks-done>=100) {
                    if (cellarMode) {signCellar();return;}
                    result="PASS wheel=1 stale=blocked replay=blocked curds=3 spare=1 whey=4000"
                            +" saltWater=250 slot=4 walk=true order="+order+" origin="+curdOrder;
                }
            }
            default -> throw new AssertionError("unexpected wheel step "+phase);
        }
        last=phase;
    }

    @SubscribeEvent public static void placed(BlockEvent.EntityPlaceEvent event) {
        if (cellarMode && "RUNNING".equals(result) && level==event.getLevel() && CELLAR.equals(event.getPos())
                && event.getPlacedBlock().is(BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(WHEEL)).orElseThrow()))
            placements++;
    }

    private static void buildCellar() throws Exception {
        room=new CellarF9Probe(level);
        var brick=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("firmalife:sealed_bricks")).orElseThrow().defaultBlockState();
        var door=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("firmalife:sealed_brick_door"))
                .orElseThrow().defaultBlockState().setValue(DoorBlock.FACING,Direction.NORTH).setValue(DoorBlock.OPEN,true);
        for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++) for (int y=-1;y<=3;y++) {
            var p=CELLAR.offset(x,y,z);
            require(y<0?level.getBlockState(p).is(Blocks.STONE):level.isEmptyBlock(p),"blocked cellar "+p);
            if (Math.abs(x)<2 && Math.abs(z)<2 && y>=0 && y<3) continue;
            var state=p.equals(DOOR)?door.setValue(DoorBlock.HALF,DoubleBlockHalf.LOWER)
                    :p.equals(DOOR.above())?door.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER):brick;
            require(level.setBlock(p,state,Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE),"room "+p);
        }
        require(room.detected(CELLAR),"no enclosed room at "+CELLAR);
    }

    private static LandBook.Request cellarRequest(LandBook.Action action,long nonce) {
        boolean list=action==CHEESE_LIST;
        return new LandBook.Request(MENU,action,CORE,WORK,list?WORK:FLOOR,list?LandBook.NONE:worker,nonce,2);
    }

    private static CompoundTag cellarPage(LandBook.Request request) throws Exception {
        var row=book.page(request,true);
        require(row.getBoolean("Cellar") && row.getLong("Work")==WORK.asLong() && worker.equals(row.getUUID("Worker")),
                "cellar worker "+row);
        if (request.action()!=CHEESE_LIST)
            require(row.getLong("Floor")==FLOOR.asLong() && order.equals(row.getUUID("WheelOrder")),"wheel changed "+row);
        return row;
    }

    private static LandBook.Request cellarQuote() throws Exception {
        var row=cellarPage(cellarRequest(CHEESE_QUOTE,0));
        require(!row.getString("Estimate").isBlank() && row.getLong("Signature")!=0,"estimate "+row);
        return cellarRequest(CHEESE_ASSIGN,row.getLong("Signature"));
    }

    private static void signCellar() throws Exception {
        buildCellar();
        var view=cellarPage(cellarRequest(CHEESE_LIST,0));
        require(!view.contains("Order") && view.getString("Reason").isBlank(),"cellar unavailable "+view);
        var wrong=cellarQuote();
        book.page(new LandBook.Request(MENU,CHEESE_ASSIGN,CORE,WORK,FLOOR.east(),worker,wrong.revision(),2),false);
        book.page(wrong,false);
        var stale=cellarQuote();
        var removed=chest(WORK).removeItem(3,1);
        require(ItemStack.matches(removed,head),"missing delivered wheel");
        book.page(stale,false);
        book.page(cellarRequest(CHEESE_QUOTE,0),false);
        var missing=book.page(cellarRequest(CHEESE_LIST,0),true);
        require(!missing.getString("Reason").isBlank() && !missing.contains("Order"),"missing wheel "+missing);
        chest(WORK).setItem(3,removed);
        book.page(stale,false);
        var blocked=cellarQuote();
        require(level.setBlockAndUpdate(CELLAR,Blocks.STONE.defaultBlockState()),"occupy floor");
        book.page(blocked,false);
        book.page(cellarRequest(CHEESE_QUOTE,0),false);
        require(level.removeBlock(CELLAR,false),"free floor");
        book.page(blocked,false);
        signedOrder=cellarQuote();
        var accepted=cellarPage(signedOrder);
        cellarOrder=accepted.getUUID("Order");
        require(!cellarOrder.equals(order) && !cellarOrder.equals(curdOrder) && !LandBook.NONE.equals(cellarOrder)
                && "PICKUP".equals(accepted.getString("Phase")) && !accepted.getString("Status").isBlank(),"receipt "+accepted);
        book.page(signedOrder,false);
        book.page(cellarRequest(CHEESE_QUOTE,0),false);
        stock(1,1,head);
        require(level.isEmptyBlock(CELLAR) && placements==0,"remote placement");
        last="PICKUP";
        System.out.println(LOG+"cellar="+cellarOrder+" wheel="+order+" floor="+FLOOR+" stale=blocked");
    }

    private static String lastRoute="";
    private static int routeLines;
    // Observe the actual path without asking the navigation to create, replace or retry it.
    private static void logRoute() {
        if (routeLines>=(service==null?18:36) || !(level.getEntity(worker) instanceof net.minecraft.world.entity.Mob mob)
                || !(mob.getNavigation() instanceof net.minecraft.world.entity.ai.navigation.GroundPathNavigation nav)) return;
        var seen=ResidentRoutineData.get(level).observation(worker);
        if (seen==null) return;
        var path=nav.getPath();
        boolean crosses=false;
        if (path!=null) for (int i=0;i<path.getNodeCount();i++)
            if (DOOR.equals(path.getNodePos(i))) { crosses=true; break; }
        var state=seen.state()+" request="+seen.retry().requests()+" dest="
                +(seen.target()==null?"none":BlockPos.of(seen.target()).toShortString())
                +" pass="+nav.canPassDoors()+" open="+nav.canOpenDoors()
                +" reachable="+(path==null?"none":path.canReach())+" crosses="+crosses
                +" insideDoor="+mob.blockPosition().equals(DOOR)
                +" coversWheel="+mob.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(CELLAR));
        if (lastRoute.equals(state)) return;
        lastRoute=state;
        routeLines++;
        System.out.println(LOG+"route tick="+ticks+" worker="+mob.blockPosition().toShortString()+" "+state
                +" path="+(path==null?"none":path.getNextNodeIndex()+"/"+path.getNodeCount()+" to="+path.getTarget().toShortString()));
    }

    private static void watchCellar() throws Exception {
        walk();
        if (BlockPos.containing(npc).equals(DOOR)) passedDoor=true;
        require(level.getBlockState(DOOR).getValue(DoorBlock.OPEN)
                && level.getBlockState(DOOR.above()).getValue(DoorBlock.OPEN),"door closed");
        if (level.getGameTime()%20!=0) return;
        var view=cellarPage(cellarRequest(CHEESE_LIST,0));
        var phase=view.getString("Phase");
        boolean entered=!phase.equals(last);
        require(cellarOrder.equals(view.getUUID("Order")) && view.getLong("Floor")==FLOOR.asLong()
                && !view.getString("Status").isBlank(),"lost cellar order "+view);
        if (entered || ticks%200<20) System.out.println(LOG+"tick="+ticks+" worker="+npc+" phase="+phase+" "+view.getString("Status"));
        requireCurds(chest(WORK).getItem(2),1);
        contents("firmalife:whey",4000,0);
        verifyPair(true);
        require(saltContents(250).isEmpty(),"wheel issued in barrel again");
        stock(1,1,phase.equals("PICKUP")?head:ItemStack.EMPTY);
        switch (phase) {
            case "PICKUP" -> require(!entered && level.isEmptyBlock(CELLAR) && placements==0,"pickup");
            case "PLACE" -> {
                if (entered) {
                    require(last.equals("PICKUP"),"missing pickup");
                    arrived(WORK);
                    restartWalk();
                    book.page(signedOrder,false);
                    book.page(cellarRequest(CHEESE_QUOTE,0),false);
                }
                require(level.isEmptyBlock(CELLAR) && placements==0,"wheel before arrival");
            }
            case "RIPEN" -> {
                if (entered) {
                    require(last.equals("PLACE") && passedDoor,"no trip through doorway");
                    walked(CELLAR);
                    done=ticks;
                    book.page(signedOrder,false);
                    book.page(cellarRequest(CHEESE_QUOTE,0),false);
                    book.page(wheelRequest(CHEESE_QUOTE,0),false);
                }
                var state=level.getBlockState(CELLAR);
                var props=state.getBlock().getStateDefinition();
                var be=level.getBlockEntity(CELLAR);
                require(placements==1 && be!=null && cellarOrder.equals(marker(be).getUUID("FrontierCellarOrder"))
                        && WHEEL.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString())
                        && Integer.valueOf(4).equals(state.getValue(props.getProperty("count")))
                        && "fresh".equalsIgnoreCase(state.getValue(props.getProperty("age")).toString())
                        && Boolean.FALSE.equals(state.getValue(props.getProperty("rack"))),"placed wheel "+state);
                if (ticks-done>=100 && Boolean.TRUE.equals(state.getValue(props.getProperty("aging")))) {
                    require(room.tracked(CELLAR) && SettlementService.balance(context())==128
                            && SettlementPayroll.get(level).account(worker).paidTotal()==64,"room or wages");
                    if (serviceMode) {
                        cellarProof=LOG+"CHECKPOINT cellar=RIPEN count=4 aging=true door=open stale=blocked"
                                +" replay=blocked once=true walk=true wheel="+order+" cellar="+cellarOrder;
                        System.out.println(cellarProof);
                        service=new CheeseServiceT18(book,MENU,WORK,CELLAR,clock);
                        service.begin(cellarOrder);
                        return;
                    }
                    result="PASS cellar=RIPEN count=4 aging=true door=open stale=blocked replay=blocked once=true walk=true"
                            +" wheel="+order+" cellar="+cellarOrder;
                }
            }
            default -> throw new AssertionError("cellar "+view);
        }
        last=phase;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(result)) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) {
                book=new NetworkBookF16(level,WORK);
                book.force();
            }
            if (ticks<90) return;
            if (ticks==90 && refill) {
                clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
                original=(CompoundTag)read(clock,"write");
                owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
                near(FARM);
                owner.containerMenu=new FactoriaCoreMenu(MENU,owner.getInventory(),CORE);
                level.players().add(owner);
                rate(0f,true);
                service=new CheeseServiceT18(book,MENU,WORK,CELLAR,clock);
                service.restore();
                npc=level.getEntity(worker).position();
            } else if (ticks==90) setup();
            if (ticks>=(journey?9400:refill?2000:manual?6400:serviceMode?7800:cellarMode?5400:wheelMode?4000:3000)) throw new AssertionError("timeout "+last+" worker="+npc+" "+ResidentRoutines.status(context()));
            if (cellarMode && (service!=null || cellarOrder!=null)) logRoute();
            if (service!=null) {
                walk();
                result=service.step(npc,manual);
                if (journey && result.startsWith("PASS ")) {
                    verifyJourney();
                    contents("firmalife:whey",4000,0);
                    // Freshness was verified at placement. The 696000-tick aging step may spoil the spare.
                    var spare=chest(WORK).getItem(2);
                    require(spare.getCount()==1 && spare.is(sourceCurds.getItem()),"missing spare curd");
                    require(milkReceipt!=null && curdOrder!=null && cellarOrder!=null && passedDoor && placements==1,
                            "broken chain of receipts");
                    require(java.util.Set.of(milkReceipt,curdOrder,order,cellarOrder).size()==4,"duplicate receipt");
                    result+=" journey=linked milk=4000 reserve=6000 whey=4000 curds=1 carrier=returned worker="+worker
                            +" milkOrder="+milkReceipt+" curdOrder="+curdOrder+" wheel="+order+" cellar="+cellarOrder;
                }
            } else if (passage) {
                if (ticks==90) {
                    buildCellar();
                    SettlementService.invite(context(),vacancy);
                    require(hire(),"no cheesemaker");
                }
                if (ticks>850) throw new AssertionError("no level approach to test gates");
                if (!CellarGateT18.probe(DOOR)) return;
                supplies(3);
                contents("minecraft:milk",4000,0);
                result="PASS passage closed=blocked market=blocked unloaded=blocked open=planned flags=restored";
            } else if (order==null) {
                if (ticks%10!=0 || !hire()) return;
                if (milkMode) signMilk();
                else sign();
            } else if (milkMode) watchMilk();
            else if (cellarOrder!=null) watchCellar();
            else if (curdOrder!=null) watchWheel();
            else watch();
            if ("RUNNING".equals(result)) return;
        } catch (Throwable problem) {
            problem.printStackTrace();
            result="ASSERTFAIL tick="+ticks+" "+problem;
        }
        if (original!=null) try {
            rate(original.getFloat("calendarTickRate"),original.getBoolean("arePlayersLoggedOn"));
        } catch (Exception problem) {
            result="ASSERTFAIL restore clock "+problem;
        }
        if (owner!=null) level.players().remove(owner);
        if (book!=null) book.close();
        System.out.println(LOG+result+" ticks="+ticks);
    }
}
