package ee.extras.devtest;

import ee.extras.pcb.PcbCircuitDevice.Kind;
import ee.extras.pcb.PcbTopology;
import net.minecraft.nbt.CompoundTag;
import java.util.*;

/** Shared real compileAll drawing for offline and physical-clock live verification. */
public final class PcbCpuBindingFixture {
    public static final int CPU=34, FAST=40, SLOW=44, KNOB=130, STRIP=135, REMOTE=172, CLOCK=108;
    private static Class<?> internal(String s) {
        try { return Class.forName("ee.extras.pcb."+s); }
        catch(ClassNotFoundException e) { throw new IllegalStateException(e); }
    }
    private static final Class<?> WIRING=internal("PcbWiring"), MODULES=internal("PcbModules"), NAMES=internal("PcbModuleBusNames");
    private static Kind[] kinds() {
        try { var f=WIRING.getDeclaredField("KINDS"); f.setAccessible(true); return (Kind[])f.get(null); }
        catch(ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
    private static <T> T call(Class<?> c,Object receiver,String name,Object... args) { return PcbModulesTest.call(c,receiver,name,args); }
    private static void check(boolean ok,String message) { if(!ok) throw new AssertionError(message); }
    private static int[] neighbors(int p) {
        return new int[]{p%16>0?p-1:-1,p%16<15?p+1:-1,p>=16?p-16:-1,p<240?p+16:-1};
    }
    private record Spec(int anchor, Kind kind, String name, boolean local) {}
    public static CompoundTag topology(String fast, String remote, boolean physicalClock) {
        return topology(fast, remote, physicalClock, false);
    }

    public static final String EDITOR_PROGRAM = "if True:\n    x = 1\nelse:\n    x = 2\nhalt()";

    public static CompoundTag programBoard() {
        return topology("rapid", "fast", false, true);
    }

    private static CompoundTag topology(String fast, String remote, boolean physicalClock, boolean programChip) {
        List<Spec> specs = new ArrayList<>(List.of(new Spec(CPU,Kind.L3_CPU,"cpu",true),new Spec(FAST,Kind.L3_TIMER,fast,true),
          new Spec(SLOW,Kind.L3_TIMER,"slow",true),new Spec(KNOB,Kind.L3_KNOB,"create",true),
          new Spec(STRIP,programChip ? Kind.L3_EEPROM : Kind.L3_STRIP,programChip ? "rom" : "strip",true),new Spec(REMOTE,Kind.L3_TIMER,remote,false)));
        if (physicalClock) specs.add(new Spec(CLOCK,Kind.CLOCK,"",false));
        CompoundTag tag=PcbTopology.create(3);
        Set<Integer> blocked=new HashSet<>(); Map<Spec,Integer> pins=new LinkedHashMap<>();
        for(Spec s:specs) {
            int type=Arrays.asList(kinds()).indexOf(s.kind());
            int def=call(WIRING,null,"component",type,0,5,3,false);
            Object m=call(MODULES,null,"get",def);
            int width=call(m.getClass(),m,"width"), height=call(m.getClass(),m,"height"), bus=call(m.getClass(),m,"busPin"), count=call(m.getClass(),m,"pins");
            for(int y=0;y<height;y++) for(int x=0;x<width;x++)
                check(blocked.add(s.anchor()+16*y+x),"fixture body overlap");
            PcbTopology.set(tag,0,s.anchor(),PcbTopology.COMPONENT);
            call(PcbTopology.class,null,"setPart",tag,0,s.anchor(),def);
            if (bus>=0) call(NAMES,null,"put",tag,s.anchor(),s.name());
            for(int i=0;i<count;i++) {
                int pin=call(WIRING,null,"pinCell",s.anchor(),def,i); check(pin>=0,"fixture edge");
                if(i==bus) pins.put(s,pin);
                else { blocked.add(pin); PcbTopology.set(tag,0,pin,PcbTopology.TRACE); }
            }
        }
        int isolated=pins.get(specs.get(5)); blocked.add(isolated);
        for(int p:neighbors(isolated)) if(p>=0) blocked.add(p);
        PcbTopology.set(tag,0,isolated,PcbTopology.BUS);
        int start=pins.get(specs.getFirst());
        for(Spec s:specs) if(s.local()) {
            int end=pins.get(s);
            int[] prev=new int[256]; Arrays.fill(prev,-2); prev[start]=-1;
            var queue=new ArrayDeque<Integer>(); queue.add(start);
            while(!queue.isEmpty()&&prev[end]==-2) {
                int p=queue.remove();
                for(int n:neighbors(p)) if(n>=0 && !blocked.contains(n) && prev[n]==-2) {
                    prev[n]=p; queue.add(n);
                }
            }
            check(prev[end]!=-2,"fixture bus path to "+s.name());
            for(int p=end;p!=-1;p=prev[p]) PcbTopology.set(tag,0,p,PcbTopology.BUS);
        }
        if (physicalClock) {
            // Expose actual edge contacts. The old fixture connected internal nodes; ensureNodesExist
            // removed them because a positioned board had zero external terminals.
            for (int p : new int[]{107,92,94}) {
                PcbTopology.set(tag,0,p,PcbTopology.VIA);
                PcbTopology.set(tag,1,p,PcbTopology.VIA);
            }
            for (int p : new int[]{91,93}) PcbTopology.set(tag,1,p,PcbTopology.TRACE);
            PcbTopology.set(tag,0,95,PcbTopology.TERMINAL);
            for (int p : new int[]{140,142}) {
                PcbTopology.set(tag,0,p,PcbTopology.VIA);
                PcbTopology.set(tag,2,p,PcbTopology.VIA);
            }
            PcbTopology.set(tag,2,141,PcbTopology.TRACE);
            PcbTopology.set(tag,0,143,PcbTopology.TERMINAL);
        }
        call(internal("PcbFootprint"),null,"rebuildPinCuts",tag);
        Object result=call(WIRING,null,"compileAll",tag);
        String error=call(result.getClass(),result,"error");
        check(error==null,"fixture compile: "+error);
        return tag;
    }

}
