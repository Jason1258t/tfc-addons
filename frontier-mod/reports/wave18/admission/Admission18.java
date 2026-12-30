package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.HomeRequest.Action.*;
import static frontier.devtest.Home18.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable server fixture. Placement and book requests are separate from post I setup. */
@EventBusSubscriber(modid="frontier_devtest")
public final class Admission18 {
    private static final String LOG="FRONTIER ADMISSION18 ";
    private static final InteractionHand HAND=InteractionHand.MAIN_HAND;
    private static String result="IDLE";
    private static int clock;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-admission18").requires(s->s.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (!result.equals("IDLE")) return 0;
            level=c.getSource().getServer().overworld();
            result="RUNNING";
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(LOG+result),false);
            return 1;
        })));
    }

    private static void click(BlockPos p,Direction side) {
        var hit=new BlockHitResult(Vec3.atCenterOf(p).relative(side,0.5),side,p,false);
        require(owner.canInteractWithBlock(p,0) && owner.gameMode.useItemOn(owner,level,
                owner.getMainHandItem(),HAND,hit).consumesAction(),"interaction "+p);
    }

    private static void put(BlockPos at,Block block,Direction side) {
        var support=at.relative(side.getOpposite());
        require(level.isEmptyBlock(at) && !level.isEmptyBlock(support),"placement site "+at);
        owner.setItemInHand(HAND,new ItemStack(block));
        click(support,side);
        require(owner.getMainHandItem().isEmpty() && level.getBlockState(at).is(block),"placement "+at);
    }

    private static void pavilion(ServerPlayer guest) {
        var p=BASE.offset(38,1,7);
        owner.setPos(Vec3.atBottomCenterOf(p.south(2)));
        owner.setShiftKeyDown(true);
        var frame=Frontier.FACTORIA_FRAME.get();
        var roof=Frontier.FACTORIA_ROOF.get();
        for (int x=-1;x<=1;x++) for (int z=-1;z<=1;z++)
            put(p.offset(x,-1,z),frame,Direction.UP);
        for (int x:new int[]{-1,1}) for (int z:new int[]{-1,1})
            put(p.offset(x,0,z),frame,Direction.UP);
        put(p,Frontier.FACTORIA_CORE.get(),Direction.UP);
        var core=(FactoriaCoreBlockEntity)level.getBlockEntity(p);
        click(p,Direction.SOUTH);
        require(!core.isFormed() && core.canManage(owner) && !core.canManage(guest),"unfinished or owner");
        for (int x:new int[]{-1,1}) {
            for (int z:new int[]{-1,1}) put(p.offset(x,1,z),roof,Direction.UP);
            put(p.offset(x,1,0),roof,Direction.SOUTH);
        }
        for (int z=-1;z<=1;z++) put(p.offset(0,1,z),roof,Direction.EAST);
        click(p,Direction.SOUTH);
        owner.setShiftKeyDown(false);
        require(core.isFormed() && core.postLayout()==null && core.turnover()==0,"pavilion inspection");
        for (int x=-1;x<=1;x++) for (int z=-1;z<=1;z++) {
            require(level.getBlockState(p.offset(x,-1,z)).is(frame)
                    && level.getBlockState(p.offset(x,1,z)).is(roof),"floor or roof");
            if (x*z!=0) require(level.getBlockState(p.offset(x,0,z)).is(frame),"corner");
            if (Math.abs(x)+Math.abs(z)==1) require(level.isEmptyBlock(p.offset(x,0,z)),"side");
        }
        System.out.println(LOG+"PAVILION survival frame=13 roof=9 core=1 gaps=4 incomplete=blocked formed=true");
    }

    private static UUID hire(ServerPlayer guest) {
        near(CORE);
        Wave3Post.seed(level,owner,CORE);
        LandCommand.found(owner,CORE,BASE.north(3),BASE.offset(31,0,15));
        var job=BASE.offset(12,0,3);
        var till=BASE.offset(2,0,4);
        var foot=BASE.offset(7,0,2);
        owner.containerMenu=new FactoriaCoreMenu(81,owner.getInventory(),CORE);
        for (var p:new BlockPos[]{till,job}) level.setBlock(p,Blocks.CHEST.defaultBlockState(),3);
        HomeShift18.staff(till,till,TREASURY);
        chest(till).setItem(0,item(SPUR).copyWithCount(64));
        HomeShift18.placeBed(foot);
        HomeShift18.staff(foot,foot,HomeRequest.Action.BED);
        HomeShift18.staff(job,foot,OPEN,INVITE);
        var town=context().town();
        var id=byWork(job);
        var invited=town.resident(id);
        var payroll=SettlementPayroll.get(level);
        require(invited.phase()==SettlementRoster.Phase.INVITED && payroll.account(id)==null,"not invited");
        var review=new HomeRequest(81,HomeRequest.View.STAFF,job,foot,0,0,0,REVIEW,0);
        var signed=offer(review,HIRE);
        guest.setPos(owner.position());
        guest.containerMenu=new FactoriaCoreMenu(81,guest.getInventory(),CORE);
        try {
            require(guest.canInteractWithBlock(CORE,0) && !context().core().canManage(guest),"guest control");
            for (var request:new HomeRequest[]{review,signed}) {
                var response=HomeBook.page(guest,request);
                require(!response.getBoolean("Success") && response.getString("Error").equals("Подойдите к книге")
                        && !response.contains("Signature"),"unauthorized request "+response);
                require(invited.equals(town.resident(id)) && town.vacancies().size()==1 && town.residents().size()==1
                        && payroll.account(id)==null && SettlementService.balance(context())==64,"foreign mutation");
            }
        } finally { guest.containerMenu=guest.inventoryMenu; }
        accept(signed);
        require(town.resident(id).phase()==SettlementRoster.Phase.HIRED && byWork(job).equals(id)
                && town.residents().size()==1 && town.vacancies().size()==1
                && town.vacancy(invited.vacancy()).bed()==foot.east().asLong()
                && payroll.account(id).paidTotal()==0 && SettlementService.balance(context())==64,"contract");
        return id;
    }

    private static void tickets(boolean on) {
        for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,on);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) tickets(true);
            if (clock<90) return;
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            var guest=FakePlayerFactory.get(level,new GameProfile(new UUID(1205,2),"FrontierGuest"));
            for (var p:new ServerPlayer[]{owner,guest})
                require(!p.hasPermissions(2) && p.gameMode.getGameModeForPlayer()==GameType.SURVIVAL
                        && p.mayBuild() && !p.getAbilities().instabuild,"permissions");
            level.players().add(owner);
            StandCalendar.set(level,2000);
            for (var p:BlockPos.betweenClosed(BASE.offset(0,-1,-3),BASE.offset(41,-1,15)))
                level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
            pavilion(guest);
            result="PASS foreignReview=blocked foreignHire=blocked owner=1 replay=blocked till=64 paid=0 worker="+hire(guest);
        } catch (Throwable failure) {
            result="ASSERTFAIL "+failure;
            failure.printStackTrace();
        }
        if (owner!=null) {
            owner.setShiftKeyDown(false);
            owner.containerMenu=owner.inventoryMenu;
            level.players().remove(owner);
        }
        tickets(false);
        System.out.println(LOG+result);
    }
}
