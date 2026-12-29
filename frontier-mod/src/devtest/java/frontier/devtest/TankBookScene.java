package frontier.devtest;

import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import frontier.client.FactoriaCoreScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import tfc.stand.scene.Scene;

/** Placement is a survival packet. Do not seed an ownership stamp or call the approval service directly. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class TankBookScene {
    private static BlockPos book,tank;
    private static CompoundTag previous;

    @SubscribeEvent public static void setup(FMLClientSetupEvent e) {
        if (Scene.requested("frontier-t18")) e.enqueueWork(()->Scene.launch(TankBookScene::start));
    }

    private static Minecraft mc() {return Minecraft.getInstance();}
    private static CompoundTag page() {
        return mc().player.containerMenu instanceof FactoriaCoreMenu m?m.landPage():null;
    }
    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    private static Button button(String key) {
        var label=tr(key).getString();
        return mc().screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.visible && b.active && b.getMessage().getString().equals(label)).findFirst().orElse(null);
    }
    private static void press(String key) {
        var b=button(key);
        if (b==null) throw new AssertionError("button "+key+" "+page());
        b.onPress();
    }
    private static void step(Scene scene,String label,Runnable controls,String action) {
        scene.ticks(5).client(label,()->{previous=page();controls.run();});
        scene.until(label+" · ответ",200,()->page()!=null && page()!=previous && action.equals(page().getString("Action")));
        scene.ticks(4).client(label+" · результат",()->scene.check(label+" "+page().getString("Error"),
                page().getBoolean("Success")));
    }
    private static void card(Scene scene,boolean dedicated,String shot) {
        step(scene,"Повторный осмотр",()->press("device_recheck"),"INSPECT");
        scene.client("Проверить назначение",()->{
            var d=page().getCompound("Device");
            scene.check("Секция, сеть, назначение",d.getLong("Pos")==tank.asLong()
                    && d.getLong("Anchor")==tank.asLong() && d.getBoolean("CanDesignate")
                    && d.getBoolean("Dedicated")==dedicated && !d.getString("Irrigation").isBlank());
            press("device_title");
            var change=button(dedicated?"tank_clear":"tank_set");
            scene.check("Раздельные кнопки",change!=null && button("network_disconnect")!=null
                    && button(dedicated?"tank_set":"tank_clear")==null
                    && change.getY()>=button("network_disconnect").getY()+button("network_disconnect").getHeight()
                    && mc().font.width(change.getMessage())<=change.getWidth()-4);
            scene.check("Текст подтверждения",mc().font.split(tr(dedicated?"tank_clear_confirm":"tank_set_confirm",
                    tank.toShortString()),280).size()<=12);
        });
        scene.ticks(6).shot(shot);
    }
    private static void start() {
        var scene=new Scene("frontier-t18").area(21,19).gui(true);
        scene.server("Пост и один бак Create",c->{
            book=c.at(0,12,0);
            tank=book.offset(6,-1,-5);
            for (var p:BlockPos.betweenClosed(book.offset(-10,-3,-10),book.offset(20,-2,10)))
                c.level().setBlock(p,Blocks.STONE.defaultBlockState(),2);
            c.player().teleportTo(c.level(),tank.getX()+.5,tank.getY(),tank.getZ()+2.5,180,48);
            Wave3Post.seed(c.level(),c.player(),book);
            c.player().setGameMode(GameType.SURVIVAL);
            c.player().setItemInHand(InteractionHand.MAIN_HAND,SupplyTest.item("create:fluid_tank"));
            c.player().inventoryMenu.broadcastChanges();
        });
        scene.until("Бак в основной руке",200,()->!mc().player.isCreative()
                && mc().player.getMainHandItem().is(SupplyTest.item("create:fluid_tank").getItem())
                && mc().level.isEmptyBlock(tank) && mc().level.getBlockState(tank.below()).is(Blocks.STONE));
        scene.ticks(6).client("Поставить бак",()->mc().gameMode.useItemOn(mc().player,InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atBottomCenterOf(tank),Direction.UP,tank.below(),false)));
        scene.ticks(30).server("Проверить размещение",c->{
            scene.check("Секция поставлена игроком",c.player().getMainHandItem().isEmpty()
                    && c.level().getBlockState(tank).getBlock().asItem()==SupplyTest.item("create:fluid_tank").getItem());
            c.player().teleportTo(c.level(),book.getX()+.5,book.getY(),book.getZ()-4.5,0,10);
        });
        scene.ticks(12).server("Открыть книгу",c->c.level().getBlockState(book).useWithoutItem(c.level(),c.player(),
                new BlockHitResult(Vec3.atCenterOf(book),Direction.UP,book,false)));
        scene.until("Книга открыта",200,()->mc().screen instanceof FactoriaCoreScreen s && s.getMenu().accessGranted());
        step(scene,"Земли",()->press("open"),"READ");
        step(scene,"Проверить границу",()->press("preview"),"PREVIEW");
        step(scene,"Утвердить границу",()->{press("found");press("confirm");},"FOUND");
        step(scene,"Осмотреть бак",()->{
            var screen=mc().screen;
            var center=BlockPos.of(page().getLong("Center"));
            int x=LandBook.R+tank.getX()-center.getX(),z=LandBook.R+tank.getZ()-center.getZ();
            scene.check("Точка A",tank.getY()==center.getY() && screen.mouseClicked((screen.width-312)/2+8+x*7+3,
                    (screen.height-230)/2+29+z*7+3,0));
            press("inspect");
        },"INSPECT");
        step(scene,"Доверить сеть",()->{
            press("device_title");
            scene.check("До подключения назначения нет",button("tank_set")==null && button("tank_clear")==null);
            press("network_connect");
            press("confirm");
        },"CONNECT_NETWORK");
        card(scene,false,"shared");
        scene.client("Выделить бак",()->press("tank_set"));
        scene.ticks(6).shot("confirm");
        scene.client("Отказаться",()->press("supply_cancel"));
        scene.ticks(6).client("Отмена сохраняет карточку",()->scene.check("Назначения нет",
                "INSPECT".equals(page().getString("Action")) && button("tank_set")!=null && button("confirm")==null));
        step(scene,"Подтвердить",()->{press("tank_set");press("confirm");},"SET_IRRIGATION");
        card(scene,true,"dedicated");
        step(scene,"Снять назначение",()->{press("tank_clear");press("confirm");},"CLEAR_IRRIGATION");
        card(scene,false,"released");
        step(scene,"Отозвать сеть",()->{press("network_disconnect");press("confirm");},"DISCONNECT_NETWORK");
        step(scene,"Осмотреть после отзыва",()->press("device_recheck"),"INSPECT");
        scene.client("Бак на месте",()->{
            press("device_title");
            scene.check("Доступно новое подключение",button("network_connect")!=null && button("tank_set")==null
                    && button("tank_clear")==null && mc().player.getMainHandItem().isEmpty());
        });
        scene.start();
    }
}
