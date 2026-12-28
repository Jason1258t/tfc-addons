package frontier.devtest;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.CellarF9Probe.require;
import static frontier.devtest.SupplyTest.item;

/** Disposable world only. start measures without moving time. expire requires a second process. */
@EventBusSubscriber(modid="frontier_devtest")
public final class CellarF9 {
    private static final UUID PROCESS=UUID.randomUUID();
    private static final String KEY="FrontierF9", BRICK="firmalife:sealed_bricks";
    private static final BlockPos CENTER=new BlockPos(2472,240,2472), SHELF=CENTER.north(),
            GAP=CENTER.east(2), DOOR=CENTER.south(2), STORE=CENTER.offset(3,0,1);
    private static final List<ChunkPos> tickets=new ArrayList<>();
    private static ServerLevel level;
    private static CellarF9Probe probe;
    private static int ticks;
    private static boolean placed,notified,trackedOnLoad;
    private static String action,result="IDLE";
    private static long original;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var test=Commands.literal("frontier-f9-test").requires(s->s.hasPermission(4));
        for (String mode:List.of("start","expire")) test.then(Commands.literal(mode).executes(c->{
            if (action!=null) return 0;
            level=c.getSource().getServer().overworld();
            action=mode;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER F9 "+action+" started"),true);
            return 1;
        }));
        test.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER F9 "+result+" ticks="+ticks),false);
            return result.contains("PASS")?1:0;
        }));
        event.getDispatcher().register(test);
    }

    @SubscribeEvent public static void placed(BlockEvent.EntityPlaceEvent event) {
        if ("RUNNING".equals(result) && event.getLevel()==level && GAP.equals(event.getPos())
                && event.getEntity() instanceof FakePlayer) placed=true;
    }

    private static BlockState block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow().defaultBlockState();
    }

    private static void build(BlockPos pos,BlockState state) {
        require(level.isEmptyBlock(pos) && level.setBlock(pos,state,Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE),
                "occupied or could not place "+pos.toShortString());
    }

    private static void shell() {
        var wall=block(BRICK);
        var door=block("firmalife:sealed_brick_door");
        var shelf=block("firmalife:wood/food_shelf/oak");
        if (shelf.hasProperty(BlockStateProperties.HORIZONTAL_FACING))
            shelf=shelf.setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.SOUTH);
        for (var p:BlockPos.betweenClosed(CENTER.offset(-2,-1,-2),CENTER.offset(3,2,2)))
            require(level.isEmptyBlock(p) && level.getBlockEntity(p)==null,"F9 needs an empty site "+p);
        for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++) for (int y=-1;y<=2;y++) {
            if (Math.abs(x)<2 && Math.abs(z)<2 && y>=0 && y<2) continue;
            var p=CENTER.offset(x,y,z);
            if (p.equals(GAP) || p.equals(DOOR) || p.equals(DOOR.above())) continue;
            build(p,wall);
        }
        build(DOOR,door.setValue(DoorBlock.HALF,DoubleBlockHalf.LOWER));
        build(DOOR.above(),door.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER));
        build(GAP.east().below(),wall);
        build(STORE.below(),wall);
        build(STORE,Blocks.CHEST.defaultBlockState());
        build(SHELF,shelf);
    }

    private static BlockEntity shelf() {
        var be=level.getBlockEntity(SHELF);
        require(be!=null && be.getBlockState().is(block("firmalife:wood/food_shelf/oak").getBlock()),"shelf missing");
        return be;
    }

    private static ChestBlockEntity store() {
        if (level.getBlockEntity(STORE) instanceof ChestBlockEntity chest) return chest;
        throw new IllegalStateException("missing F9 controls");
    }

    private static void use(FakePlayer actor,BlockPos pos,Direction face,ItemStack stack) {
        var hand=InteractionHand.MAIN_HAND;
        actor.setItemInHand(hand,stack);
        var point=Vec3.atCenterOf(pos).add(Vec3.atLowerCornerOf(face.getNormal()).scale(.5));
        actor.gameMode.useItemOn(actor,level,actor.getMainHandItem(),hand,new BlockHitResult(point,face,pos,false));
        require(actor.getInventory().isEmpty(),"item not accepted at "+pos.toShortString());
    }

    private static void closeRoom() throws ReflectiveOperationException {
        var shelf=shelf();
        require(!probe.detected(CENTER) && !probe.tracked(SHELF) && !probe.climate(shelf),
                "open room must not preserve food");
        var carrots=item("tfc:food/carrot").copyWithCount(3);
        var chest=store();
        chest.setItem(0,carrots.split(1));
        chest.setItem(1,KitchenVesselF7.pack(carrots.split(1)));
        var actor=new FakePlayer(level,new GameProfile(new UUID(14,9),"CellarTest"));
        actor.setPos(Vec3.atBottomCenterOf(CENTER));
        use(actor,SHELF,Direction.SOUTH,carrots);
        var control=probe.sample(chest.getItem(0),null);
        var open=probe.sample(probe.shelfItem(shelf),null);
        require(control.equals(open),"open shelf changed freshness");
        original=control.created();
        System.out.println("FRONTIER F9 OPEN detector=false shelf="+open);
        actor.setPos(Vec3.atBottomCenterOf(GAP.east()));
        use(actor,GAP.below(),Direction.UP,item(BRICK));
        require(level.getBlockState(GAP).is(block(BRICK).getBlock()) && probe.detected(CENTER),
                "final wall did not form an enclosed space");
    }

    private record Trial(CellarF9Probe.Room room,CellarF9Probe.Sample loose,
                         CellarF9Probe.Sample small,CellarF9Probe.Sample shelf) {
        String dates() { return "loose="+loose.expires()+" f7="+small.expires()+" shelf="+shelf.expires(); }
    }

    private static Trial measure() throws ReflectiveOperationException {
        var shelf=shelf();
        var room=probe.room(CENTER,shelf);
        var chest=store();
        var loose=probe.sample(chest.getItem(0),null);
        var small=probe.vessel(probe.smallVesselItem(chest.getItem(1)));
        var stored=probe.shelf(shelf);
        System.out.println("FRONTIER F9 MEASURE ticks="+probe.now()+" "+room
                +" loose="+loose+" F7="+small+" shelf="+stored);
        require(room.interior()==17 && room.walls()>0 && room.trait().equals(stored.trait()),"unexpected cellar geometry or trait");
        require(small.expires()>loose.expires() && stored.expires()>loose.expires(),
                "no preservation benefit over exposed food");
        return new Trial(room,loose,small,stored);
    }

    private static void saveTrial() throws ReflectiveOperationException {
        var test=measure();
        require(test.loose.created()==original,"control date changed");
        var tag=new CompoundTag();
        tag.putUUID("Process",PROCESS);
        tag.putLong("Created",original);
        tag.putLong("Loose",test.loose.expires());
        tag.putLong("Vessel",test.small.expires());
        tag.putLong("Shelf",test.shelf.expires());
        tag.putString("Trait",test.shelf.trait());
        store().getPersistentData().put(KEY,tag);
        store().setChanged();
        result="START PASS "+test.dates()+" tier="+test.room.tier()+" temperature="+test.room.temperature()
                +" trait="+test.shelf.trait()+" placeEvent="+placed+" explicitDirty="+notified;
    }

    private static CompoundTag saved() {
        var tag=store().getPersistentData().getCompound(KEY);
        require(tag.hasUUID("Process") && !tag.getUUID("Process").equals(PROCESS) && !tag.contains("Used")
                && tag.getLong("Vessel")>tag.getLong("Loose") && tag.getLong("Shelf")>tag.getLong("Loose"),
                "expire needs the saved start world after a clean restart");
        return tag;
    }

    private static void expire() throws ReflectiveOperationException {
        var tag=saved();
        var trial=measure();
        require(trial.loose.created()==tag.getLong("Created") && trial.loose.expires()==tag.getLong("Loose")
                && trial.small.expires()==tag.getLong("Vessel"),"controls changed on reload");
        System.out.println("FRONTIER F9 RELOAD tracked="+trackedOnLoad+" explicitDirty="+notified
                +" previousShelf="+tag.getLong("Shelf")+" previousTrait="+tag.getString("Trait")+" "+trial.dates());
        var chest=store();
        var loose=chest.getItem(0);
        var small=probe.smallVesselItem(chest.getItem(1));
        var food=probe.shelfItem(shelf());
        var deadlines=new java.util.TreeSet<>(List.of(trial.loose.expires(),trial.small.expires(),trial.shelf.expires()));
        require(level.getServer().getPlayerList().getPlayerCount()==0,"expire requires an isolated world");
        tag.putBoolean("Used",true);
        chest.setChanged();
        // Cross actual TFC deadlines on one server thread. There is no intervening weather or re-tier tick.
        for (long deadline:deadlines) {
            long now=probe.skipPast(deadline);
            boolean a=probe.rotten(loose),b=probe.rotten(small),c=probe.rotten(food);
            System.out.println("FRONTIER F9 ROT tick="+now+" boundary="+deadline
                    +" loose="+a+" f7="+b+" shelf="+c);
            require(a==(now>=trial.loose.expires()) && b==(now>=trial.small.expires())
                    && c==(now>=trial.shelf.expires()),"native decay disagrees with reported lifetime");
        }
        shelf().setChanged();
        chest.setChanged();
        result="EXPIRE PASS "+trial.dates()+" nativeRot=true trackedOnLoad="+trackedOnLoad+" explicitDirty="+notified;
    }

    private static void step() throws ReflectiveOperationException {
        if (ticks==1) {
            for (var pos:List.of(new ChunkPos(CENTER),new ChunkPos(CENTER.east(16))))
                if (level.setChunkForced(pos.x,pos.z,true)) tickets.add(pos);
        }
        if (ticks<100) return;
        if (ticks==100) {
            probe=new CellarF9Probe(level);
            if (action.equals("start")) shell();
            else {
                saved();
                require(probe.detected(CENTER),"room lost at restart");
                trackedOnLoad=probe.tracked(SHELF);
            }
        }
        if (ticks==110 && action.equals("start")) closeRoom();
        if (ticks==150 && (!probe.tracked(SHELF) || probe.tier(shelf())<=0)) {
            // Same discovery queue as CellarEventHandler. Report this fallback independently of real placement.
            notified=true;
            probe.dirty(SHELF);
        }
        if (ticks>=170 && probe.tracked(SHELF) && probe.climate(shelf()) && probe.tier(shelf())>0) {
            if (action.equals("start")) saveTrial();
            else expire();
        }
        if (ticks>=315 && result.equals("RUNNING")) {
            if (probe.tracked(SHELF)) probe.room(CENTER,shelf());
            throw new IllegalStateException("no active shelf tracked="+probe.tracked(SHELF)
                    +" placeEvent="+placed+" explicitDirty="+notified);
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING") || event.getServer()!=level.getServer()) return;
        try {
            ticks++;
            step();
            if ("RUNNING".equals(result)) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL "+action+" "+failure;
            failure.printStackTrace();
        }
        for (var pos:tickets) level.setChunkForced(pos.x,pos.z,false);
        System.out.println("FRONTIER F9 "+result+" ticks="+ticks);
    }
}
