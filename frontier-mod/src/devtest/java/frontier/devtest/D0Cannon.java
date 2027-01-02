package frontier.devtest;

import com.google.gson.Gson;
import frontier.FactoriaCoreBlockEntity;
import frontier.materials.*;
import frontier.materials.Materials.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.items.ItemStackHandler;
import tfc.stand.scene.Scene;
import static frontier.materials.BlockPalette.*;

/** Only the rig and foundation are fixtures. The printer alone owns the target volume. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT)
public final class D0Cannon {
    private static final List<Rig> rigs = new ArrayList<>();
    private static volatile boolean done=true;
    private static final String CREATE = "com.simibubi.create.";

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested("frontier-d0-print")) event.enqueueWork(() -> Scene.launch(D0Cannon::start));
    }
    private static void start() {
        var scene = new Scene("frontier-d0-print").gui(false);
        NeoForge.EVENT_BUS.addListener(D0Cannon::tick);
        scene.server("изолированный стенд",c -> {
            if (Scene.inWorld()) throw new IllegalStateException("Нужен новый мир");
            StandCalendar.set(c.level(),6000);
            c.level().setWeatherParameters(12000,0,false,false);
            var matrix = load(c.level());
            Group[] groups;
            try (var reader = c.server().getResourceManager().openAsReader(ResourceLocation.parse("frontier:materials/matrix.json"))) {
                groups = new Gson().fromJson(reader,Group[].class);
            } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
            for (var group : groups) {
                var missing = group.ids().stream().filter(id -> !member(group.tag(),id)).toList();
                scene.note("D0 registry "+group.shape()+" count="+group.ids().size()+" excluded="+missing);
            }
            var post = D0Project.cells(matrix,"I",0);
            int tested=0;
            for (var source : post.stream().map(Cell::source).distinct().toList()) {
                for (String id : matrix.group(source.id()).ids()) {
                    var to = state(new State(id,source.properties(),null));
                    if (!compatible(state(source),to)) scene.check("D0 state "+source+" -> "+to,false);
                    tested++;
                }
            }
            scene.note("D0 I registered state transfers="+tested);
            scene.check("D0 axis negative",!compatible(
                state(new State("tfc:wood/log/oak",Map.of("axis","y"),null)),
                state(new State("tfc:wood/log/maple",Map.of("axis","x"),null))));
            for (var p : BlockPos.betweenClosed(c.at(-17,29,-12),c.at(17,29,10)))
                c.set(p.immutable(),Blocks.SMOOTH_STONE.defaultBlockState());
            for (String id : List.of("frontier:market_planner","frontier:factoria_core","frontier:factoria_frame",
                    "tfc:anvil/metal/rod/wrought_iron","tfc:loom/white_wool","tfc:barrel/cyan_wool",
                    "tfc:crafting/rock/cobble/dacite","tfc:crafting/rock/cobble/andesite",
                    "tfc:crafting/wood/lumber/oak_from_logs","tfc:crafting/wood/planks/oak","tfc:crafting/wood/planks/oak_stairs",
                    "tfc:crafting/wood/door/oak","tfc:crafting/wood/chest/oak",
                    "tfc:crafting/wood/lumber/maple_from_logs","tfc:crafting/wood/planks/maple","tfc:crafting/wood/planks/maple_stairs",
                    "tfc:crafting/wood/door/maple","tfc:crafting/wood/chest/maple"))
                scene.note("D0 recipe "+id+" present="+c.level().getRecipeManager().byKey(ResourceLocation.parse(id)).isPresent());
            for (int i=0;i<3;i++) {
                try { rigs.add(new Rig(scene,c,matrix,i)); }
                catch (Exception e) { e.printStackTrace(); scene.check("D0 setup "+i+" "+e,false); }
            }
            done = rigs.isEmpty();
        });
        scene.camera(0,32,0,20,180,28).ticks(50).shot("running");
        scene.until("остановка и дозагрузка",6000,() -> done).ticks(100);
        scene.server("проверить после обновлений",c -> {
            for (var rig : rigs) {
                try { rig.verify(c); }
                catch (Exception e) { e.printStackTrace(); scene.check("проверка "+rig.name+" "+e,false); }
            }
        });
        scene.synced("клиент получил постройки",() -> new BlockPos[]{scene.origin().offset(-14,30,-6),scene.origin().offset(14,35,0)});
        scene.camera(-9,33,-3,10,160,20).ticks(18).shot("reference");
        scene.camera(3,33,-3,10,160,20).ticks(18).shot("local");
        scene.camera(0,33,-3,21,180,22).ticks(18).shot("pair").ticks(30);
        scene.start();
    }
    private static void tick(ServerTickEvent.Post event) {
        if (done || rigs.isEmpty()) return;
        for (var r : rigs) if (!r.over) {
            try { r.poll(); }
            catch (Exception e) { e.printStackTrace(); r.scene.check("D0 "+r.name+" "+e,false); r.over=true; }
        }
        done = rigs.stream().allMatch(r -> r.over);
    }

    private static String hash(Path path) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }
    @SuppressWarnings("unchecked")
    private static <T> void setComponent(ItemStack stack,String key,T value) throws Exception {
        var field = Class.forName(CREATE+"AllDataComponents").getField("SCHEMATIC_"+key).get(null);
        if (field instanceof java.util.function.Supplier<?> ref) field = ref.get();
        stack.set((DataComponentType<T>)field,value);
    }
    private static final class Rig {
        final Scene scene;
        final String name;
        final BlockPos anchor;
        final BlockEntity gun;
        final ItemStackHandler inv;
        final Container feed;
        final Plan plan;
        boolean over, resumed;
        int ticks, pause, placed;
        Map<String,Integer> pausedStock;

        Rig(Scene scene, Scene.Ctx c, Materials matrix, int i) throws Exception {
            this.scene = scene;
            name = List.of("oak","maple","copycat").get(i);
            anchor = c.at(-12+i*12,30,0);
            var supply = new TreeMap<String,Integer>();
            Rules rules = i==1 ? D0Project.read("/d0/local.json",Rules.class) : Rules.AUTO;
            List<Cell> cells;
            if (i<2) {
                cells = D0Project.cells(matrix,"I",0);
                String wood = i==0?"oak":"maple";
                supply.put("tfc:wood/planks/"+wood,52);
                supply.put("tfc:wood/planks/"+wood+"_stairs",28);
                supply.put("tfc:wood/door/"+wood,2);
                supply.put("tfc:wood/chest/"+wood,2);
                supply.put("tfc:wood/log/"+wood,44);
                supply.put("tfc:rock/cobble/"+(i==0?"dacite":"andesite"),34);
                supply.put("minecraft:cyan_wool",3);
                supply.put("minecraft:white_wool",2);
                supply.put("frontier:factoria_core",1);
            } else {
                if (!member("frontier:building/skin","copycats:copycat_block"))
                    throw new IllegalStateException("Copycats отсутствует");
                cells = List.of(new Cell(new Pos(0,0,0),"trim","skin",
                        new State("copycats:copycat_block",Map.of(),"tfc:wood/planks/maple")));
                supply.put("copycats:copycat_block",1);
                supply.put("tfc:wood/planks/maple",1);
            }
            plan = matrix.preview("B-1/"+name,cells,rules,Map.of(),supply);
            scene.note("D0 preview "+name+" "+plan.bill()+" shortage="+plan.shortage(supply));
            scene.check("D0 exact bill "+name,plan.bill().equals(supply));
            validate(c.level(),anchor,matrix,plan);
            var export = Schematic.export(c.level(),plan,supply);
            var dir = Files.createDirectories(Path.of("schematics","uploaded","frontier_d0"));
            var file = dir.resolve("d0_"+name+".nbt");
            var lock = dir.resolve(name+".json");
            Files.writeString(lock,new Gson().toJson(plan));
            NbtIo.writeCompressed(export.structure(),file);
            scene.note("D0 lock "+name+" anchor="+anchor+" plan="+hash(lock)+" nbt="+hash(file));
            var blueprint = (ItemStack)Class.forName(CREATE+"content.schematics.SchematicItem")
                .getMethod("create",Level.class,String.class,String.class)
                .invoke(null,c.level(),file.getFileName().toString(),"frontier_d0");
            setComponent(blueprint,"DEPLOYED",true);
            setComponent(blueprint,"ANCHOR",at(anchor,export.offset()));
            var pos = anchor.offset(2,0,4);
            c.set(pos,block("create:schematicannon").defaultBlockState());
            c.set(pos.east(),Blocks.BARREL.defaultBlockState());
            gun = Objects.requireNonNull(c.level().getBlockEntity(pos));
            feed = (Container)c.level().getBlockEntity(pos.east());
            inv = (ItemStackHandler)get("inventory");
            supply.forEach((id,n) -> put(id,n-(i<2 && id.equals("minecraft:cyan_wool")?1:0)));
            gun.getClass().getMethod("findInventories").invoke(gun);
            if ((boolean)get("hasCreativeCrate") || ((Set<?>)get("attachedInventories")).size()!=1)
                throw new IllegalStateException("Подача");
            field("skipMissing",false);
            field("replaceMode",0);
            field("replaceBlockEntities",false);
            if (!inv.insertItem(4,new ItemStack(Items.GUNPOWDER,4),false).isEmpty()
                    || !inv.insertItem(0,blueprint,false).isEmpty()) throw new IllegalStateException("Вход");
            log("loaded");
            run();
        }
        void put(String id, int n) {
            var item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElseThrow();
            for (int slot=0;n>0 && slot<feed.getContainerSize();slot++) if (feed.getItem(slot).isEmpty()) {
                var stack = new ItemStack(item);
                stack.setCount(Math.min(n,Math.min(feed.getMaxStackSize(),stack.getMaxStackSize())));
                feed.setItem(slot,stack);
                n -= stack.getCount();
            }
            if (n>0) throw new IllegalStateException("Нет места для "+id);
            feed.setChanged();
        }
        Map<String,Integer> stock() {
            var result = new TreeMap<String,Integer>();
            for (int slot=0;slot<feed.getContainerSize();slot++) {
                var s = feed.getItem(slot);
                if (!s.isEmpty()) result.merge(BuiltInRegistries.ITEM.getKey(s.getItem()).toString(),s.getCount(),Integer::sum);
            }
            return result;
        }
        Object get(String key) throws Exception { return gun.getClass().getField(key).get(gun); }
        void field(String key,Object value) throws Exception { gun.getClass().getField(key).set(gun,value); }
        void run() throws Exception { field("state",get("state").getClass().getField("RUNNING").get(null)); }
        void log(String phase) throws Exception {
            scene.note("D0 "+name+" "+phase+" t="+ticks+" state="+get("state")+" status="+get("statusMsg")
                    +" placed="+get("blocksPlaced")+" flying="+((List<?>)get("flyingBlocks")).size()
                    +" powder="+inv.getStackInSlot(4).getCount()+" fuel="+get("remainingFuel")
                    +" creative="+get("hasCreativeCrate")+" stock="+stock());
        }
        void poll() throws Exception {
            ticks++;
            if ((boolean)get("hasCreativeCrate")) throw new IllegalStateException("creative crate");
            String status = (String)get("statusMsg");
            if (status.equals("ready") && get("state").toString().equals("PAUSED")) {
                log("ready"); run();
            }
            if (status.equals("missingBlock")) {
                if (pause++==0) {
                    log("paused");
                    placed = (int)get("blocksPlaced");
                    pausedStock = stock();
                }
                if (pause==40) {
                    ItemStack missing = (ItemStack)get("missingItem");
                    if (!missing.is(Items.CYAN_WOOL) || resumed || name.equals("copycat"))
                        throw new IllegalStateException("Неожиданный дефицит "+missing);
                    scene.check("D0 pause "+name,placed==(int)get("blocksPlaced") && stock().equals(pausedStock));
                    put("minecraft:cyan_wool",1);
                    log("refill"); resumed=true;
                }
                if (pause>200) throw new IllegalStateException("Нет продолжения");
            }
            if (ticks%400==0) log("progress");
            if (status.equals("finished") && ((List<?>)get("flyingBlocks")).isEmpty()) {
                log("complete"); over=true;
            } else if (get("state").toString().equals("STOPPED") || ticks>5500) {
                log("stopped"); throw new IllegalStateException(status);
            }
        }
        void contacts(Scene.Ctx c) {
            var drawing=D0Project.drawing("I");
            var level=c.level();
            for (var entry : drawing.work().entrySet()) {
                var point=entry.getValue();
                var feet=at(anchor,D0Project.rotate(point.feet()[0],point.feet()[1],point.feet()[2],0));
                var p=at(anchor,D0Project.rotate(point.target()[0],point.target()[1],point.target()[2],0));
                var actual=level.getBlockState(p);
                boolean access=level.noCollision(new AABB(feet.getX()+.2,feet.getY(),feet.getZ()+.2,
                        feet.getX()+.8,feet.getY()+1.8,feet.getZ()+.8));
                if (actual.getBlock() instanceof ChestBlock chest) {
                    var box=ChestBlock.getContainer(chest,actual,level,p,false);
                    access &= box!=null && box.isEmpty();
                } else access &= level.getBlockEntity(p) instanceof FactoriaCoreBlockEntity;
                scene.check("D0 contact "+name+" "+entry.getKey(),access);
            }
            for (var xyz : drawing.doors().values()) {
                var p=at(anchor,D0Project.rotate(xyz[0],xyz[1],xyz[2],0));
                var lower=level.getBlockState(p);
                scene.check("D0 door "+name+" "+p,lower.getBlock() instanceof DoorBlock
                        && lower.canSurvive(level,p) && level.getBlockState(p.above()).canSurvive(level,p.above()));
            }
        }
        void verify(Scene.Ctx c) throws Exception {
            log("settled");
            var used = new TreeMap<>(plan.bill());
            stock().forEach((id,n) -> used.merge(id,-n,Integer::sum));
            scene.note("D0 "+name+" used="+used+" powderUsed="+(4-inv.getStackInSlot(4).getCount())
                    +" output="+inv.getStackInSlot(1));
            scene.check("D0 consumption "+name,stock().isEmpty() && inv.getStackInSlot(4).getCount()<4
                    && !inv.getStackInSlot(1).isEmpty() && (resumed || name.equals("copycat")));
            int diff=0;
            for (var step : plan.layout()) {
                var p = at(anchor,step.cell().pos());
                var actual = c.level().getBlockState(p);
                if (actual != state(step.state())) {
                    scene.note("D0 diff "+name+" "+step.cell().pos()+" "+state(step.state())+" -> "+actual);
                    diff++;
                }
                if (step.state().fill()!=null) {
                    var be = c.level().getBlockEntity(p);
                    var material = be.getClass().getMethod("getMaterial").invoke(be);
                    var item = (ItemStack)be.getClass().getMethod("getConsumedItem").invoke(be);
                    scene.note("D0 skin "+material+" "+item);
                    var fill = block(step.state().fill());
                    scene.check("D0 skin",material==fill.defaultBlockState() && item.is(fill.asItem()) && item.getCount()==1);
                }
                if (c.level().getBlockEntity(p) instanceof FactoriaCoreBlockEntity core)
                    scene.note("D0 "+name+" formed="+core.isFormed()+" owner="+core.owner());
            }
            scene.check("D0 "+name+" cells="+plan.layout().size()+" diff="+diff,diff==0);
            if (!name.equals("copycat")) contacts(c);
        }
    }
}
