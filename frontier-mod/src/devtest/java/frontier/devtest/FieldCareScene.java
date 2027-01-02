package frontier.devtest;

import frontier.*;
import frontier.client.FactoriaCoreScreen;
import java.util.UUID;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import tfc.stand.scene.Scene;

import static frontier.devtest.TankBookScene.*;

/** Two beds, one inlet. Use the same map clicks for mixed crops and for ordering work on empty soil. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class FieldCareScene {
    private static BlockPos book,first,last,valve,farm;
    private static UUID farmer;

    @SubscribeEvent public static void setup(FMLClientSetupEvent e) {
        if (Scene.requested("frontier-t18-care")) e.enqueueWork(()->Scene.launch(()->start(false)));
        if (Scene.requested("frontier-t18-layout")) e.enqueueWork(()->Scene.launch(FieldCareScene::layout));
        if (Scene.requested("frontier-t18-plant")) e.enqueueWork(()->Scene.launch(()->start(true)));
    }

    private static void prepare(Scene.Ctx c) {
        var base=new BlockPos((c.origin().getX()-8)&~15,c.origin().getY()+10,(c.origin().getZ()+4)&~15);
        book=base.offset(6,1,11);
        first=book.offset(6,-2,-5);
        last=first.east(2);
        valve=last.east();
        farm=base.offset(7,0,4);
        var home=base.offset(2,0,4);
        for (var p:BlockPos.betweenClosed(base.offset(0,-3,-3),base.offset(31,-1,15)))
            c.level().setBlock(p,Blocks.STONE.defaultBlockState(),2);
        c.player().teleportTo(c.level(),farm.getX()+.5,farm.getY(),farm.getZ()-1.5,0,10);
        StandCalendar.set(c.level(),1200);
        Wave3Post.seed(c.level(),c.player(),book);
        LandCommand.found(c.player(),book,base.north(3),base.offset(31,0,15));
        var town=SettlementService.context(c.player(),book,true);
        town.core().setSchedule(c.level().getGameTime()+48000,c.level().getGameTime()+48000);
        var bed=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
        c.level().setBlock(home,bed.setValue(BedBlock.PART,BedPart.FOOT),2);
        c.level().setBlock(home.east(),bed.setValue(BedBlock.PART,BedPart.HEAD),2);
        SettlementService.registerHome(town,home);
        c.set(farm,Blocks.CHEST.defaultBlockState());
        FreeFarmCounter.rate(c.player(),book,1000);
        farmer=SettlementService.approveFarm(town,home,farm);
        c.player().setGameMode(GameType.SURVIVAL);
    }

    private static void sow(Scene.Ctx c,BlockPos bed,String crop) {
        var owner=c.player();
        owner.setItemInHand(InteractionHand.MAIN_HAND,SupplyTest.item("tfc:seeds/"+crop));
        owner.gameMode.useItemOn(owner,c.level(),owner.getMainHandItem(),InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(bed).add(0,.4375,0),Direction.UP,bed,false));
        var state=c.level().getBlockState(bed.above());
        if (!owner.getMainHandItem().isEmpty() || !BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString()
                .equals("tfc:crop/"+crop)) throw new AssertionError("sowing "+crop);
    }

    private static void select(BlockPos point,int key) {
        var screen=mc().screen;
        var center=BlockPos.of(page().getLong("Center"));
        int x=point.getX()-center.getX()+LandBook.R,z=point.getZ()-center.getZ()+LandBook.R;
        if (point.getY()!=center.getY() || !screen.mouseClicked((screen.width-312)/2+8+x*7+3,
                (screen.height-230)/2+29+z*7+3,key)) throw new AssertionError("map "+point);
    }

    private static void click(int row,String label) {
        var screen=mc().screen;
        var b=screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(v->v.visible && v.active && v.getY()==(screen.height-230)/2+row
                        && label.equals(v.getMessage().getString())).findFirst().orElseThrow();
        if (!screen.mouseClicked(b.getX()+4,b.getY()+4,0)) throw new AssertionError(label+" at "+row);
    }

    private static void checkField(Scene scene) {
        var care=page().getCompound("FieldCare");
        scene.check("Обе грядки и вентиль",care.getInt("Beds")==2 && care.getLong("Pos")==first.asLong()
                && care.getLong("Outlet")==valve.asLong() && button("field_title")!=null
                && care.getString("Irrigation").equals("Автополив выключен")
                && care.getString("Irrigation").equals(page().getString("Message")));
    }

    private static void planting(Scene scene) {
        scene.ticks(30).server("Дождаться осмотра фермером",c->scene.check("Поле готово",
                Earthworks.status(c.player(),book,farmer,false).contains("Готово")));
        step(scene,"Открыть поле",()->press("care_field"),"INSPECT");
        scene.client("Поручение из осмотра",()->{
            checkField(scene);
            press("plant_title");
            for (int i=1;i<16;i++) click(51,"+1");
            for (int i=16;i>3;i--) click(51,"−1");
        });
        scene.ticks(6).shot("cycles");
        step(scene,"Смета на три сбора",()->press("plant_quote"),"PLANT_QUOTE");
        scene.client("Проверить смету",()->scene.check("Две грядки, три сбора с каждой",
                page().getInt("Beds")==2 && page().getInt("Cycles")==3 && page().getLong("Work")==farm.asLong()
                        && page().getLong("Pos")==first.asLong() && button("plant_sign")!=null));
        scene.ticks(6).shot("cost");
        step(scene,"Отказаться до подписи",()->press("back"),"INSPECT");
        scene.server("Отказ не создаёт заказа",c->scene.check("Поручений нет",FieldWork.planView(c.level(),farmer)==null));
        step(scene,"Открыть прогноз",()->press("field_title"),"FIELD_FORECAST");
        step(scene,"Повторить смету из прогноза",()->{
            press("plant_title");
            click(51,"+1");click(51,"+1");
            press("plant_quote");
        },"PLANT_QUOTE");
        step(scene,"Подписать посев",()->press("plant_sign"),"PLANT_ASSIGN");
        scene.client("Заказ принят",()->scene.check("Кнопка возврата",page().hasUUID("Order")
                && button("care_field")!=null && button("plant_sign")==null));
        scene.ticks(6).shot("signed");
        scene.server("Сверить план",c->{
            var plan=FieldWork.planView(c.level(),farmer);
            scene.check("Циклы и грядки",plan!=null && plan.cycles()==3 && plan.plots().size()==2
                    && plan.plots().getFirst().soil().equals(first) && plan.plots().getLast().soil().equals(last)
                    && Territory.get(c.level()).at(first.east())==null);
        });
        step(scene,"Вернуться на грядку",()->press("care_field"),"INSPECT");
        scene.client("Статус заказа",()->{
            checkField(scene);
            scene.check("Этап первой грядки",page().getCompound("FieldCare").getString("Planting").contains("цикл 1 из 3"));
        });
        scene.ticks(6).shot("status");
    }

    private static void layout() {
        var scene=new Scene("frontier-t18-layout").area(25,19).gui(true);
        scene.server("Подготовить пост и ферму",FieldCareScene::prepare);
        scene.ticks(120).server("Подойти к книге",c->{
            scene.check("Фермер заселился",SettlementService.context(c.player(),book,true).town().independent(farmer)!=null);
            c.player().teleportTo(c.level(),book.getX()+.5,book.getY(),book.getZ()-4.5,0,10);
        });
        scene.ticks(12).server("Открыть книгу",c->c.level().getBlockState(book).useWithoutItem(c.level(),c.player(),
                new BlockHitResult(Vec3.atCenterOf(book),Direction.UP,book,false)));
        scene.until("Книга открыта",200,()->mc().screen instanceof FactoriaCoreScreen s && s.getMenu().accessGranted());
        step(scene,"Земли",()->press("open"),"READ");
        step(scene,"К пашне",()->click(180,"Y−"),"READ");
        scene.client("Разметить большое поле с поливом",()->{
            select(first.west(),0);
            press("layout_title");
            select(first,0);
            click(29,"←");
            scene.check("Полоса упряжки",button("layout_reverse")!=null);
        });
        scene.ticks(6).shot("lane");
        scene.client("Промышленное поле",()->{
            click(29,"←");
            scene.check("Есть проверка схемы",button("layout_farmer")!=null && button("layout_water")!=null);
            press("build_open");
            scene.check("До сметы",button("build_quote")!=null && button("build_sign")==null);
        });
        scene.ticks(6).shot("installation");
        step(scene,"К схеме",()->press("back"),"READ");
        scene.client("Схема сохранена",()->{
            scene.check("Доступен поворот",button("layout_rotate")!=null && button("build_open")!=null);
        });
        scene.ticks(6).shot("layout");
        scene.client("Развернуть выпуск",()->press("layout_rotate"));
        scene.ticks(6).shot("rotated");
        scene.client("Оставить проход вместо линии",()->press("layout_water"));
        scene.ticks(6).shot("dry");
        scene.client("Выбрать одну грядку",()->{click(29,"→");click(29,"→");});
        scene.server("Фундамент поста занимает западный проход",c->{
            var plan=FieldLayout.place(FieldLayout.code(FieldLayout.Design.BED,1,true),first);
            var blocked=plan.paths().stream().filter(p->!plan.ready(c.level(),FieldLayout.Part.PATH,p)).toList();
            scene.check("Заняты две клетки над фундаментом",blocked.size()==2
                    && blocked.contains(first.west(2)) && blocked.contains(first.west(2).south()));
            first=first.east();
        });
        scene.client("Сместить грядку на восток от фундамента",()->select(first,0));
        scene.server("Подготовить ровно одну грядку",c->{
            var plan=FieldLayout.place(FieldLayout.code(FieldLayout.Design.BED,1,true),first);
            scene.check("Схема ничего не построила",plan.paths().size()==8
                    && plan.paths().stream().allMatch(p->c.level().getBlockState(p).is(Blocks.STONE)
                    && plan.ready(c.level(),FieldLayout.Part.PATH,p))
                    && c.level().getBlockState(first.west()).is(Blocks.STONE) && Territory.get(c.level()).at(first.west())==null);
            var soil=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:farmland/mollisol")).orElseThrow();
            c.set(first.west().below(),Blocks.GRAVEL.defaultBlockState());
            c.set(first.west(),soil.defaultBlockState());
            c.set(first.west().south(2),Blocks.WATER.defaultBlockState());
        });
        scene.ticks(12).shot("prepared");
        step(scene,"Проверить схему",()->press("layout_check"),"CARE_LIST");
        step(scene,"Смета",()->press("care_quote"),"CARE_QUOTE");
        scene.client("Проверить контур",()->{
            var plan=FieldLayout.place(FieldLayout.code(FieldLayout.Design.BED,1,true),first);
            scene.check("Грядка на западе от A",page().getInt("Layout")==plan.code()
                    && page().getLong("Valve")==LandBook.DRY_FIELD.asLong()
                    && plan.matches(page().getLongArray("CareBeds")) && button("care_sign")!=null);
        });
        step(scene,"Подписать",()->press("care_sign"),"CARE_ASSIGN");
        step(scene,"Осмотреть грядку",()->press("care_field"),"INSPECT");
        scene.client("Посев без прогноза",()->scene.check("Есть поручение и посев",page().getCompound("FieldCare").getBoolean("Dry")
                && page().getCompound("FieldCare").hasUUID("CareOrder") && button("plant_title")!=null
                && button("field_title")==null && button("care_stop")!=null));
        scene.ticks(6).shot("assigned");
        scene.client("Снять уход",()->press("care_stop"));
        scene.server("До согласия поручение действует",c->scene.check("Уход есть",
                Earthworks.status(c.player(),book,farmer,false).contains("0–100%")));
        step(scene,"Подтвердить снятие",()->press("confirm"),"CARE_STOP");
        scene.ticks(6).shot("stopped");
        step(scene,"Повторный осмотр",()->press("inspect"),"INSPECT");
        scene.client("Нет ухода",()->scene.check("Сохранена земля",page().getBoolean("Field")
                && !page().getCompound("FieldCare").hasUUID("CareOrder") && button("care_stop")==null));
        scene.server("Уход снят отдельно",c->scene.check("Грядка на месте, проход свободен",
                Territory.get(c.level()).at(first.west()).operator().equals(farmer)
                && Territory.get(c.level()).at(first)==null && c.level().getBlockEntity(first.west())!=null));
        scene.start();
    }

    private static void start(boolean order) {
        var scene=new Scene(order?"frontier-t18-plant":"frontier-t18-care").area(25,19).gui(true);
        scene.server("Пост и согласие на переезд фермера",FieldCareScene::prepare);
        scene.ticks(120).server("Подготовить грядки на свободной земле",c->{
            scene.check("Фермер заселился",SettlementService.context(c.player(),book,true).town().independent(farmer)!=null);
            var soil=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:farmland/mollisol")).orElseThrow();
            for (var p:new BlockPos[]{first,last}) {
                c.set(p.below(),Blocks.GRAVEL.defaultBlockState());
                c.set(p,soil.defaultBlockState());
            }
            c.set(first.south(2),Blocks.WATER.defaultBlockState());
            c.set(valve,Frontier.IRRIGATION_VALVE.get().defaultBlockState());
            if (!order) {
                c.player().teleportTo(c.level(),first.getX()+1.5,first.getY()+1,first.getZ()-1.5,0,45);
                sow(c,first,"carrot");
                sow(c,last,"cabbage");
            }
            c.player().teleportTo(c.level(),book.getX()+.5,book.getY(),book.getZ()-4.5,0,10);
        });
        scene.ticks(12).server("Открыть книгу",c->c.level().getBlockState(book).useWithoutItem(c.level(),c.player(),
                new BlockHitResult(Vec3.atCenterOf(book),Direction.UP,book,false)));
        scene.until("Книга открыта",200,()->mc().screen instanceof FactoriaCoreScreen s && s.getMenu().accessGranted());
        step(scene,"Земли",()->press("open"),"READ");
        step(scene,"Перейти на высоту пашни",()->click(180,"Y−"),"READ");
        step(scene,"Отметить A и B",()->{
            select(first.west(),0);select(last,1);
            press("care_title");
        },"CARE_LIST");
        scene.client("Изменить обе границы влажности",()->{
            var workers=page().getList("Farmers",Tag.TAG_COMPOUND);
            var valves=workers.getCompound(0).getLongArray("Valves");
            scene.check("Свои сундук и вентиль",workers.size()==1 && workers.getCompound(0).getUUID("Id").equals(farmer)
                    && workers.getCompound(0).getLong("Work")==farm.asLong() && valves.length==2
                    && java.util.Arrays.stream(valves).anyMatch(v->v==valve.asLong())
                    && java.util.Arrays.stream(valves).anyMatch(v->v==LandBook.DRY_FIELD.asLong()));
            if (valves[0]!=valve.asLong()) click(79,"→");
            // Bring both ends together, try crossing them, reopen the interval and use both step sizes.
            for (int i=0;i<10;i++) click(102,"+10");
            click(102,"+1");click(124,"-1");
            for (int i=0;i<10;i++) click(102,"-10");
            click(102,"-1");click(124,"+1");
            click(102,"+10");click(102,"+1");
            click(124,"-10");click(124,"-1");
        });
        if (!order) scene.ticks(6).shot("choices");
        step(scene,"Смета",()->press("care_quote"),"CARE_QUOTE");
        scene.client("Сверить выбор",()->scene.check("Влажность 11–89%",page().getInt("Bounds")==new LandBook.Moisture(11,89).pack()
                && page().getLong("First")==first.west().asLong() && page().getLong("Last")==last.asLong()
                && page().getInt("Gaps")==2 && page().getInt("Outside")==0
                && java.util.Arrays.equals(page().getLongArray("CareBeds"),new long[]{first.asLong(),last.asLong()})
                && !page().contains("Previous") && (order || FieldT17.mixed(page().getString("Estimate")))
                && button("care_sign")!=null));
        if (!order) scene.ticks(6).shot("estimate");
        scene.server("Смета не занимает землю",c->{
            var land=Territory.get(c.level());
            scene.check("Участки свободны",land.at(first)==null && land.at(last)==null && land.at(valve)==null);
        });
        step(scene,"Утвердить уход",()->press("care_sign"),"CARE_ASSIGN");
        scene.server("Проверить поручение",c->{
            var land=Territory.get(c.level());
            scene.check("Уход 11–89%",Earthworks.status(c.player(),book,farmer,false).contains("11–89%")
                    && land.at(first).operator().equals(farmer) && land.at(first).equals(land.at(last))
                    && land.at(valve).kind()==Territory.Kind.WATER && land.at(first.west())==null && land.at(first.east())==null);
        });
        if (order) {
            planting(scene);
            scene.start();
            return;
        }
        step(scene,"Осмотреть поле",()->press("care_field"),"INSPECT");
        scene.client("Карточка поля",()->checkField(scene));
        scene.ticks(6).shot("field");
        step(scene,"Капуста",()->press("field_title"),"FIELD_FORECAST");
        step(scene,"Морковь",()->{
            scene.check("Первая культура",page().getInt("Choice")==0);
            press("field_carrot");
        },"FIELD_FORECAST");
        scene.client("Прогноз",()->scene.check("Вторая культура",page().getInt("Choice")==1 && button("field_map")!=null));
        step(scene,"Ячмень",()->press("field_barley"),"FIELD_FORECAST");
        scene.client("Ячмень",()->scene.check("Третья культура",page().getInt("Choice")==2 && button("field_map")!=null));
        step(scene,"Томат",()->press("field_tomato"),"FIELD_FORECAST");
        scene.client("Прогноз для томата",()->scene.check("Четвёртая культура",page().getInt("Choice")==3
                && page().getString("Forecast").contains("томата") && button("field_map")!=null));
        step(scene,"Тыква",()->press("field_pumpkin"),"FIELD_FORECAST");
        scene.client("Прогноз для тыквы",()->scene.check("Пятая культура",page().getInt("Choice")==4
                && page().getString("Forecast").contains("тыквы") && button("field_map")!=null && button("plant_title")!=null));
        scene.ticks(6).shot("forecast");
        step(scene,"Точка подачи",()->press("field_map"),"READ");
        scene.client("Вентиль на карте",()->scene.check("Карта",page().getLong("Center")==valve.asLong()
                && button("field_return")!=null));
        scene.ticks(6).shot("inlet");
        step(scene,"Назад к полю",()->press("field_return"),"INSPECT");
        scene.client("Исходные грядки",()->checkField(scene));
        scene.server("Оба посева защищены",c->{
            var status=Earthworks.status(c.player(),book,farmer,false);
            scene.check("Земляные работы приостановлены",FieldT17.mixed(status)
                    && c.level().getBlockState(first.below()).is(Blocks.GRAVEL)
                    && c.level().getBlockState(last.below()).is(Blocks.GRAVEL));
        });
        scene.start();
    }
}
