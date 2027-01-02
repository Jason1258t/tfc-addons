package frontier.devtest;

import frontier.EasyNpcBridge;
import frontier.VisitorLifecycle;
import frontier.VisitorRules;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.level.storage.ServerLevelData;

import static frontier.devtest.SupplyTest.*;

/** The only fixture goods on this route are the broker's inputs. The supplier receives earned coins. */
final class HomeGlassTrade {
    private static final String BIG="numismatics:sprocket", SMALL="numismatics:bevel", RAW="tfc:poured_glass";

    private static ItemStack withdraw(String name,int count) {
        var inv=owner.getInventory();
        for (int i=0;i<inv.getContainerSize();i++) {
            var stack=inv.getItem(i);
            if (stack.is(item(name).getItem()) && stack.getCount()>=count) return inv.removeItem(i,count);
        }
        throw new AssertionError("not received "+name);
    }

    static ItemStack buy(BlockPos till) throws Exception {
        var core=context().core();
        var inv=owner.getInventory();
        require(core.turnover()==7 && inv.countItem(item(BIG).getItem())==2
                && inv.countItem(item(SMALL).getItem())==1 && inv.countItem(item(SPUR).getItem())==48,"earnings 88");
        long seed=CORE.asLong()^OWNER.getMostSignificantBits()^OWNER.getLeastSignificantBits();
        long time=level.getGameTime()+2L*VisitorRules.DAY_TICKS;
        for (int n=0;n<64 && !VisitorRules.ROLE_TRADER_SUPPLIER.equals(
                VisitorRules.traderRole(seed,time/VisitorRules.DAY_TICKS));n++) time+=VisitorRules.DAY_TICKS;
        ((ServerLevelData)level.getLevelData()).setGameTime(time);
        core.setSchedule(time+48000,time+48000);
        VisitorLifecycle.tick(level,core);
        require(core.activeNpcs().isEmpty(),"broker retirement");
        require(VisitorLifecycle.manualTrader(owner,level,core)==VisitorLifecycle.ManualResult.SPAWNED,"supplier arrival");
        var npc=core.activeNpcs().getFirst();
        require(VisitorRules.ROLE_TRADER_SUPPLIER.equals(npc.role()),"supplier role");
        var handle=EasyNpcBridge.find(npc.uuid(),level).handle();
        var merchant=(Merchant)Class.forName("de.markusbordihn.easynpc.entity.easynpc.EasyNPC")
                .getMethod("getEasyNPCTradingData").invoke(handle.raw());
        near(npc.stallPos());
        var menu=new MerchantMenu(18,inv,merchant);
        var offer=merchant.getOffers().get(2);
        require(ItemStack.matches(offer.getResult(),item(RAW).copyWithCount(4)) && offer.getUses()==0,"supplier lot");
        merchant.setTradingPlayer(owner);
        try {
            menu.setSelectionHint(2);
            menu.getSlot(0).set(withdraw(BIG,1));
            menu.getSlot(1).set(withdraw(SMALL,1));
            menu.slotsChanged(menu.getSlot(0).container);
            var paid=menu.quickMoveStack(owner,2);
            require(ItemStack.matches(paid,offer.getResult()) && !menu.getSlot(0).hasItem()
                    && !menu.getSlot(1).hasItem() && offer.getUses()==1 && core.turnover()==8,"supplier payment");
        } finally {merchant.setTradingPlayer(null);}
        var raw=withdraw(RAW,4);
        near(CORE);
        require(chest(till).isEmpty(),"initial treasury");
        chest(till).setItem(0,withdraw(BIG,1));
        chest(till).setItem(1,withdraw(SPUR,48));
        require(inv.isEmpty() && frontier.SettlementService.balance(context())==64,"balance after 24");
        return raw;
    }
}
