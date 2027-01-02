package frontier.devtest;

import frontier.FarmMarket;
import net.minecraft.client.gui.components.Button;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import tfc.stand.scene.Scene;

import static frontier.devtest.KitchenK18Scene.press;
import static frontier.devtest.TankBookScene.button;
import static frontier.devtest.TankBookScene.mc;
import static frontier.devtest.TankBookScene.page;
import static frontier.devtest.TankBookScene.step;

/** No manual purchase packet. Only the standing instruction can start this trip. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class KitchenTargetScene {
    private static final String NAME="frontier-target-ui18";
    private static KitchenPurchaseScene.Market market;
    private static int polling;

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested(NAME)) event.enqueueWork(()->Scene.launch(KitchenTargetScene::start));
    }

    private static void stock(Scene scene,Scene.Ctx c) {
        market=KitchenPurchaseScene.counter(scene,c);
        var till=(ChestBlockEntity)c.level().getBlockEntity(market.store());
        var carrots=SupplyTest.item("tfc:food/carrot").copyWithCount(4);
        try {
            var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
            long now=(long)calendar.getClass().getMethod("getTicks").invoke(calendar);
            Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                    .getMethod("setCreationDate",ItemStack.class,long.class).invoke(null,carrots,now);
        } catch (ReflectiveOperationException error) {throw new IllegalStateException(error);}
        till.setItem(2,carrots);
    }

    private static Button control(int row,String label) {
        var screen=mc().screen;
        return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.visible && b.active && b.getY()==(screen.height-226)/2+row
                        && label.equals(b.getMessage().getString())).findFirst().orElse(null);
    }
    private static void change(int row,String label) {
        var b=control(row,label);
        if (b==null || !mc().screen.mouseClicked(b.getX()+4,b.getY()+4,0)) throw new AssertionError(label+" at "+row);
    }

    private static void read(Scene scene,int batches,int limit,long reserved) {
        var p=page();
        scene.check("Цель и смета · "+p,p.getLong("Store")==market.store().asLong() && p.getInt("Batches")==batches
                && p.getInt("Limit")==limit && p.getInt("Carrots")==4 && p.getInt("Cabbages")==0
                && p.getLong("Spent")==0 && p.getLong("Reserved")==reserved && !p.getString("Status").isBlank()
                && ("FARM_TARGET_VIEW".equals(p.getString("Action"))==(p.getLong("Signature")!=0)));
    }

    // Poll by the same refresh button available to the player. Keep only one request outstanding.
    private static boolean booked() {
        if (button("farm_cancel")!=null && page().hasUUID("Order")) return true;
        if (++polling>=12 && button("refresh")!=null) {
            polling=0;
            press("refresh");
        }
        return false;
    }

    private static void start() {
        var scene=new Scene(NAME).area(25,19).gui(true);
        scene.server("Прилавок кухни и свободный фермер",KitchenPurchaseScene::prepare);
        scene.ticks(120).server("Положить только четыре моркови в кухню",c->stock(scene,c));
        scene.ticks(16);
        KitchenPurchaseScene.open(scene);
        scene.client("Запас доступен без предложений",()->scene.check("Предложений пока нет",
                page().getList("Offers",Tag.TAG_COMPOUND).isEmpty() && button("farm_quote")==null && button("target_open")!=null));
        scene.ticks(5).shot("empty");
        step(scene,"Проверить запас",()->press("target_open"),"FARM_TARGET_VIEW");
        scene.client("Верхние границы",()->{
            read(scene,0,0,0);
            for (int i=1;i<16;i++) change(105,"+1");
            for (int i=0;i<9;i++) change(126,"+100");
            for (int i=0;i<9;i++) change(126,"+10");
            scene.check("16 варок и 999 spur",control(105,"+1")==null && control(126,"+1")==null);
        });
        step(scene,"Отбросить черновик",()->press("refresh"),"FARM_TARGET_VIEW");
        scene.client("Нижние границы и новый план",()->{
            read(scene,0,0,0);
            for (int i=9;i>1;i--) change(126,"−1");
            scene.check("Одна варка и 1 spur",control(105,"−1")==null && control(126,"−1")==null);
            change(105,"+1");
            change(126,"+10");
            for (int i=11;i<18;i++) change(126,"+1");
        });
        scene.ticks(5).shot("stock");
        scene.client("Сверить потребность и лимит",()->press("target_review"));
        scene.ticks(5).shot("review");
        step(scene,"Подписать две варки при лимите 18 spur",()->press("confirm"),"FARM_TARGET_SET");
        scene.client("Сохранение",()->read(scene,2,18,0));
        step(scene,"К предложениям",()->press("back"),"FARM_LIST");
        scene.server("Выставить четыре кочана",c->market.offer(c));
        scene.until("Дождаться самостоятельного заказа",350,KitchenTargetScene::booked);
        step(scene,"Осмотреть запас в рейсе",()->press("target_open"),"FARM_TARGET_VIEW");
        scene.client("Заказан только дефицит",()->read(scene,2,18,6));
        scene.ticks(4).shot("active");
        scene.client("Отключить новые заказы",()->press("target_stop"));
        scene.ticks(4).shot("stop");
        step(scene,"Подтвердить выключение",()->press("target_stop"),"FARM_TARGET_SET");
        scene.client("Рейс сохранён",()->read(scene,0,0,6));
        scene.ticks(4).shot("off");
        scene.server("Сверить бронь у фермера",c->{
            var lot=FarmMarket.view(c.level(),market.farmer());
            scene.check("Два из четырёх кочанов отложены",lot!=null && lot.reserved()==2 && lot.free()==2);
        });
        scene.start();
    }
}
