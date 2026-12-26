package ee.extras.pcb;

import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import ee.extras.pcb.PcbCircuitDevice.Kind;
import ee.extras.pcb.lang.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import java.util.*;

public final class PcbCpuBindingCheck {
    private static final int CPU=34, FAST=40, SLOW=44, KNOB=130, STRIP=135, REMOTE=172;
    private static void check(boolean ok,String message) { if(!ok) throw new AssertionError(message); }
    private static int[] neighbors(int p) {
        return new int[]{p%16>0?p-1:-1,p%16<15?p+1:-1,p>=16?p-16:-1,p<240?p+16:-1};
    }
    private record Spec(int anchor, Kind kind, String name, boolean local) {}
    private static PcbWiring.Compiled compile(String fast, String remote) {
        List<Spec> specs = List.of(new Spec(CPU,Kind.L3_CPU,"cpu",true),new Spec(FAST,Kind.L3_TIMER,fast,true),
          new Spec(SLOW,Kind.L3_TIMER,"slow",true),new Spec(KNOB,Kind.L3_KNOB,"create",true),
          new Spec(STRIP,Kind.L3_STRIP,"strip",true),new Spec(REMOTE,Kind.L3_TIMER,remote,false));
        CompoundTag tag=PcbTopology.create(3);
        Set<Integer> blocked=new HashSet<>(); Map<Spec,Integer> pins=new LinkedHashMap<>();
        for(Spec s:specs) {
            int type=Arrays.asList(PcbWiring.KINDS).indexOf(s.kind());
            int def=PcbWiring.component(type,0,5,3,false);
            var m=PcbModules.get(def);
            for(int y=0;y<m.height();y++) for(int x=0;x<m.width();x++)
                check(blocked.add(s.anchor()+16*y+x),"fixture body overlap");
            PcbTopology.set(tag,0,s.anchor(),PcbTopology.COMPONENT);
            PcbTopology.setPart(tag,0,s.anchor(),def);
            PcbModuleBusNames.put(tag,s.anchor(),s.name());
            for(int i=0;i<m.pins();i++) {
                int pin=PcbWiring.pinCell(s.anchor(),def,i); check(pin>=0,"fixture edge");
                if(i==m.busPin()) pins.put(s,pin);
                else { blocked.add(pin); PcbTopology.set(tag,0,pin,PcbTopology.TRACE); }
            }
        }
        int isolated=pins.get(specs.getLast()); blocked.add(isolated);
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
        PcbFootprint.rebuildPinCuts(tag);
        var result=PcbWiring.compileAll(tag);
        check(result.error()==null,"fixture compile: "+result.error());
        return result;
    }
    private static PcbCircuitDevice board(PcbWiring.Compiled compiled) throws Exception {
        var ctor=DevicesSavedData.class.getDeclaredConstructor(ServerLevel.class); ctor.setAccessible(true);
        var dev=new PcbCircuitDevice(null,BlockPos.ZERO,ctor.newInstance((Object)null),null);
        CompoundTag tag=new CompoundTag(); tag.putInt("CircuitVersion",PcbTopology.VERSION); tag.putInt("Terminals",4);
        var list=new ListTag(); int[] positions=new int[64];
        for(var part:compiled.parts()) {
            CompoundTag t=new CompoundTag(); t.putString("Kind",part.kind().name()); t.putInt("A",part.a()); t.putInt("B",part.b());
            t.putDouble("Ohms",part.ohms()); t.putInt("CoilA",part.coilA()); t.putInt("CoilB",part.coilB());
            t.putDouble("Threshold",part.threshold()); t.putBoolean("NormallyClosed",part.normallyClosed());
            t.putInt("ModuleIndex",part.moduleIndex()); t.putInt("ModuleType",part.moduleType()); t.putInt("Alternate",part.alternate()); t.putIntArray("Pins",part.pins());
            if(part.kind()==Kind.L3_KNOB) positions[list.size()]=37;
            list.add(t);
        }
        tag.put("Circuit",list); tag.putIntArray("Positions",positions); dev.read(tag);
        // Same live compileAll binding list that board placement supplies; cold restoration is not under test.
        var f=PcbCircuitDevice.class.getDeclaredField("busBindings"); f.setAccessible(true); f.set(dev,compiled.bus());
        return dev;
    }
    private static void run(PcbCircuitDevice dev,PcbCpuDevice cpu,String code) throws Exception {
        cpu.setProgram(dev.compileSource(code)); cpu.start(); cpu.tick(100);
    }
    private static void rejects(PcbCircuitDevice dev,String code) throws Exception {
        try { dev.compileSource(code); throw new AssertionError("accepted RO: "+code); }
        catch(CompilerError expected) {}
    }
    public static void main(String[] args) throws Exception {
        var bare=new PcbCircuitDevice(null,BlockPos.ZERO,null,null);
        var cpu=new PcbCpuDevice(85,BlockPos.ZERO,null,bare);
        run(bare,cpu,"pin(\"P0\", 42)\nhalt()\n");
        check(cpu.pinOutput(0)==42&&cpu.halted()&&!cpu.errored(),"loaded VM program executes");
        var compiled=compile("fast","remote");
        var dev=board(compiled); cpu=new PcbCpuDevice(CPU,BlockPos.ZERO,null,dev);
        var contract=dev.cpuBus(CPU);
        check(contract.has("fast")&&contract.has("slow")&&contract.has("create")&&contract.has("strip")&&!contract.has("remote"),"compiled binding scope");
        run(dev,cpu,"fast.period = 37\nslow.period = 91\nstrip[0] = 317\nstrip[4] = 611\nram[2] = 42\npin(\"P0\", fast.period + slow.period)\npin(\"P1\", create.value)\npin(\"P2\", strip[4])\npin(\"P3\", ram[2])\nhalt()\n");
        check(cpu.halted()&&!cpu.errored(),"named bus VM program");
        check(cpu.pinOutput(0)==128&&cpu.pinOutput(1)==370&&cpu.pinOutput(2)==611&&cpu.pinOutput(3)==42,"real pin values: "+cpu.pinOutput(0)+","+cpu.pinOutput(1)+","+cpu.pinOutput(2)+","+cpu.pinOutput(3));
        CompoundTag actual=new CompoundTag(); dev.write(actual);
        int[] periods=actual.getIntArray("L3TimerPeriod"), left=actual.getIntArray("L3TimerLeft");
        check(periods[FAST]==37&&periods[SLOW]==91&&left[FAST]==37&&left[SLOW]==91&&periods[REMOTE]!=37&&periods[REMOTE]!=91,"two address-specific timer writes");
        check(dev.readCpuBusReg(CPU,"strip",null,0)==317&&dev.readCpuBusReg(CPU,"strip",null,4)==611,"two strip sections");
        rejects(dev,"create.value = 12\nhalt()\n"); rejects(dev,"fast.left = 12\nhalt()\n");
        run(dev,cpu,"strip[5] = 999\nhalt()\n"); check(cpu.errored(),"invalid strip index fails");
        check(dev.readCpuBusReg(CPU,"strip",null,4)==611,"invalid index no effect");
        run(dev,cpu,"fast.period = 0\nhalt()\n"); check(cpu.errored()&&dev.readCpuBusReg(CPU,"fast","period",-1)==37,"invalid timer no effect");
        run(dev,cpu,"remote.period = 55\nhalt()\n"); check(cpu.errored(),"other network inaccessible");
        var renamed=board(compile("rapid","fast")); var renamedCpu=new PcbCpuDevice(CPU,BlockPos.ZERO,null,renamed);
        check(renamed.cpuBus(CPU).has("rapid")&&!renamed.cpuBus(CPU).has("fast"),"renamed local, old name remote");
        run(renamed,renamedCpu,"rapid.period = 81\npin(\"P0\", rapid.period)\nhalt()\n"); check(!renamedCpu.errored()&&renamedCpu.pinOutput(0)==81,"renamed binding executes");
        System.out.println("CPU VM, named compileAll network, kind, access, two timers, rename, bounds, legacy RAM: PASS");
    }
}
