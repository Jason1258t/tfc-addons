package frontier;

import frontier.KitchenStockTarget.Stock;
import frontier.KitchenTrade.Quote;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;

import static frontier.KitchenStockTarget.rank;

/** Pure F2 offer sizing and ordering. The server scene inspects real TFC vessels and their dates. */
public final class StockChecks {
    private static final String A="tfc:food/carrot",B="tfc:food/cabbage";
    private static final BlockPos TILL=new BlockPos(25,70,12);
    private static int checked,scenarios;
    private static void test(boolean ok,String message) {
        if (!ok) throw new AssertionError(message+" at "+checked);
        checked++;
    }
    private static void refuse(Runnable call) {
        try {call.run();}
        catch (IllegalArgumentException expected) {checked++;return;}
        throw new AssertionError("invalid input accepted");
    }
    private static Quote lot(String item,int count,int date,int blocks,int id) {
        return new Quote(new UUID(1,id),TILL.east(blocks),new UUID(2,id),item,date,count,3);
    }
    private static void examples() {
        var carrots=lot(A,6,40,1,1);
        var heads=lot(B,4,50,5,2);
        var both=List.of(carrots,heads);
        var stock=new Stock(6,0,1);
        var orders=rank(TILL,stock,3,6,both);
        test(stock.batches()==0 && stock.missing(A,3)==0 && stock.missing(B,3)==3,"stock");
        test(orders.size()==1 && orders.getFirst().equals(lot(B,2,50,5,2)),"F6 two heads");
        test(rank(TILL,stock,3,2,both).isEmpty(),"not enough for any");
        test(rank(TILL,new Stock(6,3,27),3,999,both).isEmpty(),"full");
        test(rank(TILL,new Stock(1,0,1),3,999,both).isEmpty(),"one space for two crops");
        test(rank(TILL,new Stock(0,0,2),1,8,both).isEmpty(),"short by one coin");
        test(rank(TILL,new Stock(0,0,2),2,9,List.of(carrots)).equals(List.of(lot(A,2,40,1,1))),"hold cabbage budget");
        test(rank(TILL,new Stock(0,0,2),2,9,List.of(heads)).equals(List.of(lot(B,1,50,5,2))),"hold carrot budget");
        test(rank(TILL,new Stock(0,1,1),2,99,List.of(lot(A,1,50,1,3))).isEmpty(),"partial would fill last slot");
        var small=lot(A,1,70,1,3);
        test(rank(TILL,new Stock(0,1,2),2,99,List.of(small,carrots,heads)).getFirst().farmer().equals(carrots.farmer()),
                "whole immediate need before partial or later");
        test(rank(TILL,new Stock(0,1,2),2,99,List.of(small,heads)).getFirst().equals(small),
                "immediate partial before later");
        var closer=lot(B,1,55,2,5);
        var further=lot(B,1,55,3,6);
        var earlier=lot(B,1,54,1,1);
        var tie=lot(B,1,55,2,4);
        var choices=List.of(earlier,closer,further,tie);
        var expected=List.of(tie,closer,further,earlier);
        test(rank(TILL,stock,3,6,choices).equals(expected),"fresh, near, stable");
        test(rank(TILL,stock,3,6,choices.reversed()).equals(expected),"traversal order");
        test(rank(TILL,new Stock(0,0,2),16,999,both).contains(lot(B,3,50,5,2)),"space for matching carrots");
        test(rank(TILL,stock,0,999,both).isEmpty(),"disabled");
        refuse(()->new Stock(-1,0,0));
        refuse(()->stock.missing("tfc:food/barley",1));
        refuse(()->stock.missing(A,17));
        refuse(()->stock.affordable(-1,1));
        refuse(()->new Quote(carrots.farmer(),carrots.work(),carrots.lot(),A,80,2,4));
    }

    private static void run(int a,int b,int spaces,int target,int cash) {
        scenarios++;
        var stock=new Stock(a,b,spaces);
        int expected=stock.batches();
        // Search all complete, physically storable batch counts with independently computed requirements.
        for (int n=expected+1;n<=target;n++) {
            int needA=Math.max(0,2*n-a),needB=Math.max(0,n-b);
            if ((needA+5)/6+(needB+5)/6<=spaces && 3L*(needA+needB)<=cash) expected=n;
        }
        int spent=0,trips=0;
        var offers=List.of(lot(A,6,100,2,1),lot(B,6,90,3,2));
        while (true) {
            var sorted=rank(TILL,stock,target,cash-spent,offers);
            if (sorted.isEmpty()) break;
            for (var q:sorted) {
                test(q.count()>0 && q.count()<=6 && q.count()<=stock.missing(q.item(),target),"overbuy");
                test(q.unitSpur()==3 && q.total()<=cash-spent && trips<spaces,"overbudget");
            }
            // Only the first alternative is executed. A new fully stocked seller is available next trip.
            var q=sorted.getFirst();
            stock=new Stock(stock.carrots()+(A.equals(q.item())?q.count():0),
                    stock.cabbages()+(B.equals(q.item())?q.count():0),stock.spaces()-1);
            spent+=Math.toIntExact(q.total());
            trips++;
        }
        test(stock.batches()==expected && trips<=spaces,"complete batches");
        test(spent==3*(Math.max(0,2*expected-a)+Math.max(0,expected-b)) && spent<=cash,"exact shortage");
    }

    public static void main(String[] args) {
        examples();
        for (int a:new int[]{0,1,2,3,6,7,17,31,32,64})
            for (int b:new int[]{0,1,2,3,5,8,15,16,32})
                for (int slots:new int[]{0,1,2,3,5,9,27})
                    for (int n:new int[]{0,1,2,3,5,9,16})
                        for (int cash:new int[]{0,2,3,5,6,8,9,12,17,18,53,99,144,999}) run(a,b,slots,n,cash);
        System.out.println("PASS stock target checks="+checked+" scenarios="+scenarios+" crops=2 maxBatches=16 maxSpur=999");
    }
}
