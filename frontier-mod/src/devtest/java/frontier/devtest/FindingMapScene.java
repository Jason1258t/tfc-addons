package frontier.devtest;

import frontier.LandBook;
import frontier.LandSurvey;
import frontier.SettlementService;
import frontier.Territory;
import frontier.client.FactoriaCoreScreen;
import frontier.client.LandBookScreen;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import tfc.stand.scene.Scene;

/** The player can find the source of a reviewed volume even when inspecting another layer. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class FindingMapScene {
    private static BlockPos book,site,late;
    private static CompoundTag previous;
    private static UUID original,neighbor;

    @SubscribeEvent public static void setup(FMLClientSetupEvent e) {
        if (Scene.requested("frontier-finding-map")) e.enqueueWork(()->Scene.launch(FindingMapScene::start));
    }

    private static Minecraft mc() { return Minecraft.getInstance(); }
    private static CompoundTag page() {
        return mc().screen instanceof LandBookScreen map ? map.getMenu().landPage() : null;
    }
    private static Button button(String key) {
        String label=key.equals("Y+")?key:Component.translatable("frontier.land."+key).getString();
        return mc().screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.visible && b.active && b.getMessage().getString().equals(label)).findFirst().orElse(null);
    }
    private static void press(String key) {
        var b=button(key);
        if (b==null) throw new AssertionError("button "+key);
        b.onPress();
    }
    private static int index(BlockPos p) {
        var center=BlockPos.of(page().getLong("Center"));
        int x=p.getX()-center.getX()+LandBook.R,z=p.getZ()-center.getZ()+LandBook.R;
        if (p.getY()!=center.getY() || x<0 || z<0 || x>=LandBook.SIDE || z>=LandBook.SIDE)
            throw new AssertionError("outside map "+p+" from "+center);
        return x+z*LandBook.SIDE;
    }
    private static int mark(BlockPos p) {
        return page().getByteArray("Outline")[index(p)];
    }
    private static void choose(BlockPos p,int key) {
        var screen=mc().screen;
        int i=index(p);
        if (!screen.mouseClicked((screen.width-312)/2+8+(i%LandBook.SIDE)*7+3,
                (screen.height-230)/2+29+(i/LandBook.SIDE)*7+3,key)) throw new AssertionError("map click "+p);
    }
    private static void step(Scene scene,String label,Runnable controls,String action,boolean success) {
        scene.ticks(6).client(label,()->{ previous=page();controls.run(); });
        scene.until(label+" · ответ",200,()->page()!=null && page()!=previous && action.equals(page().getString("Action")));
        scene.ticks(4).client(label+" · результат",()->scene.check(label+" "+page().getString("Error"),
                page().getBoolean("Success")==success && page().contains("Error")!=success));
    }
    private static void inspect(Scene scene,String label,Supplier<BlockPos> point) {
        step(scene,label,()->{choose(point.get(),0);press("inspect");},"INSPECT",true);
    }
    private static void save() { press("revise");press("confirm"); }

    private static void start() {
        var scene=new Scene("frontier-finding-map").area(21,19).gui(true);
        scene.server("Пост, три смежные бочки буквой Г и отдельная бочка",c->{
            book=c.at(0,12,0);
            site=book.offset(6,-1,-5);
            late=site.south(2);
            for (var p:BlockPos.betweenClosed(book.offset(-10,-3,-10),book.offset(20,-2,10)))
                c.level().setBlock(p,Blocks.STONE.defaultBlockState(),2);
            c.player().teleportTo(c.level(),book.getX()+.5,book.getY(),book.getZ()-4.5,0,10);
            Wave3Post.seed(c.level(),c.player(),book);
            for (var p:new BlockPos[]{site,site.north(),site.west(),site.east(2)})
                c.level().setBlock(p,Blocks.BARREL.defaultBlockState(),3);
        });
        scene.ticks(20).server("Открыть книгу",c->c.level().getBlockState(book).useWithoutItem(c.level(),c.player(),
                new BlockHitResult(Vec3.atCenterOf(book),Direction.UP,book,false)));
        scene.until("Книга открыта",200,()->mc().screen instanceof FactoriaCoreScreen s && s.getMenu().accessGranted());
        step(scene,"Земли",()->press("open"),"READ",true);
        step(scene,"Проверить границу",()->press("preview"),"PREVIEW",true);
        step(scene,"Утвердить границу",()->{press("found");press("confirm");},"FOUND",true);
        scene.server("После осмотра появился сундук",c->{
            var map=LandSurvey.get(c.level());
            original=map.at(site).id();neighbor=map.at(site.east(2)).id();
            scene.check("Угол пуст и сосед отдельно",map.at(site.north().west())==null
                    && map.at(late)==null && !original.equals(neighbor));
            c.level().setBlock(late,Blocks.CHEST.defaultBlockState(),3);
            ((ChestBlockEntity)c.level().getBlockEntity(late)).setItem(0,new ItemStack(Items.PAPER,9));
        });
        inspect(scene,"Осмотреть бочки",()->site);
        scene.client("Начальная форма",()->scene.check("Только три исходные клетки",
                page().getUUID("Focus").equals(original) && page().getLong("Anchor")==site.asLong()
                && page().getLong("First")==site.north().west().asLong() && mark(site.north().west())==0
                && mark(site)==2 && mark(site.north())==2 && mark(site.west())==2 && mark(site.east(2))==0
                && button("trace_jump")!=null));
        scene.shot("trace");
        step(scene,"Угол A, назначение мельницы и слой выше",()->{
            choose(site,0);press("use1");press("use2");press("use3");press("Y+");
        },"READ",true);
        step(scene,"Назначение сохранено при выборе угла B",()->{
            scene.check("На другом слое выбрана мельница",button("use4")!=null);
            choose(late.above(),1);save();
        },"REVISE",true);
        scene.server("Контур принят в трёх измерениях",c->{
            var map=LandSurvey.get(c.level());
            var f=map.at(site);
            scene.check("Угол A не потерян при смене высоты",f.id().equals(original) && f.low().equals(site)
                    && f.high().equals(late.above()) && f.use()==LandSurvey.Use.MILL && f.traces().size()==1
                    && f==map.at(late) && !map.at(site.north()).id().equals(map.at(site.west()).id()));
        });
        inspect(scene,"Осмотреть добавленный объём",()->late.above());
        scene.client("Верхний слой",()->scene.check("Вверху виден только добавленный объём",
                page().getLong("Anchor")==site.asLong() && mark(site.above())==1 && mark(site.south().above())==1
                && mark(late.above())==1 && mark(site.west().above())==0));
        scene.shot("upper");
        step(scene,"Отказ без исходных клеток",()->{choose(late.above(),0);choose(late.above(),1);save();},"REVISE",false);
        step(scene,"Вернуться к исходной клетке",()->press("trace_jump"),"READ",true);
        scene.client("Нижний слой",()->scene.check("В центре исходная бочка, рядом добавленный объём",
                page().getLong("Center")==site.asLong() && page().getLong("FocusVersion")==2
                && mark(site)==2 && mark(late)==1 && mark(site.west())==0 && mark(site.north())==0));
        // A second editor changes the revision while the client's card is still open.
        scene.server("Параллельная правка редакции",c->{
            var town=SettlementService.context(c.player(),book,true);
            var prior=LandSurvey.get(c.level()).at(site);
            scene.check("Отказ сохранил мельницу",prior.id().equals(original) && prior.version()==2
                    && prior.use()==LandSurvey.Use.MILL && prior.high().equals(late.above()));
            LandSurvey.revise(town,original,2,site,late.above(),LandSurvey.Use.MILL);
        });
        step(scene,"Проверить устаревшую карточку",()->press("refresh"),"READ",true);
        scene.client("Нет действий по старой редакции",()->scene.check("Нужен повторный осмотр",
                !page().contains("Outline") && !page().hasUUID("Focus") && button("trace_jump")==null
                && button("revise")==null && button("inspect")!=null));
        inspect(scene,"Осмотреть мельницу заново",()->site);
        step(scene,"Сузить до одной бочки",()->{choose(site,0);choose(site,1);save();},"REVISE",true);
        inspect(scene,"Новый отдельный сундук",()->late);
        step(scene,"Отнести к личному хозяйству",()->{
            press("use1");press("use2");press("use3");press("use4");press("use5");press("use6");save();
        },"REVISE",true);
        inspect(scene,"Осмотреть личное хозяйство",()->late);
        scene.client("Выделено отдельно",()->scene.check("Сундук отделён от мельницы",
                page().getInt("Use")==LandSurvey.Use.PRIVATE.ordinal() && mark(late)==2 && mark(site)==0));
        scene.server("Права, вещи и соседние контуры",c->{
            var map=LandSurvey.get(c.level());
            var chest=(ChestBlockEntity)c.level().getBlockEntity(late);
            scene.check("Сундук и защита после разделения",map.at(late).reviewed()
                    && map.at(late).use()==LandSurvey.Use.PRIVATE && !map.at(late).id().equals(original)
                    && chest.countItem(Items.PAPER)==9 && Territory.get(c.level()).at(late)==null
                    && map.at(site).id().equals(original) && map.at(site).use()==LandSurvey.Use.MILL
                    && map.at(site).version()==4 && map.at(site.south())==null && map.at(late.above())==null
                    && map.at(site.east(2)).id().equals(neighbor) && map.at(site.east(2)).version()==1);
        });
        scene.shot("split");
        scene.start();
    }
}
