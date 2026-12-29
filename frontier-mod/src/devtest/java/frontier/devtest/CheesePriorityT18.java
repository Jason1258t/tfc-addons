package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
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
import static frontier.devtest.KitchenPurchaseT18.STORE;
import static frontier.devtest.KitchenPurchaseT18.POT;
import static frontier.devtest.KitchenPurchaseT18.WORK;
import static frontier.devtest.KitchenPurchaseT18.HOUSE;
import static frontier.devtest.KitchenPurchaseT18.image;
import static frontier.devtest.SupplyTest.*;

/** Disposable world. Two dated aged slices are explicit opening stock, never injected during the route. */
@EventBusSubscriber(modid="frontier_devtest")
public final class CheesePriorityT18 {
    private static final String LOG="FRONTIER CHEESESERVICE18 ", GOUDA="firmalife:food/gouda";
    private static final String VISITS="FrontierCheeseVisits", STAMP="FrontierCheeseService";
    private static final int MENU=48;
    private static String result;
    private static NetworkBookF16 book;
    private static UUID cook,seal,first,second;
    private static Tag older,newer;
    private static Vec3 last;
    private static double distance;
    private static int steps,until;
    private static long balance;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-cheese-service18-test").requires(src->src.hasPermission(4));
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

    private static ItemStack fixture(Class<?> food,long date) throws Exception {
        var stack=item(GOUDA);
        var set=food.getMethod("setCreationDate",ItemStack.class,long.class);
        set.invoke(null,stack,date);
        var age=Class.forName("com.eerussianguy.firmalife.common.util.FoodAge");
        var trait=age.getMethod("getTrait").invoke(age.getField("AGED").get(null));
        food.getMethod("applyTrait",ItemStack.class,Holder.class).invoke(null,stack,trait);
        set.invoke(null,stack,date);
        var tag=((CompoundTag)image(stack)).getCompound("components").getCompound("tfc:food");
        var traits=tag.getList("traits",Tag.TAG_STRING);
        require(stack.getCount()==1 && tag.getLong("creation_date")==date && traits.size()==1
                && traits.getString(0).equals("firmalife:aged")
                && !(boolean)food.getMethod("isRotten",ItemStack.class).invoke(null,stack),"stock fixture "+tag);
        System.out.println(LOG+"input fixture=prepared slice="+tag);
        return stack;
    }

    private static UUID hire(String role,BlockPos bed,BlockPos work) {
        bed(bed);
        var c=context();
        var job=SettlementService.vacancy(c,role,bed,work);
        var id=SettlementService.invite(c,job.id());
        SettlementService.hire(c,id);
        require(level.getEntity(id)!=null && c.town().municipal(id,job.id()),"employee "+id);
        return id;
    }

