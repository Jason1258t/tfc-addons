package frontier;
import org.jetbrains.annotations.Nullable;

/** Exact change from real Numismatics coins, largest denomination first; never overpays and never mints. */
public final class PayrollPlan {
    /** sun, crown, cog, sprocket, bevel, spur — values of Numismatics 1.1.0 {@code Coin}. */
    public static final long[] VALUES={4096L,512L,64L,16L,8L,1L};
    public static final String[] ITEMS={"numismatics:sun","numismatics:crown","numismatics:cog","numismatics:sprocket","numismatics:bevel","numismatics:spur"};
    private static final int NODE_BUDGET=4096;
    private PayrollPlan(){}
    public static int denomination(String item){for(int i=0;i<ITEMS.length;i++)if(ITEMS[i].equals(item))return i;return -1;}
    /** Coins to take from each denomination, or null when this exact value is not achievable from the offered coins. */
    public static int @Nullable [] plan(long due,long[] available){
        if(due<=0||available.length!=VALUES.length)throw new IllegalArgumentException("payroll plan input");
        int[] take=new int[VALUES.length];int[] budget={NODE_BUDGET};
        return solve(0,due,available,take,budget)?take:null;
    }
    public static long value(int[] take){if(take.length!=VALUES.length)throw new IllegalArgumentException("payroll plan output");long value=0;for(int i=0;i<take.length;i++){if(take[i]<0)throw new IllegalArgumentException("payroll plan output");value+=take[i]*VALUES[i];}return value;}
    private static boolean solve(int index,long due,long[] available,int[] take,int[] budget){
        if(due==0)return true;if(index==VALUES.length||--budget[0]<0)return false;
        long coin=VALUES[index];int most=(int)Math.min(available[index],due/coin);
        for(int count=most;count>=0;count--){take[index]=count;if(solve(index+1,due-count*coin,available,take,budget))return true;}
        take[index]=0;return false;
    }
}
