package frontier.devtest;

import frontier.*;
import frontier.client.FactoriaCoreScreen;
import frontier.client.LandBookScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import tfc.stand.scene.Scene;

/** Dedicated disposable client world. Exercise the normal menu, network round trip and survival use packet. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class LandBookScene {
    private static BlockPos book,site,field;
    private static volatile boolean blockedClick;
    @SubscribeEvent public static void setup(FMLClientSetupEvent e) {
        if (Scene.requested("frontier-land-book")) e.enqueueWork(()->{
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST,true,LandBookScene::observed);
            Scene.launch(LandBookScene::start);
        });
    }
    private static Minecraft mc(){return Minecraft.getInstance();}
    private static boolean ready(String action) {
        if (!(mc().screen instanceof LandBookScreen s)) return false;
        var page=s.getMenu().landPage();
        return page!=null && page.getBoolean("Success") && action.equals(page.getString("Action"));
    }
    private static void press(String key) {
        var label=Component.translatable("frontier.land."+key).getString();
        var button=mc().screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.visible && b.active && b.getMessage().getString().equals(label))
                .findFirst().orElseThrow(()->new AssertionError("button "+key));
        button.onPress();
    }
    private static void choose(int dx,int dz,int key) {
        var screen=mc().screen;
        if (!screen.mouseClicked((screen.width-312)/2+8+(10+dx)*7+3,
                (screen.height-230)/2+29+(10+dz)*7+3,key)) throw new AssertionError("map click");
    }
    private static void click(BlockPos p) {
        var hit=new BlockHitResult(Vec3.atBottomCenterOf(p),Direction.UP,p.below(),false);
        if (mc().player.isCreative() || !mc().player.getMainHandItem().is(Items.CHEST))
            throw new AssertionError("survival chest required");
        mc().gameMode.useItemOn(mc().player,InteractionHand.MAIN_HAND,hit);
    }
    public static void observed(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock e) {
        if (field!=null && !e.getLevel().isClientSide() && e.getPos().equals(field.below())
                && e.getItemStack().is(Items.CHEST)) blockedClick=true;
    }
    private static void start(){
        var scene=new Scene("frontier-land-book").area(21,19).gui(true);
        scene.server("подготовка действующей фактории",c->{
            book=c.at(0,12,0);
            site=book.offset(6,-1,-5);field=book.offset(-6,-1,-5);
            for (var p:BlockPos.betweenClosed(book.offset(-10,-3,-10),book.offset(20,-2,10)))
                c.level().setBlock(p,Blocks.STONE.defaultBlockState(),2);
            c.player().teleportTo(c.level(),book.getX()+.5,book.getY(),book.getZ()-4.5,0,10);
            Wave3Post.seed(c.level(),c.player(),book);
            for (var p:BlockPos.betweenClosed(site.west(),site.east()))
                c.level().setBlock(p,Blocks.BARREL.defaultBlockState(),3);
        });
        scene.ticks(20).server("открыть штатное меню",c->
                c.level().getBlockState(book).useWithoutItem(c.level(),c.player(),
                    new BlockHitResult(Vec3.atCenterOf(book),Direction.UP,book,false)));
        scene.until("клиент получил меню",200,()->mc().screen instanceof FactoriaCoreScreen s && s.getMenu().accessGranted());
        scene.client("войти в ведомость",()->press("open"));
        scene.until("первоначальная карта",200,()->ready("READ"));
        scene.ticks(8).shot("proposal");
        scene.client("сдвинуть первый угол",()->{choose(-8,-8,0);press("preview");});
        scene.until("предварительная проверка",200,()->ready("PREVIEW"));
        scene.server("примерка не занимает землю",c->{
            var town=SettlementService.context(c.player(),book,true).town();
            scene.check("участок свободен",!Territory.get(c.level()).bounded(town.id())
                    && LandSurvey.get(c.level()).at(site)==null);
        });
        scene.client("утвердить проверенный участок",()->{press("found");press("confirm");});
        scene.until("граница утверждена",200,()->ready("FOUND"));
        scene.server("проверить площадь",c->{
            var town=SettlementService.context(c.player(),book,true).town();
            scene.check("18 на 18",Territory.get(c.level()).area(town.id())==324);
            var core=(FactoriaCoreBlockEntity)c.level().getBlockEntity(book);
            var original=core.marketZone();
            try {
                core.setMarketZone(MarketZone.fromCorners(book.offset(10,-2,-5),book.offset(13,-2,-2),book));
                throw new AssertionError("market outside boundary");
            } catch (ZoneRejectedException denied) {
                scene.check("прежний рынок",denied.error()==ZoneError.LAND && original.equals(core.marketZone())
                        && original.equals(MarketZoneRegistry.get(c.level()).zoneAt(book)));
            }
        });
        scene.client("найти три бочки",()->{choose(6,-5,0);press("inspect");});
        scene.until("карточка находки",200,()->ready("INSPECT")
                && ((LandBookScreen)mc().screen).getMenu().landPage().hasUUID("Finding"));
        scene.ticks(8).shot("found");
        scene.client("выделить среднюю бочку как мастерскую",()->{
            choose(6,-5,0);choose(6,-5,1);
            press("use1");press("use2");press("revise");press("confirm");
        });
        scene.until("ручная правка принята",200,()->ready("REVISE"));
        scene.server("защита оставшихся частей",c->{
            var survey=LandSurvey.get(c.level());
            scene.check("выделена мастерская",survey.at(site).reviewed() && survey.at(site).use()==LandSurvey.Use.WORKSHOP);
            scene.check("левый и правый объекты",!survey.at(site.west()).reviewed()
                    && !survey.at(site.east()).id().equals(survey.at(site.west()).id()));
            var town=SettlementService.context(c.player(),book,true).town();
            Territory.get(c.level()).field(town.id(),town.owner(),town.owner(),java.util.List.of(field.below()),null,true);
        });
        scene.client("обновить",()->press("refresh"));
        scene.until("карта обновлена",200,()->ready("READ"));
        scene.ticks(8).shot("corrected");
        scene.client("попытка перекрыть поле",()->{press("tab3");choose(-6,-6,0);press("plan");});
        scene.until("пересечение с полем",200,()->ready("PLAN")
                && ((LandBookScreen)mc().screen).getMenu().landPage().getInt("Issues")>0);
        scene.ticks(8).shot("conflicts");
        // The post itself occupies part of the northern strip. Check the entire
        // southern footprint and entrance independently of the client response.
        scene.server("контроль свободного объёма",c->{
            var sample=WarehousePlan.preview(c.player(),book,book.offset(4,-1,5),Direction.NORTH);
            scene.check(sample.summary(),sample.clear() && sample.cells().size()==174);
        });
        scene.client("перенести на свободную землю",()->{choose(4,5,0);press("plan");});
        scene.until("свободная площадка",200,()->ready("PLAN")
                && ((LandBookScreen)mc().screen).getMenu().landPage().getInt("Issues")==0);
        scene.ticks(2).client("бронировать",()->{press("book");press("confirm");});
        scene.until("бронь получена",200,()->ready("BOOK"));
        scene.server("проверить размер",c->scene.check("объём 174",Territory.get(c.level())
                .at(book.offset(4,-1,5)).cells().size()==174));
        scene.client("проверить бронь",()->press("plan"));
        scene.until("бронь видна владельцу",200,()->ready("PLAN")
                && ((LandBookScreen)mc().screen).getMenu().landPage().hasUUID("Booking"));
        scene.ticks(2).client("освободить нетронутую площадку",()->{press("withdraw");press("confirm");});
        scene.until("отмена брони",200,()->ready("WITHDRAW"));
        scene.server("участки раздельны",c->scene.check("поле осталось",Territory.get(c.level())
                .at(book.offset(4,-1,5))==null && Territory.get(c.level()).at(field)!=null));
        scene.client("закрыть меню",()->{mc().screen.onClose();mc().screen.onClose();});
        scene.ticks(12).server("игрок в выживании",c->{
            c.player().setGameMode(GameType.SURVIVAL);
            c.player().teleportTo(c.level(),field.getX()+1.5,field.getY(),field.getZ()+2.5,180,48);
            c.player().setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
            c.player().inventoryMenu.broadcastChanges();
        });
        scene.until("предмет в руке",200,()->!mc().player.isCreative() && mc().player.getMainHandItem().is(Items.CHEST));
        scene.ticks(6).client("установка на поле",()->click(field));
        scene.ticks(20).server("отказ без расхода",c->scene.check("поле защищено",blockedClick
                && c.level().isEmptyBlock(field) && c.player().getMainHandItem().getCount()==1));
        scene.client("тот же сундук у клиента",()->{
            var hand=mc().player.getMainHandItem();
            scene.check("виден один сундук после отказа",hand.is(Items.CHEST) && hand.getCount()==1
                    && mc().level.isEmptyBlock(field));
        });
        scene.client("установка рядом",()->click(field.east(2)));
        scene.ticks(20).server("установка подтверждена сервером",c->scene.check("установлен один сундук",
                c.level().getBlockState(field.east(2)).is(Blocks.CHEST) && c.level().isEmptyBlock(field)
                && c.player().getMainHandItem().isEmpty()));
        scene.start();
    }
}
