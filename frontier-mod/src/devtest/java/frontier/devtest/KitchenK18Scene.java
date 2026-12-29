package frontier.devtest;

import frontier.*;
import frontier.client.FactoriaCoreScreen;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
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
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.common.NeoForge;
import tfc.stand.scene.Scene;

import static frontier.devtest.SupplyTest.item;

/** Integrated client. A real municipal trip terminates at the pantry, never at the counter. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class KitchenK18Scene {
    private static final UUID SHIPMENT=new UUID(18,1);
    private static final String CABBAGE="tfc:food/cabbage", SPUR="numismatics:spur";
    private static BlockPos book,store,pantry,source;
    private static UUID cook,keeper;
    private static volatile String receipt;
    private static volatile long date;

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested("frontier-k18")) event.enqueueWork(()->{
            NeoForge.EVENT_BUS.addListener(KitchenK18Scene::message);
            Scene.launch(KitchenK18Scene::start);
        });
    }

    private static void message(ClientChatReceivedEvent.System event) {
        var line=event.getMessage().getString();
        if (line.contains("дата TFC") && line.contains("Принять на кухню")) receipt=line;
    }

    private static Minecraft mc() { return Minecraft.getInstance(); }

    private static Button button(String key) {
        if (mc().screen==null) return null;
        var label=Component.translatable("frontier.land."+key).getString();
        return mc().screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.visible && b.active && b.getMessage().getString().equals(label)).findFirst().orElse(null);
    }

    static void press(String key) {
        var b=button(key);
        if (b==null || b.getMessage().getString().startsWith("frontier.land.")
                || mc().font.width(b.getMessage())>b.getWidth()-6 || b.getX()<0 || b.getY()<0
                || b.getX()+b.getWidth()>mc().screen.width || b.getY()+b.getHeight()>mc().screen.height
                || !mc().screen.mouseClicked(b.getX()+4,b.getY()+5,0)) throw new AssertionError("button "+key);
    }

    private static ChestBlockEntity chest(Scene.Ctx c,BlockPos pos) {
        return (ChestBlockEntity)c.level().getBlockEntity(pos);
    }

    private static UUID hire(Scene.Ctx c,String role,BlockPos home,BlockPos work) {
        var bed=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
        c.level().setBlock(home,bed.setValue(BedBlock.PART,BedPart.FOOT),2);
        c.level().setBlock(home.east(),bed.setValue(BedBlock.PART,BedPart.HEAD),2);
        var town=SettlementService.context(c.player(),book,true);
        SettlementService.registerHome(town,home);
        var job=SettlementService.vacancy(town,role,home,work);
        var npc=SettlementService.invite(town,job.id());
        SettlementService.hire(town,npc);
        return npc;
    }

    private static void approach(Scene.Ctx c) {
        c.player().teleportTo(c.level(),pantry.getX()+1.5,pantry.getY(),pantry.getZ()+2.5,153.4f,25);
    }

    record Station(BlockPos book,BlockPos store,UUID cook,UUID keeper,ItemStack harvest) {}

    static Station prepareKitchen(Scene.Ctx c) {
        // Align the K17 layout to two chunks on the cleared platform around this world's actual spawn.
        var base=new BlockPos((c.origin().getX()-8)&~15,c.origin().getY()+10,(c.origin().getZ()+4)&~15);
        book=base.offset(6,1,11);
        store=base.offset(25,0,7);
        pantry=store.west(2);
        source=base.offset(14,0,11);
        var pot=store.north(4);
        var till=base.offset(2,0,4);
        for (var p:BlockPos.betweenClosed(base.offset(0,-1,-3),base.offset(31,-1,15)))
            c.level().setBlock(p,Blocks.STONE.defaultBlockState(),2);
        approach(c);
        StandCalendar.set(c.level(),1200);
        Wave3Post.seed(c.level(),c.player(),book);
        LandCommand.found(c.player(),book,base.north(3),base.offset(31,0,15));
        var town=SettlementService.context(c.player(),book,true);
        town.core().setSchedule(c.level().getGameTime()+48000,c.level().getGameTime()+48000);
        for (var p:new BlockPos[]{till,source,pantry}) c.set(p,Blocks.CHEST.defaultBlockState());
        for (int i=0;i<3;i++) chest(c,till).setItem(i,item(SPUR).copyWithCount(64));
        SettlementService.bindTreasury(town,till);
        c.set(pot,BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:pot")).orElseThrow().defaultBlockState());
        c.player().setGameMode(GameType.SURVIVAL);
        c.player().setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
        PrivateEmployment.placeChest(town,store);
        c.player().inventoryMenu.broadcastChanges();
        cook=hire(c,"cook",store.west(5),pot);
        keeper=hire(c,"warehouse_keeper",base.offset(15,0,2),source);
        chest(c,store).setItem(20,item(SPUR).copyWithCount(7));
        var harvest=item(CABBAGE).copyWithCount(3);
        try {
            var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
            date=(long)calendar.getClass().getMethod("getTicks").invoke(calendar);
            Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                    .getMethod("setCreationDate",ItemStack.class,long.class).invoke(null,harvest,date);
        } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
        return new Station(book,store,cook,keeper,harvest);
    }

    private static void prepare(Scene.Ctx c) {
        var harvest=prepareKitchen(c).harvest();
        chest(c,source).setItem(0,harvest);
        chest(c,pantry).setItem(0,harvest.copyWithCount(1));
    }

    private static void audit(Scene scene,Scene.Ctx c,boolean accepted) {
        var food=item(CABBAGE).getItem();
        var town=SettlementService.context(c.player(),book,true);
        scene.check("Накладная и остатки · "+accepted,CourierJob.status(c.player(),SHIPMENT).phase()==CourierJob.Phase.DONE
                && chest(c,source).countItem(food)==1 && chest(c,pantry).countItem(food)==(accepted?1:3)
                && chest(c,store).countItem(food)==(accepted?2:0)
                && chest(c,store).countItem(item(SPUR).getItem())==7 && SettlementService.balance(town)==192
                && KitchenJob.remainingOrders(c.level())==8192);
    }

    private static void inspect() {
        var actor=mc().player;
        if (!actor.getMainHandItem().isEmpty() || actor.isCreative()) throw new AssertionError("empty survival hand");
        actor.connection.send(new ServerboundPlayerCommandPacket(actor,ServerboundPlayerCommandPacket.Action.PRESS_SHIFT_KEY));
        var hit=new BlockHitResult(Vec3.atCenterOf(pantry).add(0,0,.4375),Direction.SOUTH,pantry,false);
        mc().gameMode.useItemOn(actor,InteractionHand.MAIN_HAND,hit);
        actor.connection.send(new ServerboundPlayerCommandPacket(actor,ServerboundPlayerCommandPacket.Action.RELEASE_SHIFT_KEY));
    }

    // Locate the actual visible glyphs in the chat widget. Do not construct a confirmation command.
    private static void accept() {
        var screen=(ChatScreen)mc().screen;
        var chat=mc().gui.getChat();
        for (int y=screen.height-24;y>=0;y-=3) for (int x=4;x<screen.width;x+=4) {
            var style=chat.getClickedComponentStyleAt(x,y);
            var click=style==null?null:style.getClickEvent();
            if (click!=null && click.getAction()==ClickEvent.Action.RUN_COMMAND
                    && click.getValue().startsWith("/frontier-kitchen receive ") && screen.mouseClicked(x,y,0)) return;
        }
        throw new AssertionError("no visible confirmation");
    }

    private static void start() {
        var scene=new Scene("frontier-k18").area(25,19).gui(true);
        scene.server("Пост, именной прилавок, повар и кладовщик",KitchenK18Scene::prepare);
        scene.ticks(65).server("Городской рейс в отдельную кладовую",c->{
            var town=SettlementService.context(c.player(),book,true);
            DiningRoom.configure(c.player(),town.town().id(),cook,store,DiningRoom.revision(c.level()),true);
            CourierJob.assign(c.player(),book,SHIPMENT,keeper,pantry,2);
        });
        scene.ticks(600).server("Поставка без приёмки",c->{
            audit(scene,c,false);
            c.player().teleportTo(c.level(),book.getX()+.5,book.getY()-1,book.getZ()-2.5,0,0);
        });
        scene.ticks(12).server("Открыть книгу поселения",c->c.level().getBlockState(book).useWithoutItem(c.level(),c.player(),
                new BlockHitResult(Vec3.atCenterOf(book),Direction.NORTH,book,false)));
        scene.until("Книга доступна",200,()->mc().screen instanceof FactoriaCoreScreen s && s.getMenu().accessGranted());
        scene.client("Войти в кухню",()->press("kitchen"));
        scene.until("Открытый прилавок",200,()->button("farm_visit")!=null && button("kitchen_mark_short")!=null);
        scene.ticks(6).shot("counter");
        scene.client("Выбрать прилавок",()->press("farm_visit"));
        scene.until("Книга закрыта",200,()->mc().screen==null && mc().player.containerMenu==mc().player.inventoryMenu);
        scene.server("Подойти к двум сундукам",c->{audit(scene,c,false);approach(c);});
        scene.ticks(15).client("Осмотреть кладовую",KitchenK18Scene::inspect);
        scene.until("Накладная у игрока",200,()->receipt!=null && receipt.contains("×2") && receipt.contains(Long.toString(date))
                && receipt.contains(pantry.toShortString()) && receipt.contains(store.toShortString()));
        scene.server("До подписи ничего не перенесено",c->audit(scene,c,false));
        scene.client("Открыть чат",()->mc().setScreen(new ChatScreen("")));
        scene.ticks(6).shot("waybill");
        scene.client("Нажать ссылку в накладной",KitchenK18Scene::accept);
        scene.ticks(15).server("Приёмка без варки и списаний",c->audit(scene,c,true));
        scene.shot("accepted");
        scene.start();
    }
}
