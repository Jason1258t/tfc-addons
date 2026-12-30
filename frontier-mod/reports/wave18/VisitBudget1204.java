import frontier.VisitorRules;
import frontier.MarketRules;

/** A schedule witness using the release rules. No NPC or money is created. */
class VisitBudget1204 {
    public static void main(String[] args) {
        // Position (3202,200,3207) and owner (1198,1) of the d5bb fixture.
        long seed=(3202L<<38 ^ 3207L<<12 ^ 200L) ^ 1198L ^ 1L;
        var trader=VisitorRules.Role.TRADER;
        int level=MarketRules.tradeLevel(50);
        if(level!=2 || VisitorRules.canSpawn(1,1,0,trader)
                || !VisitorRules.canSpawn(level,1,0,trader) || VisitorRules.canSpawn(level,2,0,trader))
            throw new AssertionError("role limits");
        long due=VisitorRules.nextSlot(0,0,VisitorRules.interval(trader,seed,0));
        for(int i=0;i<256;i++) {
            long tick=due+(20-due%20)%20;
            long day=tick/VisitorRules.DAY_TICKS;
            String role=VisitorRules.traderRole(seed,due/VisitorRules.DAY_TICKS);
            // Automatic visit first, then a manual request. Assume one player, available sites,
            // no visitors, no prior cooldown, valid market, and the same dayTime as gameTime.
            if(!VisitorRules.isNight(tick) && !VisitorRules.isNight(tick+1)
                    && VisitorRules.manualReady(tick+1,0)
                    && VisitorRules.ROLE_TRADER_BROKER.equals(role)
                    && VisitorRules.traderRole(seed,(tick+1)/VisitorRules.DAY_TICKS).equals(role)) {
                long next=VisitorRules.leaveAt(tick+1,VisitorRules.MANUAL_COOLDOWN_TICKS);
                if(VisitorRules.manualReady(next-1,next) || !VisitorRules.manualReady(next,next))
                    throw new AssertionError("cooldown");
                System.out.println("conditional role="+role+" L"+level+" seed="+seed+" due="+due+
                        " auto="+tick+" manual="+(tick+1)+" day="+day+" nextManual="+next);
                return;
            }
            due=VisitorRules.nextSlot(tick,due,VisitorRules.interval(trader,seed,due/VisitorRules.DAY_TICKS+1));
        }
        throw new AssertionError("no schedule witness");
    }
}
