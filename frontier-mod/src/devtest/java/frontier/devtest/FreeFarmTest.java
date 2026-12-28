package frontier.devtest;

import frontier.*;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Isolated two-process test. No direct creation of a town, worker, account, product lot or payment. */
@EventBusSubscriber(modid="frontier_devtest")
public final class FreeFarmTest {
    private static final String STEP=System.getProperty("frontier.wave4.farm");
    private static final BlockPos BASE=new BlockPos(1600,200,1600), CORE=BASE.offset(6,1,11),
            WORK=BASE.offset(7,0,4), CASH=BASE.offset(12,0,11), FOOT=BASE.offset(2,0,4);
    private static final String PRODUCT="tfc:seeds/cabbage", MONEY="numismatics:spur";
    private static ServerLevel level;
    private static ServerPlayer owner,buyer;
    private static int tick,phase;
    private static UUID farmer,lot;
    private static long period;

    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static ItemStack stack(String name,int count) {
        var item=new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(name)),count);
        check(!item.isEmpty(),name);
        return item;
    }

    private static int count(String name) {
        return buyer.getInventory().countItem(stack(name,1).getItem());
    }

    private static ChestBlockEntity chest() { return (ChestBlockEntity)level.getBlockEntity(WORK); }
    private static SettlementService.Context context() { return SettlementService.context(owner,CORE,true); }

    private static void start() {
        StandCalendar.set(level,6000);
        owner=FakePlayerFactory.get(level,new GameProfile(UUID.fromString("ff000000-0000-4000-8000-000000000001"),"FarmOwner"));
        owner.setPos(Vec3.atBottomCenterOf(CORE.north(3)));
        buyer=FakePlayerFactory.get(level,new GameProfile(UUID.fromString("ff000000-0000-4000-8000-000000000002"),"FarmBuyer"));
        buyer.setPos(Vec3.atBottomCenterOf(WORK.east(3)));
        level.players().add(owner);
        level.players().add(buyer);
        if (STEP.equals("reload")) {
            farmer=context().town().residences().getFirst().npc();
            return;
        }
        // Start near the next billing boundary, then advance normally.
        long now=level.getGameTime();
        ((ServerLevelData)level.getLevelData()).setGameTime((now/24000+2)*24000-140);
        for (var p:BlockPos.betweenClosed(BASE.below(),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        Wave3Post.seed(level,owner,CORE);
        var bed=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
        level.setBlock(FOOT,bed.setValue(BedBlock.PART,BedPart.FOOT),2);
        level.setBlock(FOOT.east(),bed.setValue(BedBlock.PART,BedPart.HEAD),2);
        level.setBlock(CASH,Blocks.CHEST.defaultBlockState(),3);
        level.setBlock(WORK,Blocks.CHEST.defaultBlockState(),3);
        var c=context();
        SettlementService.bindTreasury(c,CASH);
        SettlementService.registerHome(c,FOOT);
        try {
            FreeFarmCounter.rate(buyer,CORE,9900);
            throw new AssertionError("foreign tax");
        } catch (IllegalArgumentException expected) {}
        FreeFarmCounter.rate(owner,CORE,1000);
        farmer=SettlementService.approveFarm(c,FOOT,WORK);
        check(c.town().independent(farmer)==null && SettlementService.balance(c)==0,"approval");
        System.out.println("Wave4 start farmer="+farmer+" tax=1000bps treasury=0 owner!=buyer");
    }

    private static void noWage() {
        var town=context().town();
        var p=town.independent(farmer);
        var payroll=SettlementPayroll.get(level);
        check(p!=null && p.lotOwner().equals(farmer) && p.work()==WORK.asLong()
                && town.residences().size()==1 && town.vacancies().isEmpty() && town.residents().isEmpty()
                && payroll.account(farmer)==null && !payroll.held(town.core())
                && payroll.paidTotal(town.core())==0,"separate household");
    }

    private static void closed(FarmMarket.View v) {
        noWage();
        check(v!=null && v.balance()==11 && v.carryBps()==2000 && v.taxDue()==0 && v.rateBps()==1000
                && v.revenue()==0 && v.stock().getCount()==2 && SettlementService.balance(context())==1,
                "settlement "+v);
    }

    private static boolean observe() throws Exception {
        if (STEP.equals("reload")) {
            var v=FarmMarket.view(level,farmer);
            closed(v);
            check(FreeFarmCounter.offer(buyer,farmer).available()==2,"offer after restart");
            // Replace the block at identical coordinates. Even a buyer with exact coins is rejected.
            level.setBlock(WORK,Blocks.AIR.defaultBlockState(),3);
            level.setBlock(WORK,Blocks.CHEST.defaultBlockState(),3);
            buyer.getInventory().setItem(0,stack(MONEY,3));
            var refusal=FreeFarmCounter.buy(buyer,farmer,v.lot(),1,UUID.randomUUID());
            check(refusal.status().equals("DENIED") && count(MONEY)==3 && count(PRODUCT)==0,"replacement "+refusal);
            System.out.println("Wave4 PASS reload farmer="+farmer+" lot="+v.lot()+" stock=2 balance=11 treasury=1 carry=2000 replaced=DENIED");
            return true;
        }
        if (phase==0) {
            if (context().town().independent(farmer)==null) return false;
            noWage();
            check(level.getEntity(farmer)!=null && SettlementService.balance(context())==0,"arrival");
            System.out.println("Wave4 arrived "+level.getEntity(farmer).getType()+" vacancy=0 payroll=0 treasury=0 tick="+tick);
            chest().setItem(0,stack(PRODUCT,6));
            chest().setChanged();
            buyer.getInventory().setItem(0,stack(MONEY,30));
            phase=1;
            return false;
        }
        var v=FarmMarket.view(level,farmer);
        if (phase==1) {
            if (v==null) return false;
            check(chest().getItem(0).isEmpty() && v.stock().getCount()==6,"physical slot");
            int quoted=level.getServer().getCommands().getDispatcher().execute(
                    "frontier-farm offer "+farmer,buyer.createCommandSourceStack());
            check(quoted==1,"player offer command");
            var offer=FreeFarmCounter.offer(buyer,farmer);
            check(offer.available()==6 && offer.price()==3,"offer");
            lot=offer.lot();
            period=v.period();
            UUID id=UUID.randomUUID();
            var result=FreeFarmCounter.buy(buyer,farmer,lot,4,id);
            check(result.status().equals("OK"),"purchase "+result);
            var replay=FreeFarmCounter.buy(buyer,farmer,lot,4,id);
            check(replay.status().equals("REPLAY") && result.receipt().equals(replay.receipt()),"repeat "+replay);
            var more=FreeFarmCounter.buy(buyer,farmer,lot,3,UUID.randomUUID());
            check(more.status().equals("REFUSED"),"oversell "+more);
            v=FarmMarket.view(level,farmer);
            check(count(MONEY)==18 && count(PRODUCT)==4 && v.balance()==12 && v.free()==2
                    && v.revenue()==12 && SettlementService.balance(context())==0,"sale "+v);
            System.out.println("Wave4 purchase lot="+lot+" receipt="+id+" buyer=18 seeds=4 seller=12 replay=REPLAY oversell=REFUSED");
            phase=2;
            return false;
        }
        if (v.period()==period) return false;
        closed(v);
        System.out.println("Wave4 PASS sale farmer="+farmer+" lot="+lot+" treasury=1 balance=11 carry=2000 wage=0 stock=2");
        return true;
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post event) {
        if (STEP==null || tick<0) return;
        level=event.getServer().overworld();
        try {
            if (++tick==1) {
                level.setChunkForced(100,100,true);
                level.setChunkForced(101,100,true);
            }
            if (tick<90) return;
            if (tick==90) start();
            if (tick>400) throw new AssertionError("timeout "+phase+" "+SettlementService.status(context())+" "+level.getEntity(farmer));
            if (!observe()) return;
        } catch(Throwable failure) {
            System.out.println("Wave4 FAIL "+STEP+" phase="+phase+" "+failure);
            failure.printStackTrace();
        }
        tick=-1;
        level.players().remove(owner);
        level.players().remove(buyer);
        event.getServer().halt(false);
    }
}
