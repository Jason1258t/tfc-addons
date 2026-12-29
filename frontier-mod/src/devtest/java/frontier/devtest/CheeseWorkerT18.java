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
        cmd.then(Commands.literal("start").executes(c->{
            if (result!=null || ticks!=0 || !SettlementRoster.get(c.getSource().getServer().overworld()).towns().isEmpty()) return 0;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(LOG+"START"),false);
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
        return barrel.components().getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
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
        var box=chest(WORK);
        require(ItemStack.matches(box.getItem(0),item(RENNET).copyWithCount(rennet))
                && ItemStack.matches(box.getItem(1),item(CLOTH).copyWithCount(cloth)),"unexpected supplies "+box.getItem(0)+" "+box.getItem(1));
        for (int i=3;i<box.getContainerSize();i++) require(box.getItem(i).isEmpty(),"unexpected output "+i);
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
                if (ticks-done>=100) result="PASS worker=1 stale=blocked replay=blocked milk=4000 rennet=2"
                        +" cloth=4 whey=4000 curds=4 dated=true blocked=held spare=1+1 date="+date+" order="+order;
            }
            default -> throw new AssertionError("unexpected step "+phase);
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
            if (ticks>=3000) throw new AssertionError("timeout "+last+" worker="+npc+" "+ResidentRoutines.status(context()));
            if (order==null) {
                if (ticks%10!=0 || !hire()) return;
                sign();
            } else watch();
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
