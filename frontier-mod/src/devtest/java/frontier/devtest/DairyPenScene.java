package frontier.devtest;

import frontier.DairyJob;
import frontier.LandBook;
import frontier.LandCommand;
import frontier.ResidentRoutinePolicy;
import frontier.SettlementService;
import frontier.client.FactoriaCoreScreen;
import frontier.client.LandBookScreen;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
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
import tfc.stand.scene.Scene;

import static frontier.devtest.KitchenK18Scene.press;
import static frontier.devtest.TankBookScene.*;

/** The owner draws and signs a pen in the integrated client. Freeze the meal break so a trip cannot race the UI. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class DairyPenScene {
    private static final String NAME="frontier-pen-ui18";
    private static BlockPos book,work,receiver,first,last;
    private static UUID worker,inside,outside,pen;
    private static ItemStack original;
    private static CompoundTag stale,active;
    private static LandBook.Request quote,stop;

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested(NAME)) event.enqueueWork(()->Scene.launch(DairyPenScene::start));
    }

    private static UUID cow(Scene.Ctx c,BlockPos pos) {
        var mob=(Mob)BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("tfc:cow")).orElseThrow().create(c.level());
        mob.setPos(Vec3.atBottomCenterOf(pos));
        mob.setNoAi(true);
        mob.setPersistenceRequired();
        if (!c.level().addFreshEntity(mob)) throw new AssertionError("cow spawn");
        try {
            var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
            long now=(long)calendar.getClass().getMethod("getTicks").invoke(calendar);
            var type=mob.getClass();
            var gender=type.getMethod("getGender").invoke(mob).getClass();
            type.getMethod("setGender",gender).invoke(mob,gender.getField("FEMALE").get(null));
            type.getMethod("setOldTick",long.class).invoke(mob,-1L);
            type.getMethod("setBirthTick",long.class).invoke(mob,now-10000000);
            type.getMethod("setProducedTick",long.class).invoke(mob,now-24000);
            type.getMethod("setFamiliarity",float.class).invoke(mob,0.3f);
            if (!(boolean)type.getMethod("isReadyForAnimalProduct").invoke(mob)) throw new AssertionError("not ready");
        } catch (ReflectiveOperationException e) {throw new IllegalStateException(e);}
        return mob.getUUID();
    }
    private static ChestBlockEntity chest(Scene.Ctx c,BlockPos pos) {
        return (ChestBlockEntity)c.level().getBlockEntity(pos);
    }
    private static void prepare(Scene.Ctx c) {
        var base=new BlockPos((c.origin().getX()-8)&~15,c.origin().getY()+10,(c.origin().getZ()+4)&~15);
        book=base.offset(6,1,11);
        work=base.offset(7,0,4);
        receiver=base.offset(14,0,11);
        // Deliberately reverse both axes. Both corners must survive the round trip in the original order.
        first=base.offset(15,0,6);
        last=base.offset(11,0,3);
        var home=base.offset(2,0,4);
        var treasury=base.offset(2,0,0);
        for (var p:BlockPos.betweenClosed(base.offset(0,-3,-3),base.offset(31,-1,15)))
            c.level().setBlock(p,Blocks.STONE.defaultBlockState(),2);
        c.player().teleportTo(c.level(),book.getX()+.5,book.getY(),book.getZ()-4.5,0,10);
        StandCalendar.set(c.level(),6000);
        Wave3Post.seed(c.level(),c.player(),book);
        LandCommand.found(c.player(),book,base.north(3),base.offset(31,0,15));
        var town=SettlementService.context(c.player(),book,true);
        town.core().setSchedule(c.level().getGameTime()+48000,c.level().getGameTime()+48000);
        c.set(treasury,Blocks.CHEST.defaultBlockState());
        chest(c,treasury).setItem(0,SupplyTest.item(SupplyTest.SPUR).copyWithCount(64));
        SettlementService.bindTreasury(town,treasury);
        var bed=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
        c.level().setBlock(home,bed.setValue(BedBlock.PART,BedPart.FOOT),2);
        c.level().setBlock(home.east(),bed.setValue(BedBlock.PART,BedPart.HEAD),2);
        SettlementService.registerHome(town,home);
        c.set(work,Blocks.CHEST.defaultBlockState());
        var vacancy=SettlementService.vacancy(town,"husbandry",home,work);
        worker=SettlementService.invite(town,vacancy.id());
        SettlementService.hire(town,worker);
        original=SupplyTest.item("tfc:wooden_bucket");
        original.set(DataComponents.CUSTOM_NAME,Component.literal("T18"));
        chest(c,work).setItem(0,original.copy());
        c.set(receiver,BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:wood/barrel/oak"))
                .orElseThrow().defaultBlockState());
        inside=cow(c,first);
        outside=cow(c,last.west());
        c.player().setGameMode(GameType.SURVIVAL);
    }
    private static void corner(BlockPos point,int key) {
        var screen=mc().screen;
        var center=BlockPos.of(page().getLong("Center"));
        int x=point.getX()-center.getX()+LandBook.R,z=point.getZ()-center.getZ()+LandBook.R;
        if (!(screen instanceof LandBookScreen) || point.getY()!=center.getY()
                || !screen.mouseClicked((screen.width-312)/2+8+x*7+3,(screen.height-230)/2+29+z*7+3,key))
            throw new AssertionError("map corner "+point);
    }
    private static void noAccess(Scene scene) {
        scene.check("Нет загонов и животных для разового поручения",page().contains("Pens",Tag.TAG_LIST)
                && page().getList("Pens",Tag.TAG_COMPOUND).isEmpty() && page().contains("Animals",Tag.TAG_LIST)
                && page().getList("Animals",Tag.TAG_COMPOUND).isEmpty() && button("dairy_quote")==null);
    }
    private static void verifyHerd(Scene scene) {
        var pens=page().getList("Pens",Tag.TAG_COMPOUND);
        var animals=page().getList("Animals",Tag.TAG_COMPOUND);
        scene.check("Один загон, корова на границе принадлежит стаду",pens.size()==1 && animals.size()==1
                && animals.getCompound(0).getUUID("Id").equals(inside) && animals.getCompound(0).getUUID("Worker").equals(worker));
        active=pens.getCompound(0);
        stop=LandBook.penStop(mc().player.containerMenu.containerId,active);
        scene.check("Тот же контур, бочка, работник и право остановки",active.getUUID("Pen").equals(pen)
                && !active.getString("Status").isBlank() && active.getInt("Cows")==1 && active.getInt("Ready")==1
                && stop!=null && stop.id().equals(worker) && stop.first().equals(first)
                && stop.last().equals(last) && stop.center().equals(receiver));
    }
    private static void start() {
        var scene=new Scene(NAME).area(25,19).gui(true);
        scene.server("Пост, животновод, две коровы и бочка",DairyPenScene::prepare);
        scene.ticks(30).server("Открыть книгу поселения",c->{
            scene.check("Перерыв, коровы по разные стороны границы",ResidentRoutinePolicy.get()
                    .phase(c.level().getDayTime()).activity()==ResidentRoutinePolicy.Activity.FOOD
                    && c.level().getEntity(inside).blockPosition().equals(first)
                    && c.level().getEntity(outside).blockPosition().equals(last.west()));
            c.level().getBlockState(book).useWithoutItem(c.level(),c.player(),
                    new BlockHitResult(Vec3.atCenterOf(book),Direction.UP,book,false));
        });
        scene.until("Книга доступна",200,()->mc().screen instanceof FactoriaCoreScreen s && s.getMenu().accessGranted());
        step(scene,"Земли",()->press("open"),"READ");
        scene.client("Углы загона",()->{corner(first,0);corner(last,1);});
        scene.ticks(6).shot("map");
        step(scene,"Назначение с карты",()->press("pen_open"),"DAIRY_LIST");
        scene.client("Работник и бочка без выбора животного",()->{
            noAccess(scene);
            scene.check("Предварительная проверка доступна",button("pen_quote")!=null && button("confirm")==null);
            quote=LandBook.penQuote(mc().player.containerMenu.containerId,first,last,worker,receiver);
        });
        scene.ticks(6).shot("choice");
        step(scene,"Проверить загон",()->press("pen_quote"),"PEN_QUOTE");
        scene.client("Границы и стадо в смете",()->{
            stale=page();
            scene.check("Готова только одна корова в контуре",LandBook.penApproval(quote,stale)!=null
                    && stale.getLong("Work")==work.asLong() && stale.getInt("Cows")==1 && stale.getInt("Ready")==1
                    && button("confirm")!=null);
        });
        scene.ticks(6).shot("quote");
        scene.server("Подменить ведро до подтверждения",c->chest(c,work).setItem(0,SupplyTest.item("tfc:wooden_bucket")));
        scene.client("Подтвердить прежние условия",()->press("confirm"));
        scene.until("Отказ по старой смете",200,()->page()!=null && page()!=stale && "PEN_ASSIGN".equals(page().getString("Action")));
        scene.ticks(5).client("Отказ закрывает подпись",()->scene.check("Есть причина, назначения нет",
                !page().getBoolean("Success") && !page().getString("Error").isBlank()
                && button("confirm")==null && button("refresh")!=null));
        scene.ticks(6).shot("stale");
        scene.server("Вернуть ведро",c->chest(c,work).setItem(0,original.copy()));
        step(scene,"Проверить отсутствие назначения",()->press("refresh"),"DAIRY_LIST");
        scene.client("Нет загонов",()->noAccess(scene));
        step(scene,"Новый расчёт",()->press("pen_quote"),"PEN_QUOTE");
        scene.client("Новая подпись",()->scene.check("Новые условия",LandBook.penApproval(quote,page())!=null
                && page().getLong("Signature")!=stale.getLong("Signature")));
        step(scene,"Подписать контур",()->press("confirm"),"PEN_ASSIGN");
        scene.client("Квитанция",()->{
            scene.check("Согласие принято",LandBook.penResult(quote,page(),true) && button("confirm")==null);
            pen=page().getUUID("Pen");
        });
        scene.ticks(6).shot("signed");
        step(scene,"Вернуться на карту",()->press("pen_return"),"READ");
        scene.client("В книгу поселения",()->press("back"));
        step(scene,"Коровы для разовой дойки",()->press("dairy_open"),"DAIRY_LIST");
        scene.client("Новый выбор",()->{
            verifyHerd(scene);
            scene.check("Разовая дойка доступна",button("dairy_quote")!=null && button("pen_manage")!=null);
        });
        scene.ticks(6).shot("single");
        step(scene,"Открыть загоны",()->press("pen_manage"),"DAIRY_LIST");
        scene.client("Статус",()->verifyHerd(scene));
        scene.ticks(6).shot("status");
        scene.client("Проверить последствия остановки",()->press("pen_stop"));
        scene.ticks(6).shot("stop");
        step(scene,"Вернуться без остановки",()->press("keeper_edit"),"DAIRY_LIST");
        scene.client("Действует прежний загон с новой подписью",()->{
            var old=stop;
            verifyHerd(scene);
            scene.check("Старая подпись заменена",old.revision()!=stop.revision());
            press("pen_stop");
        });
        step(scene,"Остановить автодойку",()->press("confirm"),"PEN_STOP");
        scene.client("Квитанция об остановке",()->scene.check("Отозван выбранный загон",
                LandBook.penStopped(stop,active,page()) && button("confirm")==null));
        scene.ticks(6).shot("released");
        step(scene,"Повторный осмотр",()->press("back"),"DAIRY_LIST");
        scene.client("После отзыва разовая дойка недоступна",()->noAccess(scene));
        scene.server("Рейс не начинался",c->scene.check("Ведро осталось на месте",
                DairyJob.get(c.level()).phase()==DairyJob.Phase.FREE && ItemStack.matches(chest(c,work).getItem(0),original)
                && c.level().getEntity(inside).blockPosition().equals(first)
                && c.level().getEntity(outside).blockPosition().equals(last.west())));
        scene.start();
    }
}
