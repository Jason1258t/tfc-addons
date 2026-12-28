package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.SupplyTest.*;

/** The second process starts with no water, log or ingredients. Only the real pot can serve it. */
@EventBusSubscriber(modid="frontier_devtest")
public final class SingleK7Test {
    private static final UUID FIRST=new UUID(13,71),NEXT=new UUID(13,72),CANCEL=new UUID(13,73);
    private static final BlockPos POT=TARGET.north(4);
    private static final String BOWL="tfc:ceramic/bowl",SOUP="tfc:food/vegetables_soup";
    private static String mode,result="NOT_STARTED";
    private static UUID cook;
    private static int clock;
    private static long created;
    private static boolean boiled,secondTray;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-k7-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"start","resume","expired","late"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            if (SettlementRoster.get(level).towns().isEmpty()!= (action.equals("start") || action.equals("late"))) return 0;
            mode=action;
            result="RUNNING";
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K7 "+result+" ticks="+clock),true);
            return 1;
        })));
    }

    private static void denied(Runnable callback) {
        try {callback.run();} catch (IllegalStateException|IllegalArgumentException expected) {return;}
        throw new AssertionError("unexpected transaction");
    }

    private static ItemStack output() throws Exception {
        var pot=level.getBlockEntity(POT);
        var meal=pot.getClass().getMethod("getOutput").invoke(pot);
        return meal==null?ItemStack.EMPTY:(ItemStack)meal.getClass().getMethod("stack").invoke(meal);
    }

    private static long date(ItemStack meal) {
        var image=(CompoundTag)meal.save(level.registryAccess());
        var food=image.getCompound("components").getCompound("tfc:food");
        require(food.contains("creation_date") && food.getLong("creation_date")>=0,"missing date "+food);
        return food.getLong("creation_date");
    }

    private static int stock(String id) {return chest(TARGET).countItem(item(id).getItem());}
    private static Object calendar() throws Exception {
        return Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
    }
    private static Supper.View order(UUID id) {return Supper.single(owner,CORE,id,cook,TARGET,6);}

    private static void offer() throws Exception {
        var actions=SupperK6Test.menuActions();
        require(actions.stream().filter(s->s.startsWith("/frontier-supper single ") && s.endsWith(" 6")).count()==1
                && actions.stream().noneMatch(s->s.startsWith("/frontier-supper order ")),"single menu "+actions);
    }

    private static void collect(UUID id,int coins) throws Exception {
        var v=Supper.status(owner,id);
        require(v.second()==null && v.prepared()==1 && v.sold()==0 && stock(SOUP)==1 && stock(BOWL)==0,
                "one serving "+v);
        var actions=SupperK6Test.menuActions();
        require(actions.contains("/frontier-supper collect "+id+" 1 6") &&
                actions.stream().noneMatch(s->s.startsWith("/frontier-supper collect "+id+" 2")),"wrong ticket "+actions);
        denied(()->Supper.collect(owner,id,2,6));
        denied(()->Supper.collect(owner,id,1,6));
        owner.getInventory().setItem(3,item(SPUR).copyWithCount(6));
        require("OK".equals(Supper.collect(owner,id,1,6)) && "REPLAY".equals(Supper.collect(owner,id,1,6))
                && stock(SPUR)==coins && stock(SOUP)==0 && owner.getInventory().countItem(item(SPUR).getItem())==0,
                "price or replay");
        var dish=owner.getInventory().items.stream().filter(s->s.is(item(SOUP).getItem())).findFirst().orElseThrow();
        require(date(dish)==created && owner.getInventory().countItem(item(SOUP).getItem())==1,"dish age or quantity");
    }

    private static void expire() throws Exception {
        var food=Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                .getMethod("get",ItemStack.class).invoke(null,output());
        long end=(long)Class.forName("net.dries007.tfc.common.component.food.IFood").getMethod("getRottenDate").invoke(food);
        var time=calendar();
        long now=(long)time.getClass().getMethod("getTicks").invoke(time);
        require(end>now && end-now<100000000,"unbounded expiry");
        time.getClass().getMethod("setCalendarTickRate",float.class).invoke(time,1f);
        time.getClass().getMethod("skipForwardBy",long.class).invoke(time,end-now+256L);
        near(POT);
        require(Supper.remainder(owner,FIRST).equals("ROTTEN"),"rotten pot still offered");
        denied(()->order(NEXT));
        require(!Supper.canDiscardRemainder(owner,FIRST),"no bowl for waste");
        chest(TARGET).setItem(19,item(BOWL));
        require(SupperK6Test.menuActions().contains("/frontier-supper discard-pot "+FIRST+" confirm"),"missing discard");
        require("OK".equals(Supper.discardRemainder(owner,FIRST)) &&
                "REPLAY".equals(Supper.discardRemainder(owner,FIRST)),"write-off replay");
        require(output().isEmpty() && stock(SPUR)==6 && stock(SOUP)==1 && stock(BOWL)==0
                && Supper.status(owner,FIRST).sold()==1,"physical spoiled soup");
        result="EXPIRED sales=1 till=6 pot=0 waste=1 replay=stable";
    }

    private static void run() throws Exception {
        if (clock<90) return;
        boolean late=mode.equals("late");
        boolean first=mode.equals("start") || late && !secondTray;
        if (clock==90) {
            var profile=new GameProfile(OWNER,"FrontierBoss");
            owner=late?new RestaurantK2.Diner(level,profile):FakePlayerFactory.get(level,profile);
            level.players().add(owner);
            if (first) {
                StandCalendar.set(level,1200);
                cook=SupperK6Test.kitchen();
                return;
            }
            near(TARGET);
            cook=KitchenJob.status(owner,FIRST).cook();
            require(stock(SPUR)==6 && stock(SOUP)==0 && stock(BOWL)==0 && output().getCount()==1
                    && Supper.remainder(owner,FIRST).equals("FRESH"),"pot lost after restart");
            created=date(output());
            if (mode.equals("expired")) {expire();return;}
            denied(()->order(NEXT));
            chest(TARGET).setItem(19,item(BOWL));
            offer();
            denied(()->Supper.order(owner,CORE,NEXT,cook,TARGET,12));
            require(order(CANCEL).phase().equals("PICKUP"),"cancel setup");
            Supper.cancel(owner,CANCEL);
            require(Supper.remainder(owner,FIRST).equals("FRESH") && stock(BOWL)==1,"cancel changed pot");
            offer();
            require(order(NEXT).phase().equals("PICKUP") && FIRST.equals(Supper.source(owner,NEXT)),"no pot claim");
            return;
        }
        if (first && clock<155) return;
        if (first && clock==155) {
            offer();
            var time=calendar();
            time.getClass().getMethod("setCalendarTickRate",float.class).invoke(time,1f);
            time.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(time,true);
            denied(()->Supper.single(owner,CORE,FIRST,cook,TARGET,12));
            var v=order(FIRST);
            require(v.phase().equals("PICKUP") && v.equals(order(FIRST)) && v.second()==null,"first ticket");
            return;
        }
        var id=first?FIRST:NEXT;
        var job=KitchenJob.status(owner,id);
        if (job.phase().equals("COOK") && first) boiled=true;
        require(!job.phase().equals("HELD"),"held "+job);
        if (!job.phase().equals("DONE")) return;
        if (first) {
            StandCalendar.set(level,(int)Math.floorMod(level.getDayTime(),24000L));
            require(boiled && output().getCount()==1 && stock("tfc:wood/log/oak")==0,"missing reserve");
            created=date(output());
            PotReserveF8.check(level,POT,TARGET);
            denied(()->Supper.discardRemainder(owner,FIRST));
            collect(FIRST,6);
            require(output().getCount()==1 && date(output())==created,"first issue took both");
            if (late) {
                chest(TARGET).setItem(19,item(BOWL));
                require(order(NEXT).phase().equals("PICKUP"),"second order while customer eats");
                secondTray=true;
                return;
            }
            result="FIRST order="+id+" date="+created+" served=1 till=6 pot=1 bowls=0";
        } else {
            require(output().isEmpty() && !Supper.status(owner,NEXT).first().equals(Supper.status(owner,FIRST).first()),
                    "second ticket");
            if (late) {
                var receipt=Supper.status(owner,FIRST).first();
                denied(()->Restaurant.returnBowl(owner,FIRST,receipt));
                require(Restaurant.previousBowls(owner,TARGET).isEmpty(),"before finishing soup");
                ((RestaurantK2.Diner)owner).eatSoup(item(SOUP).getItem(),item(BOWL).getItem());
                String command="/frontier-restaurant return "+FIRST+" "+receipt;
                require(SupperK6Test.menuActions().contains(command),"missing previous bowl");
                collect(NEXT,12);
                var second=Restaurant.menu(owner,NEXT);
                require("OK".equals(Restaurant.returnBowl(owner,FIRST,receipt))
                        && "REPLAY".equals(Restaurant.returnBowl(owner,FIRST,receipt))
                        && second.equals(Restaurant.menu(owner,NEXT))
                        && !SupperK6Test.menuActions().contains(command) && stock(BOWL)==1 && stock(SPUR)==12
                        && owner.getInventory().countItem(item(BOWL).getItem())==0,"late return changed tray or cash");
                var store=chest(TARGET);
                var before=Restaurant.needs(owner,NEXT);
                require(before.carrots()==2 && before.cabbage()==1,"unexpected stock");
                store.setItem(24,KitchenVesselF7.pack(item(FOOD),item("tfc:food/carrot").copyWithCount(2)));
                var packed=store.saveCustomOnly(level.registryAccess());
                var needs=Restaurant.needs(owner,NEXT);
                require(needs.carrots()==0 && needs.cabbage()==0 && needs.bowls()==1 && needs.logs()==1
                        && packed.equals(store.saveCustomOnly(level.registryAccess())),"vessel stock preview");
                result="LATE returned=1 till=12 replay=stable vessel=accounted";
                return;
            }
            collect(NEXT,12);
            require(Supper.remainder(owner,FIRST).equals("USED"),"remainder still available");
            result="RESUMED order="+id+" date="+created+" served=2 till=12 pot=0 replay=stable";
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            require(clock<(mode.equals("late")?4000:mode.equals("start")?3500:500),"timeout "+mode);
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL "+failure;
            failure.printStackTrace();
        }
        System.out.println("FRONTIER K7 "+result);
        if (owner!=null) level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
