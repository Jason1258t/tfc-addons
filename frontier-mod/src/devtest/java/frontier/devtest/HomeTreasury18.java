package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import static frontier.HomeRequest.Action.*;
import static frontier.devtest.Home18.*;
import static frontier.devtest.HomeShift18.staff;
import static frontier.devtest.SupplyTest.*;

/** Disposable Home18 fixture. Both balances are physical. Sign through the book, never the command shortcut. */
final class HomeTreasury18 {
    private static final BlockPos OLD=BASE.offset(2,0,4), NEXT=BASE.offset(2,0,2),
            BED_FOOT=BASE.offset(7,0,2), JOB=BASE.offset(12,0,3);
    private static final UUID PROCESS=UUID.randomUUID();
    private static final String KEY="FrontierRebind18";

    private static HomeRequest review(BlockPos target) {
        return new HomeRequest(81,HomeRequest.View.STAFF,OLD,target,0,0,0,REVIEW,0);
    }

    private static void verify(UUID worker) {
        var c=context();
        var town=c.town();
        require(town.treasury()==NEXT.asLong() && SettlementService.balance(c)==64
                && chest(OLD).countItem(item(SPUR).getItem())==64 && chest(NEXT).countItem(item(SPUR).getItem())==64,
                "balances after advance");
        require(town.residents().size()==1 && town.vacancies().size()==1 && byWork(JOB).equals(worker)
                && town.vacancy(town.resident(worker).vacancy()).bed()==BED_FOOT.east().asLong()
                && SettlementPayroll.get(level).paidTotal(CORE.asLong())==64,"contract or pay");
        var proof=chest(OLD).getPersistentData();
        require(!HomeBook.page(owner,review(NEXT).with(REBIND,proof.getLong(KEY+"Token"))).getBoolean("Success"),
                "stale offer");
    }

    static String run(boolean reload) {
        if (reload) {
            owner.containerMenu=new FactoriaCoreMenu(81,owner.getInventory(),CORE);
            var proof=chest(OLD).getPersistentData();
            require(!PROCESS.equals(proof.getUUID(KEY+"Process")),"second JVM");
            var worker=proof.getUUID(KEY+"Worker");
            verify(worker);
            return "PASS rebound old=64 new=64 paid=64 bed=kept replay=blocked worker="+worker;
        }
        StandCalendar.set(level,2000);
        for (var p:BlockPos.betweenClosed(BASE.offset(0,-1,-3),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        Wave3Post.seed(level,owner,CORE);
        LandCommand.found(owner,CORE,BASE.north(3),BASE.offset(31,0,15));
        owner.containerMenu=new FactoriaCoreMenu(81,owner.getInventory(),CORE);
        for (var p:new BlockPos[]{OLD,NEXT,JOB}) level.setBlock(p,Blocks.CHEST.defaultBlockState(),3);
        staff(OLD,OLD,TREASURY);
        chest(OLD).setItem(0,item(SPUR).copyWithCount(64));
        HomeShift18.placeBed(BED_FOOT);
        staff(BED_FOOT,BED_FOOT,HomeRequest.Action.BED);
        staff(JOB,BED_FOOT,OPEN,INVITE,HIRE);
        var worker=byWork(JOB);
        var q=review(NEXT);
        require(!HomeBook.page(owner,review(JOB)).getBoolean("Success"),"occupied target");
        require(HomeBook.page(owner,q).getString("Error").contains("64 spur"),"reserve");
        chest(NEXT).setItem(0,item(SPUR).copyWithCount(64));
        var stale=offer(q,REBIND);
        chest(NEXT).setItem(1,item(SPUR).copyWithCount(64));
        require(!HomeBook.page(owner,stale).getBoolean("Success") && context().town().treasury()==OLD.asLong(),
                "changed balance");
        var signed=offer(q,REBIND);
        var other=FakePlayerFactory.get(level,new GameProfile(new UUID(1205,3),"FrontierOther"));
        other.setPos(owner.position());
        other.containerMenu=new FactoriaCoreMenu(81,other.getInventory(),CORE);
        try {
            require(!HomeBook.page(other,q).getBoolean("Success") && !HomeBook.page(other,signed).getBoolean("Success"),
                    "foreign signature");
        } finally { other.containerMenu=other.inventoryMenu; }
        accept(signed);
        require(context().town().treasury()==NEXT.asLong() && SettlementService.balance(context())==128
                && chest(OLD).countItem(item(SPUR).getItem())==64,"coins moved");
        staff(JOB,BED_FOOT,ADVANCE);
        var proof=chest(OLD).getPersistentData();
        proof.putUUID(KEY+"Process",PROCESS);
        proof.putUUID(KEY+"Worker",worker);
        proof.putLong(KEY+"Token",signed.signature());
        chest(OLD).setChanged();
        verify(worker);
        return "SAVED rebind occupied=blocked reserve=blocked stale=blocked foreign=blocked replay=blocked old=64 new=64 paid=64 worker="+worker;
    }
}
