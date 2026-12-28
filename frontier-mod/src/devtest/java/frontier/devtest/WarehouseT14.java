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
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable continuation of T12. Chest A is the municipal workplace and dispatch source. */
@EventBusSubscriber(modid="frontier_devtest")
public final class WarehouseT14 {
    private static final BlockPos SITE=BASE.offset(20,0,4), FIRST=SITE.offset(1,0,3), SECOND=FIRST.east(2);
    private static UUID shipment;
    private static final BlockPos HOME_A=BASE.offset(15,0,2), SPARE=BASE.offset(15,0,-2), CONTROL=BASE.offset(18,0,6);
    private static final String OFF="Сундук не подключён к снабжению",
            BUSY="Сначала завершите доставку или верните груз",
            OTHER="Под принятым навесом можно назначить только кладовщика";
    private static boolean carrying;
    private static BlockPos breaking;
    private static BlockEvent.BreakEvent observed;
    private static String outcome="IDLE";
    private static int clock;
    private static UUID parcel;
    private static Vec3 previous;
    private static double distance;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-t14-test").requires(s->s.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (!"IDLE".equals(outcome)) return 0;
            level=c.getSource().getServer().overworld();
            outcome="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER T14 START"),true);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER T14 "+outcome+" ticks="+clock),true);
            return 1;
        })));
    }

    private static CompoundTag page(LandBook.Action action,BlockPos pos,int choice,long signature) throws Exception {
        require(owner.containerMenu instanceof FactoriaCoreMenu && owner.containerMenu.stillValid(owner),"book closed");
        var method=Class.forName("frontier.LandLedger").getDeclaredMethod("page",
                ServerPlayer.class,BlockPos.class,LandBook.Request.class);
        method.setAccessible(true);
        var q=new LandBook.Request(owner.containerMenu.containerId,action,SITE,pos,pos,
                action==INSPECT?LandBook.NONE:parcel,signature,choice);
        var reply=(CompoundTag)method.invoke(null,owner,CORE,q);
        require(reply.getBoolean("Success") && !reply.contains("Error"),action+" "+reply.getString("Error"));
        return reply;
    }

    private static CompoundTag row(CompoundTag page,String phase) {
        var records=page.getList("Deliveries",Tag.TAG_COMPOUND);
        for (int i=0;i<records.size();i++) {
            var r=records.getCompound(i);
            if (r.getString("Phase").equals(phase) && r.getLong("Source")==FIRST.asLong()) return r;
        }
        throw new AssertionError("no delivery "+phase+" "+page);
    }

    private static CompoundTag delivery(String phase,int count,long permit) throws Exception {
        var action=LandBook.Action.valueOf(count==0?"DELIVERY_LIST":"DELIVERY_SEND");
        return row(page(action,SECOND,count,permit),phase);
    }

    private static CompoundTag inspect(boolean first,boolean second) throws Exception {
        var report=page(INSPECT,SITE.above(3),0,0).getCompound("Supply");
        var bins=report.getList("Bins",Tag.TAG_COMPOUND);
        require(report.getUUID("Parcel").equals(parcel) && bins.size()==2 && report.getLong("Signature")!=0
                && bins.getCompound(0).getLong("Pos")==FIRST.asLong() && bins.getCompound(1).getLong("Pos")==SECOND.asLong()
                && bins.getCompound(0).getBoolean("Enabled")==first && bins.getCompound(1).getBoolean("Enabled")==second,
                "unexpected permissions "+report);
        return report;
    }

    private static void change(int index,boolean first,boolean second) throws Exception {
        long signature=inspect(first,second).getLong("Signature");
        var action=(index==0?first:second)?DISCONNECT_BIN:CONNECT_BIN;
        page(action,index==0?FIRST:SECOND,index,signature);
        inspect(index==0 ? !first : first,index==1 ? !second : second);
    }

    private static void denied(String step,String reason,Runnable task) {
        var roster=SettlementRoster.get(level);
        var before=roster.save(new CompoundTag(),level.registryAccess());
        try {
            task.run();
            throw new AssertionError("unexpected success "+step);
        } catch (IllegalStateException|IllegalArgumentException ex) {
            require(reason.equals(ex.getMessage()),step+" wrong rejection "+ex);
            require(before.equals(roster.save(new CompoundTag(),level.registryAccess())),step+" changed roster");
            System.out.println("FRONTIER T14 blocked "+step+" "+reason);
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void observe(BlockEvent.BreakEvent event) {
        if (breaking!=null && event.getPlayer()==owner && event.getLevel()==level && breaking.equals(event.getPos()))
            observed=event;
    }

    private static void destroy(BlockPos pos,boolean allow) {
        var prior=chest(pos);
        var state=level.getBlockState(pos);
        var origin=owner.position();
        observed=null;
        breaking=pos;
        try {
            owner.setPos(Vec3.atBottomCenterOf(pos.north()));
            boolean broken=owner.gameMode.destroyBlock(pos);
            require(observed!=null,"missing player break event "+pos);
            require(observed.isCanceled()!=allow && broken==allow,"break event "+pos+" allowed="+allow
                    +" cancelled="+observed.isCanceled()+" broken="+broken);
            require(allow?level.getBlockState(pos).isAir():level.getBlockState(pos)==state && chest(pos)==prior,
                    "physical state after break "+pos);
        } finally {
            owner.setPos(origin);
            breaking=null;
            observed=null;
        }
    }

    private static void load() throws Exception {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        level.players().add(owner);
        near(FARM);
        owner.containerMenu=new FactoriaCoreMenu(49,owner.getInventory(),CORE);
        StandCalendar.set(level,1200);
        require(owner.containerMenu.stillValid(owner),"book");
        var title=Territory.get(level).at(SITE);
        require(title!=null && title.state()==Territory.State.ACTIVE && title.owner().equals(OWNER)
                && title.cells().size()==174 && chest(FIRST).getContainerSize()==18 && chest(SECOND).getContainerSize()==18,
                "expected accepted T12");
        parcel=title.id();
        var c=context();
        var till=chest(KitchenK4Test.TILL);
        require(c.town().vacancies().size()==1 && till.countItem(item(SPUR).getItem())==64
                && chest(FIRST).isEmpty() && chest(SECOND).isEmpty(),"T12 funds and empty chests");
        till.setItem(2,item(SPUR).copyWithCount(64));
        till.setItem(3,item(SPUR).copyWithCount(64));
        require(SettlementService.balance(c)==192,"funds for three posts");
        bed(HOME_A);
        bed(SPARE);
        change(0,false,false);
        change(1,true,false);
        denied("foreign role",OTHER,()->SettlementService.vacancy(c,"artisan",SPARE,SECOND));
        denied("canopy treasury",OTHER,()->SettlementService.bindTreasury(c,SECOND));

        var job=SettlementService.vacancy(c,"warehouse_keeper",HOME_A,FIRST);
        require(job.work()==FIRST.asLong() && job.workBlock().startsWith("tfc:wood/chest/"),"TFC workplace "+job);
        change(0,true,true);
        denied("invite",OFF,()->SettlementService.invite(c,job.id()));
        require(c.roster().inhabitant(c.town(),job.id())==null,"unexpected applicant");
        change(0,false,true);
        worker=SettlementService.invite(c,job.id());
        change(0,true,true);
        denied("hire",OFF,()->SettlementService.hire(c,worker));
        require(c.town().resident(worker).phase()==SettlementRoster.Phase.INVITED
                && SettlementPayroll.get(level).account(worker)==null,"failed hire charged or changed applicant");
        change(0,false,true);
        SettlementService.hire(c,worker);
        require(c.town().municipal(worker,job.id()) && SettlementPayroll.get(level).account(worker)!=null,
                "original applicant not hired");
        previous=level.getEntity(worker).position();
        // Positive controls with an unoccupied receiver and an identical unreserved chest.
        var spare=SettlementService.vacancy(c,"warehouse_keeper",SPARE,SECOND);
        c.roster().closeVacancy(c.town(),spare.id());
        require(level.isEmptyBlock(CONTROL) && level.setBlock(CONTROL,level.getBlockState(SECOND),3),"control chest");
        destroy(CONTROL,true);
        chest(FIRST).setItem(0,new ItemStack(Items.PAPER,6));
    }

    private static void protect(String phase) throws Exception {
        var c=context();
        require(c.town().freeHome(SPARE.east().asLong()) && SettlementService.balance(c)==192
                && c.town().vacancies().size()==2,"receiver control prerequisites");
        var bins=inspect(true,true).getList("Bins",Tag.TAG_COMPOUND);
        for (int i=0;i<2;i++) require(!bins.getCompound(i).getBoolean("CanChange"),"busy bin "+i);
        denied(phase+" receiver",BUSY,()->SettlementService.vacancy(c,"warehouse_keeper",SPARE,SECOND));
        denied(phase+" treasury",BUSY,()->SettlementService.bindTreasury(c,SECOND));
        destroy(FIRST,false);
        destroy(SECOND,false);
        require(CourierJob.status(owner,shipment).phase().name().equals(phase),"order changed during probe");
        System.out.println("FRONTIER T14 "+phase+" capture=blocked break=both");
    }

    private static void dispatch() throws Exception {
        var row=delivery("READY",0,0);
        require(row.getInt("Max")==6 && row.getLong("Signature")!=0,"wrong A batch "+row);
        require(delivery("RESERVED",4,row.getLong("Signature")).getInt("Count")==4,"reservation count");
        shipment=chest(FIRST).getPersistentData().getCompound("FrontierCourier").getUUID("Order");
        var v=CourierJob.status(owner,shipment);
        require(v.worker().equals(worker) && v.source().equals(FIRST) && v.receiver().equals(SECOND),"binding "+v);
        protect("RESERVED");
        require(chest(FIRST).countItem(Items.PAPER)==6 && chest(SECOND).isEmpty(),"premature transfer");
    }

    private static void step() throws Exception {
        if (clock==90) load();
        if (clock<90) return;
        var pos=level.getEntity(worker).position();
        distance+=previous.distanceTo(pos);
        previous=pos;
        if (clock==160) dispatch();
        if (clock<=160) return;
        var v=CourierJob.status(owner,shipment);
        if (clock%100==0) System.out.println("FRONTIER T14 "+v+" "+pos);
        if (v.phase()==CourierJob.Phase.CARRYING && !carrying) {
            require(v.cargo().is(Items.PAPER) && v.cargo().getCount()==4 && chest(FIRST).countItem(Items.PAPER)==2
                    && chest(SECOND).isEmpty(),"withdrawal "+v);
            protect("CARRYING");
            carrying=true;
        }
        if (v.phase()!=CourierJob.Phase.DONE) return;
        require(carrying && distance>3 && v.cargo().isEmpty() && chest(FIRST).countItem(Items.PAPER)==2
                && chest(SECOND).countItem(Items.PAPER)==4 && delivery("DONE",0,0).getInt("Count")==4,"delivery receipt "+v);
        var bins=inspect(true,true).getList("Bins",Tag.TAG_COMPOUND);
        require(bins.getCompound(0).getBoolean("CanChange") && bins.getCompound(1).getBoolean("CanChange"),
                "permissions not released");
        outcome="PASS source=2 receiver=4 invite=blocked hire=blocked capture=blocked break=both walk="+distance;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (!"RUNNING".equals(outcome)) return;
        try {
            if (++clock==1) force(true);
            require(clock<1450,"T14 timeout");
            step();
            if ("RUNNING".equals(outcome)) return;
        } catch (Throwable ex) {
            outcome="ASSERTFAIL T14 "+ex;
            ex.printStackTrace();
        }
        System.out.println("FRONTIER T14 "+outcome);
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
