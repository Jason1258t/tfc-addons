package frontier.devtest;

import frontier.*;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable overworld. Bind the real post, treasury and beds, then use the owner's open menu.
 * All three applicants arrive through the normal vacancy timer. No direct invite, hire or NPC motion. */
@EventBusSubscriber(modid="frontier_devtest")
public final class DairyBookT18 {
    private static final String LOG="FRONTIER DAIRYBOOK18 ";
    private static final int MENU=48;
    private static final String[] ROLES={"husbandry","cheesemaker","cook"};
    private static final BlockPos WORK=BASE.offset(10,0,4);
    private static final BlockPos[] STATIONS={WORK,BASE.offset(12,0,1),BASE.offset(16,0,1)};
    private static final BlockPos[] HOMES={HOME,BASE.offset(2,0,0),BASE.offset(7,0,0)};
    private static final UUID[] vacancies=new UUID[3],hired=new UUID[3];
    private static NetworkBookF16 book;
    private static String result;
    private static boolean allHired;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-dairy-book18-test").requires(src->src.hasPermission(4));
        cmd.then(Commands.literal("staff").executes(c->{
            if (result!=null || ticks!=0) return 0;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(LOG+"START staff"),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(LOG+result+" ticks="+ticks),false);
            return result!=null && result.startsWith("PASS ")?1:0;
        })));
    }

    private static LandBook.Request staff(LandBook.Action action,int role,long signature) {
        var p=STATIONS[role];
        return new LandBook.Request(MENU,action,p,p,p,LandBook.NONE,signature,role);
    }
    private static CompoundTag inspect(int role) throws Exception {
        var p=STATIONS[role];
        var page=book.page(new LandBook.Request(MENU,INSPECT,p,p,p,LandBook.NONE,0,0),true);
        require(page.getLong("StaffWork")==p.asLong(),"map work "+page);
        return page;
    }
    private static long row(CompoundTag page,int role,String phase) {
        require(page.getString("Role").equals(ROLES[role]) && page.getLong("Pos")==STATIONS[role].asLong()
                && page.getLong("Treasury")==192 && page.getInt("Wage")==64,"hiring terms "+page);
        for (var entry:page.getList("Keepers",Tag.TAG_COMPOUND)) {
            var row=(CompoundTag)entry;
            if (row.getLong("Bed")!=HOMES[role].east().asLong()) continue;
            require(row.getString("Phase").equals(phase) && row.getString("Reason").isBlank(),"wrong phase "+row);
            if (phase.equals("INVITED") || phase.equals("HIRED")) require(!row.getString("Name").isBlank(),"no worker name");
            long signature=row.getLong("Signature");
            require((signature!=0)==(phase.equals("FREE") || phase.equals("INVITED")),"signature "+row);
            return signature;
        }
        throw new AssertionError("home missing "+page);
    }
    private static long review(int role,String phase) throws Exception {
        return row(book.page(staff(DAIRY_STAFF,role,0),true),role,phase);
    }
    private static void setup() throws Exception {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        book.post();
        require(owner.containerMenu.containerId==MENU && owner.containerMenu.stillValid(owner),"book menu");
        var c=context();
        c.core().setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        level.setBlock(CITY,Blocks.CHEST.defaultBlockState(),3);
        for (int i=0;i<3;i++) chest(CITY).setItem(i,item(SPUR).copyWithCount(64));
        SettlementService.bindTreasury(c,CITY);
        for (var home:HOMES) bed(home);
        level.setBlock(WORK,Blocks.CHEST.defaultBlockState(),3);
        level.setBlock(STATIONS[1],Blocks.CHEST.defaultBlockState(),3);
        level.setBlock(STATIONS[2].above(4),Blocks.STONE.defaultBlockState(),3);
        level.setBlock(STATIONS[2],BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:pot")).orElseThrow().defaultBlockState(),3);
        var wrong=review(0,"FREE");
        book.page(new LandBook.Request(MENU,DAIRY_OPEN,WORK,WORK,WORK,LandBook.NONE,wrong,1),false);
        book.page(staff(DAIRY_OPEN,0,wrong),false);
        require(c.town().vacancies().isEmpty(),"role swap opened a vacancy");
        for (int role=0;role<3;role++) {
            require(inspect(role).getString("StaffRole").equals(role==2?"cook":"chest"),"role not offered "+role);
            var open=staff(DAIRY_OPEN,role,review(role,"FREE"));
            row(book.page(open,true),role,"WAITING");
            book.page(open,false);
            var v=c.town().vacancies().getLast();
            require(v.work()==STATIONS[role].asLong() && v.bed()==HOMES[role].east().asLong()
                    && v.role().equals(ROLES[role]),"wrong role or bed "+v);
            vacancies[role]=v.id();
        }
        require(c.town().vacancies().size()==3 && c.town().residents().isEmpty(),"invalid openings");
        level.players().add(owner);
        System.out.println(LOG+"vacancies=3 roleSwap=blocked replay=blocked");
    }
    private static boolean hire() throws Exception {
        var c=context();
        for (int role=0;role<3;role++) {
            if (hired[role]!=null) continue;
            var invited=c.roster().inhabitant(c.town(),vacancies[role]);
            if (invited==null) continue;
            require(invited.phase()==SettlementRoster.Phase.INVITED && level.getEntity(invited.npc())!=null
                    && inspect(role).getString("StaffRole").equals(ROLES[role]),"no live applicant "+role);
            var stale=staff(DAIRY_HIRE,role,review(role,"INVITED"));
            chest(CITY).setItem(4,item(SPUR));
            book.page(stale,false);
            chest(CITY).setItem(4,net.minecraft.world.item.ItemStack.EMPTY);
            book.page(stale,false);
            var signed=staff(DAIRY_HIRE,role,review(role,"INVITED"));
            row(book.page(signed,true),role,"HIRED");
            book.page(signed,false);
            hired[role]=invited.npc();
            require(c.town().municipal(hired[role],vacancies[role])
                    && SettlementPayroll.get(level).account(hired[role]).status()==SettlementPayroll.Status.OPEN,
                    "no employment "+role);
            System.out.println(LOG+"hired="+ROLES[role]+" at="+STATIONS[role]+" ticks="+ticks);
        }
        if (java.util.Arrays.asList(hired).contains(null)) return false;
        require(c.town().residents().size()==3 && SettlementService.balance(c)==192,"unexpected debit or extra resident");
        return true;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(result)) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) {
                book=new NetworkBookF16(level,WORK);
                book.force();
            }
            if (ticks<90) return;
            if (ticks==90) setup();
            require(ticks<2000,"timeout");
            if (!allHired) {
                if (ticks%10!=0 || !hire()) return;
                allHired=true;
                result="PASS staff=3 signature=blocked replay=blocked cash=192";
            }
        } catch (Throwable problem) {
            problem.printStackTrace();
            result="FAIL "+problem;
        }
        if (!"RUNNING".equals(result)) {
            if (owner!=null) level.players().remove(owner);
            if (book!=null) book.close();
            System.out.println(LOG+result+" ticks="+ticks);
        }
    }
}
