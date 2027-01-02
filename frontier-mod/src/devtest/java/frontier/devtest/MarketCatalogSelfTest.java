package frontier.devtest;
import frontier.MarketCatalog;
import frontier.VisitorRules;
public final class MarketCatalogSelfTest {
    public static void main(String[] args) {
        var c=MarketCatalog.bundled();
        long[] deals={0,49,50,199,200}; int[] count={6,6,7,7,8}; int[] tiers={0,0,1,1,2};
        for(int i=0;i<deals.length;i++) {
            var s=c.plan(VisitorRules.ROLE_TRADER_SUPPLIER,deals[i]); var b=c.plan(VisitorRules.ROLE_TRADER_BROKER,deals[i]);
            int tier=tiers[i]; check(s.tier()==tier&&b.tier()==tier&&s.lots().size()==count[i]&&b.lots().size()==count[i]);
            check(s.buybackBudget()==new int[]{40,60,80}[tier]&&b.buybackBudget()==new int[]{96,144,192}[tier]);
            check(s.lots().stream().mapToInt(l->l.buyback()?l.price()*l.uses().get(tier):0).sum()==s.buybackBudget());
            check(b.lots().stream().mapToInt(l->l.buyback()?l.price()*l.uses().get(tier):0).sum()==b.buybackBudget());
        }
        var old=c.plan(VisitorRules.ROLE_TRADER_SUPPLIER,49); var next=c.plan(VisitorRules.ROLE_TRADER_SUPPLIER,200);
        check(old.lots().size()==6&&next.lots().size()==8&&old.tier()==0&&next.tier()==2);
        try { c.plan(VisitorRules.ROLE_GUEST,0); throw new AssertionError("guest must not trade"); } catch(IllegalArgumentException expected) { }
        System.out.println("FRONTIER MARKET CATALOG SELFTEST PASS");
    }
    private static void check(boolean value){if(!value)throw new AssertionError("catalog contract");}
}
