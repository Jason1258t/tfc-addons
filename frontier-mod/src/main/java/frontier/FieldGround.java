package frontier;

import frontier.WaterPlan.Layer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.ItemAbilities;

/** Only bare soil and an explicitly authorised, contained outlet. Never dig through stone to reach a target. */
final class FieldGround {
    private static final TagKey<Block> CLAY = tag("increases_soil_hydration"), DRAIN = tag("decreases_soil_hydration");
    private static TagKey<Block> tag(String name) {
        return TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("tfc", name));
    }
    static Layer layer(BlockState b) {
        return b.is(CLAY) ? Layer.CLAY : b.is(DRAIN) ? Layer.DRAIN : Layer.SOIL;
    }
    static boolean kind(BlockState b, String path) {
        var id = BuiltInRegistries.BLOCK.getKey(b.getBlock());
        return id.getNamespace().equals("tfc") && id.getPath().startsWith(path+"/");
    }
    static boolean dirt(BlockState b) { return kind(b,"dirt"); }
    // Physical preview only. The server also asks TFC for the simulated result of the actual hoe.
    static boolean tillable(Level level,BlockPos p) {
        if (!level.isInWorldBounds(p.below()) || !level.isInWorldBounds(p.above(2)) || !level.hasChunkAt(p)) return false;
        var state=level.getBlockState(p);
        return (dirt(state) || kind(state,"grass")) && solid(level,p) && solid(level,p.below())
                && level.isEmptyBlock(p.above()) && level.isEmptyBlock(p.above(2));
    }
    static int[] hoeSlots(Container chest,int count) {
        int[] tools=new int[count];
        int assigned=0;
        for (int i=2;i<chest.getContainerSize() && assigned<count;i++) {
            var stack=chest.getItem(i);
            if (stack.getCount()!=1 || !stack.isDamageableItem() || !stack.canPerformAction(ItemAbilities.HOE_TILL)) continue;
            int uses=stack.getMaxDamage()-stack.getDamageValue();
            for (;uses>0 && assigned<count;uses--) tools[assigned++]=i;
        }
        if (assigned<count) throw new IllegalArgumentException(
                "Для вспашки нужна мотыга в рабочем сундуке. Не хватает применений · "+(count-assigned));
        return tools;
    }
    static boolean terrain(BlockState b) {
        return dirt(b) || kind(b,"grass") || b.is(Blocks.DIRT) || b.is(Blocks.CLAY)
                || b.is(Blocks.GRAVEL) || b.is(Blocks.SAND) || b.is(Blocks.RED_SAND)
                || kind(b,"sand") || kind(b,"rock/gravel") || kind(b,"clay");
    }
    static BlockState material(ItemStack s) {
        if (s.isEmpty() || !(s.getItem() instanceof BlockItem item) || !s.getComponentsPatch().isEmpty())
            return Blocks.AIR.defaultBlockState();
        return item.getBlock().defaultBlockState();
    }
    static boolean supply(BlockState b) {
        return terrain(b) && (layer(b)!=Layer.SOIL || dirt(b));
    }
    static int slot(Container chest, Predicate<ItemStack> accepts) {
        for (int i=2;i<chest.getContainerSize();i++) if (accepts.test(chest.getItem(i))) return i;
        return -1;
    }
    private static final TagKey<Fluid> FRESH=TagKey.create(Registries.FLUID,ResourceLocation.parse("tfc:hydrating"));
    static boolean fresh(ServerLevel level,BlockPos pos) {
        var fluid=level.getFluidState(pos);
        return fluid.is(FRESH) && fluid.isSource();
    }
    static boolean feed(ServerLevel level,BlockPos pos) {
        int adjacent=0;
        boolean water=false;
        for (var d:Direction.Plane.HORIZONTAL) {
            var next=pos.relative(d);
            if (!kind(level.getBlockState(next),"rock/aqueduct")) continue;
            adjacent++;
            water|=fresh(level,next) || fresh(level,next.relative(d));
        }
        return adjacent==1 && water;
    }
    static int channel(Container chest) {
        return slot(chest,s -> kind(material(s),"rock/aqueduct"));
    }
    static int lid(Container chest) {
        return slot(chest,s -> material(s).getBlock() instanceof SlabBlock && !material(s).hasBlockEntity());
    }
    static boolean solid(Level l, BlockPos p) {
        var s=l.getBlockState(p);
        return s.getFluidState().isEmpty() && !s.hasBlockEntity() && s.isCollisionShapeFullBlock(l,p);
    }

    record Planting(Map<FieldCrop,Integer> counts,boolean irrigated) {
        Planting {counts=Map.copyOf(counts);}
        String label() {
            var names=new StringJoiner(" · ");
            for (var crop:List.of(FieldCrop.CARROT,FieldCrop.CABBAGE,FieldCrop.BARLEY,FieldCrop.TOMATO,FieldCrop.PUMPKIN))
                if (counts.getOrDefault(crop,0)>0)
                names.add(crop.label+" × "+counts.get(crop));
            return names.toString();
        }
    }

    record Survey(List<WaterPlan.Cell> cells, WaterPlan.Design plan, int cut, int fill,int pending,Planting crop,long till) {
        String summary() {
            if (till!=0) return "Вспахать · "+Long.bitCount(till)+" из "+cells.size()+" · мотыга из рабочего сундука"
                    +(pending==0?"":" · после вспашки нужен полив · грядок "+pending+" · до "+(pending*FieldMoisture.DOSE)+" мБ");
            if (crop!=null) return "Посевы · "+crop.label()+
                    (crop.irrigated()?". Пока растения на грядках, на всём участке только полив. Земляные работы приостановлены"
                            :". Без вентиля. Земляные работы приостановлены, пока на участке есть растения");
            if (pending>0) return "Ожидается полив через вентиль · грядок "+pending+
                    " · до "+(pending*FieldMoisture.DOSE)+" мБ. Проверьте культуру перед подачей";
            int low=100,high=0,afterLow=100,afterHigh=0;
            int[] need=new int[3];
            for (int i=0;i<cells.size();i++) {
                var cell=cells.get(i);
                var next=plan.layers().get(i);
                int h=cell.moisture(next,plan.water());
                low=Math.min(low,cell.actual()); high=Math.max(high,cell.actual());
                afterLow=Math.min(afterLow,h); afterHigh=Math.max(afterHigh,h);
                if (cell.current()!=next) need[next.ordinal()]++;
            }
            return low+"–"+high+"% → "+afterLow+"–"+afterHigh+"% · снять "+cut+", досыпать "+fill
                    +" · подслой · песок или гравий "+need[Layer.DRAIN.ordinal()]+", земля "+need[Layer.SOIL.ordinal()]
                    +", глина "+need[Layer.CLAY.ordinal()]+" · продлить акведук "+(plan.water()?"да":"нет");
        }
    }

    static Survey survey(ServerLevel l,Container chest,List<BlockPos> beds,int low,int high,BlockPos outlet,boolean selected,boolean layout) {
        if (selected && outlet!=null && !(l.getBlockEntity(outlet) instanceof IrrigationValve))
            throw new IllegalArgumentException("Проверьте вентиль на водозаборе");
        var cells=new ArrayList<WaterPlan.Cell>();
        var crops=new EnumMap<FieldCrop,Integer>(FieldCrop.class);
        int[] stock=new int[3];
        for (int i=2;i<chest.getContainerSize();i++) {
            var stack=chest.getItem(i);
            var b=material(stack);
            if (supply(b)) stock[layer(b).ordinal()]+=stack.getCount();
        }
        int cut=0,fill=0;
        long till=0;
        try {
            var type=Class.forName("net.dries007.tfc.common.blocks.soil.FarmlandBlock");
            var instant=type.getMethod("getInstantHydration",Level.class,BlockPos.class);
            var rain=type.getMethod("getInstantRainHydration",Level.class,BlockPos.class);
            var wet=type.getMethod("isSourceBlockPresent",Level.class,BlockPos.class);
            long now=FieldMoisture.now();
            for (var p:beds) {
                var top=l.getBlockState(p);
                var above=l.getBlockState(p.above());
                var sub=l.getBlockState(p.below());
                boolean farm=type.isInstance(top.getBlock());
                // Only an intact supported tomato can occupy the second block of a surveyed crop.
                if (!solid(l,p.below()) || !l.isEmptyBlock(p.above(2)) && !(selected && FieldCrop.tomatoTop(l,p.above())))
                    throw new IllegalArgumentException("Занята грядка или нет опоры "+p.toShortString());
                if (layout && !farm && tillable(l,p)) {
                    till|=1L<<cells.size();
                } else if (selected) {
                    if (!farm || !kind(top,"farmland") || FieldCrop.measure(l,p)==null || !above.getFluidState().isEmpty())
                        throw new IllegalArgumentException("Проверьте пашню "+p.toShortString());
                    if (!above.isAir()) {
                        var planted=FieldCrop.planted(l,p);
                        if (planted==null || !above.canSurvive(l,p.above()))
                            throw new IllegalArgumentException("Проверьте пашню и посевы · "+p.toShortString());
                        crops.merge(planted,1,Integer::sum);
                    }
                } else {
                    if (!(top.isAir() || dirt(top) || kind(top,"grass") || farm)
                            || (!above.isAir() && (farm || top.isAir() || !dirt(above))))
                        throw new IllegalArgumentException("Занята грядка или нет опоры "+p.toShortString());
                    if (!above.isAir()) cut++;
                    if (top.isAir()) fill++;
                }
                boolean reach=outlet!=null && Math.max(Math.abs(outlet.getX()-p.getX()),Math.abs(outlet.getZ()-p.getZ()))<=4;
                int r=(int)rain.invoke(null,l,p);
                boolean w=(boolean)wet.invoke(null,l,p) || farm && FieldMoisture.paid(l,p,now);
                int h=(int)instant.invoke(null,l,p);
                if (layer(sub).moisture(r,w)!=h) throw new IllegalStateException("Изменилась модель TFC");
                cells.add(new WaterPlan.Cell(r,layer(sub),w,reach,terrain(sub) && solid(l,p.below(2))));
            }
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IllegalStateException("Недоступен расчёт влажности TFC",failure);
        }
        if ((stock[Layer.SOIL.ordinal()]-=fill)<0) throw new IllegalStateException("Для выравнивания нужна земля TFC");
        // The farmer can change crops independently on each bed. Any standing crop protects all beds.
        var crop=crops.isEmpty()?null:new Planting(crops,outlet!=null);
        if (layout && till!=0 && crop!=null)
            throw new IllegalArgumentException("Вспашка доступна только на поле без растений");
        if (layout || crop!=null || outlet!=null && l.getBlockEntity(outlet) instanceof IrrigationValve
                && beds.stream().allMatch(p->kind(l.getBlockState(p),"farmland"))) {
            int pending=WaterPlan.doses(cells,low,high);
            if (crop!=null && (pending<0 || outlet==null && pending>0))
                throw new IllegalArgumentException("Посевы не позволяют менять грунт. Измените границы влажности или дождитесь уборки");
            if (layout && (pending<0 || outlet==null && pending>0))
                throw new IllegalArgumentException("Влажность не подходит. Подслой по схеме не меняется. Проверьте границы и подвод воды");
            if (layout || pending>0 || crop!=null) return new Survey(cells,
                    new WaterPlan.Design(cells.stream().map(WaterPlan.Cell::current).toList(),false,0),cut,fill,pending,crop,till);
        }
        boolean place=outlet!=null && l.isEmptyBlock(outlet) && l.isEmptyBlock(outlet.above())
                && solid(l,outlet.below()) && channel(chest)>=0 && feed(l,outlet);
        var plan=WaterPlan.solve(cells,low,high,stock,place);
        if (plan==null) {
            int bad=0;
            String first="";
            for (int i=0;i<cells.size();i++) {
                int h=cells.get(i).actual();
                if (WaterPlan.within(h,low,high)) continue;
                if (bad++==0) first=beds.get(i).toShortString()+" · "+h+"%";
            }
            throw new IllegalStateException("Вне границ "+low+"–"+high+"% · "+bad+" из "+beds.size()
                    +". Первая грядка "+first+". Проверьте подслой, запасы и подвод воды");
        }
        return new Survey(cells,plan,cut,fill,0,null,0);
    }
}
