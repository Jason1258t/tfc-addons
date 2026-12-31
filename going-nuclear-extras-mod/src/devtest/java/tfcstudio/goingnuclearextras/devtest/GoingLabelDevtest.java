package tfcstudio.goingnuclearextras.devtest;

import com.example.goingnuclear.desk.ControlDeskBlockEntity;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.api.behaviour.display.DisplaySource;
import com.simibubi.create.content.redstone.displayLink.DisplayLinkBlock;
import com.simibubi.create.content.redstone.displayLink.DisplayLinkBlockEntity;
import com.simibubi.create.content.redstone.displayLink.DisplayLinkContext;
import com.simibubi.create.content.redstone.displayLink.target.DisplayTargetStats;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;
import tfcstudio.goingnuclearextras.DeskStatus;
import tfcstudio.goingnuclearextras.GameMaterialTable;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;

/** Test-only server evidence, not a player rendering test or simulation/controller operation. */
@Mod("going_nuclear_extras_devtest")
public final class GoingLabelDevtest {
    private static final ResourceLocation DESK=ResourceLocation.parse("goingnuclear:control_desk");
    private static final ResourceLocation SOURCE=ResourceLocation.parse("going_nuclear_extras:desk_snapshot");
    private static final BlockPos DESK_POS=new BlockPos(84,-60,84), LINK=DESK_POS.east();
    public GoingLabelDevtest(IEventBus modBus) {
        modBus.addListener((FMLCommonSetupEvent e)->e.enqueueWork(()->{
            if (version("ee_extras").equals("2.32.0-label-candidate")) pairedProbe("registerProvider",new Class<?>[0]);
        }));
        NeoForge.EVENT_BUS.addListener(GoingLabelDevtest::commands);
    }
    // Fixture itself must load without EE. Resolve the public test helper only on exact paired profile.
    // No private reflection into Going or any production integration.
    private static Object pairedProbe(String method,Class<?>[] sig,Object... args) {
        check(version("ee_extras").equals("2.32.0-label-candidate"),"paired fixture requires exact EE candidate");
        try{return Class.forName("tfcstudio.goingnuclearextras.devtest.PcbWorldLabelProbe").getMethod(method,sig).invoke(null,args);}
        catch(InvocationTargetException ex){
            Throwable cause=ex.getCause();
            if(cause instanceof RuntimeException runtime)throw runtime;
            if(cause instanceof Error error)throw error;
            throw new IllegalStateException("GOING1080_ASSERTFAIL paired fixture dispatch",cause);
        }
        catch(ReflectiveOperationException ex){throw new IllegalStateException("GOING1080_ASSERTFAIL paired fixture dispatch",ex);}
    }
    static String version(String mod) { return ModList.get().getModContainerById(mod).map(c->c.getModInfo().getVersion().toString()).orElse("absent"); }
    static void check(boolean yes,String message) { if(!yes) throw new IllegalStateException("GOING1080_ASSERTFAIL "+message); }
    static int ok(CommandSourceStack s,String message) { s.sendSuccess(()->Component.literal("GOING1080_PASS "+message+" passed=1"),false);return 1; }
    /** Return a bounded, explicit RCON failure (never a PASS) rather than generic wrapped Brigadier error. */
    private static int checked(CommandSourceStack s,String action,java.util.function.IntSupplier body){
        try{return body.getAsInt();}
        catch(RuntimeException|LinkageError|AssertionError ex){
            Throwable root=ex;
            for(int depth=0;depth<8&&root.getCause()!=null&&root.getCause()!=root;depth++)root=root.getCause();
            String message=String.valueOf(root.getMessage()).replaceAll("[\\r\\n\\t]"," ");
            if(message.length()>750)message=message.substring(0,750);
            var stack=root.getStackTrace();String where=stack.length==0?"":(" at "+stack[0].getClassName()+"."+stack[0].getMethodName()+":"+stack[0].getLineNumber());
            String marker="GOING1080_ASSERTFAIL "+action+" "+root.getClass().getName()+": "+message+where;
            System.err.println(marker);
            s.sendFailure(Component.literal(marker));return 0;
        }
    }
    private static void commands(RegisterCommandsEvent e) {
        var root=Commands.literal("goinglabelcheck").requires(s->s.hasPermission(2));
        root.then(Commands.literal("paired").executes(c->checked(c.getSource(),"paired",()->profile(c.getSource(),"2.32.0-label-candidate"))))
            .then(Commands.literal("absent").executes(c->checked(c.getSource(),"absent",()->profile(c.getSource(),"absent"))))
            .then(Commands.literal("old").executes(c->checked(c.getSource(),"old",()->profile(c.getSource(),"2.22.1"))))
            .then(Commands.literal("table").executes(c->checked(c.getSource(),"table",()->table(c.getSource()))))
            .then(Commands.literal("desk").executes(c->checked(c.getSource(),"desk",()->desk(c.getSource()))));
        var l3=Commands.literal("l3");
        for (String action:List.of("build","a","b","duplicate","remove","restore","desk-ambiguous","desk-only","unloaded-guard","expect-a","expect-b","expect-unavailable"))
            l3.then(Commands.literal(action).executes(c->checked(c.getSource(),"l3 "+action,()->{check(version("ee_extras").equals("2.32.0-label-candidate"),"L3 fixture requires exact EE candidate");return (Integer)pairedProbe("command",new Class<?>[]{CommandSourceStack.class,String.class},c.getSource(),action);})));
        root.then(l3);e.getDispatcher().register(root);
    }
    private static int profile(CommandSourceStack s,String expected) {
        check(version("goingnuclear").equals("0.512-5-1"),"Going exact version");
        check(version("going_nuclear_extras").equals("0.1.0-candidate"),"Going Extras candidate");
        check(version("ee_extras").equals(expected),"EE version expected "+expected+" actual "+version("ee_extras"));
        var block=BuiltInRegistries.BLOCK.get(DESK);var source=DisplaySource.get(SOURCE);
        check(BuiltInRegistries.BLOCK.containsKey(DESK)&&source!=null,"actual registry entries");
        check(DisplaySource.BY_BLOCK.get(block).stream().filter(x->x==source).count()==1,"exactly one Create source binding");
        return ok(s,"profile ee="+expected+" display_source=1");
    }
    private static int table(CommandSourceStack s) {
        check(GameMaterialTable.knownItems().size()==80,"table expected cardinality");
        var level=s.getLevel(); var player=FakePlayerFactory.getMinecraft(level);
        int count=0;
        for(var entry:GameMaterialTable.knownItems().entrySet()) {
            var id=ResourceLocation.parse(entry.getKey());
            check(BuiltInRegistries.ITEM.containsKey(id),"actual registry missing expected ID "+id);
            List<Component> lines=new ArrayList<>();
            NeoForge.EVENT_BUS.post(new ItemTooltipEvent(new ItemStack(BuiltInRegistries.ITEM.get(id)),player,lines,TooltipFlag.NORMAL,Item.TooltipContext.of(level)));
            check(lines.stream().filter(c->c.getContents() instanceof TranslatableContents t&&t.getKey().equals(entry.getValue().translationKey())).count()==1,"actual registered tooltip event label "+id);
            count++;
        }
        List<Component> negative=new ArrayList<>();
        NeoForge.EVENT_BUS.post(new ItemTooltipEvent(new ItemStack(Items.STICK),player,negative,TooltipFlag.NORMAL,Item.TooltipContext.of(level)));
        check(negative.stream().noneMatch(c->c.getContents() instanceof TranslatableContents t&&t.getKey().startsWith("going_nuclear_extras.material.")),"unknown ordinary item not labelled");
        return ok(s,"table registry_and_server_event="+count+"/80 negative=1 (not client rendering)");
    }
    private static int desk(CommandSourceStack s) {
        ServerLevel level=s.getLevel();check(level.isLoaded(DESK_POS)&&level.isLoaded(LINK),"desk fixture area loaded");
        level.setBlockAndUpdate(LINK,Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(DESK_POS,BuiltInRegistries.BLOCK.get(DESK).defaultBlockState());
        level.setBlockAndUpdate(LINK,AllBlocks.DISPLAY_LINK.getDefaultState().setValue(DisplayLinkBlock.FACING,Direction.EAST));
        check(level.getBlockEntity(DESK_POS) instanceof ControlDeskBlockEntity,"actual isolated desk entity");
        var desk=(ControlDeskBlockEntity)level.getBlockEntity(DESK_POS);
        check(level.getBlockEntity(LINK) instanceof DisplayLinkBlockEntity,"actual Create display link entity");
        var link=(DisplayLinkBlockEntity)level.getBlockEntity(LINK);check(link.getSourcePosition().equals(DESK_POS),"natural Create source position");
        var source=DisplaySource.get(SOURCE);check(source!=null&&DisplaySource.getAll(level,DESK_POS).stream().filter(x->x==source).count()==1,"actual source identity");
        var snapshot=desk.snapshot(); // only public cached UI snapshot; no controller access or action
        String expected=snapshot==null?DeskStatus.label(false,false,false,false,null):DeskStatus.label(true,snapshot.linked(),snapshot.assembled(),snapshot.scram(),snapshot.state()==null?null:snapshot.state().name());
        var lines=source.provideText(new DisplayLinkContext(level,link),new DisplayTargetStats(1,80,null));
        check(lines.size()==1&&lines.getFirst().getContents() instanceof TranslatableContents t&&t.getKey().equals(expected),"actual Create source row vs cached UI label");
        level.setBlockAndUpdate(DESK_POS,Blocks.AIR.defaultBlockState());
        var removed=source.provideText(new DisplayLinkContext(level,link),new DisplayTargetStats(1,80,null));
        check(removed.size()==1&&removed.getFirst().getContents() instanceof TranslatableContents t&&t.getKey().equals("going_nuclear_extras.desk.no_data"),"removed source returns no data");
        level.setBlockAndUpdate(LINK,Blocks.AIR.defaultBlockState());
        return ok(s,"desk actual_Create_source=1 removed_no_data=1 cached_label="+expected+" (not visible client display)");
    }
}
