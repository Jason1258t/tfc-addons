package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import frontier.SettlementResidency;
import frontier.Territory;
import net.minecraft.commands.Commands;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static frontier.devtest.IrrigationW17.*;
import static frontier.devtest.SupplyTest.*;

/** The only action between an accepted order and a withdrawal is an ordinary level tick. */
@EventBusSubscriber(modid="frontier_devtest")
public final class IrrigationW18 {
    private static String mode,result;
    private static NetworkBookF16 book;
    private static final InteractionHand HAND=InteractionHand.MAIN_HAND;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-w18-test").requires(src->src.hasPermission(4));
        for (String step:new String[]{"start","resume","prepare","plant","pipe"}) cmd.then(Commands.literal(step).executes(c->{
            if (mode!=null || ticks!=0) return 0;
            mode=step;
            c.getSource().sendSuccess(()->Component.literal("FRONTIER W18 "+mode),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER W18 "+result+" ticks="+ticks),false);
            return 1;
        })));
    }

    private static void empty() {
        owner.setItemInHand(HAND,ItemStack.EMPTY);
        owner.setPos(Vec3.atBottomCenterOf(OUT.west().above()));
        var hit=new BlockHitResult(Vec3.atCenterOf(OUT),Direction.UP,OUT,false);
        require(owner.gameMode.useItemOn(owner,level,owner.getMainHandItem(),HAND,hit).consumesAction(),"empty hand");
    }
    private static void seed() {
        owner.setItemInHand(HAND,item("tfc:seeds/carrot"));
        turn();
    }
    private static boolean ordered() {
        return level.getBlockEntity(OUT).saveWithoutMetadata(level.registryAccess()).contains("IrrigationOrder");
    }
    private static String forecast() throws Exception {
        near(FARM);
        var field=Territory.get(level).at(SOIL);
        String status=book.fieldStatus(SOIL);
        String forecast=book.page(new LandBook.Request(owner.containerMenu.containerId,LandBook.Action.FIELD_FORECAST,
                SOIL,SOIL,SOIL,field.id(),field.version(),1),true).getString("Forecast");
        require(forecast.endsWith(status),"status differs "+status+" / "+forecast);
        return forecast;
    }
    private static void open() {
        near(FARM);
        owner.containerMenu=new FactoriaCoreMenu(48,owner.getInventory(),CORE);
        book=new NetworkBookF16(level,TANK);
    }
    private static void begin() throws Exception {
        open();
        book.scan();
        book.connect(TANK);
        require(tank().fill(new FluidStack(Fluids.WATER,1000),EXECUTE)==1000,"fill");
        seed(); empty();
        require(!ordered() && remaining()==1000,"shared permit");
        near(FARM);
        book.designate(TANK,TANK);
        seed();
        near(FARM);
        book.clearDesignation(TANK,TANK);
        book.designate(TANK,TANK);
        empty();
        require(!ordered() && remaining()==1000,"stale confirmation");
        seed(); empty();
        require(ordered() && remaining()==1000,"consent "+forecast());
        near(FARM);
        book.clearDesignation(TANK,TANK);
        book.designate(TANK,TANK);
    }
    private static void stop() {
        empty();
        require(ordered(),"inspection stopped the order");
        empty();
        require(!ordered(),"could not stop");
    }
    private static void plant() {
        owner.setItemInHand(HAND,item("tfc:seeds/carrot"));
        near(SOIL);
        owner.gameMode.useItemOn(owner,level,owner.getMainHandItem(),HAND,
                new BlockHitResult(Vec3.atCenterOf(SOIL).add(0,.4375,0),Direction.UP,SOIL,false));
        require(owner.getMainHandItem().isEmpty() && !level.isEmptyBlock(SOIL.above()),"plant carrot");
    }
    private static void fresh(int elapsed) throws Exception {
        if (elapsed==0) begin();
        if (elapsed==45) {
            require(remaining()==1000 && hydration(SOIL,now())==dry,"revived after reissue");
            stop();
            if (mode.equals("start")) plant();
            seed(); empty();
            require(ordered() && remaining()==1000,"order "+forecast());
            near(FARM);
        }
        if (elapsed<105) return;
        String status=forecast();
        require(remaining()==975 && hydration(SOIL,now())==wet && hydration(CONTROL,now())==dry
                && status.contains("25 мБ"),"dose "+remaining()+" "+status);
        require(!level.getBlockEntity(OUT).saveWithoutMetadata(level.registryAccess()).getCompound("IrrigationOrder")
                .getBoolean("BeforeSowing"),"first cycle not closed");
        var saved=level.getBlockEntity(SOIL).saveWithoutMetadata(level.registryAccess());
        require(saved.getCompound("FrontierWater").getLongArray("Starts").length==1,"missing history on disk "+saved);
        result="PASS "+mode+" shared=blocked stale=blocked reissue=blocked water=1000-975 planted="
                +!level.isEmptyBlock(SOIL.above())+" dry="+dry+" wet="+wet;
    }
    private static void resume(int elapsed) throws Exception {
        if (elapsed==0) {
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            open();
            for (var p:context().town().residences()) if (p.form()==SettlementResidency.Form.INDEPENDENT) farmer=p.npc();
            require(farmer!=null && ordered() && remaining()==975,"lost state");
            level.players().add(owner);
        }
        if (elapsed==60) {
            var starts=level.getBlockEntity(SOIL).getPersistentData().getCompound("FrontierWater").getLongArray("Starts");
            require(starts.length==1 && remaining()==975 && forecast().contains("25 мБ"),"replayed water="+remaining()+" starts="+java.util.Arrays.toString(starts)+" "+forecast());
            require(hydration(SOIL,starts[0])==hydration(CONTROL,starts[0])+20,"lost hydration");
            StandCalendar.set(level,7200);
            require(now()>=starts[0]+6000,"calendar");
        }
        if (mode.equals("plant")) {
            if (elapsed==120) {
                require(remaining()==975 && hydration(SOIL,now())==hydration(CONTROL,now())
                        && forecast().contains("пустую пашню"),"extra pre-sowing dose "+forecast());
                plant();
            }
            if (elapsed==180) {
                require(remaining()==950 && hydration(SOIL,now())==hydration(CONTROL,now())+20,
                        "crop not watered "+forecast());
                near(SOIL);
                require(owner.gameMode.destroyBlock(SOIL.above()) && level.isEmptyBlock(SOIL.above()),"remove plant");
                StandCalendar.set(level,13200);
            }
            if (elapsed<240) return;
            require(ordered() && remaining()==950 && hydration(SOIL,now())==hydration(CONTROL,now())
                    && Territory.get(level).at(SOIL).kind()==Territory.Kind.FIELD,"empty bed after removal");
            stop();
            result="PASS plant prewater=once crop=25 bare=0 water=975-950 field=kept";
            return;
        }
        if (elapsed==120) {
            require(remaining()==950 && hydration(SOIL,now())==hydration(CONTROL,now())+20,
                    "no next cycle "+remaining()+" "+forecast());
            stop();
            StandCalendar.set(level,13200);
        }
        if (elapsed<180) return;
        require(!ordered() && remaining()==950 && hydration(SOIL,now())==hydration(CONTROL,now()),"stop/late credit");
        result="PASS resume replay=blocked water=975-950 stop=blocked";
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (mode==null || result!=null) return;
        level=e.getServer().overworld();
        try {
            if (++ticks==1) force(true);
            if (ticks<90) return;
            require(ticks<600,"timeout");
            if (mode.equals("resume") || mode.equals("plant")) resume(ticks-90);
            else {
                if (ticks==90) start();
                if (context().town().independent(farmer)==null) return;
                if (mode.equals("pipe")) {
                    if (ready==0) PipeW18.prepareLine();
                    if (ticks==ready) open();
                    if (ticks>=ready) result=PipeW18.run(ticks-ready,book);
                } else {
                    if (ready==0) prepare();
                    if (ticks>=ready) fresh(ticks-ready);
                }
            }
            if (result==null) return;
        } catch (Throwable ex) {
            result="ASSERTFAIL "+mode+" tick="+ticks+" "+ex;
            ex.printStackTrace();
        }
        System.out.println("FRONTIER W18 "+result);
        if (book!=null) book.close();
        if (owner!=null) level.players().remove(owner);
        force(false);
    }
}
