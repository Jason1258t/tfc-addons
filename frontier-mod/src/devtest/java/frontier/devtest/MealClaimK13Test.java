package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.devtest.SupplyTest.*;

/** Each branch requires its own untouched K8 WAITING world. Only the TFC age clock and the till float are varied. */
@EventBusSubscriber(modid="frontier_devtest")
public final class MealClaimK13Test {
    private static final UUID MEAL=new UUID(13,80);
    private static final String SOUP="tfc:food/vegetables_soup", BOWL="tfc:ceramic/bowl";
    private static String mode, result="IDLE",info="";
    private static UUID receipt,cook,town;
    private static int clock,paid,aged,using,finished,returned,due,restocked,refunded;
    private static long dayTime,calendarTicks,created,expiry;
    private static Object calendar;
    private static Path folder;
    private static String signature;
    private static ItemStack coins=ItemStack.EMPTY;
    private static Vec3 last;
    private static double distance;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-k13-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"paid","eating"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            if (SettlementRoster.get(level).towns().isEmpty()) return 0;
            mode=action;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K13 "+mode),true);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K13 "+result+" mode="+mode+" "+info),true);
            return 1;
        })));
    }

    @SubscribeEvent public static void consumed(LivingEntityUseItemEvent.Finish e) {
        if (result.equals("RUNNING") && e.getEntity().level()==level && e.getEntity().getUUID().equals(worker)
                && e.getItem().is(item(SOUP).getItem())) finished++;
    }

    private static void trace(String message) {
        info="tick="+clock+" "+message;
        System.out.println("FRONTIER K13 "+result+" mode="+mode+" "+info);
    }

    private static int stock(String name) { return chest(TARGET).countItem(item(name).getItem()); }

    private static ItemStack soup() {
        require(stock(SOUP)==1 && stock(BOWL)==0,"expected one filled bowl");
        var store=chest(TARGET);
        for (int i=0;i<store.getContainerSize();i++) if (store.getItem(i).is(item(SOUP).getItem())) return store.getItem(i);
        throw new AssertionError("missing soup");
    }

    private static long ticks(String method) throws Exception {
        return (long)calendar.getClass().getMethod(method).invoke(calendar);
    }

    private static void load() throws Exception {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(TARGET);
        level.players().add(owner);
        var t=context().town();
        town=t.id();
        for (var r:t.residents()) if (t.vacancy(r.vacancy()).work()==BASE.offset(12,0,6).asLong()) worker=r.npc();
        cook=KitchenJob.status(owner,MEAL).cook();
        var v=MunicipalLunch.status(owner,worker,MEAL);
        receipt=v.receipt();
        require(v.phase().equals("WAITING") && v.wallet().balance()==6 && Supper.status(owner,MEAL).first().equals(receipt)
                && MEAL.equals(ResidentDining.latest(owner,worker)) && Supper.remainder(owner,MEAL).equals("FRESH")
                && DiningRoom.revision(level)==0 && stock(SPUR)==0 && Restaurant.menu(owner,MEAL).available()==1,
                "need original K8 WAITING "+v);
        folder=level.getServer().getWorldPath(LevelResource.ROOT).resolve("data/frontier_restaurant");
        require(Files.notExists(folder.resolve(receipt+".due")) && Files.notExists(folder.resolve(receipt+".debit")),
                "stale restaurant decision");
        calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        var food=Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                .getMethod("get",ItemStack.class).invoke(null,soup().copy());
        var type=Class.forName("net.dries007.tfc.common.component.food.IFood");
        created=(long)type.getMethod("getCreationDate").invoke(food);
        expiry=(long)type.getMethod("getRottenDate").invoke(food);
        last=level.getEntity(worker).position();
        long day=Math.floorDiv(level.getDayTime(),24000L);
        StandCalendar.set(level,5500);
        dayTime=level.getDayTime();
        calendarTicks=ticks("getCalendarTicks");
        require(Math.floorDiv(dayTime,24000L)==day && MunicipalLunch.status(owner,worker,MEAL).phase().equals("WALKING"),
                "unexpected day or meal window");
        trace("worker="+worker+" receipt="+receipt+" dayTime="+dayTime+" created="+created+" expiry="+expiry);
    }

    private static void age() throws Exception {
        long now=ticks("getTicks");
        require(created>=0 && expiry>now && expiry-now<100000000L,"bad TFC deadline");
        // ServerCalendar.skipForwardBy would move the payroll day too. Change only the age clock.
        var field=Class.forName("net.dries007.tfc.util.calendar.Calendar").getDeclaredField("playerTicks");
        field.setAccessible(true);
        field.setLong(calendar,expiry+256);
        require(ticks("getTicks")==expiry+256 && ticks("getCalendarTicks")==calendarTicks
                && level.getDayTime()==dayTime,"age fixture changed calendar day");
        aged=clock;
        trace("paid="+paid+" ageAt="+aged+" using="+using+" before="+now+" after="+ticks("getTicks"));
    }

    private static void withdraw() {
        var store=chest(TARGET);
        require(stock(SPUR)==6 && coins.isEmpty(),"expected exact sale proceeds");
        for (int i=0;i<store.getContainerSize();i++) if (store.getItem(i).is(item(SPUR).getItem())) {
            coins=store.removeItemNoUpdate(i);
            store.setChanged();
            require(coins.getCount()==6 && coins.getComponentsPatch().isEmpty() && stock(SPUR)==0,"not six plain spurs");
            return;
        }
        throw new AssertionError("payment not found");
    }

    private static void restore() {
        var store=chest(TARGET);
        require(coins.getCount()==6 && stock(SPUR)==0,"missing held coins");
        for (int i=0;i<store.getContainerSize();i++) if (store.getItem(i).isEmpty()) {
            store.setItem(i,coins);
            coins=ItemStack.EMPTY;
            store.setChanged();
            require(stock(SPUR)==6,"failed to restore sale money");
            restocked=clock;
            trace("sameCoins=6 debtTicks="+(clock-due));
            return;
        }
        throw new AssertionError("no room for cash");
    }

    private static void verifyReturn(boolean settled) throws Exception {
        var dish=soup();
        var custom=dish.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        var bowlType=BuiltInRegistries.DATA_COMPONENT_TYPE.getOptional(ResourceLocation.parse("tfc:bowl")).orElseThrow();
        var component=dish.get(bowlType);
        var bowl=(ItemStack)component.getClass().getMethod("stack").invoke(component);
        require(bowl.is(item(BOWL).getItem()) && bowl.getCount()==1 && custom.getUUID("FrontierMeal").equals(receipt)
                && (boolean)Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                        .getMethod("isRotten",ItemStack.class).invoke(null,dish),"missing returned TFC serving");
        var stamp=chest(TARGET).getPersistentData();
        require(stamp.getUUID("FrontierSpoiled_"+receipt).equals(MEAL)
                && (settled ? stamp.getUUID("FrontierLastMealRefund").equals(receipt) : !stamp.contains("FrontierLastMealRefund")),
                "incorrect till proof");
        signature=town+" "+worker+" false "+MEAL+" "+receipt+" "+stamp.getUUID("FrontierMealTill")+" "+TARGET.asLong()+" 6";
        var menu=Restaurant.menu(owner,MEAL);
        require(menu.sold()==1 && menu.returned()==1 && menu.available()==0 && Supper.remainder(owner,MEAL).equals("ROTTEN")
                && !MunicipalLunch.pending(level,worker),"tray or remainder "+menu);
        var payroll=SettlementPayroll.get(level).save(new CompoundTag(),level.registryAccess());
        var rows=payroll.getList("Wallets",Tag.TAG_COMPOUND);
        require(rows.size()==1 && rows.getCompound(0).getUUID("Npc").equals(worker),"wrong wallet");
        var book=rows.getCompound(0).getCompound("Lunches");
        var receipts=book.getList("Receipts",Tag.TAG_COMPOUND);
        var bill=receipts.getCompound(0);
        require(book.getString("Phase").equals("DONE") && !book.contains("Dish") && receipts.size()==1
                && bill.getUUID("Receipt").equals(receipt) && bill.getUUID("Meal").equals(MEAL)
                && bill.getUUID("SpoiledAt").equals(stamp.getUUID("FrontierMealTill")) && bill.getBoolean("Refunded")==settled
                && !bill.contains("ReplacementFor"),"bad claim record "+bill);
    }

    private static void run() throws Exception {
        if (clock<90) return;
        if (clock==90) { load(); return; }
        var mob=(Mob)level.getEntity(worker);
        var v=MunicipalLunch.status(owner,worker,MEAL);
        var funds=v.wallet();
        String phase=v.phase();
        require(receipt.equals(v.receipt()) && finished==0 && !phase.equals("EATEN") && !phase.equals("DONE")
                && level.getDayTime()==dayTime && funds.wages()==6 && funds.owed()==0 && funds.surveys()==0
                && funds.surveySpent()==0 && SettlementPayroll.get(level).paidTotal(CORE.asLong())==6
                && owner.getInventory().countItem(item(SPUR).getItem())==0 && stock(BOWL)==0,"consumed or wrong pay "+v);
        if (clock%100==0) trace("phase="+phase+" wallet="+funds.balance()+" till="+stock(SPUR)+" hand="+mob.getMainHandItem()
                +" due="+due+" restocked="+restocked+" refunded="+refunded);
        if (paid==0) {
            distance+=last.distanceTo(mob.position());
            last=mob.position();
            if (phase.equals("WALKING")) {
                require(funds.balance()==6 && stock(SPUR)==0 && stock(SOUP)==1,"paid before arrival");
                return;
            }
            require(phase.equals("PAID") && distance>.2 && funds.balance()==0 && funds.wageSpent()==6
                    && stock(SOUP)==0 && Restaurant.menu(owner,MEAL).returned()==0,"no genuine payment "+v);
            paid=clock;
            withdraw();
        }
        if (mob.isUsingItem() && mob.getUseItem().is(item(SOUP).getItem())) using++;
        if (aged==0) {
            if (mode.equals("paid")) require(phase.equals("PAID") && using==0 && mob.getMainHandItem().isEmpty(),"late PAID");
            else if (!phase.equals("EATING") || using==0) return;
            age();
            return;
        }
        require(funds.wageSpent()==6 && funds.refunds()<=6,"sale changed "+v);
        if (!phase.equals("SPOILED")) {
            require(returned==0 && funds.balance()==0 && stock(SPUR)==0 && stock(SOUP)==0,"unexpected transfer "+v);
            return;
        }
        require(!mob.isUsingItem() && mob.getMainHandItem().isEmpty() && stock(SOUP)==1,"return not physical");
        if (returned==0) {
            verifyReturn(false);
            returned=clock;
            try {
                SettlementService.dismiss(context(),worker);
                throw new AssertionError("dismissal with debt");
            } catch (IllegalArgumentException|IllegalStateException expected) {
                require(expected.getMessage().contains("увольнения"),"unexpected dismissal error "+expected);
            }
            trace("SPOILED returned="+returned+" till=0 debt=6");
        }
        var obligation=folder.resolve(receipt+".due");
        var debit=folder.resolve(receipt+".debit");
        if (due==0 && Files.exists(obligation)) {
            require(Files.readString(obligation).equals(signature),"wrong debt signature");
            due=clock;
        }
        if (restocked==0) {
            require(Files.notExists(debit) && stock(SPUR)==0 && coins.getCount()==6 && funds.balance()==0
                    && funds.refunds()==0 && SettlementService.balance(context())==122,"premature credit "+v);
            if (due>0 && clock-due>140) {
                require(Files.readString(obligation).equals(signature),"debt disappeared");
                verifyReturn(false);
                restore();
            }
            return;
        }
        if (funds.refunds()==0) {
            require(refunded==0 && stock(SPUR)==6 && funds.balance()==0,"inconsistent debit");
            return;
        }
        require(funds.refunds()==6 && funds.balance()==6 && stock(SPUR)==0 && coins.isEmpty()
                && SettlementService.balance(context())==122,"duplicate or wrong compensation "+v);
        if (refunded==0) {
            verifyReturn(true);
            require(Files.readString(debit).equals(signature),"wrong debit signature");
            refunded=clock;
        }
        if (clock-refunded<=140) return;
        verifyReturn(true);
        require((using>0)==mode.equals("eating") && ticks("getCalendarTicks")==calendarTicks
                && Files.readString(debit).equals(signature) && Files.readString(obligation).equals(signature)
                && DiningRoom.revision(level)==0 && MEAL.equals(ResidentDining.latest(owner,worker)),"unstable resolution");
        result="PASS";
        trace("worker="+worker+" cook="+cook+" receipt="+receipt+" phase=SPOILED walk="+distance
                +" paidAt="+paid+" ageAt="+aged+" expiry="+expiry+" using="+using+" consumed=0 returnedAt="+returned
                +" debtTicks="+(restocked-due)+" stableTicks="+(clock-refunded)
                +" sales=1 refunds=6 wallet=6 treasury=122 till=0 rotten=1 emptyBowls=0 dayTime="+dayTime);
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            require(clock<800,"timeout "+info);
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL";
            trace(failure.toString());
            failure.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
