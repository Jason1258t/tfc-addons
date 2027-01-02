package frontier.devtest;

import frontier.client.WarehouseScreen;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import tfc.stand.scene.Scene;

/** Dedicated stand client only. Exercise two real window sizes, keeping the configured GUI scale and locale. */
final class CanopyLayout {
    private final int[] width=new int[1],height=new int[1];
    private int originalWidth,originalHeight,small;
    private static Minecraft mc() {return Minecraft.getInstance();}
    private static long window() {return mc().getWindow().getWindow();}
    private void read() {GLFW.glfwGetWindowSize(window(),width,height);}
    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    private static void fits(Scene scene,Component label,int pixels,int rows) {
        var font=mc().font;
        var lines=font.split(label,pixels);
        scene.check("Умещается · "+label.getString(),!lines.isEmpty() && lines.size()<=rows
                && lines.stream().allMatch(line->font.width(line)<=pixels));
    }

    private static void controls(Scene scene,WarehouseScreen screen) {
        var buttons=screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.visible).toList();
        scene.check("Карточка целиком",screen.width>=316 && screen.height>=234);
        for (var b:buttons) {
            scene.check("Границы кнопки "+b.getMessage().getString(),b.getX()>=0 && b.getY()>=0
                    && b.getX()+b.getWidth()<=screen.width && b.getY()+b.getHeight()<=screen.height
                    && mc().font.width(b.getMessage())<=b.getWidth()-4);
            for (var other:buttons) if (b!=other && b.getX()<other.getX()+other.getWidth()
                    && b.getX()+b.getWidth()>other.getX() && b.getY()<other.getY()+other.getHeight()
                    && b.getY()+b.getHeight()>other.getY()) throw new AssertionError("overlapping buttons");
        }
        fits(scene,tr("shed_title"),144,1);
    }

    private void sample(Scene scene,Consumer<String> press,int w,String name) {
        scene.client("Изменить ширину окна до "+w,()->GLFW.glfwSetWindowSize(window(),w,720));
        scene.until("Окно "+w+"×720",180,()->{
            read();
            return width[0]==w && height[0]==720 && mc().screen instanceof WarehouseScreen screen
                    && screen.width==mc().getWindow().getGuiScaledWidth() && screen.height==mc().getWindow().getGuiScaledHeight();
        });
        scene.ticks(10).client("Читаемость карты",()->{
            var screen=(WarehouseScreen)mc().screen;
            scene.note("Окно "+w+"×720 · интерфейс "+screen.width+"×"+screen.height);
            if (small==0) small=screen.width;
            else scene.check("Карта на более широком экране",screen.width>small);
            controls(scene,screen);
            var menu=screen.getMenu().landPage();
            var card=menu.getCompound("Warehouse");
            scene.check("Открыта действующая бронь",!card.getBoolean("Signed") && menu.hasUUID("Booking")
                    && card.getUUID("Id").equals(menu.getUUID("Booking")) && card.getInt("Samples")==174);
            fits(scene,tr("shed_size"),153,1);
            fits(scene,tr("shed_lane"),153,1);
            fits(scene,tr("shed_corner",BlockPos.of(card.getLong("Corner")).toShortString()),153,1);
            fits(scene,tr("shed_door","↑",BlockPos.of(card.getLong("Door")).toShortString()),153,1);
            fits(scene,tr("shed_drive",BlockPos.of(card.getLong("Lane")).toShortString()),153,1);
            fits(scene,tr("shed_samples",174,174),153,1);
            fits(scene,tr("shed_budget"),151,3);
            fits(scene,tr("shed_next"),291,2);
        });
        scene.ticks(4).shot("map_"+name);
        scene.client("Открыть только ведомость материалов",()->press.accept("shed_materials"));
        scene.ticks(6).client("Читаемость ведомости",()->{
            var screen=(WarehouseScreen)mc().screen;
            var card=screen.getMenu().landPage().getCompound("Warehouse");
            controls(scene,screen);
            fits(scene,Component.translatableWithFallback(card.getString("WoodKey"),card.getString("Wood")),286,2);
            fits(scene,Component.literal(card.getString("Bill")),286,2);
            fits(scene,Component.literal(card.getString("Shortage")),286,2);
            fits(scene,tr("shed_estimate"),286,5);
            fits(scene,tr("shed_return"),198,2);
        });
        scene.ticks(4).shot("bill_"+name);
        scene.client("Вернуться к плану",()->press.accept("shed_map"));
    }

    static void check(Scene scene,Consumer<String> press) {
        var probe=new CanopyLayout();
        scene.client("Исходное окно стенда",()->{
            if (GLFW.glfwGetWindowMonitor(window())!=0) throw new AssertionError("windowed stand required");
            probe.read();probe.originalWidth=probe.width[0];probe.originalHeight=probe.height[0];
        });
        probe.sample(scene,press,960,"small");
        probe.sample(scene,press,1280,"wide");
        scene.client("Вернуть размер",()->GLFW.glfwSetWindowSize(window(),probe.originalWidth,probe.originalHeight));
        scene.until("Размер восстановлен",180,()->{
            probe.read();
            return probe.width[0]==probe.originalWidth && probe.height[0]==probe.originalHeight;
        });
    }
}
