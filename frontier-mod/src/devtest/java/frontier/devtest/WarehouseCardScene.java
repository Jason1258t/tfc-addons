package frontier.devtest;

import frontier.Territory;
import frontier.client.FactoriaCoreScreen;
import frontier.client.LandBookScreen;
import frontier.client.WarehouseScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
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

/** Dedicated integrated client world. A real book owner previews, signs, inspects, and withdraws a canopy. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class WarehouseCardScene {
    private static BlockPos book,corner,obstruction;
    private static CompoundTag previous;

    @SubscribeEvent public static void setup(FMLClientSetupEvent e) {
        if (Scene.requested("frontier-canopy") || Scene.requested("frontier-canopy-layout"))
            e.enqueueWork(()->Scene.launch(WarehouseCardScene::start));
    }

    private static Minecraft mc() {return Minecraft.getInstance();}
    private static CompoundTag page() {
        if (mc().screen instanceof WarehouseScreen card) return card.getMenu().landPage();
        return mc().screen instanceof LandBookScreen map?map.getMenu().landPage():null;
    }

    private static Button button(String key) {
        var label=key.startsWith("Y")?key:Component.translatable("frontier.land."+key).getString();
        return mc().screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.visible && b.active && b.getMessage().getString().equals(label)).findFirst().orElse(null);
    }
    private static void press(String key) {
        var b=button(key);
        if (b==null) throw new AssertionError("button "+key);
        b.onPress();
    }
    private static void step(Scene scene,String label,Runnable controls,String action) {
        scene.ticks(6).client(label,()->{previous=page();controls.run();});
        scene.until(label+" · ответ",200,()->page()!=null && page()!=previous && action.equals(page().getString("Action")));
        scene.ticks(5).client(label+" · проверка",()->scene.check(label+" "+page().getString("Error"),page().getBoolean("Success")));
    }

    private static void preview() {
        var screen=mc().screen;
        if (!screen.mouseClicked((screen.width-312)/2+8+14*7+3,(screen.height-230)/2+29+15*7+3,0))
            throw new AssertionError("corner");
        press("plan");
    }

    private static void start() {
        var scene=new Scene(Scene.requested()).area(21,19).gui(true);
        scene.server("Пост и образец клёна",c->{
            book=c.at(0,12,0);
            corner=book.offset(4,-1,5);
            obstruction=corner.east(2).north(2).above(2);
            for (var p:BlockPos.betweenClosed(book.offset(-10,-3,-10),book.offset(20,-2,10)))
                c.level().setBlock(p,Blocks.STONE.defaultBlockState(),2);
            c.player().teleportTo(c.level(),book.getX()+.5,book.getY(),book.getZ()-4.5,0,10);
            Wave3Post.seed(c.level(),c.player(),book);
            c.player().setGameMode(GameType.SURVIVAL);
            c.player().setItemInHand(InteractionHand.OFF_HAND,SupplyTest.item("tfc:wood/log/maple"));
            c.player().inventoryMenu.broadcastChanges();
        });
        scene.ticks(20).server("Открыть книгу",c->c.level().getBlockState(book).useWithoutItem(c.level(),c.player(),
                new BlockHitResult(Vec3.atCenterOf(book),Direction.UP,book,false)));
        scene.until("Книга открыта",200,()->mc().screen instanceof FactoriaCoreScreen s && s.getMenu().accessGranted());
        step(scene,"Земли",()->press("open"),"READ");
        step(scene,"Граница",()->press("preview"),"PREVIEW");
        step(scene,"Утвердить границу",()->{press("found");press("confirm");},"FOUND");
        step(scene,"Примерка",()->{press("tab3");preview();},"PLAN");
        step(scene,"Бронь",()->{press("book");press("confirm");},"BOOK");
        step(scene,"Сместиться по высоте",()->press("Y+"),"READ");
        step(scene,"Частичное совпадение",WarehouseCardScene::preview,"PLAN");
        scene.client("Это другая площадка",()->scene.check("Снятие не предлагается",
                !page().hasUUID("Booking") && button("withdraw")==null && button("shed_card")==null));
        step(scene,"Вернуться на уровень пола",()->press("Y−"),"READ");
        step(scene,"Точная площадка",WarehouseCardScene::preview,"PLAN");
        scene.client("Открыть навес",()->{
            scene.check("Есть бронь, нет помех",page().hasUUID("Booking") && page().getLongArray("Overlaps").length==0);
            press("shed_card");
        });
        scene.until("Карточка навеса",200,()->mc().screen instanceof WarehouseScreen && button("shed_materials")!=null);
        if (Scene.requested("frontier-canopy-layout")) {
            CanopyLayout.check(scene,WarehouseCardScene::press);
            scene.server("Владелец сохранил неподписанную бронь",c->{
                var site=Territory.get(c.level()).at(corner);
                scene.check("Нет строительства и расхода",site!=null && site.owner().equals(c.player().getUUID())
                        && site.state()==Territory.State.RESERVED && site.cells().size()==174
                        && c.level().isEmptyBlock(corner) && c.player().getOffhandItem().getCount()==1);
            });
            scene.start();
            return;
        }
        scene.ticks(6).shot("map");
        scene.client("Проверить нехватку",()->{
            press("shed_materials");
            var card=page().getCompound("Warehouse");
            scene.check("Клён в дополнительной руке",card.getString("Shortage").contains("11 / 25 / 2")
                    && card.getLongArray("posts").length==12 && card.getLongArray("cover").length==25
                    && card.getLongArray("bins").length==2 && button("shed_map")!=null);
        });
        scene.ticks(6).shot("bill");
        scene.server("Внешняя помеха над въездом",c->c.level().setBlock(obstruction,Blocks.STONE.defaultBlockState(),3));
        step(scene,"Обновить при возврате",()->press("back"),"PLAN");
        scene.client("Снять бронь нельзя",()->{
            var flags=page().getCompound("Warehouse").getList("Faults",Tag.TAG_COMPOUND);
            scene.check("Найдена помеха",button("withdraw")==null && flags.size()==1
                    && flags.getCompound(0).getLong("Pos")==obstruction.asLong());
            press("shed_card");
        });
        scene.ticks(6).client("Перейти на высоту помехи",()->press("shed_find"));
        scene.ticks(6).shot("obstruction");
        scene.server("Убрать только препятствие пробы",c->c.level().setBlock(obstruction,Blocks.AIR.defaultBlockState(),3));
        step(scene,"Повторный осмотр",()->press("back"),"PLAN");
        step(scene,"Отозвать проект",()->{press("withdraw");press("confirm");},"WITHDRAW");
        scene.server("Заказ не начат",c->scene.check("Образец и площадка сохранены",
                Territory.get(c.level()).at(corner)==null && c.level().isEmptyBlock(corner)
                && c.player().getOffhandItem().is(SupplyTest.item("tfc:wood/log/maple").getItem())
                && c.player().getOffhandItem().getCount()==1));
        scene.start();
    }
}
