package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.HomeRequest.Action.*;
import static frontier.devtest.Home18.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable copy of 20261229-125540-0cc9, stopped by tool wear on the second installation. */
@EventBusSubscriber(modid="frontier_devtest")
public final class HomeRestore18 {
    private static final String LOG="FRONTIER HOME18 RESTORE ", STAMP="FrontierHomeBuild", MARK="FrontierHomeReplacement";
    private static final UUID ID=UUID.fromString("971a9903-5b5f-4f8c-af9a-4634e34271c1"),
            NPC=UUID.fromString("1c5fa3f3-b27e-4142-a7c9-1daf684c5ac1"),
            JOB=UUID.fromString("bd459d65-02e4-4f85-9816-d44eb876b833");
    private static final BlockPos WORK=BASE.offset(12,0,3);
    private static final HomePlan PLAN=new HomePlan(BASE.offset(15,0,3),Direction.NORTH,"oak");
    private static int clock;
    private static String result="IDLE";
    private static BlockEvent.BreakEvent broken;
    private static BlockEvent.EntityPlaceEvent placed;
    private static SettlementPayroll.Snapshot payroll;
    private static CompoundTag paused;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-home18-restore").requires(s->s.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (!result.equals("IDLE")) return 0;
            level=c.getSource().getServer().overworld();
            result="RUNNING";
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(LOG+result+" tick="+clock),true);
            return 1;
        })));
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST,receiveCanceled=true)
    public static void observeBreak(BlockEvent.BreakEvent event) {
        if (result.equals("RUNNING") && event.getLevel()==level && event.getPlayer()==owner && WORK.equals(event.getPos()))
            broken=event;
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST,receiveCanceled=true)
    public static void observePlace(BlockEvent.EntityPlaceEvent event) {
        if (result.equals("RUNNING") && event.getLevel()==level && event.getEntity()==owner && WORK.equals(event.getPos()))
            placed=event;
    }

    private static HomeRequest site() {
        return new HomeRequest(owner.containerMenu.containerId,HomeRequest.View.SITE,PLAN.corner(),PLAN.end(),0,0,0,REVIEW,0);
    }

    private static CompoundTag stamp() {return chest(WORK).getPersistentData().getCompound(STAMP);}

    private static void verify(int done,int revision) {
        var c=context();
        var land=Territory.get(level);
        var book=SettlementPayroll.get(level);
        var terms=page(site());
        var s=stamp();
        boolean stopped=revision%2==1;
        require(ID.equals(land.at(PLAN.corner()).id()) && PLAN.equals(land.home(ID))
                && land.parcel(ID).state()==Territory.State.RESERVED && HomeBuild.progress(level,ID)==done
                && terms.getInt("Done")==done && terms.getInt("Total")==106 && terms.getLong("Work")==WORK.asLong()
                && terms.getBoolean("Paused")==stopped && NPC.equals(terms.getUUID("Current"))
                && (stopped?"RESUME":"PAUSE").equals(terms.getString("Next")),"book "+terms);
        require(ID.equals(s.getUUID("Order")) && NPC.equals(s.getUUID("Worker")) && JOB.equals(s.getUUID("Job"))
                && s.getInt("Done")==done && s.getLong("Revision")==revision && s.getBoolean("Paused")==stopped
                && s.getLong("Chest")==WORK.asLong() && !s.getBoolean("Installing") && !s.getBoolean("Complete")
                && !chest(WORK).getPersistentData().contains(MARK),"receipt "+s);
        require(c.town().municipal(NPC,JOB) && c.town().vacancy(JOB).work()==WORK.asLong()
                && !book.held(CORE.asLong()) && book.account(NPC).paidTotal()==64 && book.account(NPC).owed()==0
                && payroll.equals(book.snapshot(CORE.asLong(),OWNER)) && SettlementService.balance(c)==128
                && c.core().turnover()==5,"changed payroll or contract");
        var steps=PLAN.steps();
        for (int i=0;i<steps.size();i++) for (var part:steps.get(i).parts())
            require(i<done?level.getBlockState(part.pos())==part.state():level.isEmptyBlock(part.pos()),"prefix "+part.pos());
    }

    private static void materials(int done,boolean tool) {
        var box=chest(WORK);
        var hammer=box.getItem(0);
        require(tool?hammer.is(item("tfc:metal/hammer/copper").getItem()) && hammer.getCount()==1
                && hammer.getDamageValue()==done-2:hammer.isEmpty(),"hammer "+hammer);
        require(box.getItem(1).is(Items.GLASS) && box.getItem(1).getCount()==1,"control glass");
        var steps=PLAN.steps();
        for (var key:PLAN.bill().keySet()) {
            int left=(int)steps.subList(done,steps.size()).stream().filter(step->step.item().equals(key)).count();
            if (key.equals("minecraft:glass")) left++;
            require(box.countItem(item(key).getItem())==left,"stock "+key+" expected "+left);
        }
    }

    private static void protect() {
        var original=chest(WORK);
        var state=level.getBlockState(WORK);
        var receipt=stamp().copy();
        broken=null;
        near(WORK);
        require(owner.canInteractWithBlock(WORK,0) && !owner.gameMode.destroyBlock(WORK)
                && broken!=null && broken.isCanceled() && level.getBlockState(WORK)==state
                && chest(WORK)==original && stamp().equals(receipt),"manual break bypassed protection");
        near(CORE);
    }

    private static SimpleContainer replace() {
        near(WORK);
        var old=chest(WORK);
        var stock=new SimpleContainer(old.getContainerSize());
        var area=new AABB(WORK).inflate(2);
        require(owner.getInventory().isEmpty() && level.getEntitiesOfClass(ItemEntity.class,area).isEmpty(),"unclean test area");
        for (int i=0;i<old.getContainerSize();i++) stock.setItem(i,old.removeItemNoUpdate(i));
        // Simulate external loss without a second chest item or any stock drops.
        require(old.isEmpty() && level.setBlock(WORK,Blocks.AIR.defaultBlockState(),3) && level.isEmptyBlock(WORK)
                && old.isRemoved() && level.getBlockEntity(WORK)==null,"old chest not removed");
        var hand=InteractionHand.MAIN_HAND;
        owner.setItemInHand(hand,new ItemStack(Items.CHEST));
        var hit=new BlockHitResult(Vec3.atBottomCenterOf(WORK),Direction.UP,WORK.below(),false);
        var use=owner.gameMode.useItemOn(owner,level,owner.getMainHandItem(),hand,hit);
        require(use.consumesAction() && placed!=null && !placed.isCanceled() && placed.getBlockSnapshot().getState().isAir()
                && placed.getPlacedBlock().is(Blocks.CHEST)
                && owner.getInventory().isEmpty() && level.getEntitiesOfClass(ItemEntity.class,area).isEmpty()
                && chest(WORK)!=null && chest(WORK)!=old && chest(WORK).isEmpty(),"survival placement "+use+" event="+placed);
        var data=chest(WORK).getPersistentData();
        require(data.size()==1 && ID.equals(data.getUUID(MARK)),"replacement provenance "+data);
        near(CORE);
        return stock;
    }

    private static void begin() {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        level.players().add(owner);
        near(CORE);
        require(owner.gameMode.getGameModeForPlayer()==GameType.SURVIVAL && !owner.getAbilities().instabuild
                && owner.mayBuild(),"survival owner");
        owner.containerMenu=new FactoriaCoreMenu(81,owner.getInventory(),CORE);
        payroll=SettlementPayroll.get(level).snapshot(CORE.asLong(),OWNER);
        verify(2,0);
        materials(2,false);
        protect();
        materials(2,false);
        accept(offer(site(),PAUSE));
        verify(2,1);
        protect();
        paused=stamp().copy();

        // Keep the old live offer on its own menu. Its expiry, owner, job, revision and coordinates will still match.
        var oldMenu=owner.containerMenu;
        var stale=offer(site(),RESUME);
        owner.containerMenu=owner.inventoryMenu;
        var stock=replace();
        owner.containerMenu=new FactoriaCoreMenu(82,owner.getInventory(),CORE);
        var terms=page(site());
        require(terms.getBoolean("Paused") && terms.getInt("Done")==2 && NPC.equals(terms.getUUID("Current"))
                && terms.getString("Next").equals("RESTORE") && terms.getLong("Signature")!=0,"replacement review "+terms);
        var signed=site().with(RESTORE,terms.getLong("Signature"));
        var box=chest(WORK);
        box.setItem(1,stock.removeItemNoUpdate(1));
        var rejected=HomeBook.page(owner,signed);
        require(!rejected.getBoolean("Success") && rejected.getString("Error").contains("освободите")
                && box.getItem(1).is(Items.GLASS)
                && box.getItem(1).getCount()==1 && !box.getPersistentData().contains(STAMP)
                && ID.equals(box.getPersistentData().getUUID(MARK)),"occupied replacement "+rejected);
        stock.setItem(1,box.removeItemNoUpdate(1));
        require(box.isEmpty() && !HomeBook.page(owner,signed).getBoolean("Success"),"replayed declined signature");
        accept(offer(site(),RESTORE));
        require(box.isEmpty() && box.getPersistentData().size()==1 && stamp().equals(paused),
                "restoration edited order or generated goods");
        verify(2,1);

        owner.containerMenu=oldMenu;
        require(oldMenu.stillValid(owner) && !HomeBook.page(owner,stale).getBoolean("Success"),"old source resumed");
        verify(2,1);
        protect();
        for (int i=0;i<stock.getContainerSize();i++) box.setItem(i,stock.removeItemNoUpdate(i));
        require(stock.isEmpty(),"retained stock");
        materials(2,false);
        box.setItem(0,item("tfc:metal/hammer/copper"));
        materials(2,true);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            if (clock<90) return;
            if (clock==90) begin();
            int done=HomeBuild.progress(level,ID);
            if (clock<170) {
                require(done==2 && stamp().equals(paused),"resumed without permission");
                return;
            }
            if (clock==170) {
                verify(2,1);
                materials(2,true);
                accept(offer(site(),RESUME));
                verify(2,2);
                return;
            }
            if (clock>=1450) throw new AssertionError("resume timeout "+HomeBuild.status(context(),ID));
            if (done==2) return;
            verify(3,2);
            accept(offer(site(),PAUSE));
            verify(3,3);
            materials(3,true);
            result="PASS done=3/106 rev=3 paid=64 till=128 damage=1 break=denied placement=survival"
                    +" occupied=denied replay=denied stale=denied id="+ID+" npc="+NPC;
        } catch (Throwable failure) {
            result="ASSERTFAIL tick="+clock+" "+failure;
            failure.printStackTrace();
        }
        if (owner!=null) {owner.containerMenu=owner.inventoryMenu;level.players().remove(owner);}
        for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
        org.slf4j.LoggerFactory.getLogger("frontier").info(LOG+result);
    }
}
