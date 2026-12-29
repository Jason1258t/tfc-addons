package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import static frontier.devtest.SupplyTest.BASE;
import static frontier.devtest.SupplyTest.CORE;
import static frontier.devtest.SupplyTest.OWNER;

/** Real book requests, disposable post. The placement stamp alone is a fixture. */
final class NetworkBookF16 {
    private final ServerLevel level;
    private final ServerPlayer boss;
    private final BlockPos mid;
    private final java.util.Set<BlockPos> tickets=new java.util.HashSet<>();

    NetworkBookF16(ServerLevel level,BlockPos mid) {
        this.level=level;
        this.mid=mid;
        boss=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
    }

    void force() {
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++)
            if (level.setChunkForced(x,z,true)) tickets.add(new BlockPos(x,0,z));
    }

    void close() {
        boss.containerMenu=boss.inventoryMenu;
        for (var p:tickets) level.setChunkForced(p.getX(),p.getZ(),false);
    }

    void post() {
        StandCalendar.set(level,1200);
        boss.setPos(Vec3.atBottomCenterOf(SupplyTest.FARM.south(2)));
        for (var p:BlockPos.betweenClosed(BASE.offset(0,-2,-3),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        Wave3Post.seed(level,boss,CORE);
        frontier.LandCommand.found(boss,CORE,BASE.north(3),BASE.offset(31,0,15));
        boss.containerMenu=new FactoriaCoreMenu(48,boss.getInventory(),CORE);
    }

    void scan() {
        LandSurvey.scan(SettlementService.context(boss,CORE,true),mid.below(),mid.offset(5,1,4),false);
    }

    CompoundTag page(LandBook.Request request,boolean success) throws Exception {
        var method=Class.forName("frontier.LandLedger").getDeclaredMethod("page",
                ServerPlayer.class,BlockPos.class,LandBook.Request.class);
        method.setAccessible(true);
        var reply=(CompoundTag)method.invoke(null,boss,CORE,request);
        if (reply.getBoolean("Success")!=success)
            throw new AssertionError(request+" "+reply.getString("Error")+" "+reply.getString("Message"));
        return reply;
    }

    private CompoundTag inspect(BlockPos pos) throws Exception {
        var q=new LandBook.Request(boss.containerMenu.containerId,LandBook.Action.INSPECT,
                pos,pos,pos,LandBook.NONE,0,0);
        return page(q,true);
    }

    String fieldStatus(BlockPos pos) throws Exception {
        var reply=inspect(pos);
        var status=reply.getCompound("FieldCare").getString("Irrigation");
        if (status.isBlank() || !status.equals(reply.getString("Message"))) throw new AssertionError("field status "+reply);
        return status;
    }

    void removedAndRevoked(BlockPos pos) throws Exception {
        if (!level.isEmptyBlock(pos) || level.getBlockEntity(pos)!=null || inspect(pos).contains("Device"))
            throw new AssertionError("device or permission survived removal and withdrawal "+pos);
    }

    private CompoundTag card(BlockPos pos) throws Exception {
        var d=inspect(pos).getCompound("Device");
        if (d.getLong("Pos")!=pos.asLong()) throw new AssertionError("missing device "+pos);
        return d;
    }

    void blocked(BlockPos pos) throws Exception {
        if (card(pos).contains("Signature")) throw new AssertionError("unexpected grant "+pos);
    }

    private CompoundTag check(BlockPos pos,BlockPos anchor,boolean enable) throws Exception {
        var d=card(pos);
        if (!d.hasUUID("Town") || d.getLong("Anchor")!=anchor.asLong()
                || d.getLong("Signature")==0 || d.getBoolean("Enable")!=enable)
            throw new AssertionError("wrong network "+pos+" "+d);
        return d;
    }

    void live(BlockPos pos,BlockPos anchor) throws Exception {
        if (check(pos,anchor,false).getString("Network").isEmpty())
            throw new AssertionError("record without live network "+pos);
    }

    private void change(BlockPos pos,BlockPos anchor,boolean enable) throws Exception {
        var d=check(pos,anchor,enable);
        var action=enable?LandBook.Action.CONNECT_NETWORK:LandBook.Action.DISCONNECT_NETWORK;
        var q=new LandBook.Request(boss.containerMenu.containerId,action,pos,pos,anchor,
                d.getUUID("Town"),d.getLong("Signature"),0);
        page(q,true);
        page(q,false);
    }

    LandBook.Request designation(BlockPos pos,BlockPos anchor,boolean dedicated) throws Exception {
        var device=check(pos,anchor,false);
        var q=LandBook.deviceRequest(boss.containerMenu.containerId,device,true);
        if (q==null || q.action()!=(dedicated?LandBook.Action.SET_IRRIGATION:LandBook.Action.CLEAR_IRRIGATION)
                || device.getString("Irrigation").isBlank()) throw new AssertionError("wrong tank purpose "+device);
        return q;
    }

    private void purpose(BlockPos pos,BlockPos anchor,boolean dedicated) throws Exception {
        var stale=designation(pos,anchor,dedicated);
        inspect(pos);
        page(stale,false);
        var q=designation(pos,anchor,dedicated);
        var reply=page(q,true);
        if (!reply.contains("Anchor") || reply.getLong("Anchor")!=anchor.asLong())
            throw new AssertionError("wrong tank response "+reply);
        page(q,false);
        page(new LandBook.Request(q.menu(),LandBook.Action.DISCONNECT_NETWORK,pos,pos,anchor,
                q.id(),q.revision(),0),false);
        designation(pos,anchor,!dedicated);
    }

    void designate(BlockPos pos,BlockPos anchor) throws Exception {
        purpose(pos,anchor,true);
    }

    void clearDesignation(BlockPos pos,BlockPos anchor) throws Exception {
        purpose(pos,anchor,false);
    }

    void connect(BlockPos pos) throws Exception {
        blocked(pos);
        var remember=StorageNetworks.class.getDeclaredMethod("remember",ServerLevel.class,BlockEntity.class,UUID.class);
        remember.setAccessible(true);
        remember.invoke(null,level,level.getBlockEntity(pos),OWNER);
        reconnect(pos);
    }

    void reconnect(BlockPos pos) throws Exception {
        change(pos,pos,true);
        live(pos,pos);
    }

    void revoke(BlockPos pos,BlockPos anchor) throws Exception {
        change(pos,anchor,false);
        if (level.getBlockEntity(anchor)!=null) check(anchor,anchor,true);
    }
}
