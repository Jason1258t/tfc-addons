package ee.extras.pcb;

import ee.extras.pcb.PcbCircuitDevice.Kind;
import ee.extras.pcb.lang.ModuleContract;
import ee.extras.pcb.lang.Lexer;
import ee.extras.pcb.lang.Parser;
import ee.extras.pcb.lang.Compiler;
import ee.extras.pcb.lang.CompilerError;
import java.util.List;

/** Actual v9 topology normalization and scoped VM contract fixture, without a world. */
public final class PcbExternalLabelCheck {
    private static void check(boolean yes, String message) { if (!yes) throw new AssertionError(message); }
    private static PcbCpuBus physicalBus(int cpuType) {
        var tag = PcbTopology.create(3);
        int cpuAnchor=34, labelAnchor=40;
        int[] anchors={cpuAnchor,labelAnchor}, types={cpuType,55};
        String[] names={"cpu","snapshot"};
        var blocked=new java.util.HashSet<Integer>();
        int[] busPins=new int[2];
        for (int i=0;i<2;i++) {
            int anchor=anchors[i], def=PcbWiring.component(types[i],0,5,3,false);
            var module=PcbModules.ALL[types[i]];
            PcbTopology.set(tag,0,anchor,PcbTopology.COMPONENT);
            PcbTopology.setPart(tag,0,anchor,def);
            check(PcbModuleBusNames.get(tag,anchor).equals(names[i]+"1"),"default name immediately after placement");
            // Explicit rename, then same-type edit keeps the authoritative saved name/identity.
            PcbModuleBusNames.put(tag,anchor,names[i]);
            long id=PcbModuleIds.get(tag,anchor);
            PcbTopology.setPart(tag,0,anchor,def);
            check(id!=0 && PcbModuleIds.get(tag,anchor)==id && PcbModuleBusNames.get(tag,anchor).equals(names[i]),"same-type identity/name remains");
            for(int y=0;y<module.height();y++) for(int x=0;x<module.width();x++)
                check(blocked.add(anchor+16*y+x),"physical module overlap");
            for(int pin=0;pin<module.pins();pin++) {
                int p=PcbWiring.pinCell(anchor,def,pin);
                check(p>=0,"physical pin on board");
                if(pin==module.busPin()) busPins[i]=p;
                else { blocked.add(p); PcbTopology.set(tag,0,p,PcbTopology.TRACE); }
            }
        }
        var prev=new int[256]; java.util.Arrays.fill(prev,-2); prev[busPins[0]]=-1;
        var queue=new java.util.ArrayDeque<Integer>(); queue.add(busPins[0]);
        while(!queue.isEmpty() && prev[busPins[1]]==-2) {
            int p=queue.remove();
            for(int n:new int[]{p%16>0?p-1:-1,p%16<15?p+1:-1,p>=16?p-16:-1,p<240?p+16:-1})
                if(n>=0 && !blocked.contains(n) && prev[n]==-2) { prev[n]=p; queue.add(n); }
        }
        check(prev[busPins[1]]!=-2,"wire physical reader to CPU");
        for(int p=busPins[1];p!=-1;p=prev[p]) PcbTopology.set(tag,0,p,PcbTopology.BUS);
        PcbFootprint.rebuildPinCuts(tag);
        var compiled=PcbWiring.compileAll(tag);
        check(compiled.error()==null,"physical slot55 drawing compiles: "+compiled.error());
        var binding=compiled.bus().stream().filter(b->b.name().equals("snapshot")).findFirst().orElseThrow();
        var part=compiled.parts().get(binding.moduleIndex());
        check(part.kind()==Kind.L3_EXTERNAL_LABEL && part.moduleIndex()==labelAnchor,"physical slot55 binding identity");
        var bus=new PcbCpuBus(compiled.parts(),compiled.bus(),cpuAnchor);
        check(bus.resolve("snapshot","token",-1,false).kind()==Kind.L3_EXTERNAL_LABEL,"physical CPU sees module");
        return bus;
    }
    public static void main(String[] args) throws Exception {
        check(PcbTopology.VERSION==9 && PcbModules.ALL.length==56 && PcbModules.ALL[55].kind()==Kind.L3_EXTERNAL_LABEL,
            "append-only slot55");
        var golden = List.of("RESISTOR", "RELAY", "BUTTON", "SWITCH", "LAMP", "REDSTONE_IN", "REDSTONE_OUT", "CAPACITOR", "DIODE", "FUSE", "VOLTMETER", "AMMETER", "TRANSISTOR", "LED", "RHEOSTAT", "POTENTIOMETER", "MECHANICAL_TIMER", "CLOCK", "LED_PANEL", "LED_STRIP", "LATCHING_RELAY", "THREE_POSITION_SWITCH", "COMPARATOR", "D_FLIP_FLOP", "COUNTER", "REGISTER", "DECODER", "ONBOARD_TRANSFORMER", "STEP_UP_TRANSFORMER", "BRIDGE_RECTIFIER", "VOLTAGE_REGULATOR", "TEMPERATURE_SENSOR", "LIGHT_SENSOR", "ROTATION_SENSOR", "OPTOCOUPLER", "CONNECTOR_8", "ROTARY_KNOB", "BUZZER", "SEVEN_SEGMENT", "LOGIC_GATES", "CREATE_INTERFACE", "L3_CPU", "L3_RAM", "L3_KEYBOARD", "L3_DISPLAY", "L3_TIMER", "L3_EEPROM", "L3_BUTTON", "L3_KNOB", "L3_TEMPERATURE_SENSOR", "L3_LIGHT_SENSOR", "L3_ROTATION_SENSOR", "L3_CC_PORT", "L3_STRIP", "L3_NVRAM");
        check(java.util.Arrays.stream(PcbModules.ALL).limit(55).map(m -> m.kind().name()).toList().equals(golden),"old module catalog unchanged");
        // Every existing registered slot preserves its definition and module identity across normalization.
        for (int type=0; type<=55; type++) {
            var tag=PcbTopology.create(3);
            int anchor=34, definition=PcbWiring.component(type,0,0,0,false);
            PcbTopology.set(tag,0,anchor,PcbTopology.COMPONENT);
            PcbTopology.setPart(tag,0,anchor,definition);
            long id=PcbModuleIds.get(tag,anchor);
            var copy=PcbTopology.normalize(tag,3);
            check(copy.getIntArray(PcbWiring.KEY)[anchor]==definition,"preserve slot "+type);
            check(id!=0 && PcbModuleIds.get(copy,anchor)==id,"preserve identity "+type);
            check(PcbWiring.type(definition)==type && PcbWiring.KINDS[type]==PcbModules.ALL[type].kind(),"decode slot "+type);
        }
        int cpuType=java.util.Arrays.asList(PcbWiring.KINDS).indexOf(Kind.L3_CPU);
        var physical=physicalBus(cpuType);
        Compiler.compile(new Parser(new Lexer("x = snapshot.token\nhalt()\n").tokenize()).parse(),physical.contract());
        var cpu=new PcbCircuitDevice.Part(Kind.L3_CPU,0,1,1e9,2,0,1,false,34,cpuType);
        var label=new PcbCircuitDevice.Part(Kind.L3_EXTERNAL_LABEL,0,1,1e9,2,0,1,false,88,55);
        var bus=new PcbCpuBus(List.of(cpu,label), List.of(new PcbWiring.BusBinding(0,"cpu",0),new PcbWiring.BusBinding(1,"snapshot",1)),34);
        check(bus.contract().getModule("snapshot").registers.get("token").access==ModuleContract.Access.READ,"read-only register");
        check(bus.resolve("snapshot","token",-1,false).kind()==Kind.L3_EXTERNAL_LABEL,"actual scoped reader");
        try { bus.resolve("snapshot","token",-1,true); throw new AssertionError("accepted write"); } catch(IllegalArgumentException expected) {}
        try { bus.resolve("snapshot","value",-1,false); throw new AssertionError("accepted unregistered register"); } catch(IllegalArgumentException expected) {}
        try { bus.resolve("missing","token",-1,false); throw new AssertionError("accepted absent module"); } catch(IllegalArgumentException expected) {}
        Compiler.compile(new Parser(new Lexer("x = snapshot.token\nhalt()\n").tokenize()).parse(),bus.contract());
        try {
            Compiler.compile(new Parser(new Lexer("snapshot.token = 1\nhalt()\n").tokenize()).parse(),bus.contract());
            throw new AssertionError("compiler accepted write");
        } catch(CompilerError expected) {}
        System.out.println("PASS: topology v9 slot round trip, new read-only addressable label register");
    }
}
