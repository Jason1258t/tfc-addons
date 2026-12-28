package frontier.devtest;

import frontier.SettlementService;
import frontier.Territory;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import tfc.stand.scene.Scene;

import static net.minecraft.world.InteractionHand.*;

/** A survival client's predicted last item and both halves of a bed crossing a field edge. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class FieldHandsScene {
    private static BlockPos site;
    private static UUID owner,parcel;
    private static volatile boolean box,bed;

    @SubscribeEvent public static void setup(FMLClientSetupEvent e) {
        if (Scene.requested("frontier-field-hands")) e.enqueueWork(()->{
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST,true,FieldHandsScene::placed);
            Scene.launch(FieldHandsScene::start);
        });
    }

    private static void placed(BlockEvent.EntityPlaceEvent event) {
        if (!event.isCanceled() || !(event.getEntity() instanceof ServerPlayer player)
                || !player.getUUID().equals(owner)) return;
        if (event instanceof BlockEvent.EntityMultiPlaceEvent multi) {
            var cells=multi.getReplacedBlockSnapshots();
            if (cells.stream().anyMatch(s->s.getPos().equals(site.south()))
                    && cells.stream().anyMatch(s->s.getPos().equals(site))
                    && player.getMainHandItem().is(Items.RED_BED)) bed=true;
        } else if (site.equals(event.getPos()) && player.getOffhandItem().is(Items.SHULKER_BOX)) box=true;
    }

    private static Minecraft mc() { return Minecraft.getInstance(); }

    private static void click(BlockPos p,InteractionHand hand) {
        if (mc().player.isCreative() || mc().player.getDirection()!=Direction.NORTH)
            throw new AssertionError("survival facing north");
        var hit=new BlockHitResult(Vec3.atBottomCenterOf(p),Direction.UP,p.below(),false);
        mc().gameMode.useItemOn(mc().player,hand,hit);
    }

    private static boolean intact(Level level,Player player,boolean placingBed,boolean success) {
        var hand=player.getItemInHand(placingBed?MAIN_HAND:OFF_HAND);
        var other=player.getItemInHand(placingBed?OFF_HAND:MAIN_HAND);
        return !player.isCreative() && other.is(Items.STICK) && other.getCount()==3
                && (success ? hand.isEmpty() : hand.is(placingBed?Items.RED_BED:Items.SHULKER_BOX) && hand.getCount()==1)
                && level.isEmptyBlock(site) && level.isEmptyBlock(site.south())
                && level.getBlockState(site.below()).is(Blocks.DIRT)
                && (placingBed || success ? level.getBlockState(site.east(2)).is(Blocks.SHULKER_BOX)
                        : level.isEmptyBlock(site.east(2)))
                && (placingBed && success ? level.getBlockState(site.west(2)).is(Blocks.RED_BED)
                        && level.getBlockState(site.west(2).south()).is(Blocks.RED_BED)
                        : level.isEmptyBlock(site.west(2)) && level.isEmptyBlock(site.west(2).south()));
    }

    private static void verify(Scene scene,boolean placingBed,boolean success) {
        String action=(placingBed?"Кровать":"Ящик")+(success?" рядом":" на поле");
        scene.ticks(20).server(action+" · сервер",c->{
            var field=Territory.get(c.level()).at(site);
            scene.check("Защита и права",box && (!placingBed || bed) && field!=null && field.id().equals(parcel)
                    && field.state()==Territory.State.ACTIVE && field.owner().equals(owner));
            scene.check("Блоки и обе руки на сервере",intact(c.level(),c.player(),placingBed,success));
        });
        scene.client(action+" · клиент",()->scene.check("Блоки и обе руки на клиенте",
                intact(mc().level,mc().player,placingBed,success)));
    }

    private static void start() {
        var scene=new Scene("frontier-field-hands").area(21,19).gui(true);
        scene.server("Фактория и участок",c->{
            var book=c.at(0,12,0);
            site=book.offset(-6,-1,-5);
            for (var p:BlockPos.betweenClosed(book.offset(-10,-3,-10),book.offset(20,-2,10)))
                c.level().setBlock(p,Blocks.STONE.defaultBlockState(),2);
            c.player().teleportTo(c.level(),book.getX()+.5,book.getY(),book.getZ()-4.5,0,10);
            Wave3Post.seed(c.level(),c.player(),book);
            var town=SettlementService.context(c.player(),book,true).town().id();
            var land=Territory.get(c.level());
            land.found(town,book.offset(-9,0,-9),book.offset(9,0,9));
            c.level().setBlock(site.below(),Blocks.DIRT.defaultBlockState(),3);
            owner=c.player().getUUID();
            parcel=land.field(town,owner,owner,List.of(site.below()),null,true);
        });
        scene.ticks(10).server("Выживание, ящик во второй руке",c->{
            c.player().setGameMode(GameType.SURVIVAL);
            c.player().teleportTo(c.level(),site.getX()+.5,site.getY(),site.getZ()+3.5,180,40);
            c.player().setItemInHand(MAIN_HAND,new ItemStack(Items.STICK,3));
            c.player().setItemInHand(OFF_HAND,new ItemStack(Items.SHULKER_BOX));
            c.player().inventoryMenu.broadcastChanges();
        });
        scene.until("Один ящик",200,()->mc().player.getDirection()==Direction.NORTH
                && intact(mc().level,mc().player,false,false));
        scene.ticks(6).client("Ящик второй рукой на грядку",()->click(site,OFF_HAND));
        verify(scene,false,false);
        scene.shot("offhand");
        scene.client("Тот же ящик рядом",()->click(site.east(2),OFF_HAND));
        verify(scene,false,true);
        scene.server("Кровать в основной руке",c->{
            c.player().setItemInHand(MAIN_HAND,new ItemStack(Items.RED_BED));
            c.player().setItemInHand(OFF_HAND,new ItemStack(Items.STICK,3));
            c.player().inventoryMenu.broadcastChanges();
        });
        scene.until("Одна кровать",200,()->intact(mc().level,mc().player,true,false));
        scene.ticks(6).client("Изголовье пересекает границу",()->click(site.south(),MAIN_HAND));
        verify(scene,true,false);
        scene.client("Обе половины рядом",()->click(site.west(2).south(),MAIN_HAND));
        verify(scene,true,true);
        scene.shot("beside");
        scene.start();
    }
}
