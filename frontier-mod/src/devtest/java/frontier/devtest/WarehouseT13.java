package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable continuation of T12. Only the owner may release a particular chest to the keeper. */
@EventBusSubscriber(modid="frontier_devtest")
public final class WarehouseT13 {
    private static final BlockPos SITE=BASE.offset(20,0,4), FIRST=SITE.offset(1,0,3), SECOND=FIRST.east(2);
    private static UUID shipment;
    private static String mode,outcome="IDLE";
    private static int clock;
    private static UUID parcel;
    private static Vec3 previous;
    private static double distance;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-t13-test").requires(s->s.hasPermission(4));
        for (var stage:new String[]{"send","resume"}) cmd.then(Commands.literal(stage).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            mode=stage;
            outcome="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER T13 "+mode),true);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER T13 "+outcome+" ticks="+clock),true);
            return 1;
        })));
    }

    private static CompoundTag page(LandBook.Action action,BlockPos pos,int i,long signature,boolean success) throws Exception {
        var method=Class.forName("frontier.LandLedger").getDeclaredMethod("page",
                ServerPlayer.class,BlockPos.class,LandBook.Request.class);
        method.setAccessible(true);
        var q=new LandBook.Request(owner.containerMenu.containerId,action,SITE,pos,pos,parcel,signature,i);
        var before=Territory.get(level).save(new CompoundTag(),level.registryAccess());
        var reply=(CompoundTag)method.invoke(null,owner,CORE,q);
        require(reply.getBoolean("Success")==success,"T13 "+action+" "+reply.getString("Error"));
        if (action==INSPECT && pos.equals(FIRST)) {
            var card=reply.getCompound("Device");
            require(card.getLong("Pos")==pos.asLong() && card.getString("Id").startsWith("tfc:wood/chest/")
                    && !card.getString("Hint").isBlank() && card.getAllKeys().size()==8,"storage card "+card);
        }
        if (!success) require(before.equals(Territory.get(level).save(new CompoundTag(),level.registryAccess())),
                "denied action mutated land");
        return action.name().startsWith("DELIVERY_")?reply:reply.getCompound("Supply");
    }

    private static CompoundTag row(CompoundTag page,String phase) {
        var records=page.getList("Deliveries",Tag.TAG_COMPOUND);
        for (int i=0;i<records.size();i++) {
            var r=records.getCompound(i);
            if (r.getString("Phase").equals(phase) && r.getLong("Source")==SOURCE.asLong()) return r;
        }
        throw new AssertionError("no delivery "+phase+" "+page);
    }

    private static long ready() throws Exception {
        var r=row(page(DELIVERY_LIST,FIRST,0,0,true),"READY");
        require(r.getInt("Max")==6 && r.getLong("Signature")!=0 && !r.getString("Item").isBlank(),"batch "+r);
        return r.getLong("Signature");
    }

    private static UUID order() {
        return chest(SOURCE).getPersistentData().getCompound("FrontierCourier").getUUID("Order");
    }

    private static long inspect(boolean first,boolean second) throws Exception {
        var report=page(INSPECT,SITE.above(3),0,0,true);
        var bins=report.getList("Bins",Tag.TAG_COMPOUND);
        require(report.getUUID("Parcel").equals(parcel) && bins.size()==2 && report.getLong("Signature")!=0
                && bins.getCompound(0).getLong("Pos")==FIRST.asLong() && bins.getCompound(1).getLong("Pos")==SECOND.asLong()
                && bins.getCompound(0).getBoolean("Enabled")==first && bins.getCompound(1).getBoolean("Enabled")==second,
                "unexpected permissions "+report);
        return report.getLong("Signature");
    }

    private static void denied(BlockPos target) {
        try {
            CourierJob.assign(owner,CORE,UUID.randomUUID(),worker,target,1);
            throw new AssertionError("unexpected access "+target);
        } catch (IllegalStateException|IllegalArgumentException expected) { }
    }

    private static void load() throws Exception {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        level.players().add(owner);
        near(FARM);
        owner.containerMenu=new FactoriaCoreMenu(48,owner.getInventory(),CORE);
        StandCalendar.set(level,1200);
        require(owner.containerMenu.stillValid(owner),"book");
        var title=Territory.get(level).at(SITE);
        require(title!=null && title.state()==Territory.State.ACTIVE && title.owner().equals(OWNER)
                && title.cells().size()==174 && chest(FIRST).getContainerSize()==18 && chest(SECOND).getContainerSize()==18,
                "expected accepted T12");
        parcel=title.id();
        if ("resume".equals(mode)) {
            inspect(true,false);
            var view=CourierJob.status(owner,order());
            require(row(page(DELIVERY_LIST,FIRST,0,0,true),"DONE").getInt("Count")==4,"missing book receipt");
            worker=view.worker();
            require(view.phase()==CourierJob.Phase.DONE && chest(FIRST).countItem(Items.PAPER)==4
                    && chest(SECOND).countItem(Items.PAPER)==3,"missing goods");
            page(DISCONNECT_BIN,FIRST,0,inspect(true,false),true);
            inspect(false,false);
            denied(FIRST);
            denied(SECOND);
            require(chest(FIRST).countItem(Items.PAPER)==4 && chest(SECOND).countItem(Items.PAPER)==3
                    && chest(SOURCE).countItem(Items.PAPER)==2,"disconnect moved stock");
            outcome="RESUMED disconnected=both source=2 first=4 second=3";
            return;
        }
        var c=context();
        var till=chest(KitchenK4Test.TILL);
        require(till.countItem(item(SPUR).getItem())==64 && chest(FIRST).isEmpty() && chest(SECOND).isEmpty(),"T12 funds");
        till.setItem(2,item(SPUR).copyWithCount(64));
        level.setBlock(SOURCE,Blocks.CHEST.defaultBlockState(),3);
        chest(SOURCE).setItem(0,new ItemStack(Items.PAPER,6));
        chest(SECOND).setItem(0,new ItemStack(Items.PAPER,3));
        var home=BASE.offset(15,0,2);
        bed(home);
        var job=SettlementService.vacancy(c,"warehouse_keeper",home,SOURCE);
        worker=SettlementService.invite(c,job.id());
        SettlementService.hire(c,worker);
    }

    private static void dispatch() throws Exception {
        page(INSPECT,FIRST,0,0,true);
        var old=inspect(false,false);
        denied(FIRST);
        denied(SECOND);
        page(CONNECT_BIN,SECOND,0,old,false);
        long sig=inspect(false,false);
        page(CONNECT_BIN,FIRST,0,sig,true);
        page(CONNECT_BIN,FIRST,0,sig,false);
        inspect(true,false);
        denied(SECOND);
        page(DELIVERY_LIST,SECOND,0,0,false);
        long stale=ready();
        chest(SOURCE).setItem(0,new ItemStack(Items.STICK,6));
        page(DELIVERY_SEND,FIRST,4,stale,false);
        chest(SOURCE).setItem(0,new ItemStack(Items.PAPER,6));
        page(DELIVERY_SEND,FIRST,7,ready(),false);
        var trial=row(page(DELIVERY_SEND,FIRST,1,ready(),true),"RESERVED");
        row(page(DELIVERY_CANCEL,FIRST,0,trial.getLong("Signature"),true),"CANCELLED");
        long permit=ready();
        row(page(DELIVERY_SEND,FIRST,4,permit,true),"RESERVED");
        shipment=order();
        page(DELIVERY_SEND,FIRST,4,permit,false);
        var v=CourierJob.status(owner,shipment);
        require(v.phase()==CourierJob.Phase.RESERVED,"no reservation");
        page(DISCONNECT_BIN,FIRST,0,inspect(true,false),false);
        require(chest(SOURCE).countItem(Items.PAPER)==6 && chest(SECOND).countItem(Items.PAPER)==3,"premature withdrawal");
        previous=level.getEntity(worker).position();
    }

    private static void step() throws Exception {
        if (clock==90) load();
        if (clock==160) dispatch();
        if (clock<=160) return;
        var pos=level.getEntity(worker).position();
        distance+=previous.distanceTo(pos);
        previous=pos;
        var v=CourierJob.status(owner,shipment);
        if (clock%100==0) System.out.println("FRONTIER T13 "+v+" "+pos);
        if (v.phase()!=CourierJob.Phase.DONE) return;
        require(distance>3 && chest(FIRST).countItem(Items.PAPER)==4 && chest(SECOND).countItem(Items.PAPER)==3
                && chest(SOURCE).countItem(Items.PAPER)==2,"delivery receipt");
        inspect(true,false);
        outcome="PASS first=4 private=3 source=2 replay=blocked busy=blocked walk="+distance;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (!"RUNNING".equals(outcome)) return;
        try {
            if (++clock==1) force(true);
            require(clock<1450,"T13 timeout");
            step();
            if ("RUNNING".equals(outcome)) return;
        } catch (Throwable ex) {
            outcome="ASSERTFAIL T13 "+ex;
            ex.printStackTrace();
        }
        System.out.println("FRONTIER T13 "+outcome);
        if (owner!=null) {
            owner.containerMenu=owner.inventoryMenu;
            level.players().remove(owner);
        }
        force(false);
    }
    private static void force(boolean on) {
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,on);
    }
}
