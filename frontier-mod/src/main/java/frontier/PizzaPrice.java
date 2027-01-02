package frontier;

/** Trial quote in whole spur. Allocations are for balancing, never additional debits.
 * Twelve sales use three mixings, four sauce batches and three slices of aged cheese. */
final class PizzaPrice {
    static final int CYCLE=12;
    static final int WAGE=64, SALES_PER_SHIFT=2;
    static final int BASE_BATCH=12, SAUCE_BATCH=9, SLICE=24, FUEL_AND_WEAR=3;
    static final int UNIT=8; // bevel

    private PizzaPrice() {}

    static int cost(int sales,int shifts) {
        if (sales<1 || shifts<1) throw new IllegalArgumentException("Нужны продажи и смены");
        return Math.toIntExact((long)shifts*WAGE + Math.ceilDiv(sales,4)*(long)(BASE_BATCH+SLICE)
                + Math.ceilDiv(sales,3)*(long)SAUCE_BATCH + sales*(long)FUEL_AND_WEAR);
    }

    static int quote() {
        int cycle=cost(CYCLE,CYCLE/SALES_PER_SHIFT);
        return Math.ceilDiv(cycle,CYCLE*UNIT)*UNIT;
    }
}
