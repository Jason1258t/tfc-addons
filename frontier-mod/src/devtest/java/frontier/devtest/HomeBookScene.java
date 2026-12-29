package frontier.devtest;

import frontier.EasyNpcBridge;
import frontier.FactoriaCoreMenu;
import frontier.HomeBuild;
import frontier.HomePlan;
import frontier.MunicipalAdvance;
import frontier.SettlementPayroll;
import frontier.SettlementService;
import frontier.SettlementRoster;
import frontier.Territory;
import frontier.client.FactoriaCoreScreen;
import frontier.client.LandBookScreen;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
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

/** Integrated client. Submit only through visible controls, and check the authoritative state afterwards. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class HomeBookScene {
    private static final String NAME="frontier-home18-book";
    private static final String WINDOWS="frontier-home18-windows";
    private static final String ROAD="frontier-home18-road";
    private static final String CREW="frontier-home18-crew";
    private static BlockPos book,corner;
    private static CompoundTag previous;

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        for (var name:java.util.List.of(NAME,WINDOWS,ROAD,CREW)) if (Scene.requested(name))
            event.enqueueWork(()->Scene.launch(()->start(name)));
    }

    private static Minecraft mc() { return Minecraft.getInstance(); }

    private static CompoundTag page() {
        return mc().screen instanceof MenuAccess<?> screen && screen.getMenu() instanceof FactoriaCoreMenu menu
                ? menu.landPage() : null;
    }

    private static Button button(String key,Object... values) {
        var label=Component.translatable("frontier."+key,values).getString();
        return mc().screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.visible && b.active && b.getMessage().getString().equals(label)).findFirst().orElse(null);
    }

    private static void press(String key,Object... values) {
        var button=button(key,values);
        if (button==null) throw new AssertionError("HOME18 button "+key+" page="+page());
        button.onPress();
    }

    private static void reply(Scene scene,String label,Runnable controls,String action,boolean success) {
        scene.ticks(6).client(label,()->{ previous=page(); controls.run(); });
        scene.until(label+" · новая страница",200,()->page()!=null && page()!=previous && action.equals(page().getString("Action")));
        scene.ticks(6).client(label+" · результат",()->scene.check(label+" · "+page().getString("Error"),
                page().getBoolean("Success")==success && page().contains("Error")!=success));
    }

    private static void bill(Scene scene,String wood,boolean east,boolean panes) {
        bill(scene,wood,east,panes,3);
    }

    private static void bill(Scene scene,String wood,boolean east,boolean panes,int road) {
        var page=page();
        var rows=page.getList("Bill",Tag.TAG_COMPOUND);
        var counts=new HashMap<String,Integer>();
        for (int i=0;i<rows.size();i++) {
            var row=rows.getCompound(i);
            counts.put(row.getString("Item"),row.getInt("Count"));
        }
        scene.check("Шесть позиций сметы · "+wood,rows.size()==6 && counts.equals(Map.of(
                "tfc:wood/planks/"+wood,69+3*(road-3), "tfc:wood/planks/"+wood+"_stairs",23,
                "tfc:wood/log/"+wood,8, "tfc:wood/door/"+wood,1,
                panes?"minecraft:glass_pane":"minecraft:glass",4, "minecraft:white_bed",1)));
        scene.check("Выбор окон и кнопка замены",page.getBoolean("Panes")==panes
                && button(panes?"home.panes":"home.blocks")!=null);
        var door=east?corner.south(2).above():corner.east(2).above();
        var head=east?corner.west(3).south().above():corner.east().south(3).above();
        scene.check("Угол, вход, койка и подход",wood.equals(page.getString("Wood"))
                && page.getLong("Corner")==corner.asLong() && page.getInt("Facing")== (east?1:0)
                && page.getLong("Door")==door.asLong() && page.getLong("Head")==head.asLong()
                && page.getLong("Approach")==door.below().relative(east?Direction.EAST:Direction.NORTH,road+1).asLong());
        scene.check("Свободный участок можно занять",button("home.book")!=null && "BOOK".equals(page.getString("Next"))
                && page.getLong("Signature")!=0 && !page.hasUUID("Booking"));
    }

    private static void roadStep(Scene scene,java.util.Set<Long> offers,String label,String control,int length,boolean pinned) {
        reply(scene,label,()->press(control),"HOME_REVIEW",true);
        scene.client(label+" · дорога и смета",()->{
            bill(scene,"oak",false,false,length);
            var p=page();
            scene.check("Конец дороги и сумма · "+length,p.getInt("Road")==length
                    && p.getLong("End")==corner.east(2).north(length).asLong()
                    && p.getInt("Total")==106+3*(length-3) && offers.add(p.getLong("Signature")));
            scene.check("Режим привязки и доступность кнопок",button(pinned?"home.road_auto":"home.road_mark")!=null
                    && (button("home.shorter")!=null)==(length>3) && button("home.longer")!=null);
        });
    }

    private static void backToMap(Scene scene) {
        reply(scene,"Вернуться на карту",()->press("land.back"),"READ",true);
        scene.client("Восстановлена карта строительства",()->scene.check("Полная карта вокруг книги",
                mc().screen instanceof LandBookScreen && button("home.open")!=null && !page().contains("Road")
                        && page().getLong("Center")==book.below().asLong() && page().getByteArray("Cells").length==21*21));
    }

    private static void road(Scene scene) {
        scene.client("Точка Б на карте",()->{
            var s=mc().screen;
            scene.check("Последняя ступень в семи клетках к северу от входа",
                    s.mouseClicked((s.width-312)/2+8+16*7+3,(s.height-230)/2+29+8*7+3,1));
        }).ticks(6).shot("map");
        var offers=new java.util.HashSet<Long>();
        roadStep(scene,offers,"Короткая дорога","home.open",3,false);
        roadStep(scene,offers,"Удлинить на один ряд","home.longer",4,false);
        scene.ticks(6).shot("longer");
        roadStep(scene,offers,"Убрать ряд","home.shorter",3,false);
        scene.ticks(6).shot("shorter");
        roadStep(scene,offers,"Довести до Б","home.road_mark",7,true);
        scene.ticks(6).shot("marked");
        roadStep(scene,offers,"Снять привязку, сохранив длину","home.road_auto",7,false);
        backToMap(scene);
        roadStep(scene,offers,"Снова открыть дом без выбора точек","home.open",3,false);
        roadStep(scene,offers,"Привязать к сохранённой Б","home.road_mark",7,true);
        backToMap(scene);
        scene.ticks(6).shot("returned");
        scene.server("Проверить участок после примерок",c->{
            var land=Territory.get(c.level());
            var marker=book.offset(6,-1,-2);
            scene.check("Дом и дорога без брони и построек",land.at(corner)==null && land.at(marker)==null
                    && c.level().isEmptyBlock(corner) && c.level().isEmptyBlock(marker));
        });
    }

    /** This scene seeds hiring and stock only. All decisions about the house use the open client menu. */
    private static final class Crew {
        private final Map<UUID,BlockPos> workers=new HashMap<>();
        private UUID booking,first,signer;
        private int pausedAt;

        private static ChestBlockEntity chest(Scene.Ctx c,BlockPos p) {
            if (!(c.level().getBlockEntity(p) instanceof ChestBlockEntity box)) throw new AssertionError("chest "+p);
            return box;
        }

        private void prepare(Scene.Ctx c) {
            if (!EasyNpcBridge.availability().available()) throw new AssertionError("Easy NPC "+EasyNpcBridge.availability());
            StandCalendar.set(c.level(),2000);
            var context=SettlementService.context(c.player(),book,true);
            var cash=book.offset(-4,-1,-8);
            c.set(cash,Blocks.CHEST.defaultBlockState());
            SettlementService.bindTreasury(context,cash);
            for (int i=0;i<4;i++) chest(c,cash).setItem(i,SupplyTest.item(SupplyTest.SPUR).copyWithCount(64));
            var plan=new HomePlan(corner,Direction.NORTH,"oak");
            for (int z:new int[]{-7,-4}) {
                var foot=book.offset(-9,-1,z);
                var work=book.offset(-6,-1,z);
                var bed=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
                c.level().setBlock(foot,bed.setValue(BedBlock.PART,BedPart.FOOT),2);
                c.level().setBlock(foot.east(),bed.setValue(BedBlock.PART,BedPart.HEAD),2);
                c.set(work,Blocks.CHEST.defaultBlockState());
                SettlementService.registerHome(context,foot);
                var job=SettlementService.vacancy(context,"builder",foot,work);
                var worker=SettlementService.invite(context,job.id());
                SettlementService.hire(context,worker);
                MunicipalAdvance.issue(context,worker,64);
                workers.put(worker,work);
                var box=chest(c,work);
                box.setItem(0,SupplyTest.item("tfc:metal/hammer/copper"));
                int slot=2;
                for (var entry:plan.bill().entrySet()) {
                    var stack=SupplyTest.item(entry.getKey());
                    for (int n=entry.getValue();n>0;n-=stack.getMaxStackSize())
                        box.setItem(slot++,stack.copyWithCount(Math.min(n,stack.getMaxStackSize())));
                }
            }
        }

        private void verify(Scene scene,Scene.Ctx c,boolean paused,int revision) {
            var context=SettlementService.context(c.player(),book,true);
            var ledger=SettlementPayroll.get(c.level());
            scene.check("Два работника, два аванса",workers.size()==2 && context.town().residences().size()==2
                    && SettlementService.balance(context)==128 && ledger.paidTotal(book.asLong())==128
                    && workers.keySet().stream().allMatch(id->ledger.account(id).paidTotal()==64
                            && ledger.account(id).advancePending() && EasyNpcBridge.find(id,c.level()).ok()));
            if (revision<0) return;
            var source=workers.get(signer);
            var stamp=chest(c,source).getPersistentData().getCompound("FrontierHomeBuild");
            var current=revision<2?signer:first;
            int done=HomeBuild.progress(c.level(),booking);
            scene.check("Склад, прогресс и подписи · "+revision,booking.equals(Territory.get(c.level()).at(corner).id())
                    && stamp.getUUID("Order").equals(booking) && stamp.getUUID("Worker").equals(current)
                    && stamp.getUUID("Job").equals(context.town().resident(current).vacancy())
                    && stamp.getLong("Chest")==source.asLong() && stamp.getLong("Revision")==revision
                    && stamp.getCompound("Origin").getUUID("Worker").equals(signer)
                    && stamp.getBoolean("Paused")==paused && stamp.getInt("Done")==done
                    && (paused?done==pausedAt:done>=pausedAt)
                    && !chest(c,workers.get(first)).getPersistentData().contains("FrontierHomeBuild"));
        }

        private void inspect(Scene scene,int index,boolean signed,boolean paused,String next) {
            var p=page();
            int choices=signed?2:3;
            var selected=p.getUUID("Builder");
            scene.check("Исполнитель и склад · "+next+" · "+index,p.getUUID("Booking").equals(booking)
                    && p.getInt("Builders")==choices && p.getInt("BuilderIndex")==index
                    && !p.contains("Choices") && button("home.builder_pick",index+1,choices)!=null
                    && p.getString("Next").equals(next) && p.getLong("Signature")!=0
                    && workers.get(selected).asLong()==p.getLong("BuilderWork")
                    && workers.get(signed?signer:selected).asLong()==p.getLong("Work")
                    && p.hasUUID("Current")==signed && p.getBoolean("Paused")==paused
                    && (button("home.cancel")!=null)==!signed && button("home.move")==null
                    && (button("home.pause")!=null)==next.equals("PAUSE")
                    && (button("home.resume")!=null)==next.equals("RESUME")
                    && (button("home.reassign")!=null)==next.equals("REASSIGN"));
            var buttons=mc().screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(b->b.visible).toList();
            boolean fits=true;
            for (var a:buttons) {
                if (mc().font.width(a.getMessage())>a.getWidth()-4) fits=false;
                for (var b:buttons) if (a!=b && a.getX()<b.getX()+b.getWidth() && a.getX()+a.getWidth()>b.getX()
                        && a.getY()<b.getY()+b.getHeight() && a.getY()+a.getHeight()>b.getY()) fits=false;
            }
            scene.check("Кнопки разделены, подписи видны · "+next,fits);
        }

        private void pick(Scene scene,String label) {
            reply(scene,label,()->press("home.builder_pick",page().getInt("BuilderIndex")+1,page().getInt("Builders")),
                    "HOME_REVIEW",true);
        }

        private void confirm(Scene scene,String key) {
            reply(scene,"Подтвердить "+key,()->{press("home."+key);press("land.confirm");},"HOME_REVIEW",true);
        }

        void run(Scene scene) {
            scene.server("Пост I, две койки и оплаченные Easy NPC",c->{prepare(c);verify(scene,c,false,-1);});
            reply(scene,"Дом на выбранном участке",()->press("home.open"),"HOME_REVIEW",true);
            confirm(scene,"book");
            scene.client("Автоматический выбор",()->{
                booking=page().getUUID("Booking");
                first=page().getUUID("Builder");
                inspect(scene,0,false,false,"SIGN");
            }).ticks(5).shot("auto");
            pick(scene,"Первый работник");
            scene.client("Первое назначение",()->{
                inspect(scene,1,false,false,"SIGN");
                scene.check("Автовыбор совпадает с первым",page().getUUID("Builder").equals(first));
            }).ticks(5).shot("first");
            pick(scene,"Другой работник");
            scene.client("Второе назначение",()->{
                inspect(scene,2,false,false,"SIGN");
                signer=page().getUUID("Builder");
                scene.check("Другой работник и его сундук",!first.equals(signer));
            }).ticks(5).shot("second");
            confirm(scene,"sign");
            scene.client("Подписано со вторым",()->{
                inspect(scene,0,true,false,"PAUSE");
                scene.check("Ручной выбор сохранён",page().getUUID("Current").equals(signer));
            }).ticks(5).shot("signed");
            confirm(scene,"pause");
            scene.client("Пауза",()->{
                inspect(scene,0,true,true,"RESUME");
                pausedAt=page().getInt("Done");
            }).ticks(25).shot("paused");
            scene.server("Проверить паузу",c->verify(scene,c,true,1));
            pick(scene,"Передать заказ первому");
            scene.client("Склад остаётся у подписавшего",()->{
                inspect(scene,1,true,true,"REASSIGN");
                scene.check("Другой исполнитель, прежний склад",page().getUUID("Current").equals(signer)
                        && page().getUUID("Builder").equals(first) && page().getLong("Work")!=page().getLong("BuilderWork"));
            }).ticks(5).shot("handover");
            scene.client("Открыть подтверждение передачи",()->press("home.reassign")).ticks(5).shot("confirm");
            reply(scene,"Подтвердить передачу",()->press("land.confirm"),"HOME_REVIEW",true);
            scene.client("Стройка продолжена",()->{
                inspect(scene,0,true,false,"PAUSE");
                scene.check("Первый принял заказ",page().getUUID("Current").equals(first));
            });
            scene.server("Сверить исполнителя",c->verify(scene,c,false,2));
            confirm(scene,"pause");
            scene.client("Пауза после передачи",()->inspect(scene,0,true,true,"RESUME"));
            confirm(scene,"resume");
            scene.client("Продолжить вручную",()->{
                inspect(scene,0,true,false,"PAUSE");
                scene.check("Первый остался в заказе",page().getUUID("Current").equals(first));
            }).ticks(5).shot("resumed");
            scene.server("Сверить обе подписи и оплату",c->verify(scene,c,false,4));
        }
    }

    private static void start(String name) {
        var scene=new Scene(name).area(21,19).gui(true);
        scene.server("Пост I и ровный участок у рынка",c->{
            book=c.at(0,12,0);
            corner=book.offset(4,-1,5);
            for (var p:BlockPos.betweenClosed(book.offset(-10,-3,-10),book.offset(20,-2,10)))
                c.level().setBlock(p,Blocks.STONE.defaultBlockState(),2);
            c.player().teleportTo(c.level(),book.getX()+.5,book.getY(),book.getZ()-4.5,0,10);
            Wave3Post.seed(c.level(),c.player(),book);
            c.player().setGameMode(GameType.SURVIVAL);
        });
        scene.ticks(20).server("Открыть книгу поселения",c->c.level().getBlockState(book).useWithoutItem(c.level(),c.player(),
                new BlockHitResult(Vec3.atCenterOf(book),Direction.UP,book,false)));
        scene.until("Книга доступна",200,()->mc().screen instanceof FactoriaCoreScreen s && s.getMenu().accessGranted());
        reply(scene,"Земли",()->press("land.open"),"READ",true);
        reply(scene,"Граница",()->press("land.preview"),"PREVIEW",true);
        reply(scene,"Утвердить границу",()->{press("land.found");press("land.confirm");},"FOUND",true);
        scene.client("Точка А на карте",()->{
            press("land.tab3");
            var s=mc().screen;
            scene.check("Выбран угол, открыт раздел строительства",s instanceof LandBookScreen
                    && s.mouseClicked((s.width-312)/2+8+14*7+3,(s.height-230)/2+29+15*7+3,0)
                    && button("home.open")!=null);
        });
        if (CREW.equals(name)) {
            new Crew().run(scene);
            scene.start();
            return;
        }
        if (ROAD.equals(name)) {
            road(scene);
            scene.start();
            return;
        }
        scene.ticks(6).shot("map");
        reply(scene,"Открыть дом",()->press("home.open"),"HOME_REVIEW",true);
        scene.client("Дуб, вход на север",()->bill(scene,"oak",false,false)).ticks(6).shot("bill");
        reply(scene,"Повернуть вход",()->press("home.turn","↑"),"HOME_REVIEW",true);
        scene.client("Дуб, вход на восток",()->bill(scene,"oak",true,false));
        reply(scene,"Выбрать берёзу",()->press("home.oak"),"HOME_REVIEW",true);
        var offers=new java.util.HashSet<Long>();
        scene.client("Берёза, вход на восток",()->{
            bill(scene,"birch",true,false);
            offers.add(page().getLong("Signature"));
        }).ticks(6).shot("rotated");
        if (WINDOWS.equals(name)) {
            reply(scene,"Выбрать стеклянные панели",()->press("home.blocks"),"HOME_REVIEW",true);
            scene.client("Окна из четырёх панелей",()->{
                bill(scene,"birch",true,true);
                scene.check("Новая подпись для панелей",offers.add(page().getLong("Signature")));
            }).ticks(6).shot("panes");
            reply(scene,"Вернуть стеклянные блоки",()->press("home.panes"),"HOME_REVIEW",true);
            scene.client("Восстановлена исходная смета",()->{
                bill(scene,"birch",true,false);
                scene.check("Повторный выбор блоков с новой подписью",offers.add(page().getLong("Signature")));
            });
        }
        scene.server("После примерки в точке А появился сундук",c->c.set(corner,Blocks.CHEST.defaultBlockState()));
        reply(scene,"Строитель",()->press("home.staff"),"HOME_REVIEW",true);
        scene.client("Первое условие найма",()->scene.check("Предложено назначить казну, аванс недоступен",
                page().getString("Next").equals("TREASURY") && !page().getString("Funds").isEmpty()
                        && button("home.treasury")!=null && button("home.advance")==null));
        scene.ticks(6).shot("staff");
        reply(scene,"Вернуться на занятый участок",()->press("home.site"),"HOME_REVIEW",true);
        scene.client("Препятствие скрывает бронь",()->scene.check("Показана точная клетка сундука",
                java.util.Arrays.stream(page().getLongArray("Conflicts")).anyMatch(p->p==corner.asLong())
                        && page().getLong("Signature")==0 && button("home.book")==null));
        scene.ticks(6).shot("blocked");
        reply(scene,"Повторный осмотр сундука",()->press("home.staff"),"HOME_REVIEW",true);
        scene.client("Открыть подтверждение",()->press("home.treasury"));
        scene.server("Сундук убран до подтверждения",c->c.set(corner,Blocks.AIR.defaultBlockState()));
        reply(scene,"Отказ по устаревшему выбору",()->press("land.confirm"),"HOME_TREASURY",false);
        scene.client("Причина отказа",()->scene.check("Подсказка указывает на сундук",
                page().getString("Error").contains("сундук") && button("home.treasury")==null));
        scene.server("Сверить изменения мира",c->{
            var town=SettlementRoster.get(c.level()).town(book.asLong());
            scene.check("Без брони, кассы и вакансий",town!=null && town.treasury()==null && town.vacancies().isEmpty()
                    && Territory.get(c.level()).at(corner)==null && c.level().isEmptyBlock(corner));
        });
        scene.start();
    }
}
