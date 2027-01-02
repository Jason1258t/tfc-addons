package frontier.devtest;

import frontier.FarmMarket;
import java.util.UUID;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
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

/** Two separate postings through slot zero. Click through both offers and sign only the second one. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class KitchenLotsScene {
    private static final String NAME="frontier-lots-ui18",CARROT="tfc:food/carrot",CABBAGE="tfc:food/cabbage";
    private static KitchenPurchaseScene.Market market;
    private static UUID cabbage,carrot;
    private static CompoundTag first,second;

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested(NAME)) event.enqueueWork(()->Scene.launch(KitchenLotsScene::start));
    }

    private static String crop(FarmMarket.View view) {
        return BuiltInRegistries.ITEM.getKey(view.stock().getItem()).toString();
    }

    private static void postCarrots(Scene.Ctx c) {
        var chest=(ChestBlockEntity)c.level().getBlockEntity(market.farm());
        var lots=FarmMarket.views(c.level(),market.farmer());
        if (!chest.getItem(0).isEmpty() || lots.size()!=1 || !CABBAGE.equals(crop(lots.getFirst()))
                || lots.getFirst().free()!=4) throw new AssertionError("initial STOCK "+lots);
        cabbage=lots.getFirst().lot();
        var carrots=SupplyTest.item(CARROT).copyWithCount(3);
        try {
            var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
            long now=(long)calendar.getClass().getMethod("getTicks").invoke(calendar);
            Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                    .getMethod("setCreationDate",ItemStack.class,long.class).invoke(null,carrots,now);
        } catch (ReflectiveOperationException error) {throw new IllegalStateException(error);}
        chest.setItem(0,carrots);
    }

    private static void verify(Scene scene,Scene.Ctx c,UUID ordered) {
        var lots=FarmMarket.views(c.level(),market.farmer());
        var chest=(ChestBlockEntity)c.level().getBlockEntity(market.farm());
        scene.check("Один сундук, две партии и свободный слот выкладки",lots.size()==2 && chest.getItem(0).isEmpty());
        if (ordered==null) carrot=lots.stream().filter(l->CARROT.equals(crop(l))).findFirst().orElseThrow().lot();
        scene.check("Разные номера партий",!cabbage.equals(carrot));
        for (var lot:lots) {
            boolean heads=cabbage.equals(lot.lot());
            int reserved=lot.lot().equals(ordered)?2:0;
            scene.check("Остаток и бронь · "+lot,(heads || carrot.equals(lot.lot()))
                    && crop(lot).equals(heads?CABBAGE:CARROT) && lot.reserved()==reserved
                    && lot.free()==(heads?4:3)-reserved && lot.revenue()==0);
        }
    }

    private static boolean matches(CompoundTag row) {
        var lot=row.getUUID("Lot");
        boolean heads=lot.equals(cabbage);
        return (heads || lot.equals(carrot)) && row.getUUID("Farmer").equals(market.farmer())
                && row.getLong("Work")==market.farm().asLong() && row.getInt("Available")== (heads?4:3)
                && row.getString("Item").equals(heads?CABBAGE:CARROT) && row.getLong("Unit")==3;
    }

    private static void click(String label) {
        var screen=mc().screen;
        var b=screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(v->v.visible && v.active && v.getMessage().getString().equals(label)).findFirst().orElseThrow();
        if (!screen.mouseClicked(b.getX()+4,b.getY()+4,0)) throw new AssertionError(label);
    }

    private static void quote(Scene scene,CompoundTag row,int count) {
        var expected=row.copy();
        expected.remove("Available");
        expected.putInt("Count",count);
        scene.check("Смета конкретной партии · "+expected,page().getLong("Signature")!=0
                && page().getCompound("Quote").equals(expected) && button("farm_sign")!=null);
    }

    private static void start() {
        var scene=new Scene(NAME).area(25,19).gui(true);
        scene.server("Кухня и самостоятельный фермер",KitchenPurchaseScene::prepare);
        scene.ticks(120).server("Выставить четыре кочана",c->{
            market=KitchenPurchaseScene.counter(scene,c);
            market.offer(c);
        });
        scene.ticks(80).server("После выкладки добавить три моркови в тот же слот",KitchenLotsScene::postCarrots);
        scene.ticks(80).server("Проверить две партии",c->verify(scene,c,null));
        KitchenPurchaseScene.open(scene);
        scene.client("Один фермер предлагает две культуры",()->{
            var rows=page().getList("Offers",Tag.TAG_COMPOUND);
            first=rows.getCompound(0).copy();
            second=rows.getCompound(1).copy();
            scene.check("Предложения совпадают с выкладкой",rows.size()==2 && matches(first) && matches(second)
                    && !first.getUUID("Lot").equals(second.getUUID("Lot")));
        });
        scene.ticks(5).shot("first");
        step(scene,"Оценить первую партию",()->press("farm_quote"),"FARM_QUOTE");
        scene.client("Без подписи",()->quote(scene,first,1));
        step(scene,"Вернуться к списку",()->press("advance_edit"),"FARM_LIST");
        scene.client("Листать и выбрать две единицы из второй партии",()->{
            var rows=page().getList("Offers",Tag.TAG_COMPOUND);
            scene.check("Порядок не изменён",rows.getCompound(0).equals(first) && rows.getCompound(1).equals(second));
            click("+1");click("→");click("←");click("→");click("+1");
        });
        scene.ticks(5).shot("second");
        step(scene,"Сверить вторую партию",()->press("farm_quote"),"FARM_QUOTE");
        scene.client("Сумма и номер партии",()->quote(scene,second,2));
        scene.ticks(5).shot("quote");
        step(scene,"Заказать с доставкой",()->press("farm_sign"),"FARM_LIST");
        scene.client("В книге появился рейс",()->scene.check("Есть номер и доступна отмена",page().hasUUID("Order")
                && page().getBoolean("Cancellable") && button("farm_cancel")!=null));
        scene.server("Бронь затронула только выбранную партию",c->verify(scene,c,second.getUUID("Lot")));
        scene.ticks(5).shot("reserved");
        scene.start();
    }
}
