package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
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
    private static final BlockPos SALT_BARREL=BARREL.south(4);
    private static final String SALT="tfc:salt_water",WHEEL="firmalife:gouda_wheel";
    private static boolean wheelMode,wheelReady,released;
    private static UUID curdOrder;
    private static BlockEntity saltBarrel;
    private static IFluidHandler saltTank;
    private static long wheelTick=-1;
    private static ItemStack sourceCurds,head;
    private static NetworkBookF16 book;
    private static String result;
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
        for (String mode:new String[]{"start","wheel"}) cmd.then(Commands.literal(mode).executes(c->{
            if (result!=null || ticks!=0 || !SettlementRoster.get(c.getSource().getServer().overworld()).towns().isEmpty()) return 0;
            wheelMode=mode.equals("wheel");
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(LOG+(wheelMode?"START wheel":"START")),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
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
        for (int i=4;i<box.getContainerSize();i++) require(box.getItem(i).isEmpty(),"unexpected output "+i);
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
        var milk=BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse("minecraft:milk")).orElseThrow();
        for (int i=0;i<4;i++) require(tank.fill(new FluidStack(milk,1000),IFluidHandler.FluidAction.EXECUTE)==1000,"milk "+i);
        contents("minecraft:milk",4000,0);
        var open=staff(DAIRY_OPEN,review("FREE"));
        book.page(open,true);
        book.page(open,false);
        require(c.town().vacancies().size()==1 && c.town().residents().isEmpty(),"vacancy");
        vacancy=c.town().vacancies().getFirst().id();
        level.players().add(owner);
        System.out.println(LOG+"vacancy="+vacancy+" work="+WORK+" barrel="+BARREL);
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
                if (ticks-done>=100) result="PASS wheel=1 stale=blocked replay=blocked curds=3 spare=1 whey=4000"
                        +" saltWater=250 slot=4 walk=true order="+order+" origin="+curdOrder;
            }
            default -> throw new AssertionError("unexpected wheel step "+phase);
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
            if (ticks==90) setup();
            if (ticks>=(wheelMode?4000:3000)) throw new AssertionError("timeout "+last+" worker="+npc+" "+ResidentRoutines.status(context()));
            if (order==null) {
                if (ticks%10!=0 || !hire()) return;
                sign();
            } else if (curdOrder!=null) watchWheel();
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
