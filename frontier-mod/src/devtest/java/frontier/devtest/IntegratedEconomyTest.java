package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.*;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Real recipe/menu/account/merchant on isolated server; two distinct server-side test identities, not network clients. */
@EventBusSubscriber(modid="frontier_devtest")
public final class IntegratedEconomyTest {
    private static final UUID B = UUID.fromString("6d8b7f09-e2e4-4dca-9eba-ffac958eb073");
    private static final String N = "dev.ithundxr.createnumismatics.";
    static final Map<String,Integer> VALUES = Map.of("spur",1,"bevel",8,"sprocket",16,"cog",64,"crown",512,"sun",4096);
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontiereconomy").requires(s->s.hasPermission(2))
                .then(Commands.literal("seed").executes(c->run(c.getSource(),true,50)))
                .then(Commands.literal("check").executes(c->run(c.getSource(),false,50))));
    }
    /** Consecutive market days can both be broker days. Search before advancing the disposable world once. */
    static long supplierTick(long seed, long now) {
        long today = now / VisitorRules.DAY_TICKS;
        for (int offset = 0; offset < 128; offset++) {
            long day = today + offset;
            if (VisitorRules.ROLE_TRADER_SUPPLIER.equals(VisitorRules.traderRole(seed, day))) {
                return offset == 0 ? now : Math.multiplyExact(day, VisitorRules.DAY_TICKS);
            }
        }
        throw new IllegalStateException("no supplier in 128 fixture days for seed " + seed + " from " + today);
    }

    static int run(CommandSourceStack src, boolean seed, int initialDeals) {
        String phase=seed?"SEED":"RESTART";
        try {
            var level=src.getLevel(); var core=FirstStepsTest.core(level);
            ServerPlayer a=FakePlayerFactory.get(level,new GameProfile(FirstStepsTest.OWNER,"FrontierTest"));
            ServerPlayer b=FakePlayerFactory.get(level,new GameProfile(B,"EconomyVisitor"));
            for(var p:List.of(a,b)){p.getInventory().clearContent();p.setPos(Vec3.atCenterOf(core.getBlockPos().offset(0,0,-4)));}
            check(!a.getUUID().equals(b.getUUID()),"distinct server identities");
            Object aa=account(a),bb=account(b);
            if(seed) {
                FirstStepsTest.verify(level,core); inspectRecipes(level); core.setActiveNpcs(List.of());
                core.setTurnover(initialDeals); core.setManualTraderReadyAt(0);
                long hash=core.getBlockPos().asLong()^a.getUUID().getMostSignificantBits()^a.getUUID().getLeastSignificantBits();
                long now = supplierTick(hash, level.getGameTime());
                if (now != level.getGameTime()) ((ServerLevelData) level.getLevelData()).setGameTime(now);
                check(VisitorRules.traderRole(hash,level.getGameTime()/VisitorRules.DAY_TICKS).equals(VisitorRules.ROLE_TRADER_SUPPLIER),"supplier fixture day");
                core.setSchedule(level.getGameTime()+48000,level.getGameTime()+24000);
                level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,level.getServer()); StandCalendar.set(level,1000);
                var z=core.marketZone();
                for(var p:BlockPos.betweenClosed(z.minX(),z.y()+1,z.minZ(),z.maxX(),z.y()+2,z.maxZ()))
                    if(level.getBlockState(p).is(Blocks.SNOW))level.setBlock(p,Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL);
                check(VisitorLifecycle.manualTrader(a,level,core)==VisitorLifecycle.ManualResult.SPAWNED,"actual supplier spawn");
                Merchant m=merchant(level,core);
                int sale=find(m,"tfc:rope",false),buyback=find(m,"tfc:rope",true),cloth=find(m,"tfc:wool_cloth",true);
                check(m.getOffers().get(sale).getMaxUses()==3&&m.getOffers().get(buyback).getMaxUses()==3&&m.getOffers().get(cloth).getMaxUses()==3,"level 2 three shared uses/lot");
                for(var p:List.of(a,b)){give(p,item("numismatics:spur",64));give(p,item("tfc:wool_cloth",8));}
                check(balance(aa)==0&&balance(bb)==0,"new empty bank accounts");
                depositAll(a,aa);depositAll(b,bb);
                check(balance(aa)==64&&balance(bb)==64&&cash(a)==0&&cash(b)==0,"actual bank menu deposit conserved 128 spurs");
                // Convert 64 physical spurs to 4 sprockets via the real coin output slot, then convert
                // back to spurs via the bank for the two-stack exact 16+4 payment.
                withdraw(a,aa,"sprocket");withdraw(b,bb,"sprocket");
                check(cash(a)==64&&cash(b)==64&&balance(aa)==0&&balance(bb)==0,"actual bank denomination conversion conserved 128");
                depositAll(a,aa);depositAll(b,bb);
                withdrawExact(a,aa,"sprocket",2);withdrawExact(a,aa,"spur",8);
                withdrawExact(b,bb,"sprocket",1);withdrawExact(b,bb,"spur",4);
                check(cash(a)==40&&cash(b)==20&&balance(aa)==24&&balance(bb)==44,"exact denomination roundtrip conserved 128");
                long before=mass(a,b,aa,bb);
                deal(m,a,sale,true); check(cash(a)==20&&count(a,"tfc:rope")==4,"first sale: four ropes cost 20");
                deal(m,a,buyback,true); check(cash(a)==28&&count(a,"tfc:rope")==0&&mass(a,b,aa,bb)==before-12,"same lot round trip: gross 20/8 net -12");
                
                // Crafted rope fixture: real effective crafting recipe, two jute -> two rope; inventory
                // input explicitly debited and only the actual assembled output credited.
                give(b,item("tfc:jute_fiber",4));craftRope(level,b);craftRope(level,b);
                check(count(b,"tfc:jute_fiber")==0&&count(b,"tfc:rope")==4,"real recipe four jute -> four rope");
                deal(m,b,buyback,true);check(count(b,"tfc:rope")==0&&cash(b)==28,"crafted rope sold for 8 spurs");
                deal(m,b,sale,true);deal(m,a,sale,true);deal(m,a,buyback,true);
                deal(m,b,buyback,false);check(count(b,"tfc:rope")==4,"denied extra sale returns input");
                deal(m,a,cloth,true);deal(m,b,cloth,true);deal(m,a,cloth,true);deal(m,b,cloth,false);
                check(core.turnover()==initialDeals+9,"nine actual deals, no rejected deals counted");
                check(m.getOffers().get(sale).isOutOfStock()&&m.getOffers().get(buyback).isOutOfStock()&&m.getOffers().get(cloth).isOutOfStock(),"both identities share exhausted offers");
                check(mass(a,b,aa,bb)==before,"three rope lots bought and three sold, then three cloth payouts; gross paid60/payout60 net zero");
                depositAll(a,aa);depositAll(b,bb);
                check(balance(aa)==64&&balance(bb)==64&&cash(a)==0&&cash(b)==0,"all final money saved in separate accounts");
                System.out.println("FRONTIER ECONOMY ACCOUNTING opening=128 paid=60 payout=60 closing=128 ropeLoop=-12 actualSupplierGrossCap=60");
                System.out.println("FRONTIER ECONOMY NPC "+core.activeNpcs().getFirst().uuid());
            } else {
                check(balance(aa)==64&&balance(bb)==64,"real bank balances survived server restart");
                check(core.turnover()==initialDeals+9,"actual turnover survived server restart");
                Merchant m=merchant(level,core);
                int sale=find(m,"tfc:rope",false),buyback=find(m,"tfc:rope",true),cloth=find(m,"tfc:wool_cloth",true);
                check(m.getOffers().get(sale).isOutOfStock()&&m.getOffers().get(buyback).isOutOfStock()&&m.getOffers().get(cloth).isOutOfStock(),"shared depleted stock survives restart");
                give(b,item("tfc:rope",4));give(b,item("tfc:wool_cloth",4));
                deal(m,b,buyback,false);deal(m,b,cloth,false);
                check(balance(aa)==64&&balance(bb)==64&&core.turnover()==initialDeals+9&&cash(b)==0,"restart cannot replenish or pay again");
                System.out.println("FRONTIER ECONOMY NPC "+core.activeNpcs().getFirst().uuid());
            }
            var supplier=core.activeNpcs().getFirst();
            check(core.nextTraderAt()==supplier.since()+48000 && core.nextGuestAt()==supplier.since()+24000
                    && core.manualTraderReadyAt()==supplier.since()+24000,"saved market schedule");
            var receipts=core.saveCustomOnly(level.registryAccess()).getList("TradeReceipts",10);
            check(receipts.size()==3,"three offer receipts");
            for(int i=0;i<receipts.size();i++)check(receipts.getCompound(i).getInt("Uses")==3,"uses watermark");
            String result="FRONTIER ECONOMY "+phase+" PASS trader="+supplier.uuid()+" turnover="+core.turnover()
                    +" uses=3/3/3 bank=64+64 next="+core.nextTraderAt()+"/"+core.nextGuestAt();
            System.out.println(result);src.sendSuccess(()->Component.literal(result),false);return 1;
        }catch(Throwable failure){failure.printStackTrace();String result="ASSERTFAIL FRONTIER ECONOMY "+phase+" FAIL: "+failure;System.out.println(result);src.sendFailure(Component.literal(result));return 0;}
    }
    private static Merchant merchant(ServerLevel l,FactoriaCoreBlockEntity c)throws Exception {
        check(c.activeNpcs().size()==1&&c.activeNpcs().getFirst().role().equals(VisitorRules.ROLE_TRADER_SUPPLIER),"one supplier");
        var h=EasyNpcBridge.find(c.activeNpcs().getFirst().uuid(),l).handle();check(h!=null,"real NPC");
        return (Merchant)Class.forName("de.markusbordihn.easynpc.entity.easynpc.EasyNPC").getMethod("getEasyNPCTradingData").invoke(h.raw());
    }
    private static int find(Merchant m,String id,boolean buys){for(int i=0;i<m.getOffers().size();i++){var o=m.getOffers().get(i);if(key(buys?o.getCostA():o.getResult()).equals(id))return i;}throw new IllegalStateException("missing "+id);}
    private static void deal(Merchant m,ServerPlayer p,int index,boolean accept){
        var offer=m.getOffers().get(index);int prior=offer.getUses();long initial=cash(p);
        m.setTradingPlayer(p); MerchantMenu menu=new MerchantMenu(17,p.getInventory(),m);
        menu.setSelectionHint(index);
        menu.getSlot(0).set(take(p,offer.getCostA()));menu.getSlot(1).set(take(p,offer.getCostB()));menu.slotsChanged(menu.getSlot(0).container);
        ItemStack result=menu.quickMoveStack(p,2);
        if(accept)check(ItemStack.matches(result,offer.getResult())&&!menu.getSlot(0).hasItem()&&!menu.getSlot(1).hasItem()&&offer.getUses()==prior+1,"actual deal "+index);
        else {check(result.isEmpty()&&offer.getUses()==prior,"actual rejected deal "+index);for(int i=0;i<2;i++){var stack=menu.getSlot(i).getItem().copy();menu.getSlot(i).set(ItemStack.EMPTY);give(p,stack);}check(cash(p)==initial,"denial retains money");}
        m.setTradingPlayer(null);
    }
    private static ItemStack take(ServerPlayer p,ItemStack wanted){if(wanted.isEmpty())return ItemStack.EMPTY;int n=wanted.getCount();for(int i=0;i<p.getInventory().getContainerSize()&&n>0;i++){var s=p.getInventory().getItem(i);if(ItemStack.isSameItemSameComponents(s,wanted)){int k=Math.min(n,s.getCount());s.shrink(k);n-=k;}}check(n==0,"actual inventory payment "+wanted);return wanted.copy();}
    private static void give(ServerPlayer p,ItemStack s){if(!s.isEmpty())check(p.getInventory().add(s.copy()),"inventory delivery "+s);}
    private static ItemStack item(String id,int n){return new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id)),n);}
    private static String key(ItemStack s){return BuiltInRegistries.ITEM.getKey(s.getItem()).toString();}
    private static long count(ServerPlayer p,String id){long v=0;for(int i=0;i<p.getInventory().getContainerSize();i++){var s=p.getInventory().getItem(i);if(key(s).equals(id))v+=s.getCount();}return v;}
    private static long cash(ServerPlayer p){long v=0;for(var e:VALUES.entrySet())v+=count(p,"numismatics:"+e.getKey())*e.getValue();return v;}
    private static long mass(ServerPlayer a,ServerPlayer b,Object aa,Object bb)throws Exception{return cash(a)+cash(b)+balance(aa)+balance(bb);}
    private static Object account(ServerPlayer p)throws Exception{Object manager=Class.forName(N+"Numismatics").getField("BANK").get(null);return manager.getClass().getMethod("getAccount",Player.class).invoke(manager,p);}
    private static int balance(Object account)throws Exception{return ((Number)account.getClass().getMethod("getBalance").invoke(account)).intValue();}
    private static AbstractContainerMenu bank(ServerPlayer p,Object account){return ((net.minecraft.world.MenuProvider)account).createMenu(18,p.getInventory(),p);}
    private static void depositAll(ServerPlayer p,Object account)throws Exception{
        var menu=bank(p,account);long before=cash(p)+balance(account);
        for(int i=0;i<menu.slots.size();i++){var s=menu.getSlot(i);if(s.container==p.getInventory()&&key(s.getItem()).startsWith("numismatics:"))menu.quickMoveStack(p,i);}
        check(cash(p)==0&&balance(account)==before,"actual bank deposit inventory conservation");
    }
    private static int denomIndex(String denomination)throws Exception{Class<?> c=Class.forName(N+"content.backend.Coin");Object[] coins=c.getEnumConstants();for(int i=0;i<coins.length;i++){if(((Enum<?>)coins[i]).name().equalsIgnoreCase(denomination)){check(c.getField("value").getInt(coins[i])==VALUES.get(denomination),"actual denomination");return i;}}throw new IllegalStateException(denomination);}
    private static void withdraw(ServerPlayer p,Object a,String denom)throws Exception{var menu=bank(p,a);menu.quickMoveStack(p,denomIndex(denom));}
    private static void withdrawExact(ServerPlayer p,Object a,String denom,int n)throws Exception{
        var menu=bank(p,a);int slot=denomIndex(denom);long before=cash(p)+balance(a);var carried=menu.getSlot(slot).tryRemove(n,n,p).orElseThrow();check(carried.getCount()==n,"actual bank output-slot exact amount");give(p,carried);
        check(cash(p)+balance(a)==before,"actual exact withdrawal conservation");
    }
    private static void inspectRecipes(ServerLevel level) {
        int visible=0,empty=0,uninspectable=0;List<String> coinOutputs=new ArrayList<>();
        for(var holder:level.getRecipeManager().getRecipes()){
            try {var out=holder.value().getResultItem(level.registryAccess());
                if(out.isEmpty())empty++;else {visible++;if(key(out).startsWith("numismatics:")&&VALUES.containsKey(key(out).substring("numismatics:".length())))coinOutputs.add(holder.id().toString());}
            }catch(RuntimeException failure){uninspectable++;}
        }
        System.out.println("FRONTIER ECONOMY effectiveRecipeResults visible="+visible+" empty="+empty+" uninspectable="+uninspectable+" coinOutputs="+coinOutputs);
        check(visible>0&&coinOutputs.isEmpty(),"no fixed currency result in effective RecipeManager; dynamic results not excluded");
    }
    private static void craftRope(ServerLevel level,ServerPlayer p){
        var jute=item("tfc:jute_fiber",1);take(p,item("tfc:jute_fiber",2));
        var input=CraftingInput.of(2,2,List.of(jute,ItemStack.EMPTY,ItemStack.EMPTY,jute));
        var recipe=level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,input,level).orElseThrow();
        check(recipe.id().toString().equals("tfc:crafting/rope"),"effective rope recipe "+recipe.id());
        ItemStack output=recipe.value().assemble(input,level.registryAccess());
        check(key(output).equals("tfc:rope")&&output.getCount()==2,"actual rope recipe result");give(p,output);
    }
    private static void check(boolean ok,String message){if(!ok)throw new IllegalStateException(message);}
}
