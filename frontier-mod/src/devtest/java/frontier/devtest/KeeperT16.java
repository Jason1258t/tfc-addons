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
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** One isolated T12 visit copy per run. A real NPC is invited explicitly, not via a simulated player login. */
@EventBusSubscriber(modid="frontier_devtest")
public final class KeeperT16 {
    private static final BlockPos SITE=BASE.offset(20,0,4),A=SITE.offset(1,0,3),B=A.east(2),
            HOME_A=BASE.offset(15,0,2),OTHER=BASE.offset(15,0,-2),TILL=KitchenK4Test.TILL;
    private static final String CHANGED="Условия изменились. Обновите список кладовщиков";
    private static int clock;
    private static String mode,outcome="IDLE";
    private static UUID parcel;
    private static long old,issued;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-t16-test").requires(s->s.hasPermission(4));
        for (String stage:new String[]{"start","expiry"}) cmd.then(Commands.literal(stage).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            mode=stage;
            outcome="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER T16 "+mode),true);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER T16 "+outcome+" ticks="+clock),true);
            return 1;
        })));
    }

    private static CompoundTag page(LandBook.Action action,BlockPos pos,int choice,long signature,String denied) throws Exception {
        require(owner.containerMenu instanceof FactoriaCoreMenu && owner.containerMenu.stillValid(owner),"book closed");
        var method=Class.forName("frontier.LandLedger").getDeclaredMethod("page",
                ServerPlayer.class,BlockPos.class,LandBook.Request.class);
        method.setAccessible(true);
        var q=new LandBook.Request(owner.containerMenu.containerId,action,SITE,pos,pos,
                action==INSPECT?LandBook.NONE:parcel,signature,choice);
        var c=context();
        var roster=c.roster().save(new CompoundTag(),level.registryAccess());
        var payroll=SettlementPayroll.get(level).save(new CompoundTag(),level.registryAccess());
        long cash=SettlementService.balance(c);
        var reply=(CompoundTag)method.invoke(null,owner,CORE,q);
        require(SettlementService.balance(c)==cash,"unexpected debit "+action);
        if (denied!=null) {
            require(!reply.getBoolean("Success") && denied.equals(reply.getString("Error")),
                    "wrong refusal "+action+" expected="+denied+" reply="+reply);
            require(roster.equals(c.roster().save(new CompoundTag(),level.registryAccess()))
                    && payroll.equals(SettlementPayroll.get(level).save(new CompoundTag(),level.registryAccess())),
                    "refusal mutated hiring records "+action);
            System.out.println("FRONTIER T16 blocked "+action+" "+denied);
            return reply;
        }
        require(reply.getBoolean("Success") && !reply.contains("Error"),action+" "+reply.getString("Error"));
        if (action==KEEPER_LIST || action==KEEPER_OPEN || action==KEEPER_HIRE)
            require(reply.getUUID("Parcel").equals(parcel) && reply.getLong("Pos")==pos.asLong()
                    && reply.getLong("Treasury")==cash && reply.getInt("Wage")==64 && reply.contains("Message")
                    && reply.getLong("Required")== (pos.equals(A)?128:192),"terms "+reply);
        return reply;
    }

    private static CompoundTag list(BlockPos pos) throws Exception {
        return page(KEEPER_LIST,pos,0,0,null);
    }

    private static CompoundTag row(CompoundTag page,BlockPos home,String phase,int count,boolean signed) {
        var rows=page.getList("Keepers",Tag.TAG_COMPOUND);
        require(rows.size()==count,"row count "+page);
        for (int i=0;i<rows.size();i++) {
            var r=rows.getCompound(i);
            if (r.getLong("Bed")!=home.east().asLong()) continue;
            require(phase.equals(r.getString("Phase")) && (r.getLong("Signature")!=0)==signed
                    && r.getAllKeys().size()==5 && r.contains("Reason") && r.contains("Name"),"row "+r);
            if (phase.equals("INVITED") || phase.equals("HIRED")) require(!r.getString("Name").isBlank()
                    && !r.toString().contains(worker.toString()),"applicant identity "+r);
            return r;
        }
        throw new AssertionError("missing registered bed "+home+" "+page);
    }

    private static long free() throws Exception {
        var list=list(A);
        var a=row(list,HOME_A,"FREE",2,true);
        var b=row(list,OTHER,"FREE",2,true);
        require(a.getLong("Signature")!=b.getLong("Signature"),"one signature for two homes");
        return a.getLong("Signature");
    }

    private static void setup() throws Exception {
        StandCalendar.set(level,1200);
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(FARM);
        owner.containerMenu=new FactoriaCoreMenu(50,owner.getInventory(),CORE);
        var title=Territory.get(level).at(SITE);
        require(title!=null && title.state()==Territory.State.ACTIVE && title.owner().equals(OWNER)
                && title.cells().size()==174 && chest(A).isEmpty() && chest(B).isEmpty()
                && context().town().vacancies().size()==1 && SettlementService.balance(context())==64,
                "expected T12 visit world");
        parcel=title.id();
        page(KEEPER_LIST,A,0,0,"Сундук не подключён к снабжению");
        for (int i=0;i<2;i++) {
            var supply=page(INSPECT,SITE.above(3),0,0,null).getCompound("Supply");
            page(CONNECT_BIN,i==0?A:B,i,supply.getLong("Signature"),null);
        }
        var empty=list(A);
        require(empty.getList("Keepers",Tag.TAG_COMPOUND).isEmpty() && !empty.getString("Message").isBlank(),
                "unexpected homes "+empty);
        bed(HOME_A);
        bed(OTHER);
        var low=row(list(A),HOME_A,"FREE",2,false);
        require(low.getString("Reason").contains("64 spur"),"missing funding warning "+low);
        chest(TILL).setItem(2,item(SPUR).copyWithCount(64));
        chest(TILL).setItem(3,item(SPUR).copyWithCount(64));
        require(SettlementService.balance(context())==192,"three wages");
        old=free();
        issued=level.getGameTime();
    }

    private static void test() throws Exception {
        page(KEEPER_OPEN,B,0,old,CHANGED);
        page(KEEPER_OPEN,A,0,old,CHANGED); // attempt consumed, even when the target was wrong
        page(KEEPER_OPEN,A,1,free(),CHANGED);
        page(KEEPER_HIRE,A,0,free(),CHANGED);
        long amount=free();
        chest(TILL).setItem(3,item(SPUR).copyWithCount(63));
        page(KEEPER_OPEN,A,0,amount,CHANGED); // still sufficient, but not the reviewed balance
        chest(TILL).setItem(3,item(SPUR).copyWithCount(64));
        long moved=free();
        var head=HOME_A.east();
        var state=level.getBlockState(head);
        var foot=level.getBlockState(HOME_A);
        var before=level.getBlockEntity(head);
        // Removing the head can drop the foot via neighbour shape updates, even with flag 2.
        // Recreate both halves without registering the same home a second time.
        level.setBlock(head,Blocks.AIR.defaultBlockState(),2);
        level.setBlock(HOME_A,foot,2);
        level.setBlock(head,state,2);
        require(before!=null && level.getBlockEntity(head)!=null && level.getBlockEntity(head)!=before
                && SettlementService.bedHead(level,HOME_A).equals(head),
                "bed replacement control");
        page(KEEPER_OPEN,A,0,moved,CHANGED);
        long open=free();
        row(page(KEEPER_OPEN,A,0,open,null),HOME_A,"WAITING",1,false);
        page(KEEPER_OPEN,A,0,open,CHANGED);
        var c=context();
        var job=c.town().vacancies().stream().filter(v->v.work()==A.asLong()).findFirst().orElseThrow();
        require(c.town().vacancies().size()==2 && c.town().freeHome(OTHER.east().asLong())
                && job.bed()==head.asLong() && job.role().equals("warehouse_keeper")
                && c.roster().inhabitant(c.town(),job.id())==null,"wrong vacancy or implicit hire");
        // The real owner's automatic applicant cadence is a separate client acceptance test.
        worker=SettlementService.invite(c,job.id());
        long invite=row(list(A),HOME_A,"INVITED",1,true).getLong("Signature");
        chest(TILL).setItem(3,item(SPUR).copyWithCount(63));
        page(KEEPER_HIRE,A,0,invite,CHANGED);
        require(c.town().resident(worker).phase()==SettlementRoster.Phase.INVITED
                && SettlementPayroll.get(level).account(worker)==null,"stale hire opened payroll");
        chest(TILL).setItem(3,item(SPUR).copyWithCount(64));
        long hire=row(list(A),HOME_A,"INVITED",1,true).getLong("Signature");
        row(page(KEEPER_HIRE,A,0,hire,null),HOME_A,"HIRED",1,false);
        page(KEEPER_HIRE,A,0,hire,CHANGED);
        require(c.town().municipal(worker,job.id()) && SettlementPayroll.get(level).account(worker).paidTotal()==0
                && SettlementService.balance(c)==192,"unexpected wage or substitute");
        long spare=row(list(B),OTHER,"FREE",1,true).getLong("Signature");
        chest(A).setItem(0,new ItemStack(Items.PAPER,2));
        var order=UUID.randomUUID();
        require(CourierJob.assign(owner,CORE,order,worker,B,1).phase()==CourierJob.Phase.RESERVED,"no route");
        page(KEEPER_OPEN,B,0,spare,CHANGED);
        var busy=row(list(B),OTHER,"FREE",1,false);
        require(busy.getString("Reason").contains("доставк") && c.town().freeHome(OTHER.east().asLong()),
                "receiver became a workplace "+busy);
        require(CourierJob.cancel(owner,order).phase()==CourierJob.Phase.CANCELLED,"route cancellation");
        row(list(B),OTHER,"FREE",1,true);
        outcome="PASS hired=1 waiting=1 explicitInvite=true noDebit=192 stale=blocked receiver=protected";
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (!"RUNNING".equals(outcome)) return;
        try {
            if (++clock==1) force(true);
            require(clock<1450,"T16 timeout");
            if (clock==90) {
                setup();
                if (mode.equals("start")) test();
            }
            if (mode.equals("expiry") && clock>90 && level.getGameTime()-issued>=1200) {
                page(KEEPER_OPEN,A,0,old,CHANGED);
                row(page(KEEPER_OPEN,A,0,free(),null),HOME_A,"WAITING",1,false);
                outcome="PASS expired=blocked fresh=accepted elapsed="+(level.getGameTime()-issued);
            }
            if ("RUNNING".equals(outcome)) return;
        } catch (Throwable ex) {
            outcome="ASSERTFAIL T16 "+ex;
            ex.printStackTrace();
        }
        System.out.println("FRONTIER T16 "+outcome);
        if (owner!=null) owner.containerMenu=owner.inventoryMenu;
        force(false);
    }
    private static void force(boolean on) {
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,on);
    }
}
