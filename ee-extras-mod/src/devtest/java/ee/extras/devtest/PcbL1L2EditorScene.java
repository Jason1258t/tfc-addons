package ee.extras.devtest;

import ee.extras.pcb.PcbEditorBlockEntity;
import ee.extras.pcb.PcbEditorMenu;
import ee.extras.pcb.PcbEditorScreen;
import ee.extras.pcb.PcbItems;
import ee.extras.pcb.PcbTopology;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import tfc.stand.scene.Scene;

import java.awt.Robot;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.List;

/** Actual native window clicks, authoritative table, and current client frames for #1199. */
final class PcbL1L2EditorScene {
    private static BlockPos editor;
    private static Robot robot;
    private static final String[] MODEL = {"temperature_sensor", "light_sensor", "rotation_sensor"};
    private static final int[] TYPES = {31,32,33};
    private PcbL1L2EditorScene() {}

    static void start() {
        var scene = new Scene("pcb-l1l2-editor").area(16, 10).gui(true);
        scene.client("читаемый масштаб редактора", () -> {
            var mc=Minecraft.getInstance();mc.options.guiScale().set(2);mc.resizeDisplay();
        });
        scene.server("открыть штатный редактор L1", c -> {
            editor=c.at(0,1,3);
            DevTest.place(c.level(),editor,PcbItems.EDITOR_BLOCK.get().defaultBlockState());
            var table=(PcbEditorBlockEntity)c.level().getBlockEntity(editor);
            var design=PcbItems.PCB_DESIGN.toStack(); PcbTopology.attach(design,PcbTopology.create(1));
            table.setItem(0,design);table.loadDesign();
            c.player().teleportTo(c.level(),editor.getX()+.5,editor.getY()+1,editor.getZ()+2.5,180,20);
            table.open(c.player());
        });
        scene.until("экран L1 открыт",200,()->screen()!=null && screen().getMenu().level()==1);
        openCatalog(scene);
        scene.client("L1: обычные датчики видны, но серые/недоступны",()->{
            for(int type:TYPES) scene.require("L1 блокирует датчик "+type,!available(type));
        });
        scene.shot("l1-sensors-locked");
        scene.client("попытка выбрать заблокированный датчик L2",()->clickCatalog(31));
        scene.ticks(20);
        scene.client("L1 не выбрал блокированный датчик",()->scene.require("каталог остался открыт, часть не выбрана",catalogOpen()&&part()==0));
        scene.client("закрыть каталог и перейти на L2 штатной кнопкой",()->key(KeyEvent.VK_ESCAPE,false));
        scene.until("каталог закрыт",100,()->!catalogOpen());
        scene.client("клик уровня",()->click(screen().width-90,92));
        scene.until("уровень L2",200,()->screen().getMenu().level()==2);
        openCatalog(scene);
        scene.client("L2: реальные модели обычных датчиков, адресуемые L3 недоступны",()->{
            for(int i=0;i<TYPES.length;i++) {
                scene.require("L2 разрешает датчик "+TYPES[i],available(TYPES[i]));
                var model=net.minecraft.client.resources.model.ModelResourceLocation.standalone(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("ee_extras","block/pcb_part/"+MODEL[i]));
                var manager=Minecraft.getInstance().getModelManager();
                scene.require("baked model "+MODEL[i],manager.getModel(model)!=manager.getMissingModel());
            }
            var list=filtered();
            scene.require("L3 варианты также видны, но не доступны",list.stream().anyMatch(i->i>33&&!available(i)));
        });
        scene.shot("l2-sensors-palette");
        selectPlace(scene,31,4,5);
        openCatalog(scene);selectPlace(scene,32,8,5);
        openCatalog(scene);selectPlace(scene,33,12,5);
        scene.client("убрать подсказку с установленного корпуса",()->move(screen().width/2,screen().height-82));
        scene.ticks(15);
        scene.shot("l2-three-sensors-mounted");
        scene.server("проверить три настоящих размещения",c->{
            var table=(PcbEditorBlockEntity)c.level().getBlockEntity(editor);
            for(int i=0;i<TYPES.length;i++) scene.require("серверный модуль "+TYPES[i],typeAt(table.topology(),84+i*4)==TYPES[i]);
        });
        scene.client("поворот выбранного датчика через R",()->key(KeyEvent.VK_R,false));
        scene.until("поворот синхронизирован",200,()->rotationAt(topology(),92)==1);
        // Неперекрытая сетка показывает три реальные детали и повёрнутый preview выводов.
        scene.client("показать повёрнутые выводы на свободной клетке",()->move(screen().cellScreenX(5),screen().cellScreenY(9)));
        scene.ticks(15);
        scene.shot("l2-rotation-contacts");
        scene.client("Ctrl+Z",()->key(KeyEvent.VK_Z,true));
        scene.until("undo синхронизирован",200,()->rotationAt(topology(),92)==0);
        scene.client("убрать preview для кадра отмены",()->move(screen().width/2,screen().height-82));
        scene.ticks(15);
        scene.shot("l2-undo");
        // Ctrl+Y перехватывался EMI RecipeScreen в полном паке. Проверяем видимую штатную кнопку.
        scene.client("нативная кнопка Повтор",()->click(screen().width-169,18));
        scene.until("redo синхронизирован",200,()->rotationAt(topology(),92)==1);
        scene.client("редактор не сменился рецептом EMI",()->scene.require("после Повтор открыт редактор платы",screen()!=null));
        scene.client("убрать курсор с кнопки Повтор",()->move(screen().width/2,screen().height-82));
        scene.ticks(15);
        scene.shot("l2-redo");
        scene.server("авторитетный результат",c->{
            var table=(PcbEditorBlockEntity)c.level().getBlockEntity(editor);
            scene.require("три датчика и поворот сохранились на сервере",typeAt(table.topology(),84)==31 && typeAt(table.topology(),88)==32 && typeAt(table.topology(),92)==33 && rotationAt(table.topology(),92)==1);
        });
        scene.start();
    }
    private static void openCatalog(Scene scene) {
        scene.client("открыть каталог клавишей K",()->key(KeyEvent.VK_K,false));
        scene.until("каталог открыт",200,PcbL1L2EditorScene::catalogOpen);
        scene.client("поиск «Датчик» (текст поля для повторяемости)",()->{
            ((EditBox)field(screen(),"catalogSearch")).setValue("Датчик");
            scene.require("в поиске все три обычных датчика",filtered().containsAll(List.of(31,32,33)));
        });
        scene.ticks(15);
    }
    private static void selectPlace(Scene scene,int kind,int x,int y) {
        scene.client("нативный выбор "+kind,()->clickCatalog(kind));
        scene.until("пункт "+kind+" выбран",200,()->!catalogOpen()&&part()==kind);
        scene.client("нативный монтаж "+kind,()->click(screen().cellScreenX(x),screen().cellScreenY(y)));
        scene.until("монтаж "+kind+" синхронизирован",200,()->typeAt(topology(),16*y+x)==kind);
        scene.ticks(10);
    }
    private static PcbEditorScreen screen(){return Minecraft.getInstance().screen instanceof PcbEditorScreen s?s:null;}
    private static boolean catalogOpen(){return screen()!=null&&(boolean)field(screen(),"catalogOpen");}
    private static int part(){return PcbModulesTest.call(PcbEditorMenu.class,screen().getMenu(),"part");}
    private static boolean available(int type){return PcbModulesTest.call(PcbEditorMenu.class,screen().getMenu(),"available",type);}
    @SuppressWarnings("unchecked") private static List<Integer> filtered(){return PcbModulesTest.call(PcbEditorScreen.class,screen(),"filteredParts");}
    private static net.minecraft.nbt.CompoundTag topology(){return screen()==null?null:(net.minecraft.nbt.CompoundTag)field(screen().getMenu(),"clientTopology");}
    private static int definitionAt(net.minecraft.nbt.CompoundTag t,int cell){if(t==null)return 0;int[] d=t.getIntArray("ElectricalParts");return cell<d.length?d[cell]:0;}
    private static int typeAt(net.minecraft.nbt.CompoundTag t,int cell){int d=definitionAt(t,cell);return d==0?-1:PcbModulesTest.call(PcbBridgeTest.wiring(),null,"type",d);}
    private static int rotationAt(net.minecraft.nbt.CompoundTag t,int cell){int d=definitionAt(t,cell);return d==0?-1:PcbModulesTest.call(PcbBridgeTest.wiring(),null,"rotation",d);}
    private static Object field(Object o,String name){try{var f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);}catch(ReflectiveOperationException e){throw new IllegalStateException(e);}}
    private static void clickCatalog(int kind){int row=filtered().indexOf(kind);if(row<0||row>=6)throw new IllegalStateException("строка не видна: "+kind);click(145,70+34*row);}
    private static Robot robot(){try{if(robot==null)robot=new Robot();return robot;}catch(java.awt.AWTException e){throw new IllegalStateException(e);}}
    private static void move(int x,int y){var w=Minecraft.getInstance().getWindow();robot().mouseMove(w.getX()+(int)Math.round(x*w.getGuiScale()),w.getY()+(int)Math.round(y*w.getGuiScale()));}
    private static void click(int x,int y){move(x,y);var r=robot();r.mousePress(InputEvent.BUTTON1_DOWN_MASK);r.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);}
    private static void key(int code,boolean ctrl){var r=robot();if(ctrl)r.keyPress(KeyEvent.VK_CONTROL);r.keyPress(code);r.keyRelease(code);if(ctrl)r.keyRelease(KeyEvent.VK_CONTROL);}
}
