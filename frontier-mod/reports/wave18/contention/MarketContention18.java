package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import java.util.OptionalInt;
import java.util.function.Consumer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.MenuProvider;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.devtest.SupplyTest.*;

/** Server-thread contention, not network clients. Only initial wallets and construction are fixtures. */
@EventBusSubscriber(modid="frontier_devtest")
public final class MarketContention18 {
    static final String LOG="FRONTIER LOT18 ", ROPE="tfc:rope", BEVEL="numismatics:bevel",
            SPROCKET="numismatics:sprocket", TAG="FrontierLot18";
    static final UUID PROCESS=UUID.randomUUID();
    static final int BUY=3, SELL=4;
    static String phaseName, result="IDLE";
    static int tick;
    static Object data;
    static Merchant merchant;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-lot18").requires(s->s.hasPermission(4));
        for (String step:new String[]{"last","restore"}) cmd.then(Commands.literal(step).executes(c->{
            if (phaseName!=null) return 0;
            level=c.getSource().getServer().overworld();
            phaseName=step;
            result="RUNNING";
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(LOG+result+" tick="+tick),false);
            return 1;
        })));
    }

    static int count(ServerPlayer p,String id) {
        return p.getInventory().countItem(item(id).getItem());
    }

    static ItemStack withdraw(ServerPlayer player,ItemStack cost) {
        if (cost.isEmpty()) return ItemStack.EMPTY;
        var inv=player.getInventory();
        for (int i=0;i<inv.getContainerSize();i++) {
            var stack=inv.getItem(i);
            if (ItemStack.isSameItemSameComponents(stack,cost) && stack.getCount()>=cost.getCount())
                return inv.removeItem(i,cost.getCount());
        }
        throw new AssertionError("no funds "+cost);
    }

    // NeoForge FakePlayer.openMenu returns empty. Execute the actual server menu provider
    // passed by Easy NPC. No screen, packets, manual trading-player assignment or offer edits.
    static final class Buyer extends FakePlayer {
        int granted;
        Buyer(GameProfile profile) { super(SupplyTest.level,profile); }
        @Override public OptionalInt openMenu(MenuProvider provider,Consumer<RegistryFriendlyByteBuf> writer) {
            require(provider!=null && writer==null && containerMenu==inventoryMenu,"unexpected menu");
            int id=18+(++granted);
            var menu=provider.createMenu(id,getInventory(),this);
            require(menu instanceof MerchantMenu,"wrong menu provider");
            containerMenu=menu;
            return OptionalInt.of(id);
        }
    }

    static MerchantMenu open(ServerPlayer player,boolean busy) throws Exception {
        require(player.containerMenu==player.inventoryMenu,"previous session");
        int before=((Buyer)player).granted;
        Class.forName("de.markusbordihn.easynpc.entity.easynpc.data.TradingDataCapable")
                .getMethod("openTradingScreen",ServerPlayer.class).invoke(data,player);
        if (busy) {
            require(merchant.getTradingPlayer()==owner && player.containerMenu==player.inventoryMenu
                    && ((Buyer)player).granted==before,"second accepted");
            return null;
        }
        require(merchant.getTradingPlayer()==player,"buyer not selected");
        require(((Buyer)player).granted==before+1,"missing server menu");
        var menu=(MerchantMenu)player.containerMenu;
        require(menu.stillValid(player),"session invalid");
        return menu;
    }

    static void trade(ServerPlayer p,MerchantMenu m,int slot,boolean depleted) {
        var offer=merchant.getOffers().get(slot);
        int uses=offer.getUses();
        require(merchant.getTradingPlayer()==p && offer.isOutOfStock()==depleted && offer.getMaxUses()==2
                && !m.getSlot(0).hasItem() && !m.getSlot(1).hasItem(),"offer state "+slot);
        m.setSelectionHint(slot);
        m.getSlot(0).set(withdraw(p,offer.getCostA()));
        m.getSlot(1).set(withdraw(p,offer.getCostB()));
        m.slotsChanged(m.getSlot(0).container);
        var got=m.quickMoveStack(p,2);
        if (depleted) {
            require(got.isEmpty() && offer.getUses()==uses && !m.getSlot(2).hasItem()
                    && ItemStack.matches(m.getSlot(0).getItem(),offer.getCostA()),"exhausted lot paid");
            require(p.getInventory().add(m.getSlot(0).remove(4)),"return failed");
        } else {
            require(ItemStack.matches(got,offer.getResult()) && offer.getUses()==uses+1
                    && !m.getSlot(0).hasItem() && !m.getSlot(1).hasItem(),"trade "+slot);
        }
    }

    static void receipts(FactoriaCoreBlockEntity core,UUID npc) {
        var list=core.saveCustomOnly(level.registryAccess()).getList("TradeReceipts",10);
        require(list.size()==2 && core.turnover()==4,"wrong receipt count "+core.turnover());
        for (int slot:new int[]{BUY,SELL}) {
            var offer=merchant.getOffers().get(slot);
            require(offer.getUses()==2 && offer.isOutOfStock(),"quota "+slot+" uses="+offer.getUses());
            boolean found=false;
            for (int i=0;i<list.size();i++) {
                var r=list.getCompound(i);
                if (r.getUUID("Npc").equals(npc) && r.getInt("Slot")==slot && r.getInt("Uses")==2) found=true;
            }
            require(found,"receipt "+slot);
        }
    }

    static UUID founder() {
        for (int i=1;i<=128;i++) {
            var id=new UUID(1204,i);
            long seed=CORE.asLong()^id.getMostSignificantBits()^id.getLeastSignificantBits();
            if (VisitorRules.traderRole(seed,level.getGameTime()/VisitorRules.DAY_TICKS).equals(VisitorRules.ROLE_TRADER_SUPPLIER))
                return id;
        }
        throw new AssertionError("supplier");
    }

    static String run(boolean restore) throws Exception {
        if (!restore) {
            StandCalendar.set(level,1200);
            owner=new Buyer(new GameProfile(founder(),"LotOwner"));
            near(CORE);
            for (var p:BlockPos.betweenClosed(BASE.offset(0,-1,-3),BASE.offset(31,-1,15)))
                level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
            Wave3Post.seed(level,owner,CORE);
            var post=(FactoriaCoreBlockEntity)level.getBlockEntity(CORE);
            require(VisitorLifecycle.manualTrader(owner,level,post)==VisitorLifecycle.ManualResult.NO_LAND,"unclaimed");
            Territory.get(level).found(context().town().id(),BASE,BASE.offset(31,0,15));
            post.setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
            var status=VisitorLifecycle.manualTrader(owner,level,post);
            require(post.turnover()==0 && status==VisitorLifecycle.ManualResult.SPAWNED,"spawn "+status);
        }
        var core=(FactoriaCoreBlockEntity)level.getBlockEntity(CORE);
        var npc=core.activeNpcs().getFirst();
        require(npc.role().equals(VisitorRules.ROLE_TRADER_SUPPLIER),"wrong role");
        var proof=core.getPersistentData();
        var handle=EasyNpcBridge.find(npc.uuid(),level).handle();
        data=Class.forName("de.markusbordihn.easynpc.entity.easynpc.EasyNPC")
                .getMethod("getEasyNPCTradingData").invoke(handle.raw());
        merchant=(Merchant)data;
        var other=new Buyer(new GameProfile(new UUID(1204,999),"LotNeighbor"));
        other.setPos(net.minecraft.world.phys.Vec3.atBottomCenterOf(npc.stallPos().south()));
        require(other.getInventory().isEmpty() && other.getInventory().add(item(ROPE).copyWithCount(4)),"neighbor");
        if (restore) {
            require(!proof.getUUID(TAG+"Process").equals(PROCESS) && proof.getUUID(TAG+"Npc").equals(npc.uuid()),"world");
            receipts(core,npc.uuid());
        } else {
            near(npc.stallPos());
            var wallet=owner.getInventory();
            require(wallet.isEmpty() && wallet.add(item(SPROCKET).copyWithCount(2)) && wallet.add(item(SPUR).copyWithCount(8)),"owner");
            var menu=open(owner,false);
            trade(owner,menu,BUY,false);
            trade(owner,menu,BUY,false);
            require(count(owner,ROPE)==8 && count(owner,SPROCKET)==0 && count(owner,SPUR)==0,"cost");
            trade(owner,menu,SELL,false);
            require(core.turnover()==3 && count(owner,ROPE)==4 && count(owner,BEVEL)==1,"one left");
            owner.closeContainer();
            require(merchant.getTradingPlayer()==null,"not released");
            long start=level.getGameTime();
            menu=open(owner,false);
            open(other,true);
            require(core.turnover()==3 && count(other,ROPE)==4 && count(other,BEVEL)==0
                    && merchant.getOffers().get(SELL).getUses()==1,"busy side effect");
            trade(owner,menu,SELL,false);
            require(level.getGameTime()==start && count(owner,BEVEL)==2 && count(owner,ROPE)==0,"winner");
            owner.closeContainer();
            receipts(core,npc.uuid());
            proof.putUUID(TAG+"Process",PROCESS);
            proof.putUUID(TAG+"Npc",npc.uuid());
            core.setChanged();
        }
        var retry=open(other,false);
        trade(other,retry,SELL,true);
        other.closeContainer();
        require(count(other,ROPE)==4 && count(other,BEVEL)==0 && merchant.getTradingPlayer()==null,"loser");
        receipts(core,npc.uuid());
        return (restore?"PASS restore":"SAVED last sameTick=1 busy=blocked cost=40 gross=16 net=-24")
                +" sold=2 bought=2 deals=4 denied=1 neighborRope=4 neighborBevel=0 npc="+npc.uuid();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++tick==1) for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            if (tick<90) return;
            result=run(phaseName.equals("restore"));
        } catch(Throwable failure) {
            result="ASSERTFAIL "+failure;
            failure.printStackTrace();
        }
        System.out.println(LOG+result);
        for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
