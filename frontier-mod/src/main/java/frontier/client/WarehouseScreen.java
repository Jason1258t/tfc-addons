package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.WarehousePlan;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;

/** Read-only inspection until a fresh server offer is explicitly reviewed and confirmed. */
public final class WarehouseScreen extends Screen implements MenuAccess<FactoriaCoreMenu> {
    private static final int PAPER=0xffeadbb5, INK=0xff312e26, RED=0xffa43226, UNIT=18;
    private final LandBookScreen parent;
    private final CompoundTag card;
    private final BlockPos corner,origin;
    private final Direction front;
    private final List<WarehousePlan.Cell> cells;
    private final Map<BlockPos,Part> materialsAt=new LinkedHashMap<>();
    private final Map<BlockPos,String> faults=new LinkedHashMap<>();
    private int x,y,layer,index=-1;
    private BlockPos selected;
    private boolean materials,review,confirm;

    private static Component tr(String key,Object... values) {
        return Component.translatable("frontier.land."+key,values);
    }
    WarehouseScreen(LandBookScreen parent,CompoundTag card) {
        super(tr("shed_title"));
        this.parent=parent;
        this.card=card;
        corner=BlockPos.of(card.getLong("Corner"));
        front=Direction.valueOf(card.getString("Front"));
        cells=WarehousePlan.layout(corner,front);
        // North stays at the top. Only the project rotates, inside the seven-cell square.
        origin=WarehousePlan.at(corner,front,2,0,1).offset(-3,0,-3);
        for (long p:card.getLongArray("posts")) materialsAt.put(BlockPos.of(p),Part.POST);
        for (long p:card.getLongArray("bins")) materialsAt.put(BlockPos.of(p),Part.BOX);
        for (long p:card.getLongArray("cover")) materialsAt.put(BlockPos.of(p),Part.ROOF);
        for (var entry:card.getList("Faults",Tag.TAG_COMPOUND)) {
            var row=(CompoundTag)entry;
            faults.put(BlockPos.of(row.getLong("Pos")),row.getString("Reason"));
        }
    }

    @Override public FactoriaCoreMenu getMenu() {return parent.getMenu();}
    @Override public boolean isPauseScreen() {return false;}
    @Override public void onClose() {minecraft.setScreen(parent);}
    @Override public void tick() {
        if (minecraft.player==null || minecraft.player.containerMenu!=getMenu()) minecraft.setScreen(null);
    }
    @Override protected void init() {
        x=(width-312)/2;y=(height-230)/2;
        confirm=false;
        buttons();
    }
    private Button btn(int left,int top,int width,Component caption,Runnable task) {
        return addRenderableWidget(Button.builder(caption,b->task.run()).bounds(x+left,y+top,width,17).build());
    }
    private void show(int height,BlockPos focus) {
        layer=height;selected=focus;buttons();
    }
    private void buttons() {
        clearWidgets();
        if (review) {
            btn(7,6,47,tr("back"),()->{review=false;confirm=false;buttons();});
            if (canSign()) btn(12,200,288,confirm?tr("confirm"):card.getBoolean("Signed")
                    ?tr("shed_accept"):tr("shed_permit"),()->{
                if (!confirm) {confirm=true;buttons();return;}
                parent.submitWarehouse(card);
                minecraft.setScreen(parent);
            });
            return;
        }
        btn(7,6,47,tr("back"),this::onClose);
        if (!card.getString("Bill").isBlank())
            btn(231,6,74,materials?tr("shed_map"):tr("shed_materials"),()->{materials=!materials;buttons();});
        if (materials) {
            btn(215,200,84,tr("shed_terms"),()->{review=true;buttons();});
            return;
        }
        if (faults.isEmpty()) btn(150,175,151,tr("shed_terms"),()->{review=true;buttons();});
        btn(11,173,29,Component.literal("Y−"),()->show(layer-1,null)).active=layer>-2;
        btn(108,173,29,Component.literal("Y+"),()->show(layer+1,null)).active=layer<3;
        if (!faults.isEmpty()) btn(150,145,151,tr("shed_find"),()->{
            index=(index+1)%faults.size();
            var pos=List.copyOf(faults.keySet()).get(index);
            show(pos.getY()-corner.getY(),pos);
        });
    }

