package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.KitchenJob;
import frontier.KitchenReadiness;
import frontier.SettlementRoster;
import frontier.Supper;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.connection.ConnectionType;
import static frontier.devtest.SupplyTest.*;
import static frontier.devtest.KitchenVesselF7.pack;

/** Real K6 counter. Check exact shortages and the unchanged stock on preview and an incomplete pickup. */
@EventBusSubscriber(modid="frontier_devtest")
public final class KitchenNeedsF12 {
    private static final UUID MEAL=new UUID(15,120);
    private static final String CARROT="tfc:food/carrot",BOWL="tfc:ceramic/bowl",LOG="tfc:wood/log/oak";
    private static final String BRING="Донесите в сундук кухни · ",BOWL_NAME="обычная керамическая миска ×";
    private static final String PARTIAL=BRING+"свежая морковь ×1, дубовое полено ×1";
    private static final List<ChunkPos> tickets=new ArrayList<>();
    private static String mode,result="IDLE";
    private static int clock;
    private static UUID cook;
    private static Stock pending;
    private static ItemStack carrot,log;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-f12-test").requires(s->s.hasPermission(4));
        for (String action:List.of("start","full")) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            if (!SettlementRoster.get(level).towns().isEmpty()) return 0;
            mode=action;
            result="RUNNING";
            return 1;
        }));
        cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER F12 "+result+" ticks="+clock),false);
            return result.startsWith("PASS")?1:0;
        }));
        event.getDispatcher().register(cmd);
    }

    private record Stock(List<ItemStack> refs,byte[] bytes) {
        static Stock snapshot() {
            var pantry=chest(TARGET);
            var refs=new ArrayList<ItemStack>();
            var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),level.registryAccess(),ConnectionType.NEOFORGE);
            try {
                for (int i=0;i<pantry.getContainerSize();i++) {
                    var stack=pantry.getItem(i);
                    refs.add(stack);
                    buf.writeBoolean(!stack.isEmpty());
                    if (!stack.isEmpty()) ItemStack.STREAM_CODEC.encode(buf,stack);
                }
                var bytes=new byte[buf.readableBytes()];
                buf.readBytes(bytes);
                return new Stock(refs,bytes);
            } finally { buf.release(); }
        }
        void unchanged() {
            var after=snapshot();
            for (int i=0;i<refs.size();i++) require(refs.get(i)==after.refs.get(i),"replaced slot "+i);
            require(Arrays.equals(bytes,after.bytes),"changed item count, date or vessel contents");
        }
    }

    private static void preview(int count,String shortage) {
        var before=Stock.snapshot();
        var pot=level.getBlockEntity(TARGET.north(4));
        var contents=pot.saveCustomOnly(level.registryAccess());
        var a=KitchenReadiness.orders(owner,CORE,cook,TARGET,count);
        var b=KitchenReadiness.orders(owner,CORE,cook,TARGET,count);
        before.unchanged();
        require(a.equals(b) && a.route() && contents.equals(pot.saveCustomOnly(level.registryAccess())),"preview "+a);
        require(shortage==null ? a.canPrepare() : !a.canPrepare() && shortage.equals(a.reason()),
                "expected "+shortage+" actual "+a);
    }

    private static void deniedPair(String reason) {
        var before=Stock.snapshot();
        try {
            Supper.order(owner,CORE,MEAL,cook,TARGET,12);
            throw new AssertionError("incomplete pair accepted");
        } catch (IllegalArgumentException denied) {
            require(reason.equals(denied.getMessage()),"wrong refusal "+denied);
        }
        before.unchanged();
    }

    private static ItemStack named(ItemStack stack) {
        stack.set(DataComponents.CUSTOM_NAME,Component.literal("Личное"));
        return stack;
    }

    private static void check() throws Exception {
        var pantry=chest(TARGET);
        preview(1,null);
        preview(2,BRING+BOWL_NAME+"1");
        deniedPair(BRING+BOWL_NAME+"1");
        var other=FakePlayerFactory.get(level,new GameProfile(new UUID(15,121),"OtherBoss"));
        other.setPos(owner.position());
        var denied=KitchenReadiness.orders(other,CORE,cook,TARGET,2);
        require(!denied.canPrepare() && denied.store()==null && !denied.reason().contains(BRING),"foreign disclosure");
        var data=pantry.getPersistentData();
        var title=data.get("FrontierPrivate");
        require(title!=null,"missing pantry title");
        data.remove("FrontierPrivate");
        try {
            var lost=KitchenReadiness.orders(owner,CORE,cook,TARGET,2);
            require(!lost.canPrepare() && lost.store()==null && !lost.reason().contains(BRING),"untitled disclosure");
        } finally { data.put("FrontierPrivate",title); }

        var personal=named(pantry.removeItemNoUpdate(0));
        pantry.setItem(4,personal);
        log=pantry.removeItemNoUpdate(2);
        var bowl=pantry.removeItemNoUpdate(3);
        var spoiled=item(FOOD);
        Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                .getMethod("setRotten",ItemStack.class).invoke(null,spoiled);
        pantry.setItem(5,pack(item(CARROT),spoiled));
        var all=BRING+"свежая морковь ×2, свежая капуста ×1, дубовое полено ×1, "+BOWL_NAME+"2";
        preview(2,all);
        deniedPair(all);
        System.out.println("FRONTIER F12 MISSING "+all);
        pantry.setItem(0,pack(item(CARROT)));
        pantry.setItem(1,pack(item(FOOD)));
        pantry.setItem(3,named(item(BOWL)));
        preview(1,PARTIAL+", "+BOWL_NAME+"1");
        pantry.setItem(3,named(item(BOWL).copyWithCount(2)));
        preview(2,PARTIAL+", "+BOWL_NAME+"1");
        pantry.setItem(7,pack(item(CARROT)));
        pantry.setItem(2,log);
        preview(2,BRING+BOWL_NAME+"1");
        deniedPair(BRING+BOWL_NAME+"1");
        pantry.setItem(3,bowl.copyWithCount(2));
        preview(2,null);
        pantry.setItem(3,bowl);
        preview(1,null);

        var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        calendar.getClass().getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
        calendar.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(calendar,true);
        require(Supper.single(owner,CORE,MEAL,cook,TARGET,6).phase().equals("PICKUP"),"order not started");
        carrot=pantry.removeItemNoUpdate(7);
        log=pantry.removeItemNoUpdate(2);
        pantry.setChanged();
        pending=Stock.snapshot();
    }

    private static void refill() {
        owner.getInventory().setItem(3,item(SPUR).copyWithCount(6));
        require("OK".equals(Supper.collect(owner,MEAL,1,6)) && "FRESH".equals(Supper.remainder(owner,MEAL)),
                "no fresh second serving");
        preview(1,BRING+BOWL_NAME+"1");
        preview(2,"Сначала разлейте оставшуюся порцию по отдельному заказу");
        chest(TARGET).setItem(19,named(item(BOWL)));
        preview(1,BRING+BOWL_NAME+"1");
        chest(TARGET).setItem(19,item(BOWL));
        preview(1,null);
        require("FRESH".equals(Supper.remainder(owner,MEAL)),"preview consumed soup");
        result="PASS stage=REFILL oneBowl=true ordered=1 served=1 pot=1 pair=blocked";
    }

    private static void run() throws Exception {
        if (clock==90) {
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            level.players().add(owner);
            StandCalendar.set(level,1200);
            cook=SupperK6Test.kitchen();
        }
        if (clock==155) check();
        if (clock<=155) return;
        var job=KitchenJob.status(owner,MEAL);
        require(!job.phase().equals("HELD"),"held "+job);
        if (pending!=null) {
            require(job.phase().equals("PICKUP"),"partial basket escaped "+job);
            if (!job.reason().startsWith(BRING)) return;
            require(job.reason().equals(PARTIAL),"pickup "+job);
            pending.unchanged();
            System.out.println("FRONTIER F12 PICKUP owner=checked vessels=3 unmodified=true "+job.reason());
            if (mode.equals("start")) {
                require(Supper.cancel(owner,MEAL).phase().equals("CANCELLED"),"cancel");
                pending.unchanged();
                result="PASS stage=PICKUP pair=true incomplete=blocked unmodified=true";
                return;
            }
            pending=null;
            chest(TARGET).setItem(7,carrot);
            chest(TARGET).setItem(2,log);
        }
        if (job.phase().equals("DONE")) refill();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++)
                if (level.setChunkForced(x,z,true)) tickets.add(new ChunkPos(x,z));
            require(clock<(mode.equals("full")?3850:1200),"timeout");
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL "+failure;
            failure.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        for (var pos:tickets) level.setChunkForced(pos.x,pos.z,false);
        System.out.println("FRONTIER F12 "+result+" ticks="+clock);
    }
}
