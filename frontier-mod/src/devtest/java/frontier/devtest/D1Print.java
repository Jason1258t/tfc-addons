package frontier.devtest;

import frontier.*;
import frontier.materials.*;
import frontier.materials.Materials.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.*;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.items.ItemStackHandler;
import tfc.stand.scene.Scene;
import static frontier.materials.BlockPalette.*;

/** Real cannon with an owner-placed book, followed by real scheduled visitor spawns. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT)
public final class D1Print {
    private static final String CREATE="com.simibubi.create.";
    private static BlockEntity gun;
    private static FactoriaCoreBlockEntity core;
    private static Container feed;
    private static ItemStackHandler inv;
    private static BlockPos anchor;
    private static volatile boolean done;
    private static String fault;
    private static int hold;
    private static UUID first;
    private static Scene scene;
    private static ServerLevel level;

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested("frontier-d1-print")) event.enqueueWork(()->Scene.launch(D1Print::start));
    }

    private static void start() {
        scene=new Scene("frontier-d1-print").gui(false);
        NeoForge.EVENT_BUS.addListener(D1Print::tick);
        scene.server("печать вокруг книги",c->{
            if (Scene.inWorld()) throw new IllegalStateException("Нужен новый мир");
            try { setupPrinter(c); }
            catch(Exception e) { throw new IllegalStateException(e); }
        }).camera(0,32,0,14,160,20).until("печать",2400,()->done).ticks(100);
        scene.server("проверить книгу",c->{
            var b=anchor.offset(2,1,-1);
            scene.note("D1 stopped="+fault+" powder="+inv.getStackInSlot(4).getCount()+" stockEmpty="+feed.isEmpty());
            scene.check("D1 keep",fault==null && feed.isEmpty() && !inv.getStackInSlot(1).isEmpty()
                    && inv.getStackInSlot(4).getCount()<4 && level.getBlockEntity(b)==core
                    && c.player().getUUID().equals(core.owner()) && core.isActivePost());
            var zone=MarketZone.fromCorners(anchor.offset(0,0,2),anchor.offset(6,0,7),b);
            core.setMarketZone(zone);
            core.setSchedule(level.getGameTime()+48000,level.getGameTime()+5);
        }).camera(-1,31.7,0,5,170,7).ticks(95).shot("window");
        scene.server("переход с рынка",c->{
            scene.note("D1 customer hold="+hold+" npc="+first);
            scene.check("D1 scheduled arrival",first!=null && hold>=30);
            // Lower floor of another zone. The visitor is still allowed to spawn.
            core.setMarketZone(MarketZone.fromCorners(anchor.offset(8,-1,2),anchor.offset(12,-1,7),core.getBlockPos()));
            core.setSchedule(level.getGameTime()+48000,level.getGameTime()+5);
        }).ticks(45).server("перепад",c->{
            var second=core.activeNpcs().stream().filter(n->VisitorRules.isGuest(n.role())&&!n.uuid().equals(first)).findFirst().orElseThrow();
            var mob=(Mob)level.getEntity(second.uuid());
            scene.note("D1 lower spawn="+second.uuid()+" at="+mob.position());
            scene.check("D1 different floor ordinary spawn",mob.goalSelector.getAvailableGoals().stream()
                    .noneMatch(g->g.getGoal() instanceof PostRoute));
            var site=new D0Site(scene,c,0,c.at(-12,50,10));
            site.extend("I");
            var book=site.p(2,1,1);
            var unowned=(FactoriaCoreBlockEntity)level.getBlockEntity(book);
            PlannerService.useOnBlock(level,c.player(),book,false);
            level.getBlockState(book).useWithoutItem(level,c.player(),new BlockHitResult(Vec3.atCenterOf(book),Direction.SOUTH,book,false));
            c.player().closeContainer();
            scene.check("D1 unowned",unowned.owner()==null && !unowned.refresh() && !unowned.isActivePost());
        }).ticks(15).start();
    }

    private static void tick(ServerTickEvent.Post event) {
        if (gun==null || fault!=null) return;
        try {
            if (!done) {
                if (field("state").toString().equals("PAUSED") && field("statusMsg").equals("ready")) run();
                if (field("statusMsg").equals("finished") && ((List<?>)field("flyingBlocks")).isEmpty()) done=true;
                else if (field("state").toString().equals("STOPPED")) throw new IllegalStateException(field("statusMsg").toString());
            }
            if (done && core.marketZone()!=null) for (var n:core.activeNpcs()) {
                if (!VisitorRules.isGuest(n.role())) continue;
                var mob=level.getEntity(n.uuid());
                if (mob==null) continue;
                if (first==null) {
                    first=n.uuid();
                    scene.note("D1 spawned="+first+" at="+mob.position()+" target="+core.postLayout().customer());
                }
                if (first.equals(n.uuid())) hold=mob.onGround() && mob.distanceToSqr(Vec3.atBottomCenterOf(core.postLayout().customer()))<.1225 ? hold+1 : 0;
            }
        } catch(Exception e) { fault=e.toString(); done=true; scene.check("D1 print "+fault,false); }
    }

    private static Object field(String key) throws Exception { return gun.getClass().getField(key).get(gun); }
    private static void run() throws Exception {
        gun.getClass().getField("state").set(gun,field("state").getClass().getField("RUNNING").get(null));
    }
    @SuppressWarnings("unchecked")
    private static <T> void setComponent(ItemStack stack,String key,T value) throws Exception {
        var field=Class.forName(CREATE+"AllDataComponents").getField("SCHEMATIC_"+key).get(null);
        if (field instanceof java.util.function.Supplier<?> ref) field=ref.get();
        stack.set((DataComponentType<T>)field,value);
    }

    private static void setupPrinter(Scene.Ctx c) throws Exception {
        level=c.level();
        StandCalendar.set(level,6000);
        level.setWeatherParameters(12000,0,false,false);
        anchor=c.at(-3,30,0);
        for (var p:BlockPos.betweenClosed(anchor.offset(-2,-1,-8),anchor.offset(14,-1,8)))
            c.set(p.immutable(),Blocks.SMOOTH_STONE.defaultBlockState());
        for (var p:BlockPos.betweenClosed(anchor.offset(0,0,1),anchor.offset(6,0,7)))
            c.set(p.immutable(),Blocks.STONE.defaultBlockState());
        var book=anchor.offset(2,1,-1);
        var stack=new ItemStack(Frontier.CORE_ITEM.get());
        c.player().setYRot(180);
        c.player().setItemInHand(InteractionHand.MAIN_HAND,stack);
        var hit=new BlockHitResult(Vec3.atCenterOf(book),Direction.UP,book,false);
        scene.check("D1 placement",Frontier.CORE_ITEM.get().place(new BlockPlaceContext(c.player(),InteractionHand.MAIN_HAND,stack,hit)).consumesAction());
        core=(FactoriaCoreBlockEntity)level.getBlockEntity(book);
        var matrix=load(level);
        var cells=D0Project.cells(matrix,"I",0);
        var key=cells.stream().filter(cell->cell.role().equals("anchor")).findFirst().orElseThrow();
        var rules=D0Project.read("/d0/local.json",Rules.class);
        var stock=new TreeMap<String,Integer>();
        for (var cell:cells) if (!cell.role().equals("anchor") && !"upper".equals(cell.source().properties().get("half")))
            stock.merge(rules.sources().getOrDefault(cell.source().id(),cell.source().id()),1,Integer::sum);
        var plan=matrix.preview("B-1",cells,rules,Map.of(key.pos(),key.source()),stock);
        validate(level,anchor,matrix,plan);
        var export=Schematic.export(level,plan,stock);
        scene.note("D1 stock="+stock+" owner="+core.owner());
        var file=Files.createDirectories(Path.of("schematics","uploaded","frontier_d1")).resolve("keep.nbt");
        NbtIo.writeCompressed(export.structure(),file);
        var blueprint=(ItemStack)Class.forName(CREATE+"content.schematics.SchematicItem")
                .getMethod("create",Level.class,String.class,String.class).invoke(null,level,"keep.nbt","frontier_d1");
        setComponent(blueprint,"DEPLOYED",true);
        setComponent(blueprint,"ANCHOR",at(anchor,export.offset()));
        var pos=anchor.offset(-2,0,3);
        c.set(pos,block("create:schematicannon").defaultBlockState());
        c.set(pos.west(),Blocks.BARREL.defaultBlockState());
        gun=level.getBlockEntity(pos);
        feed=(Container)level.getBlockEntity(pos.west());
        inv=(ItemStackHandler)field("inventory");
        int slot=0;
        for(var e:stock.entrySet()) {
            var batch=new ItemStack(BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(e.getKey())).orElseThrow(),e.getValue());
            while(!batch.isEmpty()) feed.setItem(slot++,batch.split(batch.getMaxStackSize()));
        }
        feed.setChanged();
        gun.getClass().getMethod("findInventories").invoke(gun);
        if ((boolean)field("hasCreativeCrate") || ((Set<?>)field("attachedInventories")).size()!=1)
            throw new IllegalStateException("Подача");
        gun.getClass().getField("skipMissing").set(gun,false);
        gun.getClass().getField("replaceMode").set(gun,0);
        gun.getClass().getField("replaceBlockEntities").set(gun,false);
        inv.insertItem(4,new ItemStack(Items.GUNPOWDER,4),false);
        inv.insertItem(0,blueprint,false);
        run();
    }
}
