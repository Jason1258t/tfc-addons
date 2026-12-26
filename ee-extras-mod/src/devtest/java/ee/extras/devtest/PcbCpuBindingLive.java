package ee.extras.devtest;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.mojang.brigadier.CommandDispatcher;
import ee.extras.pcb.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import java.util.Map;
import static ee.extras.devtest.PcbCpuBindingFixture.*;

/** Real board placement, EEPROM write, EE clock and natural server ticks. No injected binding or CPU.tick(). */
final class PcbCpuBindingLive {
    private static final BlockPos BOARD=new BlockPos(24,-60,24), SUPPLY=BOARD.east(4);
    private static final String PROGRAM="rapid.period = 37\nslow.period = 91\nstrip[0] = 317\nstrip[4] = 611\npin(\"P0\", rapid.period + slow.period)\nwait(80)\npin(\"P1\", create.value)\npin(\"P2\", strip[4])\nhalt()\n";
    private static void check(boolean ok,String msg) { if(!ok) throw new IllegalStateException("CPU binding: "+msg); }
    private static PcbCircuitDevice device(ServerLevel level) { return DevicesSavedData.load(level).getDevice(BOARD,PcbCircuitDevice.class); }
    private static PcbCpuDevice cpu(PcbCircuitDevice dev) {
        try {
            var f=PcbCircuitDevice.class.getDeclaredField("cpus"); f.setAccessible(true);
            return (PcbCpuDevice)((Map<?,?>)f.get(dev)).get(CPU);
        } catch(ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
    private static int waitTicks(PcbCpuDevice c) {
        try {
            var f=PcbCpuDevice.class.getDeclaredField("state"); f.setAccessible(true);
            return ((ee.extras.pcb.vm.VmState)f.get(c)).waitTicks;
        } catch(ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
    private static int pin(PcbCpuDevice c,int i) { return PcbModulesTest.call(PcbCpuDevice.class,c,"pinOutput",i); }
    private static boolean write(PcbCircuitDevice d,String source) { return PcbModulesTest.call(PcbCircuitDevice.class,d,"writeEepromProgram",source); }
    private static void log(CommandSourceStack s,String msg) { s.sendSuccess(() -> Component.literal(msg),false); }
    static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("pcbcpucontract").requires(s -> s.hasPermission(2))
          .then(Commands.literal("build").executes(c -> build(c.getSource())))
          .then(Commands.literal("run").executes(c -> run(c.getSource())))
          .then(Commands.literal("waited").executes(c -> waited(c.getSource())))
          .then(Commands.literal("done").executes(c -> done(c.getSource())))
          .then(Commands.literal("error").executes(c -> error(c.getSource())))
          .then(Commands.literal("cold").executes(c -> cold(c.getSource())))
          .then(Commands.literal("cold-done").executes(c -> coldDone(c.getSource()))));
    }
    private static int build(CommandSourceStack s) {
        try { return buildChecked(s); }
        catch(Throwable e) {
            System.err.println("CPU_BINDING_BUILD_FAIL: "+e); e.printStackTrace();
            s.sendFailure(Component.literal("CPU_BINDING_BUILD_FAIL: "+e));
            throw new IllegalStateException(e);
        }
    }
    private static int buildChecked(CommandSourceStack s) {
        var level=s.getLevel();
        DevTest.place(level,BOARD,Blocks.AIR.defaultBlockState());
        DevTest.place(level,SUPPLY,Blocks.AIR.defaultBlockState());
        DevTest.place(level,BOARD,PcbItems.CIRCUIT_BLOCK.get().defaultBlockState().setValue(PcbCircuitBlock.CUSTOM,true));
        for(var p: new BlockPos[]{BOARD.north(),BOARD.south(),BOARD.west(),BOARD.east()}) DevTest.place(level,p,Blocks.REDSTONE_BLOCK.defaultBlockState());
        DevTest.place(level,SUPPLY,CEEBlocks.CREATIVE_BATTERY.getDefaultState());
        var tag=topology("rapid","fast",true);
        var stack=PcbItems.L3_BOARD.toStack(); PcbTopology.attach(stack,tag);
        ((PcbCircuitBlock)level.getBlockState(BOARD).getBlock()).setPlacedBy(level,BOARD,level.getBlockState(BOARD),FakePlayerFactory.getMinecraft(level),stack);
        var dev=device(level); check(dev!=null&&cpu(dev)!=null,"placed production circuit");
        PcbModulesTest.call(PcbCircuitBlockEntity.class,level.getBlockEntity(BOARD),"setEeprom",new ItemStack(PcbItems.L3_EEPROM_ITEM.get()));
        var circuit=new CompoundTag(); dev.write(circuit);
        var parts=circuit.getList("Circuit",net.minecraft.nbt.Tag.TAG_COMPOUND);
        int knobOrdinal=-1, ordinal=0; CompoundTag clock=null;
        for(var t:parts) {
            var p=(CompoundTag)t;
            if(p.getString("Kind").equals("L3_KNOB")) knobOrdinal=ordinal;
            if(p.getString("Kind").equals("CLOCK")) clock=p;
            if(!p.getString("Kind").equals("TRACE")) ordinal++;
        }
        check(clock!=null&&knobOrdinal>=0,"clock and knob from actual placed circuit");
        check(PcbModulesTest.<Boolean>call(PcbCircuitDevice.class,dev,"adjustComponent",knobOrdinal,37),"production knob adjustment");
        // Two physically routed, exposed board contacts: + and enable on 0, ground on 1.
        check(circuit.getInt("Terminals")==2&&clock.getInt("A")==0&&clock.getInt("CoilA")==0&&clock.getInt("B")==1,
                "clock must use two real edge terminals");
        DevTest.wire(level,SUPPLY,1,BOARD,0);
        DevTest.wire(level,SUPPLY,0,BOARD,1);
        var battery=DevicesSavedData.load(level).getDevice(SUPPLY,CreativeBatteryDevice.class);
        battery.voltage=5; battery.acFrequency=0;
        try {
            var be=level.getBlockEntity(SUPPLY);
            Object scroll=be.getClass().getMethod("getBehaviour", com.simibubi.create.foundation.blockEntity.behaviour.BehaviourType.class)
                .invoke(be,com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour.TYPE);
            scroll.getClass().getMethod("setValue",int.class).invoke(scroll,5000);
        } catch(ReflectiveOperationException e) { throw new IllegalStateException(e); }
        log(s,"CPU_BINDING_PLACED"); return 1;
    }
    private static int run(CommandSourceStack s) {
        var d=device(s.getLevel()); check(!write(d,"create.value = 12\nhalt()\n"),"RO write refused");
        check(write(d,PROGRAM),"physical EEPROM compile/write");
        PcbModulesTest.call(PcbCircuitDevice.class,d,"startCpu",CPU);
        log(s,"CPU_BINDING_RUN"); return 1;
    }
    private static int waited(CommandSourceStack s) {
        var c=cpu(device(s.getLevel()));
        check(c.eepromLoaded()&&c.powered()&&!c.errored()&&!c.halted()&&waitTicks(c)>0&&pin(c,0)==128&&pin(c,1)==0,"WAIT observed during natural clock ticks, pin0="+pin(c,0));
        log(s,"CPU_BINDING_WAIT_OBSERVED pin0=128 pin1=0"); return 1;
    }
    private static int done(CommandSourceStack s) {
        var d=device(s.getLevel()); var c=cpu(d);
        check(c.eepromLoaded()&&c.powered()&&c.halted()&&!c.errored(),"finished under real clock: "+c.errorMessage());
        check(pin(c,0)==128&&pin(c,1)==370&&pin(c,2)==611,"named values independently observed");
        var tag=new CompoundTag(); d.write(tag); int[] periods=tag.getIntArray("L3TimerPeriod");
        check(periods[FAST]==37&&periods[SLOW]==91,"timer state independent");
        var strip=tag.getIntArray("L3Strip"); var parts=tag.getList("Circuit",net.minecraft.nbt.Tag.TAG_COMPOUND);
        for(int i=0;i<parts.size();i++) if(parts.getCompound(i).getString("Kind").equals("L3_STRIP"))
            check(strip[i*5]==317&&strip[i*5+4]==611,"strip state independent");
        log(s,"CPU_BINDING_DONE pins=128,370,611 timers=37,91 strip=317,611");
        check(write(d,"strip[5] = 999\nhalt()\n"),"runtime bounds program loaded");
        return 1;
    }
    /** New candidate on the old, accepted saved world; no placement, direct binding injection or synthetic tick. */
    private static int cold(CommandSourceStack s) {
        try {
            var d=device(s.getLevel()); check(d!=null&&cpu(d)!=null,"accepted board recovered from old world");
            var snapshot=new CompoundTag(); d.write(snapshot);
            var rows=snapshot.getList("BusBindings",net.minecraft.nbt.Tag.TAG_COMPOUND);
            check(rows.size()==6,"six migrated bindings from saved physical topology");
            java.util.Set<String> names=new java.util.HashSet<>();
            for(var row:rows) names.add(((CompoundTag)row).getString("Name"));
            check(names.equals(java.util.Set.of("cpu","rapid","slow","create","strip","fast")),"exact old names "+names);
            Object contract=PcbModulesTest.call(PcbCircuitDevice.class,d,"cpuBus",CPU);
            check(PcbModulesTest.<Boolean>call(contract.getClass(),contract,"has","rapid")
                    && !PcbModulesTest.<Boolean>call(contract.getClass(),contract,"has","fast"),"migrated local/remote binding scope");
            int[] periods=snapshot.getIntArray("L3TimerPeriod"), strip=snapshot.getIntArray("L3Strip");
            var parts=snapshot.getList("Circuit",net.minecraft.nbt.Tag.TAG_COMPOUND); int index=-1;
            for(int j=0;j<parts.size();j++) if(parts.getCompound(j).getString("Kind").equals("L3_STRIP")) index=j;
            check(index>=0&&periods[FAST]==37&&periods[SLOW]==91&&strip[index*5]==317&&strip[index*5+4]==611,"old physical states retained");
            var board=(PcbCircuitBlockEntity)s.getLevel().getBlockEntity(BOARD);
            ItemStack eeprom=PcbModulesTest.call(PcbCircuitBlockEntity.class,board,"eeprom");
            check("strip[5] = 999\nhalt()\n".equals(eeprom.get(PcbItems.EEPROM_SOURCE.get())),"original accepted EEPROM source retained");
            log(s,"CPU_COLD_BINDINGS_PASS names=6 rapid=37 slow=91 strip=317,611");
            // Program replacement is explicit on the isolated copy. The test claims routing, not transparent PC resume.
            check(write(d,"pin(\"P0\", rapid.period + slow.period)\npin(\"P1\", strip[4])\nhalt()\n"),"new program on recovered binding table");
            log(s,"CPU_COLD_PROGRAM_LOADED");
            return 1;
        } catch(Throwable e) {
            System.err.println("CPU_COLD_FAIL: "+e); e.printStackTrace();
            s.sendFailure(Component.literal("CPU_COLD_FAIL: "+e));
            throw new IllegalStateException(e);
        }
    }

    private static int coldDone(CommandSourceStack s) {
        var c=cpu(device(s.getLevel()));
        check(c.eepromLoaded()&&c.powered()&&c.halted()&&!c.errored()&&pin(c,0)==128&&pin(c,1)==611,
                "cold routing on unchanged physical clock: "+c.errorMessage()+" pins="+pin(c,0)+","+pin(c,1));
        log(s,"CPU_COLD_LIVE_PASS p0=128 p1=611"); return 1;
    }

    private static int error(CommandSourceStack s) {
        var d=device(s.getLevel()); var c=cpu(d);
        check(c.errored()&&c.errorMessage().contains("Неверный адрес"),"runtime wrong address: "+c.errorMessage());
        var tag=new CompoundTag(); d.write(tag); int[] strip=tag.getIntArray("L3Strip"); var parts=tag.getList("Circuit",net.minecraft.nbt.Tag.TAG_COMPOUND);
        for(int i=0;i<parts.size();i++) if(parts.getCompound(i).getString("Kind").equals("L3_STRIP"))
            check(strip[i*5]==317&&strip[i*5+4]==611,"bad address did not mutate strip");
        log(s,"CPU_BINDING_LIVE_PASS wrong-address refused, valid strip unchanged"); return 1;
    }
}
