package frontier.client;

import java.util.List;

/** TFCSupplyCartModel in model pixels relative to the axle. Deck top is two pixels over the axle. */
record MilkRackLayout(double x,double z) {
    static final double AXLE=4.5/Math.tan(Math.PI/8)/16;
    static final float SCALE=.8f;
    private static final List<List<MilkRackLayout>> SEATS=List.of(
            List.of(),
            List.of(new MilkRackLayout(0,0)),
            List.of(new MilkRackLayout(0,-6),new MilkRackLayout(0,6)),
            List.of(new MilkRackLayout(0,-6),new MilkRackLayout(-5.3,5),new MilkRackLayout(5.3,5)));

    static List<MilkRackLayout> forCount(int count) {return SEATS.get(count);}
}
