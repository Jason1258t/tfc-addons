package frontier.client;

import frontier.FieldLayout;
import frontier.FieldLayout.Part;
import frontier.FieldLayout.Plan;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;

import static frontier.LandBook.R;
import static frontier.LandBook.SIDE;

/** A guide over the existing land map. Counts describe visible blocks only, never permission to use them. */
final class FieldLayoutMap {
    private static final int INK=0xff312e26;
    final Plan plan;
    // A drill lane can face only north or south. Browsing past it must not rotate the other layouts.
    private final int turns;
    private final Map<BlockPos,Part> parts=new LinkedHashMap<>();
    private final int[] total=new int[Part.values().length],ready=total.clone();

    static FieldLayoutMap start(BlockPos anchor) {
        return new FieldLayoutMap(FieldLayout.place(FieldLayout.code(FieldLayout.Design.BED,0,false),anchor),0);
    }
    private FieldLayoutMap(Plan plan,int turns) {
        this.plan=plan;
        this.turns=turns;
        plan.beds().forEach(p->parts.put(p,Part.BED));
        plan.paths().forEach(p->parts.put(p,Part.PATH));
        plan.pipes().forEach(p->parts.put(p,Part.PIPE));
        if (!plan.dry()) parts.put(plan.anchor(),Part.VALVE);
        parts.values().forEach(part->total[part.ordinal()]++);
    }
    FieldLayoutMap at(BlockPos anchor) {
        return new FieldLayoutMap(FieldLayout.place(plan.code(),anchor),turns);
    }
    FieldLayoutMap cycle(int by) {
        var designs=FieldLayout.Design.values();
        var next=designs[Math.floorMod(plan.design().ordinal()+by,designs.length)];
        return new FieldLayoutMap(FieldLayout.place(FieldLayout.code(next,turns,plan.dry()),plan.anchor()),turns);
    }
    FieldLayoutMap rotate() {
        int angle=(turns+(plan.design()==FieldLayout.Design.DRILL?2:1))%4;
        int code=FieldLayout.code(plan.design(),angle,plan.dry());
        return new FieldLayoutMap(FieldLayout.place(code,plan.anchor()),angle);
    }
    FieldLayoutMap toggleWater() {
        int code=FieldLayout.code(plan.design(),turns,!plan.dry());
        return new FieldLayoutMap(FieldLayout.restore(code,plan.beds()),turns);
    }
    private static Component tr(String name,Object... args) {
        return Component.translatable("frontier.land."+name,args);
    }
    static Component name(FieldLayout.Design design) {
        return switch (design) {
            case BED -> tr("layout_bed");
            case GARDEN -> tr("layout_garden");
            case GRAIN -> tr("layout_grain");
            case INDUSTRIAL -> tr("layout_industrial");
            case DRILL -> tr("layout_drill");
        };
    }
    private static Component label(Part part) {
        return switch (part) {
            case BED -> tr("layout_beds");
            case PATH -> tr("layout_paths");
            case VALVE -> tr("layout_valve");
            case PIPE -> tr("layout_pipes");
        };
    }
    private static int color(Part part) {
        return switch (part) {
            case BED -> 0xffa6521a;
            case PATH -> 0xffffe6ae;
            case VALVE -> 0xff124293;
            case PIPE -> 0xff59e7ed;
        };
    }
    private static String arrow(Direction facing) {
        return switch (facing) {
            case NORTH -> "↑";
            case WEST -> "←";
            case EAST -> "→";
            default -> "↓";
        };
    }
    Component tip(BlockPos p,Level level) {
        var part=parts.get(p);
        if (part==null) return null;
        var status=plan.ready(level,part,p)?tr("layout_present"):tr("layout_missing");
        return Component.empty().append(label(part)).append(" · ").append(status);
    }

    void overlay(GuiGraphics g,Level level,BlockPos center,int left,int top,int tile,byte[] cells) {
        java.util.Arrays.fill(ready,0);
        parts.forEach((p,part)->{
            int dx=p.getX()-center.getX()+R,dz=p.getZ()-center.getZ()+R;
            if (dx<0 || dz<0 || dx>=SIDE || dz>=SIDE) return;
            int x=left+dx*tile,y=top+dz*tile;
            boolean ok=plan.ready(level,part,p);
            if (ok) ready[part.ordinal()]++;
            g.fill(x,y,x+6,y+6,color(part));
            if (part==Part.BED) {
                g.fill(x+1,y+1,x+5,y+2,0xffffbf72);
                g.fill(x+1,y+4,x+5,y+5,0xffffbf72);
            }
            if (part==Part.PIPE) {
                if (plan.facing().getAxis()==Direction.Axis.Z) g.fill(x+2,y,x+4,y+7,0xff21617e);
                else g.fill(x,y+2,x+7,y+4,0xff21617e);
            }
            if (ok) g.fill(x+2,y+2,x+4,y+4,0xff034612);
            if (cells[dz*SIDE+dx]==0) g.fill(x,y,x+6,y+2,0xffde1924);
            if (p.equals(plan.anchor())) {
                int dxTip=plan.facing().getStepX()*2,dzTip=plan.facing().getStepZ()*2;
                g.renderOutline(x-1,y-1,8,8,0xfffff14e);
                if (!plan.dry()) g.fill(x+2+dxTip,y+2+dzTip,x+4+dxTip,y+4+dzTip,-1);
            }
        });
    }

    void legend(GuiGraphics g,Font font,int x,int y) {
        var title=name(plan.design());
        g.drawString(font,title,x+69-font.width(title)/2,y+34,INK,false);
        int width=1+plan.last().getX()-plan.first().getX(),height=1+plan.last().getZ()-plan.first().getZ();
        g.drawString(font,tr("layout_size",width,height,plan.beds().size()),x,y+50,INK,false);
        g.drawString(font,font.plainSubstrByWidth("A "+plan.anchor().toShortString(),139),x,y+62,INK,false);
        int top=y+117;
        for (var part:Part.values()) {
            int i=part.ordinal();
            if (total[i]==0) continue;
            g.fill(x,top,x+9,top+9,INK);
            g.fill(x+1,top+1,x+8,top+8,color(part));
            g.drawString(font,label(part),x+13,top,INK,false);
            var count=ready[i]+"/"+total[i];
            g.drawString(font,count,x+137-font.width(count),top,ready[i]==total[i]?0xff24522d:0xff862823,false);
            top+=11;
        }
        if (plan.dry()) g.drawWordWrap(font,tr("layout_dry_info"),x,y+143,139,INK);
        else g.drawString(font,tr("layout_inlet",arrow(plan.facing().getOpposite())),x,y+163,INK,false);
    }
}
