package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.FactoriaCoreBlockEntity;
import io.netty.buffer.Unpooled;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.connection.ConnectionType;
import static frontier.devtest.CellarF9Probe.require;
import static frontier.devtest.SupplyTest.item;

/** Fresh disposable world. T5 supplies the yard and its economic-readiness fixture, F9 reads the real climate. */
@EventBusSubscriber(modid="frontier_devtest")
public final class CellarF10 {
    private static final BlockPos BOOK=new BlockPos(1842,201,1839);
    private static final BlockPos ROOM=new BlockPos(1850,225,1843), EDGE=new BlockPos(1855,225,1845);
    private static final int FLAGS=Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final List<ChunkPos> tickets=new ArrayList<>();
    private static CellarF9Probe probe;
    private static ServerPlayer owner;
    private static int ticks,placed;
    private static String result="IDLE";

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-f10-test").requires(s->s.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (!result.equals("IDLE")) return 0;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER F10 "+result),true);
            return 1;
        }));
        cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER F10 "+result+" ticks="+ticks),false);
            return result.startsWith("PASS")?1:0;
        }));
        event.getDispatcher().register(cmd);
    }

    private static BlockState block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("firmalife:"+id)).orElseThrow().defaultBlockState();
    }

    static void build(ServerLevel level,BlockPos center,CellarF9Probe probe) throws ReflectiveOperationException {
        var wall=block("sealed_bricks");
        var door=block("sealed_brick_door");
        var shelf=block("wood/food_shelf/oak");
        if (shelf.hasProperty(BlockStateProperties.HORIZONTAL_FACING))
            shelf=shelf.setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.SOUTH);
        for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++) for (int y=-1;y<=2;y++) {
            var p=center.offset(x,y,z);
            require(level.isEmptyBlock(p) && level.getBlockEntity(p)==null,"occupied fixture "+p);
            if (Math.abs(x)<2 && Math.abs(z)<2 && y>=0 && y<2) continue;
            var state=x==0 && z==2 && (y==0 || y==1)
                    ?door.setValue(DoorBlock.HALF,y==0?DoubleBlockHalf.LOWER:DoubleBlockHalf.UPPER):wall;
            require(level.setBlock(p,state,FLAGS),"shell "+p);
        }
        require(level.setBlock(center.north(),shelf,FLAGS) && probe.detected(center),"missing cellar "+center);
    }

    private static void seed(ServerLevel level) throws ReflectiveOperationException {
        var fixture=TerritoryT5.class.getDeclaredMethod("seed",ServerLevel.class);
        var actor=TerritoryT5.class.getDeclaredMethod("owner",ServerLevel.class);
        fixture.setAccessible(true);
        actor.setAccessible(true);
        fixture.invoke(null,level);
        owner=(ServerPlayer)actor.invoke(null,level);
        probe=new CellarF9Probe(level);
        build(level,ROOM,probe);
        build(level,EDGE,probe); // Both shelves inside. The second room's south wall lies outside the town.
        hidden(owner); // Discover through the same permission checks as the player's command.
    }

    static BlockHitResult aim(ServerPlayer actor,BlockPos center) {
        actor.setPos(Vec3.atBottomCenterOf(center));
        var target=center.north();
        var level=actor.serverLevel();
        var state=level.getBlockState(target);
        var shape=state.getShape(level,target,CollisionContext.of(actor));
        require(!shape.isEmpty(),"missing shelf outline "+target+" "+state);
        // The south-facing shelf only occupies the northern 9/16 of its cell.
        var point=shape.bounds().getCenter().add(Vec3.atLowerCornerOf(target));
        var delta=point.subtract(actor.getEyePosition());
        float yaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
        float pitch=(float)Math.toDegrees(Math.atan2(-delta.y,delta.horizontalDistance()));
        actor.setYRot(yaw);
        actor.setYBodyRot(yaw);
        actor.setYHeadRot(yaw); // LivingEntity.getViewYRot(1) uses the head, independently of setYRot.
        actor.setXRot(pitch);
        var hit=actor.pick(Math.min(6,actor.blockInteractionRange()),1,false);
        require(hit instanceof BlockHitResult block && hit.getType()==HitResult.Type.BLOCK
                && block.getBlockPos().equals(target) && block.getDirection()==Direction.SOUTH,
                "ray missed shelf "+target+" eye="+actor.getEyePosition()+" view="+actor.getViewVector(1)
                        +" aim="+point+" hit="+hit.getType()+" at="+hit.getLocation()
                        +(hit instanceof BlockHitResult b ? " block="+b.getBlockPos()+" side="+b.getDirection() : ""));
        return (BlockHitResult)hit;
    }

    private static String inspect(ServerPlayer actor,BlockPos center) throws ReflectiveOperationException {
        aim(actor,center);
        var method=Class.forName("frontier.CellarCommand").getDeclaredMethod("look",ServerPlayer.class);
        method.setAccessible(true);
        return ((Component)method.invoke(null,actor)).getString();
    }

    private static void deny(ServerPlayer actor,BlockPos center,String reason) throws ReflectiveOperationException {
        try {
            throw new IllegalStateException("accepted "+inspect(actor,center));
        } catch (InvocationTargetException wrapped) {
            if (!(wrapped.getCause() instanceof IllegalArgumentException bad) || !bad.getMessage().contains(reason))
                throw wrapped;
        }
    }

    private static String hidden(ServerPlayer actor) throws ReflectiveOperationException {
        var s=inspect(actor,ROOM);
        require(s.contains("Запас скрыт") && !s.contains("до порчи") && !s.contains("испорчено"),s);
        return s;
    }

    static void interact(ServerPlayer actor,ItemStack held) {
        var hit=aim(actor,ROOM);
        actor.setItemInHand(InteractionHand.MAIN_HAND,held);
        var result=actor.gameMode.useItemOn(actor,actor.serverLevel(),held,InteractionHand.MAIN_HAND,hit);
        require(result.consumesAction(),"shelf rejected physical interaction "+result);
    }

    static byte[] raw(ServerLevel level,ItemStack stack) {
        var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),level.registryAccess(),ConnectionType.NEOFORGE);
        try {
            ItemStack.STREAM_CODEC.encode(buf,stack);
            var image=new byte[buf.readableBytes()];
            buf.readBytes(image);
            return image;
        } finally { buf.release(); }
    }

    private static void deposit(ServerLevel level) throws ReflectiveOperationException {
        var shelf=level.getBlockEntity(ROOM.north());
        var climate=probe.room(ROOM,shelf);
        var text=hidden(owner);
        require(text.contains(String.format(Locale.ROOT,"%.1f",climate.temperature()).replace('.',',')+" °C")
                && text.contains("ступень "+climate.tier()) && text.contains("скорость порчи"),text);
        System.out.println("FRONTIER F10 EMPTY "+text);
        deny(owner,EDGE,"границы");
        var core=(FactoriaCoreBlockEntity)level.getBlockEntity(BOOK);
        var obstruction=core.postLayout().at(14,10,8);
        require(level.isEmptyBlock(obstruction) && level.setBlock(obstruction,Blocks.STONE.defaultBlockState(),FLAGS),
                "entrance test");
        try { deny(owner,ROOM,"двор II"); }
        finally { level.setBlock(obstruction,Blocks.AIR.defaultBlockState(),FLAGS); }
        // Change an interior cell in the same tick, before the tracker can refresh its cached geometry.
        var changed=ROOM.east();
        require(level.isEmptyBlock(changed) && level.setBlock(changed,Blocks.STONE.defaultBlockState(),FLAGS),
                "room test");
        try { deny(owner,ROOM,"Контур погреба"); }
        finally { level.setBlock(changed,Blocks.AIR.defaultBlockState(),FLAGS); }
        require(probe.shelfItem(shelf).isEmpty(),"empty shelf changed");
        interact(owner,item("tfc:food/carrot"));
        require(owner.getMainHandItem().isEmpty() && probe.shelfItem(shelf).getCount()==1,"deposit");
        placed=ticks;
    }

    private static void verify(ServerLevel level) throws ReflectiveOperationException {
        var shelf=level.getBlockEntity(ROOM.north());
        var stack=probe.shelfItem(shelf);
        var bytes=raw(level,stack);
        var text=inspect(owner,ROOM);
        require(text.contains("до порчи") && text.contains("эффект полки применён") && !text.contains("Запас скрыт"),text);
        System.out.println("FRONTIER F10 PERSONAL "+text);
        var guest=new FakePlayer(level,new GameProfile(new UUID(14,10),"CellarGuest"));
        deny(guest,ROOM,"владельца");
        var otherSession=new FakePlayer(level,owner.getGameProfile());
        var unknown=hidden(otherSession);
        require(inspect(owner,ROOM).equals(text) && stack==probe.shelfItem(shelf) && Arrays.equals(bytes,raw(level,stack)),
                "inspection changed shelf");
        var sample=probe.shelf(shelf);
        interact(owner,ItemStack.EMPTY);
        require(probe.shelfItem(shelf).isEmpty() && owner.getInventory().countItem(item("tfc:food/carrot").getItem())==1,
                "withdraw");
        interact(guest,item("tfc:food/cabbage"));
        var other=probe.shelfItem(shelf);
        require(guest.getMainHandItem().isEmpty() && other.getCount()==1 && other.is(item("tfc:food/cabbage").getItem()),
                "foreign deposit");
        var unchanged=raw(level,other);
        require(hidden(owner).equals(unknown) && Arrays.equals(unchanged,raw(level,other)),"foreign stock leaked or changed");
        result="PASS readiness=fixture owner=visible guest=denied foreign=hidden otherSession=hidden "
                +"outsideWall=denied staleRoom=denied damagedYard=denied raw=unchanged expires="+sample.expires();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        var level=event.getServer().overworld();
        try {
            if (++ticks==1) for (int x=114;x<=116;x++) for (int z=113;z<=115;z++)
                if (level.setChunkForced(x,z,true)) tickets.add(new ChunkPos(x,z));
            if (ticks==100) seed(level);
            if (ticks>=150 && placed==0 && probe.tracked(ROOM.north())
                    && probe.climate(level.getBlockEntity(ROOM.north())) && probe.tier(level.getBlockEntity(ROOM.north()))>0)
                deposit(level);
            if (placed>0 && ticks>=placed+2) verify(level);
            if (result.equals("RUNNING")) {
                require(ticks<315,"no active shelf in time");
                return;
            }
        } catch (Throwable failure) {
            result="ASSERTFAIL "+failure;
            failure.printStackTrace();
        }
        for (var pos:tickets) level.setChunkForced(pos.x,pos.z,false);
        probe=null;
        owner=null;
        System.out.println("FRONTIER F10 "+result+" ticks="+ticks);
    }
}
