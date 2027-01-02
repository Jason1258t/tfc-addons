package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.FactoriaCoreBlockEntity;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.CellarF9Probe.require;

/** Real gesture before restart, real command after restart. Never ask the tracker for a test-only update. */
@EventBusSubscriber(modid="frontier_devtest")
public final class CellarF13 {
    private static final UUID PROCESS=UUID.randomUUID();
    private static final String KEY="FrontierF13";
    private static final BlockPos BOOK=new BlockPos(1842,201,1839);
    private static final BlockPos ROOM=new BlockPos(1850,225,1843), EDGE=new BlockPos(1855,225,1845);
    private static final BlockPos SHELF=ROOM.north();
    private static final List<ChunkPos> tickets=new ArrayList<>();
    private static int ticks;
    private static String mode,result="IDLE";
    private static Reader owner;
    private static CellarF9Probe probe;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-f13-test").requires(s->s.hasPermission(4));
        for (String action:List.of("start","resume")) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            mode=action;
            result="RUNNING";
            return 1;
        }));
        cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER F13 "+result+" ticks="+ticks),false);
            return result.startsWith("PASS")?1:0;
        }));
        event.getDispatcher().register(cmd);
    }

    private static final class Reader extends FakePlayer {
        private String report,hint;
        Reader(ServerLevel level,UUID id,String name) { super(level,new GameProfile(id,name)); }

        @Override public void sendSystemMessage(Component text) { report=text.getString(); }
        @Override public void displayClientMessage(Component text,boolean overlay) { hint=text.getString(); }

        String paper(BlockPos center) {
            var held=new ItemStack(Items.PAPER);
            report=null;
            setItemInHand(InteractionHand.MAIN_HAND,held);
            setShiftKeyDown(true);
            try {
                var hit=CellarF10.aim(this,center);
                var result=gameMode.useItemOn(this,serverLevel(),held,InteractionHand.MAIN_HAND,hit);
                require(result.consumesAction() && report!=null,"missing paper response "+result);
                require(getMainHandItem()==held && held.getCount()==1 && getOffhandItem().isEmpty()
                        && getInventory().countItem(SupplyTest.item("tfc:food/carrot").getItem())==0,"gesture took food or paper");
                return report;
            } finally {
                setShiftKeyDown(false);
                setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            }
        }

        String command() throws Exception {
            report=null;
            CellarF10.aim(this,ROOM);
            int ok=serverLevel().getServer().getCommands().getDispatcher()
                    .execute("фронтир-погреб",createCommandSourceStack());
            require(ok==1 && report!=null,"command failed "+report);
            return report;
        }
    }

    private static boolean hidden(String text) {
        return text.contains("Запас скрыт") && text.contains("°C")
                && !text.contains("до порчи") && !text.contains("испорчено");
    }

    // Exercise the same detector preflight at the edge of the loaded area without ordering a chunk.
    private static void unloaded(ServerLevel level) throws Exception {
        var chunks=level.getChunkSource();
        int x=SHELF.getX()>>4,z=SHELF.getZ()>>4;
        while (chunks.getChunkNow(x,z)!=null && x<(SHELF.getX()>>4)+64) x++;
        require(chunks.getChunkNow(x-1,z)!=null && chunks.getChunkNow(x,z)==null,"no unloaded edge");
        var check=Class.forName("frontier.CellarCommand").getDeclaredMethod("loaded",ServerLevel.class,BlockPos.class);
        check.setAccessible(true);
        try {
            check.invoke(null,level,new BlockPos(16*x-1,SHELF.getY(),SHELF.getZ()));
            throw new IllegalStateException("accepted unloaded edge");
        } catch (java.lang.reflect.InvocationTargetException denied) {
            require(denied.getCause() instanceof IllegalArgumentException bad && bad.getMessage().contains("чанков")
                    && chunks.getChunkNow(x,z)==null,"loaded neighbor "+denied.getCause());
        }
    }

    // Keep the receiver and room intact. Even another valid interior cell cannot replace the climate seed.
    private static void mismatch(ServerLevel level) throws Exception {
        var space=probe.query(SHELF);
        var field=space.getClass().getField("seedPos");
        var seed=(BlockPos)field.get(space);
        require(seed.equals(SHELF.west()) && probe.query(ROOM)==space,"unexpected native seed "+seed);
        var shelf=level.getBlockEntity(SHELF);
        var stack=probe.shelfItem(shelf);
        var before=CellarF10.raw(level,stack);
        var absent=ROOM.offset(16384,0,16384);
        var chunks=level.getChunkSource();
        int x=absent.getX()>>4,z=absent.getZ()>>4;
        require(chunks.getChunkNow(x,z)==null,"unexpected remote chunk");
        try {
            for (var wrong:List.of(ROOM,SHELF,absent)) {
                field.set(space,wrong);
                var refusal=owner.paper(ROOM);
                require(refusal.contains("Контур погреба") && !refusal.contains("°C") && !refusal.contains("до порчи")
                        && !refusal.contains("испорчено") && probe.query(SHELF)==space && wrong.equals(field.get(space))
                        && chunks.getChunkNow(x,z)==null && stack==probe.shelfItem(shelf)
                        && Arrays.equals(before,CellarF10.raw(level,stack)),"seed mismatch "+wrong+" "+refusal);
            }
        } finally { field.set(space,seed); }
        System.out.println("FRONTIER F13 SEED actual="+seed+" interior=denied receiver=denied unloaded=denied stock=unchanged");
    }

    private static void unauthorized(ServerLevel level) throws Exception {
        var guest=new Reader(level,new UUID(15,13),"CellarVisitor");
        boolean tracked=probe.tracked(SHELF);
        var text=guest.paper(ROOM);
        require(text.contains("владельца") && !text.contains("°C") && tracked==probe.tracked(SHELF),"guest "+text);
        boolean edge=probe.tracked(EDGE.north());
        text=owner.paper(EDGE);
        require(text.contains("границы") && !text.contains("°C") && edge==probe.tracked(EDGE.north()),"edge "+text);
    }

    private static void start(ServerLevel level) throws Exception {
        var fixture=TerritoryT5.class.getDeclaredMethod("seed",ServerLevel.class);
        fixture.setAccessible(true);
        fixture.invoke(null,level);
        CellarF10.build(level,ROOM,probe);
        CellarF10.build(level,EDGE,probe);
        require(!probe.tracked(SHELF) && !probe.tracked(EDGE.north()),"fixture already tracked");
        unauthorized(level);
        var hole=ROOM.east(2);
        var wall=level.getBlockState(hole);
        int flags=Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        require(level.setBlock(hole,Blocks.AIR.defaultBlockState(),flags),"test wall");
        try {
            var refusal=owner.paper(ROOM);
            require(refusal.contains("не распознан") && !probe.tracked(SHELF),"open room "+refusal);
        } finally { level.setBlock(hole,wall,flags); }
        var text=owner.paper(ROOM);
        require(hidden(text) && text.contains("Firmalife распознала") && probe.tracked(SHELF)
                && !probe.tracked(EDGE.north()),"room discovery "+text);
        var climate=probe.room(ROOM,level.getBlockEntity(SHELF));
        System.out.println("FRONTIER F13 DISCOVERY guest=blocked edge=blocked open=blocked "+climate);
        CellarF10.interact(owner,SupplyTest.item("tfc:food/carrot"));
        require(owner.getMainHandItem().isEmpty(),"ordinary deposit failed");
    }

    private static void save(ServerLevel level) throws Exception {
        var shelf=level.getBlockEntity(SHELF);
        var sample=probe.shelf(shelf);
        var stack=probe.shelfItem(shelf);
        var before=CellarF10.raw(level,stack);
        require(owner.hint!=null && owner.hint.contains("бумагой"),"missing deposit hint");
        mismatch(level);
        var text=owner.paper(ROOM);
        require(text.contains("до порчи") && !text.contains("распознала") && text.equals(owner.command())
                && probe.shelfItem(shelf)==stack && Arrays.equals(before,CellarF10.raw(level,stack)),"repeat "+text);
        var book=level.getBlockEntity(BOOK);
        var tag=new CompoundTag();
        tag.putUUID("Process",PROCESS);
        tag.putLong("Expires",sample.expires());
        book.getPersistentData().put(KEY,tag);
        book.setChanged();
        result="PASS start readiness=fixture paper=ok command=ok private=visible expires="+sample.expires();
    }

    private static void resume(ServerLevel level) throws Exception {
        var book=(FactoriaCoreBlockEntity)level.getBlockEntity(BOOK);
        var tag=book.getPersistentData().getCompound(KEY);
        require(tag.hasUUID("Process") && !tag.getUUID("Process").equals(PROCESS),"expected F13 save from another process");
        require(book.refresh() && book.isActivePost(),"missing trading post");
        var shelf=level.getBlockEntity(SHELF);
        var stack=probe.shelfItem(shelf);
        require(stack.getCount()==1 && stack.is(SupplyTest.item("tfc:food/carrot").getItem()),"missing saved food");
        var before=CellarF10.raw(level,stack);
        boolean tracked=probe.tracked(SHELF);
        unauthorized(level);
        require(Arrays.equals(before,CellarF10.raw(level,stack)),"unauthorized update");
        var text=owner.command();
        require(hidden(text) && probe.tracked(SHELF) && text.contains("Firmalife распознала")!=tracked,"resume "+text);
        var room=probe.room(ROOM,shelf);
        var current=probe.shelf(shelf);
        var restored=probe.shelfItem(shelf);
        var bytes=CellarF10.raw(level,restored);
        mismatch(level);
        var repeated=owner.paper(ROOM);
        require(hidden(repeated) && !repeated.contains("распознала") && repeated.equals(owner.command())
                && restored==probe.shelfItem(shelf) && Arrays.equals(bytes,CellarF10.raw(level,restored)),"repeat "+repeated);
        result="PASS resume trackedOnLoad="+tracked+" recovered="+!tracked+" old=hidden paper=ok tier="+room.tier()
                +" priorExpiry="+tag.getLong("Expires")+" currentExpiry="+current.expires();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        var level=event.getServer().overworld();
        try {
            if (++ticks==1) for (int x=114;x<=116;x++) for (int z=113;z<=115;z++)
                if (level.setChunkForced(x,z,true)) tickets.add(new ChunkPos(x,z));
            if (ticks==120) {
                owner=new Reader(level,new UUID(11,5),"YardLandOwner");
                probe=new CellarF9Probe(level);
                unloaded(level);
                if (mode.equals("start")) start(level); else resume(level);
            }
            if (ticks==123 && mode.equals("start")) save(level);
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL "+mode+" "+failure;
            failure.printStackTrace();
        }
        for (var pos:tickets) level.setChunkForced(pos.x,pos.z,false);
        owner=null;
        probe=null;
        System.out.println("FRONTIER F13 "+result+" ticks="+ticks);
    }
}