    private boolean canSign() {
        return card.getLong("Signature")!=0 && faults.isEmpty() && card.getInt("Samples")==cells.size()
                && (!card.getBoolean("Signed") || card.getBoolean("Ready"));
    }
    private Component wood() {
        var key=card.getString("WoodKey");
        return key.isBlank()?Component.literal(card.getString("Wood"))
                :Component.translatableWithFallback(key,card.getString("Wood"));
    }

    private enum Part {
        GROUND(0xff987451), ROOF(0xffa95e38), ENTRY(0xff529ea0),
        POST(0xff98653b), BOX(0xffd69a32), OPEN(0xff98ae7a);
        final int color;
        Part(int color) { this.color=color; }
    }

    private Part part(BlockPos p) {
        int relative=p.getY()-corner.getY();
        if (relative<0) return Part.GROUND;
        var material=materialsAt.get(p);
        if (material!=null) return material;
        var dx=p.getX()-corner.getX();
        var dz=p.getZ()-corner.getZ();
        int depth=-dx*front.getStepX()-dz*front.getStepZ();
        int across=dx*front.getClockWise().getStepX()+dz*front.getClockWise().getStepZ();
        if (depth<0 || depth==0 && across==2 && relative<2) return Part.ENTRY;
        return Part.OPEN;
    }
    private String arrow() {
        return switch (front) {
            case NORTH -> "↑"; case EAST -> "→"; case SOUTH -> "↓"; case WEST -> "←";
            default -> "";
        };
    }
    private Component remaining() {
        return tr("shed_remaining",card.getInt("Logs"),card.getInt("Planks"),card.getInt("Chests"));
    }
    private void line(GuiGraphics g,Component text,int top,int color) {
        g.drawString(font,font.plainSubstrByWidth(text.getString(),153),x+150,y+top,color,false);
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(x-2,y-2,x+314,y+232,0xff412c21);
        g.fill(x,y,x+312,y+230,PAPER);
        g.fill(x+2,y+2,x+310,y+25,0xff394638);
        if (!materials && !review) g.fill(x+9,y+38,x+139,y+168,INK);
        g.fill(x+6,y+197,x+306,y+224,0xffdac79e);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float dt) {
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,review?tr("shed_terms"):title,x+156,y+10,0xffffe8ba);
        boolean signed=card.getBoolean("Signed");
        if (review) {
            g.drawString(font,tr("shed_corner",corner.toShortString()),x+12,y+34,INK,false);
            g.drawString(font,tr("shed_door",arrow(),BlockPos.of(card.getLong("Door")).toShortString()),x+12,y+47,INK,false);
            g.drawWordWrap(font,wood(),x+12,y+60,286,INK);
            g.drawWordWrap(font,Component.literal(card.getString("Bill")),x+12,y+75,286,INK);
            g.fill(x+8,y+97,x+304,y+170,0xffdac79e);
            var terms=card.getString("Terms");
            g.drawWordWrap(font,terms.isBlank()?tr("shed_pending"):Component.literal(terms),x+12,y+102,286,INK);
            if (confirm) g.drawWordWrap(font,signed?tr("shed_accept_check"):tr("shed_permit_check"),x+12,y+174,286,RED);
            else if (signed) g.drawString(font,tr("shed_progress",card.getInt("Installed")),x+12,y+178,INK,false);
            if (!canSign()) g.drawWordWrap(font,tr("shed_unavailable"),x+12,y+201,286,INK);
            return;
        }
        if (materials) {
            g.drawString(font,tr("shed_wood"),x+12,y+36,INK,false);
            g.drawWordWrap(font,wood(),x+12,y+49,286,INK);
            g.fill(x+10,y+74,x+302,y+102,0xffdac79e);
            g.drawWordWrap(font,Component.literal(card.getString("Bill")),x+12,y+79,286,INK);
            g.drawWordWrap(font,Component.literal(card.getString("Shortage")),x+12,y+111,286,INK);
            g.drawWordWrap(font,signed?remaining():tr("shed_estimate"),x+12,y+138,286,INK);
            g.drawWordWrap(font,signed?tr("shed_fixed"):tr("shed_return"),x+10,y+201,198,INK);
            return;
        }
        g.drawCenteredString(font,tr("shed_north"),x+74,y+28,INK);
        g.drawCenteredString(font,"Y "+(corner.getY()+layer),x+74,y+178,INK);
        var arrow=arrow();
        line(g,tr("shed_size"),32,INK);
        line(g,tr("shed_lane"),44,INK);
        line(g,tr("shed_corner",corner.toShortString()),60,INK);
        line(g,tr("shed_door",arrow,BlockPos.of(card.getLong("Door")).toShortString()),72,INK);
        line(g,tr("shed_drive",BlockPos.of(card.getLong("Lane")).toShortString()),84,INK);
        line(g,tr("shed_samples",card.getInt("Samples"),cells.size()),100,INK);
        line(g,tr("shed_faults",faults.size()),112,faults.isEmpty()?INK:RED);
        line(g,signed?tr("shed_progress",card.getInt("Installed"))
                :card.getBoolean("Started")?tr("shed_started"):tr("shed_held"),127,INK);
        if (selected!=null) {
            line(g,tr("shed_issue",index+1,faults.size()),167,RED);
            line(g,Component.literal(selected.toShortString()),179,INK);
        } else if (faults.isEmpty()) {
            g.drawWordWrap(font,signed?remaining():tr("shed_budget"),x+150,y+145,151,INK);
        }
        Component hint=selected!=null?Component.literal(faults.get(selected))
                : !faults.isEmpty()?tr("shed_blocked")
                : signed?(card.getBoolean("Ready")?tr("shed_ready"):tr("shed_fixed"))
                : card.getBoolean("Started")?tr("shed_pause"):tr("shed_next");
        var lines=font.split(hint,291);
        for (int i=0;i<Math.min(2,lines.size());i++)
            g.drawString(font,lines.get(i),x+10,y+201+10*i,faults.isEmpty()?INK:RED,false);
        Component tip=null;
        for (var cell:cells) {
            var p=cell.pos();
            if (p.getY()!=corner.getY()+layer) continue;
            int left=x+11+(p.getX()-origin.getX())*UNIT,top=y+40+(p.getZ()-origin.getZ())*UNIT;
            var part=part(p);
            g.fill(left,top,left+17,top+17,faults.containsKey(p)?RED:part.color);
            if (p.equals(selected)) {
                g.fill(left,top,left+17,top+17,0xffffd865);
                g.fill(left+2,top+2,left+15,top+15,RED);
            }
            if (p.equals(corner)) g.drawCenteredString(font,"A",left+8,top+5,-1);
            if (p.asLong()==card.getLong("Door")) g.drawCenteredString(font,arrow,left+8,top+5,-1);
            if (mx>=left && mx<left+17 && my>=top && my<top+17) {
                var name=switch (part) {
                    case GROUND -> tr("shed_ground");
                    case ROOF -> tr("shed_roof");
                    case ENTRY -> tr("shed_entry");
                    case POST -> tr("shed_post");
                    case BOX -> tr("shed_box");
                    case OPEN -> tr("shed_clear");
                };
                tip=name.copy().append(" · "+p.toShortString());
            }
        }
        if (tip!=null) g.renderTooltip(font,tip,mx,my);
    }
}
