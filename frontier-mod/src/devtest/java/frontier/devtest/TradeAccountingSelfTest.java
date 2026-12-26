package frontier.devtest;
import frontier.TradeAccounting;
import frontier.MarketRules;
import java.util.UUID;
import java.util.List;
import java.util.Map;
public final class TradeAccountingSelfTest {
    public static void main(String[] args) {
        UUID a=UUID.randomUUID(), b=UUID.randomUUID(), npc=UUID.randomUUID(), owner=UUID.randomUUID(), player=UUID.randomUUID();
        var marker=new TradeAccounting.ActionView(a,"CUSTOM","frontier:market_trade",false);
        var bad=new TradeAccounting.ActionView(b,"CUSTOM","frontier:market_trade",true);
        var cfg=new TradeAccounting.ConfigView(List.of(),Map.of(0,List.of(marker)));
        check(TradeAccounting.verifyConfig(cfg,"easy_npc:trading_offer/0",a).accepted());
        check(!TradeAccounting.verifyConfig(cfg,null,a).accepted());
        check(!TradeAccounting.verifyConfig(cfg,"easy_npc:trading_offer/00",a).accepted());
        check(!TradeAccounting.verifyConfig(cfg,"easy_npc:trading_offer/0",b).accepted());
        check(!TradeAccounting.verifyConfig(new TradeAccounting.ConfigView(List.of(marker),Map.of(0,List.of(marker))),"easy_npc:trading_offer/0",a).accepted());
        check(!TradeAccounting.verifyConfig(new TradeAccounting.ConfigView(List.of(),Map.of(0,List.of(marker,bad))),"easy_npc:trading_offer/0",a).accepted());
        check(!TradeAccounting.verifyConfig(new TradeAccounting.ConfigView(List.of(),Map.of(0,List.of(bad))),"easy_npc:trading_offer/0",b).accepted());
        check(TradeAccounting.acceptsUse(null,a,1));
        check(!TradeAccounting.acceptsUse(null,a,2));
        var receipt=new TradeAccounting.OfferReceipt(a,1);
        check(TradeAccounting.acceptsUse(receipt,a,2));
        check(!TradeAccounting.acceptsUse(receipt,a,1));
        check(!TradeAccounting.acceptsUse(receipt,a,3));
        check(!TradeAccounting.acceptsUse(receipt,b,2));
        check(MarketRules.tradeLevel(49)==1 && MarketRules.tradeLevel(50)==2 && MarketRules.tradeLevel(199)==2 && MarketRules.tradeLevel(200)==3);
        check(MarketRules.nextCompletedDeals(Long.MAX_VALUE)==Long.MAX_VALUE);
        var claim=new TradeAccounting.StallClaimFacts(10,owner,npc,11,"minecraft:overworld");
        var visit=new TradeAccounting.ActiveVisitFacts(npc,"trader_supplier",1,100,11);
        var core=new TradeAccounting.CoreFacts(owner,"minecraft:overworld",10,true,true,true,List.of(visit));
        var recovery=new TradeAccounting.RecoveryFacts(npc,owner,"minecraft:overworld",10,11,false);
        check(TradeAccounting.validateTrader(new TradeAccounting.TraderFacts(player,true,"minecraft:overworld",npc,"identity","minecraft:overworld",true,"identity",claim,core,recovery,true,10))==TradeAccounting.RejectReason.OK);
        check(TradeAccounting.validateTrader(new TradeAccounting.TraderFacts(player,true,"minecraft:overworld",npc,"wrong","minecraft:overworld",true,"identity",claim,core,recovery,true,10))==TradeAccounting.RejectReason.NPC_IDENTITY);
        check(TradeAccounting.validateTrader(new TradeAccounting.TraderFacts(player,true,"minecraft:overworld",npc,"identity","minecraft:overworld",true,"identity",claim,core,recovery,true,100))==TradeAccounting.RejectReason.VISIT_EXPIRED);
        System.out.println("FRONTIER TRADE ACCOUNTING SELFTEST PASS");
    }
    private static void check(boolean value) { if (!value) throw new AssertionError("Trade accounting contract violated"); }
}
