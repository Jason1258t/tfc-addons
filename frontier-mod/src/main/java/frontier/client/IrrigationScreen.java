package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.FieldLayout;
import frontier.LandBook;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.neoforge.network.PacketDistributor;

/** A read-only cost sheet until the owner explicitly calls the builder. */
final class IrrigationScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int INK=0xff312e26,LINES=11;
    private final LandBookScreen parent;
    private final FieldLayout.Plan plan;
    private final LandBook.Request quote,recall;
    private final String status;
    private int x,y,ticks,page;
    private CompoundTag seen,review;
    private LandBook.Request waiting;
    private Component problem;
    private boolean assigned,confirm;
    private Component returned;
    private List<FormattedCharSequence> lines;

    IrrigationScreen(LandBookScreen parent,FieldLayout.Plan plan,CompoundTag view) {
        super(tr("build_title"));
        this.parent=parent;
        this.plan=plan;
        status=view.getString("BuildStatus");
        var p=plan.anchor();
        recall=view.hasUUID("BuildDelivery") && view.getLong("BuildAnchor")==p.asLong()
                ?new LandBook.Request(parent.getMenu().containerId,LandBook.Action.BUILD_RETURN,p,p,p,
                        view.getUUID("BuildDelivery"),view.getInt("BuildPhase"),0):null;
        quote=LandBook.buildQuote(getMenu().containerId,plan);
        seen=getMenu().landPage();
    }
    private static Component tr(String name,Object... args) {
        return Component.translatable("frontier.land."+name,args);
    }
    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {minecraft.setScreen(parent);}
    @Override protected void init() {
        x=(width-312)/2;y=(height-230)/2;
        buttons();
    }

    private void send() {
        if (waiting!=null || assigned) return;
        problem=null;page=ticks=0;
        waiting=recall!=null?recall:review==null?quote:LandBook.buildApproval(quote,review);
        if (waiting==null || seen!=getMenu().landPage()) {
            waiting=null;problem=tr("field_changed");review=null;
        } else PacketDistributor.sendToServer(waiting);
        buttons();
    }

    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) {minecraft.setScreen(null);return;}
        var result=getMenu().landPage();
        if (waiting==null) {
            if (seen!=result && !assigned) {
                seen=result;problem=tr("field_changed");review=null;page=0;buttons();
            }
            return;
        }
        boolean signing=waiting.action()==LandBook.Action.BUILD_ASSIGN;
        if (result==null || result==seen || !waiting.action().name().equals(result.getString("Action"))) {
            if (++ticks<100) return;
            problem=tr("timeout");
        } else if (result.contains("Error")) problem=Component.literal(result.getString("Error"));
        else if (waiting==recall) {
            if (result.getBoolean("Success") && !result.getString("Message").isBlank())
                returned=Component.literal(result.getString("Message"));
            else problem=tr("field_changed");
        }
        else if (!LandBook.buildResult(quote,result,signing) || signing && (!waiting.id().equals(result.getUUID("Worker"))
                || result.getLong("Tank")!=review.getLong("Tank") || result.getInt("Missing")!=review.getInt("Missing")))
            problem=tr("field_changed");
        else assigned=signing;
        seen=result;waiting=null;
        review=problem==null?result:null;
        buttons();
    }

    private Component body() {
        if (waiting!=null) return tr("waiting");
        if (problem!=null) return problem;
        if (returned!=null) return returned;
        if (recall!=null) return Component.literal(status+"\n").append(tr("build_recall_hint"));
        if (assigned) return tr("build_sent");
        if (review!=null) return Component.literal(review.getString("Estimate")).append("\n").append(tr("build_charge"));
        var text=Component.empty();
        if (status!=null && !status.isBlank()) text.append(status+"\n");
        return text.append(tr("build_hint"));
    }

    private void button(int left,int top,int width,Component caption,Runnable task) {
        addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,18).build());
    }
    private void buttons() {
        clearWidgets();
        lines=font.split(body(),278);
        button(10,202,92,tr("back"),this::onClose);
        if (page>0) button(10,175,24,Component.literal("←"),()->{page--;buttons();});
        if ((page+1)*LINES<lines.size()) button(278,175,24,Component.literal("→"),()->{page++;buttons();});
        if (recall!=null) {
            if (returned==null && waiting==null && problem==null)
                button(110,202,192,confirm?tr("confirm"):tr("build_recall"),()->{
                    if (confirm) send();
                    else {confirm=true;buttons();}
                });
            return;
        }
        if (!assigned && waiting==null && (review==null || (page+1)*LINES>=lines.size()))
            button(110,202,192,review==null?tr("build_quote"):review.getInt("Trips")>0?tr("build_ship"):tr("build_sign"),this::send);
    }

    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+314,y+232,0xff412c21);
        g.fill(x,y,x+312,y+230,0xffeadbb5);
        g.fill(x+2,y+2,x+310,y+28,0xff394638);
        g.fill(x+7,y+49,x+305,y+171,0xffdac79e);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,x+156,y+11,0xffffe8ba);
        g.drawString(font,FieldLayoutMap.name(plan.design()).copy().append(" · "+plan.anchor().toShortString()),x+12,y+34,INK,false);
        for (int i=0;i<LINES && page*LINES+i<lines.size();i++)
            g.drawString(font,lines.get(page*LINES+i),x+14,y+55+10*i,problem!=null?0xff862823:assigned?0xff24522d:INK,false);
        if (lines.size()>LINES) {
            var footer=tr("device_page",page+1,(lines.size()+LINES-1)/LINES);
            g.drawString(font,footer,x+156-font.width(footer)/2,y+180,INK,false);
        }
    }
}