    private static void prepare() throws Exception {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        book.post();
        var c=context();
        c.core().setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        for (var p:new BlockPos[]{CITY,WORK,STORE,POT,HOME,HOME.east(),HOUSE,HOUSE.east()})
            require(level.isEmptyBlock(p) && level.isEmptyBlock(p.above()),"occupied setup "+p);
        level.setBlockAndUpdate(CITY,Blocks.CHEST.defaultBlockState());
        for (int i=0;i<3;i++) chest(CITY).setItem(i,item(SPUR).copyWithCount(64));
        SettlementService.bindTreasury(c,CITY);
        level.setBlockAndUpdate(WORK,Blocks.CHEST.defaultBlockState());
        level.setBlockAndUpdate(POT.above(4),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(POT,BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:pot")).orElseThrow().defaultBlockState());
        near(STORE);
        owner.getInventory().selected=7;
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
        PrivateEmployment.placeChest(context(),STORE);
        cook=hire("cook",HOUSE,POT);
        worker=hire("cheesemaker",HOME,WORK);
        last=level.getEntity(worker).position();
        level.players().add(owner);
        near(FARM);
        require(chest(STORE).isEmpty() && chest(WORK).isEmpty(),"empty opening");
    }

    private static void open(boolean enabled) {
        near(STORE);
        DiningRoom.configure(owner,context().town().id(),cook,STORE,DiningRoom.revision(level),enabled);
        near(FARM);
    }

    private static LandBook.Request request(LandBook.Action action,int choice,BlockPos dest,long stamp) {
        return new LandBook.Request(MENU,action,CORE,WORK,dest,action==CHEESE_LIST?LandBook.NONE:worker,stamp,choice);
    }
    private static CompoundTag read(LandBook.Request request) throws Exception {
        var page=book.page(request,true);
        require(page.getBoolean("Service") && page.getLong("Work")==WORK.asLong() && page.getUUID("Worker").equals(worker)
                && page.contains("Remaining",Tag.TAG_INT) && page.getInt("Remaining")==0 && !page.getString("Status").isBlank(),
                "service "+page);
        return page;
    }
    private static CompoundTag list() throws Exception {return read(request(CHEESE_LIST,3,WORK,0));}
    private static void orders(int kitchen,int personal,int stock) throws Exception {
        var v=list();
        require(v.getInt("Goal")==0 && v.getInt("Kitchen")==kitchen && v.getInt("Personal")==personal && v.getInt("Stock")==stock
                && (kitchen==0?!v.contains("Store"):v.getLong("Store")==STORE.asLong() && v.getUUID("Seal").equals(seal)),
                "wrong order "+v);
    }
    private static UUID counter() throws Exception {
        var rows=list().getList("Counters",Tag.TAG_COMPOUND);
        require(rows.size()==1 && rows.getCompound(0).getLong("Store")==STORE.asLong(),"counter "+rows);
        return rows.getCompound(0).getUUID("Seal");
    }
    private static LandBook.Request quote(int choice) throws Exception {
        var dest=choice>=30?STORE:WORK;
        var q=read(request(CHEESE_QUOTE,choice,dest,0));
        require(q.getLong("Signature")!=0 && !q.getString("Estimate").isBlank() && q.getInt("Choice")==choice
                && q.getLong("Destination")==dest.asLong(),"quote "+q);
        return request(CHEESE_ASSIGN,choice,dest,q.getLong("Signature"));
    }
    private static CompoundTag edit(int choice) throws Exception {
        var signed=quote(choice);
        var done=read(signed);
        require(done.getLong("Confirmed")==signed.revision() && done.getInt("Choice")==choice
                && done.getLong("Destination")==signed.last().asLong(),"assignment "+done);
        book.page(signed,false);
        return done;
    }
    private static void issue() throws Exception {
        open(true);
        owner.containerMenu=new FactoriaCoreMenu(MENU,owner.getInventory(),CORE);
        MunicipalAdvance.issue(context(),worker,64);
        MunicipalAdvance.issue(context(),cook,64);
        balance=SettlementService.balance(context());
        require(balance==64,"treasury before orders "+balance);
        chest(STORE).setItem(20,item(SPUR).copyWithCount(12));
        var food=Class.forName("net.dries007.tfc.common.component.food.FoodCapability");
        long date=(long)food.getMethod("getRoundedCreationDate").invoke(null);
        var a=fixture(food,date-1200);
        var b=fixture(food,date-600);
        older=image(a);
        newer=image(b);
        chest(WORK).setItem(11,a);
        chest(WORK).setItem(8,b);
        require(!older.equals(newer),"distinguishable dates");
        var prior=counter();
        var stale=quote(32);
        open(false);
        open(true);
        book.page(stale,false);
        seal=counter();
        require(!prior.equals(seal),"reopening retained seal");
        book.page(request(CHEESE_QUOTE,31,CITY,0),false);
        var valid=quote(22);
        book.page(request(CHEESE_ASSIGN,21,WORK,valid.revision()),false);
        book.page(valid,false);
        orders(0,0,2);
        require(edit(12).getInt("Goal")==2 && edit(10).getInt("Goal")==0,"reserve edit");
        edit(21);
        edit(32);
        orders(2,1,2);
        System.out.println(LOG+"orders active player=1 kitchen=2 worker="+worker+" kitchen="+seal);
    }

    private static void walk() {
        var npc=level.getEntity(worker);
        require(npc!=null && npc.isAlive() && !npc.isPassenger(),"missing worker");
        var pos=npc.position();
        double change=last.distanceTo(pos);
        require(change<2,"jump "+last+" -> "+pos);
        if (change>.001) {distance+=change;steps++;}
        last=pos;
    }
    private static void restart() {steps=0;distance=0;}
    private static void walked(BlockPos p) {
        require(last.distanceToSqr(Vec3.atCenterOf(p))<=9 && steps>=10 && distance>5,"no walk "+last+" to "+p+" d="+distance);
        System.out.println(LOG+"arrived="+p+" steps="+steps+" distance="+distance);
        restart();
    }
    private static void noCharge() {
        require(chest(STORE).countItem(item(SPUR).getItem())==12 && chest(STORE).getItem(20).getCount()==12
                && chest(WORK).countItem(item(SPUR).getItem())==0 && owner.getInventory().countItem(item(SPUR).getItem())==0
                && SettlementService.balance(context())==balance,"charge");
    }
    private static void watch() throws Exception {
        walk();
        var work=chest(WORK);
        var store=chest(STORE);
        var stamp=work.getPersistentData().getCompound(STAMP);
        var step=stamp.getString("Phase");
        var visits=store.getPersistentData().getCompound(VISITS);
        int stock=work.countItem(item(GOUDA).getItem());
        int meals=store.countItem(item(GOUDA).getItem());
        require(work.getItem(7).isEmpty() && !step.equals("HELD"),"knife or held "+stamp);
        if (ticks%200==0) System.out.println(LOG+"tick="+ticks+" state="+phase+" pos="+last+" "+stamp+" "+list());
        if (phase<6) for (int i=12;i<=15;i++) require(work.getItem(i).isEmpty(),"personal before kitchen");
        if (phase>=3) require(meals==1 && visits.size()==1 && visits.contains(first.toString(),Tag.TAG_BYTE)
                && older.equals(image(store.getItem(visits.getByte(first.toString())))),"counter changed");
        switch (phase) {
            case 0 -> {
                require(meals==0 && visits.isEmpty(),"early delivery");
                if (!step.equals("SEND")) return;
                walked(WORK);
                first=stamp.getUUID("Visit");
                require(stock==1 && work.getItem(11).isEmpty() && newer.equals(image(work.getItem(8))),"oldest first");
                orders(2,1,1);
                require(level.setBlockAndUpdate(STORE.above(),Blocks.STONE.defaultBlockState()),"cover");
                until=ticks+100;
                phase=1;
            }
            case 1 -> {
                require(step.equals("SEND") && stock==1 && meals==0 && visits.isEmpty(),"blocked lid accepted");
                if (ticks<until) return;
                require(list().getList("Counters",Tag.TAG_COMPOUND).isEmpty(),"blocked counter offered");
                orders(2,1,1);
                require(level.removeBlock(STORE.above(),false) && counter().equals(seal),"release");
                phase=2;
            }
            case 2 -> {
                if (meals==0) return;
                walked(STORE);
                require(meals==1 && visits.size()==1 && visits.contains(first.toString(),Tag.TAG_BYTE)
                        && older.equals(image(store.getItem(visits.getByte(first.toString())))),"first receipt "+visits);
                orders(1,1,1);
                noCharge();
                phase=3;
            }
            case 3 -> {
                if (!step.equals("SEND")) return;
                walked(WORK);
                second=stamp.getUUID("Visit");
                require(!second.equals(first) && stock==0,"second pickup "+stamp);
                orders(1,1,0);
                phase=4;
            }
            case 4 -> {
                require(step.equals("SEND") && stock==0,"second dispatch");
                if (last.distanceTo(Vec3.atCenterOf(WORK))<9) return;
                require(last.distanceTo(Vec3.atCenterOf(STORE))>3,"already delivered");
                edit(20);
                edit(30);
                orders(0,0,0);
                require(work.getPersistentData().getCompound(STAMP).getString("Phase").equals("RECALL"),"recall");
                restart();
                phase=5;
            }
            case 5 -> {
                if (stock==0) return;
                walked(WORK);
                require(step.equals("IDLE") && stamp.getUUID("Visit").equals(second)
                        && stock==1 && newer.equals(image(work.getItem(8))),"recall did not restore original");
                orders(0,0,1);
                edit(21);
                orders(0,1,1);
                phase=6;
            }
            case 6 -> {
                if (work.getItem(12).isEmpty()) return;
                require(stock==1 && newer.equals(image(work.getItem(12))) && work.getItem(8).isEmpty(),"personal");
                orders(0,0,0);
                until=ticks+120;
                phase=7;
            }
            case 7 -> {
                if (ticks<until) return;
                orders(0,0,0);
                noCharge();
                require(stock==1 && newer.equals(image(work.getItem(12))) && !visits.contains(second.toString())
                        && owner.getInventory().countItem(item(GOUDA).getItem())==0,"repeat");
                result="PASS fixture=2 kitchen=1 personal=1 priority=kitchen returned=1 blocked=lid stale=blocked replay=blocked paid=0 dates=kept";
            }
        }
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
            if (ticks==90) prepare();
            else if (ticks<=130) walk();
            if (ticks<130) return;
            if (ticks>=3600) throw new AssertionError("timeout "+phase+" "+last+" "+list()+" "+ResidentRoutines.status(context()));
            if (ticks==130) issue();
            else watch();
            if ("RUNNING".equals(result)) return;
        } catch (Throwable problem) {
            problem.printStackTrace();
            result="ASSERTFAIL tick="+ticks+" phase="+phase+" "+problem;
        }
        if (owner!=null) level.players().remove(owner);
        if (book!=null) book.close();
        System.out.println(LOG+result+" ticks="+ticks);
    }
}
