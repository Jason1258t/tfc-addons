package frontier;

import static frontier.KitchenPrep.*;

public final class PrepChecks {
    private static int checks;
    private static void test(boolean ok) {
        if (!ok) throw new AssertionError("case "+checks);
        checks++;
    }

    public static void main(String[] args) {
        for (int current=0;current<=1000;current++) {
            int need=dose(current);
            test(need>=0 && need<=100 && current+need>=100);
            test(need==0 || current+need==100);
            int after=current+need-100;
            for (var type:Part.values()) {
                int count=type==Part.BASE?4:3;
                for (int observed=0;observed<=5;observed++)
                    test(output(type,observed,current+need,after)==(observed==count));
                test(!output(type,count,current+need,after+1));
                test(!output(type,count,current+need,after-1));
            }
        }
        for (int invalid:new int[]{Integer.MIN_VALUE,-1,1001,Integer.MAX_VALUE}) {
            try { dose(invalid); throw new AssertionError("amount "+invalid); }
            catch (IllegalArgumentException expected) { checks++; }
        }
        test(!output(Part.BASE,4,99,-1));
        test(!output(Part.SAUCE,3,1001,901));
        System.out.println("Preparation checks "+checks);
    }
}
