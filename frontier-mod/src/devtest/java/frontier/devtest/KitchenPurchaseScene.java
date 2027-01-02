package frontier.devtest;

import frontier.*;
import frontier.client.FactoriaCoreScreen;
import java.util.UUID;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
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

/** Real book packets. Leave a quote unsigned and schedule next period's tax through a separate confirmation. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class KitchenPurchaseScene {
    private static final String NAME="frontier-purchase-ui18";
    private static KitchenK18Scene.Station station;
    private static BlockPos book,farm;
    private static UUID farmer,lot;
    private static long period;

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested(NAME)) event.enqueueWork(()->Scene.launch(KitchenPurchaseScene::start));
    }

    record Market(BlockPos store,BlockPos farm,UUID farmer,ItemStack harvest) {
        void offer(Scene.Ctx c) {
            var chest=(ChestBlockEntity)c.level().getBlockEntity(farm);
            chest.setItem(0,harvest.copyWithCount(4));
        }
    }

    static void prepare(Scene.Ctx c) {
        station=KitchenK18Scene.prepareKitchen(c);
        book=station.book();
        farm=book.offset(1,-1,-7);
        var home=farm.offset(-4,0,-2);
        var town=SettlementService.context(c.player(),book,true);
        var bed=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
        c.level().setBlock(home,bed.setValue(BedBlock.PART,BedPart.FOOT),2);
        c.level().setBlock(home.east(),bed.setValue(BedBlock.PART,BedPart.HEAD),2);
        SettlementService.registerHome(town,home);
        c.set(farm,Blocks.CHEST.defaultBlockState());
        farmer=SettlementService.approveFarm(town,home,farm);
    }

    static Market counter(Scene scene,Scene.Ctx c) {
        var town=SettlementService.context(c.player(),book,true);
        scene.check("Фермер заселился",town.town().independent(farmer)!=null);
        DiningRoom.configure(c.player(),town.town().id(),station.cook(),station.store(),DiningRoom.revision(c.level()),true);
        MunicipalAdvance.issue(town,station.cook(),64);
        MunicipalAdvance.issue(town,station.keeper(),64);
        c.player().teleportTo(c.level(),book.getX()+.5,book.getY()-1,book.getZ()-2.5,0,0);
        return new Market(station.store(),farm,farmer,station.harvest());
    }

    private static void audit(Scene scene,Scene.Ctx c) {
        var market=FarmMarket.view(c.level(),farmer);
        var till=(ChestBlockEntity)c.level().getBlockEntity(station.store());
        scene.check("В продаже 4 кочана, в кассе 7 spur без движения",market!=null && market.free()==4
                && market.reserved()==0 && market.revenue()==0 && market.rateBps()==1000
                && till.countItem(SupplyTest.item("numismatics:spur").getItem())==7
                && !till.getPersistentData().contains("FrontierKitchenPurchase"));
    }

    private static void plusOne() {
        var screen=mc().screen;
        var b=screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(v->v.visible && v.active && v.getMessage().getString().equals("+1")).findFirst().orElseThrow();
        if (!screen.mouseClicked(b.getX()+4,b.getY()+5,0)) throw new AssertionError("+1");
    }

    static void open(Scene scene) {
        scene.server("Открыть книгу поселения",c->c.level().getBlockState(book).useWithoutItem(c.level(),c.player(),
                new BlockHitResult(Vec3.atCenterOf(book),Direction.NORTH,book,false)));
        scene.until("Книга доступна",200,()->mc().screen instanceof FactoriaCoreScreen s && s.getMenu().accessGranted());
        step(scene,"Кухня",()->press("kitchen"),"KITCHENS");
        step(scene,"Предложения",()->press("farm_orders"),"FARM_LIST");
    }

    private static void start() {
        var scene=new Scene(NAME).area(25,19).gui(true);
        scene.server("Кухня, кладовщик и хозяйство",KitchenPurchaseScene::prepare);
        scene.ticks(120).server("Открыть прилавок, выдать авансы и выставить излишки",c->counter(scene,c).offer(c));
        scene.ticks(80).server("Дождаться выкладки",c->audit(scene,c));
        open(scene);
        scene.client("Выбрать два кочана",()->{
            var offers=page().getList("Offers",Tag.TAG_COMPOUND);
            var row=offers.getCompound(0);
            scene.check("Доступна одна партия капусты",offers.size()==1 && row.getUUID("Farmer").equals(farmer)
                    && row.getLong("Work")==farm.asLong() && row.getString("Item").equals("tfc:food/cabbage")
                    && row.getInt("Available")==4 && row.getLong("Unit")==3 && button("farm_sign")==null);
            lot=row.getUUID("Lot");
            plusOne();
        });
        scene.ticks(6).shot("offer");
        step(scene,"Сверить цену и доставку",()->press("farm_quote"),"FARM_QUOTE");
        scene.client("Проверить предложение",()->{
            var q=page().getCompound("Quote");
            scene.check("Два кочана за 6 spur, ещё нужна подпись",q.getUUID("Lot").equals(lot)
                    && q.getInt("Count")==2 && q.getLong("Unit")==3 && page().getLong("Signature")!=0
                    && button("farm_sign")!=null && button("farm_quote")==null);
        });
        scene.ticks(6).shot("quote");
        step(scene,"Выйти без подписи",()->press("back"),"KITCHENS");
        scene.server("Смета не бронирует товар",c->audit(scene,c));
        scene.client("К книге поселения",()->press("back"));
        step(scene,"Налог на хозяйства",()->press("tax_open"),"FARM_TAX_VIEW");
        scene.client("Начальная ставка",()->{
            period=page().getLong("Period");
            scene.check("Действует 10 %, изменение не назначено",page().getInt("Rate")==1000
                    && page().getInt("NextRate")==-1 && page().getLong("Signature")!=0 && button("tax_review")==null);
        });
        scene.ticks(6).shot("tax");
        scene.client("Повысить на один процентный пункт",()->{
            plusOne();
            press("tax_review");
            scene.check("Изменение требует подтверждения",button("confirm")!=null && button("advance_edit")!=null);
        });
        step(scene,"Утвердить новую ставку",()->press("confirm"),"FARM_TAX_SET");
        scene.client("Новая ставка действует со следующего периода",()->scene.check("Сейчас 10 %, далее 11 %",
                page().getLong("Period")==period && page().getInt("Rate")==1000 && page().getInt("NextRate")==1100
                        && !page().contains("Signature") && button("confirm")==null));
        scene.ticks(6).shot("next");
        step(scene,"Перечитать ставку",()->press("refresh"),"FARM_TAX_VIEW");
        scene.client("Налог сохранён",()->scene.check("Новая ставка отложена",page().getInt("NextRate")==1100
                && page().getInt("Rate")==1000 && page().getLong("Signature")!=0));
        scene.server("Продажа текущего периода не изменилась",c->audit(scene,c));
        scene.start();
    }
}
