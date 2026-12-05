package tfc.destroy.extras.devtest;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.mojang.brigadier.arguments.StringArgumentType;
import ee.extras.pcb.PcbItems;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.etching.EtchingBathBlockEntity;
import tfc.destroy.extras.etching.EtchingChemistry;
import tfc.destroy.extras.fluids.FluidInterfaceBlock;
import tfc.destroy.extras.fluids.FluidInterfaceBlockEntity;
import tfc.destroy.extras.fluids.IdentifiedFluids;

/** Реальные EE-измерения между командами; проверки порта, сохранения и химического истощения не подменяют процесс. */
public final class FluidInterfaceTest {
    static BlockPos cell = new BlockPos(0, -59, 0);
    static BlockPos battery = cell.south(3);
    private static final net.minecraft.resources.ResourceLocation EXPECTED = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("destroy_extras_devtest", "fluid_interface");
    private FluidInterfaceTest() {}
    public static void check(boolean ok, String label) {
        if (!ok) {
            System.out.println("FLUIDINTERFACE FAIL " + label);
            throw new IllegalStateException("FLUIDINTERFACE FAIL " + label);
        }
        System.out.println("FLUIDINTERFACE PASS " + label);
    }
    public static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("fluidinterfacetest").requires(s -> s.hasPermission(2))
            .then(Commands.literal("setup").executes(c -> { setup(c.getSource().getLevel(), new BlockPos(0, -59, 0)); return pass(c.getSource(), "setup"); }))
            .then(Commands.literal("feed").then(Commands.argument("case", StringArgumentType.word()).executes(c -> { feed(c.getSource().getLevel(), StringArgumentType.getString(c,"case")); return pass(c.getSource(), "feed"); })))
            .then(Commands.literal("power").then(Commands.argument("value", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0)).executes(c -> { power(c.getSource().getLevel(), com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "value")); return pass(c.getSource(), "power"); })))
            .then(Commands.literal("assert").then(Commands.argument("case", StringArgumentType.word()).executes(c -> { assertCase(c.getSource().getLevel(),StringArgumentType.getString(c,"case")); return pass(c.getSource(), "assert"); })))
            .then(Commands.literal("move").executes(c -> { moveWithLoot(c.getSource().getLevel(), cell); return pass(c.getSource(), "move"); }))
            .then(Commands.literal("negative").executes(c -> { check(entity(c.getSource().getLevel()).output().getAmount() == 376, "контроль объёма: 376 вместо 375"); return 0; })));
    }
    private static int pass(net.minecraft.commands.CommandSourceStack source, String stage) {
        source.sendSuccess(() -> Component.literal("FLUIDINTERFACE ALL PASS " + stage), false); return 1;
    }
    static FluidInterfaceBlockEntity entity(ServerLevel level) { return (FluidInterfaceBlockEntity) level.getBlockEntity(cell); }
    static IFluidHandler input(ServerLevel level) { return level.getCapability(Capabilities.FluidHandler.BLOCK, cell, level.getBlockState(cell).getValue(FluidInterfaceBlock.FACING).getCounterClockWise()); }
    static IFluidHandler output(ServerLevel level) { return level.getCapability(Capabilities.FluidHandler.BLOCK, cell, level.getBlockState(cell).getValue(FluidInterfaceBlock.FACING).getClockWise()); }
    public static void setup(ServerLevel level, BlockPos pos) {
        cell = pos; battery = pos.south(3);
        level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(battery, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(cell, DestroyExtras.FLUID_INTERFACE_BLOCK.get().defaultBlockState());
        level.setBlockAndUpdate(battery, CEEBlocks.CREATIVE_BATTERY.getDefaultState());
        for (BlockPos p : new BlockPos[] {cell,battery}) {
            var state=level.getBlockState(p);
            ((ElectricalDeviceBlock<?>)state.getBlock()).ensureNodesExist(level,p,state);
        }
        var network=InfrastructureSavedData.load(level);
        network.connect(new InWorldNode(0,battery),new InWorldNode(0,cell),CEEWireTypes.COPPER.get());
        network.connect(new InWorldNode(1,battery),new InWorldNode(1,cell),CEEWireTypes.COPPER.get());
        suite(level,pos.east(8));
    }
    public static void power(ServerLevel level, double voltage) {
        var b=DevicesSavedData.load(level).getDevice(battery, CreativeBatteryDevice.class);
        check(b!=null,"создана EE-батарея"); b.voltage=voltage;b.acFrequency=0;DevicesSavedData.load(level).setDirty();
    }
    static FluidStack batch(String kind) {
        return switch(kind) {
            case "known" -> EtchingBathTest.solution(375,.024f);
            case "minimum" -> EtchingBathTest.solution(25,.024f);
            case "unknown" -> EtchingBathTest.solution(125,.01f);
            case "named" -> IdentifiedFluids.identify(EtchingBathTest.solution(100,.03f));
            case "water" -> new FluidStack(Fluids.WATER,333);
            default -> throw new IllegalArgumentException(kind);
        };
    }
    public static void feed(ServerLevel level,String kind) {
        FluidStack fluid=batch(kind.equals("auto") ? "known" : kind);
        check(input(level).fill(fluid,FluidAction.SIMULATE)==fluid.getAmount() && entity(level).input().isEmpty(),"SIMULATE не изменяет бак");
        check(input(level).fill(fluid,FluidAction.EXECUTE)==fluid.getAmount(),"принята неполная порция "+kind);
        CompoundTag snapshot = new CompoundTag();
        snapshot.put("Original", fluid.save(level.registryAccess()));
        level.getServer().getCommandStorage().set(EXPECTED, snapshot);
        check(input(level).fill(EtchingBathTest.solution(1,.7f),FluidAction.SIMULATE)==0,"другой состав не смешивается");
        check(input(level).drain(1,FluidAction.EXECUTE).isEmpty(),"вход не отдаёт жидкость");
        if (!kind.equals("auto")) {
            entity(level).seal();
            check(input(level).fill(fluid,FluidAction.SIMULATE)==0,"запечатанная порция закрывает вход");
        }
    }
    public static void assertCase(ServerLevel level,String kind) {
        var e=entity(level);
        if(kind.equals("waiting")) {
            check(e.input().getAmount()==375 && e.output().isEmpty() && e.progress()==0
                && e.status()==FluidInterfaceBlockEntity.Status.WAITING_FOR_POWER,"без питания анализ стоит, порция сохранена");
            check(e.sealed(),"порция остаётся запечатанной после рестарта");return;
        }
        String fluidKind=kind.equals("pending")?"known":kind;
        // LegacyMixture собирает Contents из HashMap: свежий эталон может иметь другой порядок после рестарта JVM.
        // Сохраняем исходный снимок вместе с миром и проверяем именно его, включая порядок и все компоненты.
        FluidStack original=FluidStack.parseOptional(level.registryAccess(),
            level.getServer().getCommandStorage().get(EXPECTED).getCompound("Original"));
        check(!original.isEmpty(), "эталон входной порции сохранён вместе с миром");
        FluidStack expected=(fluidKind.equals("known") || fluidKind.equals("minimum"))?IdentifiedFluids.identify(original):original;
        System.out.println("FLUIDINTERFACE STATE " + kind + " status=" + e.status() + " progress=" + e.progress()
            + " input=" + e.input() + " output=" + e.output() + " expected=" + expected
            + " actualComponents=" + e.output().getComponentsPatch() + " expectedComponents=" + expected.getComponentsPatch()
            + " voltage=" + (e.device() == null ? "нет устройства" : e.device().measuredVoltage()));
        check(FluidStack.matches(expected,e.output()) && e.input().isEmpty(),"выход сохранил точный объём, id и компоненты "+kind);
        check(input(level).fill(new FluidStack(Fluids.WATER,100),FluidAction.EXECUTE)==0,"неопорожнённый выход блокирует следующую порцию");
        var copy=new FluidInterfaceBlockEntity(cell,level.getBlockState(cell));
        copy.loadWithComponents(e.saveWithoutMetadata(level.registryAccess()),level.registryAccess());
        check(FluidStack.matches(copy.output(),expected),"pending output сохраняется без повторного анализа");
        if(kind.equals("pending"))return;
        check(output(level).fill(expected,FluidAction.EXECUTE)==0,"выход не принимает жидкость");
        check(FluidStack.matches(output(level).drain(expected.getAmount(),FluidAction.SIMULATE),expected)
            && FluidStack.matches(e.output(),expected),"SIMULATE откачки не меняет результат");
        int half=expected.getAmount()/2;
        check(output(level).drain(half,FluidAction.EXECUTE).getAmount()==half,"можно забрать часть порции");
        check(input(level).fill(original,FluidAction.SIMULATE)==0,"частичная выдача не открывает вход");
        check(output(level).drain(1000,FluidAction.EXECUTE).getAmount()==expected.getAmount()-half
            && e.status()==FluidInterfaceBlockEntity.Status.EMPTY,"выдача завершает цикл");
    }
    private static void moveWithLoot(ServerLevel level, BlockPos pos) {
        var original = (FluidInterfaceBlockEntity) level.getBlockEntity(pos);
        FluidStack input = original.input(), output = original.output();
        boolean sealed = original.sealed();
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(level);
        player.gameMode.changeGameModeForPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        player.setPos(pos.getX() + 3, pos.getY(), pos.getZ() + 3);
        var drops = net.minecraft.world.level.block.Block.getDrops(level.getBlockState(pos), level, pos, original,
            player, new ItemStack(net.minecraft.world.item.Items.DIAMOND_PICKAXE));
        check(drops.size() == 1 && drops.getFirst().is(DestroyExtras.FLUID_INTERFACE_ITEM.get()), "loot даёт один прибор");
        ItemStack item = drops.getFirst();
        check(item.has(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA), "loot копирует данные порции в предмет");
        level.removeBlock(pos, false);
        var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos), Direction.UP, pos, false);
        var context = new net.minecraft.world.item.context.BlockPlaceContext(level, player, net.minecraft.world.InteractionHand.MAIN_HAND, item, hit);
        var result = ((net.minecraft.world.item.BlockItem) item.getItem()).place(context);
        check(result.consumesAction() && level.getBlockEntity(pos) instanceof FluidInterfaceBlockEntity, "настоящий BlockItem.place устанавливает прибор");
        var restored = (FluidInterfaceBlockEntity) level.getBlockEntity(pos);
        check(FluidStack.matches(input, restored.input()) && FluidStack.matches(output, restored.output()) && restored.sealed() == sealed,
            "loot → предмет → установка сохраняют порцию и состав без дублирования");
        check(item.isEmpty(), "установка расходует единственный предмет");
    }
    private static void suite(ServerLevel level,BlockPos pos) {
        FluidStack raw=EtchingBathTest.solution(250,.024f);
        check(IdentifiedFluids.recognises(raw),"точный порог Fe(III) распознан");
        check(!IdentifiedFluids.recognises(EtchingBathTest.solution(250,.023f)),"подпороговый Fe(III) не распознан");
        FluidStack named=IdentifiedFluids.identify(raw);
        level.setBlockAndUpdate(pos, DestroyExtras.FLUID_INTERFACE_BLOCK.get().defaultBlockState());
        var small = (FluidInterfaceBlockEntity) level.getBlockEntity(pos);
        small.port(Direction.WEST).fill(EtchingBathTest.solution(24, .024f), FluidAction.EXECUTE);
        small.seal();
        check(!small.sealed() && small.input().getAmount() == 24, "24 мБ не запечатываются вручную");
        for (int tick = 0; tick < 60; tick++) small.tick();
        check(!small.sealed() && small.output().isEmpty() && small.progress() == 0
            && small.status() == FluidInterfaceBlockEntity.Status.NEED_MORE_FLUID,
            "24 мБ не запускаются автоматически и не теряются");
        var clicker = net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(level);
        var click = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos), Direction.NORTH, pos, false);
        level.getBlockState(pos).useWithoutItem(level, clicker, click);
        check(small.input().isEmpty() && small.output().isEmpty() && small.status() == FluidInterfaceBlockEntity.Status.EMPTY,
            "ПКМ выливает остаток 24 мБ на землю и освобождает вход");
        small.port(Direction.WEST).fill(EtchingBathTest.solution(24, .024f), FluidAction.EXECUTE);
        check(small.port(Direction.WEST).fill(EtchingBathTest.solution(1, .024f), FluidAction.EXECUTE) == 1,
            "до минимальных 25 мБ можно долить 1 мБ того же состава");
        level.getBlockState(pos).useWithoutItem(level, clicker, click);
        check(small.sealed() && small.input().getAmount() == 25, "ПКМ запускает ровно 25 мБ без выливания");
        check(named.is(IdentifiedFluids.ETCHANT.get()) && named.getComponentsPatch().equals(raw.getComponentsPatch()),"именование не переписывает химию и температуру");
        check(!IdentifiedFluids.recognises(named) && FluidStack.matches(named,IdentifiedFluids.identify(named)),"готовый id не анализируется повторно");
        check(!EtchingChemistry.canEtch(new FluidStack(IdentifiedFluids.ETCHANT.get(),250),250,3),"имя без состава не даёт бесконечное травление");
        FluidStack spent=EtchingChemistry.spentEtchant(named,250,3);
        check(!spent.isEmpty() && !IdentifiedFluids.recognises(spent) && !EtchingChemistry.canEtch(spent,250,3),"истощённый раствор нельзя снова назвать рабочим");
        check(Math.abs(EtchingChemistry.moles(spent,DestroyMolecules.IRON_II)-6)<.0001
            && Math.abs(EtchingChemistry.moles(spent,DestroyMolecules.COPPER_II)-3)<.0001,"реальная стехиометрия 6 Fe(III) → 6 Fe(II) + 3 Cu(II)");
        for(Direction facing:new Direction[]{Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST}) {
            level.setBlockAndUpdate(pos,Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(pos,DestroyExtras.FLUID_INTERFACE_BLOCK.get().defaultBlockState().setValue(FluidInterfaceBlock.FACING,facing));
            var e=(FluidInterfaceBlockEntity)level.getBlockEntity(pos);
            for(Direction side:Direction.values()) check((e.port(side)!=null)==(side==facing.getCounterClockWise()||side==facing.getClockWise()),"порты "+facing+" / "+side);
            var in=e.port(facing.getCounterClockWise());
            in.fill(raw,FluidAction.EXECUTE);
            check(in.fill(EtchingBathTest.solution(50,.8f),FluidAction.EXECUTE)==0,"разные концентрации не смешиваются "+facing);
            e.seal();
            var copy=new FluidInterfaceBlockEntity(pos,e.getBlockState());
            copy.loadWithComponents(e.saveWithoutMetadata(level.registryAccess()),level.registryAccess());
            check(copy.sealed() && FluidStack.matches(copy.input(),raw),"сохранение запечатанной порции "+facing);
        }
        moveWithLoot(level, pos);
        level.setBlockAndUpdate(pos,Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(pos,DestroyExtras.ETCHING_BATH_BLOCK.get().defaultBlockState());
        var bath=(EtchingBathBlockEntity)level.getBlockEntity(pos);
        check(bath.fluids.fill(named,FluidAction.EXECUTE)==250,"настоящая ванна принимает именованный раствор");
        bath.items.setStackInSlot(0,new ItemStack(PcbItems.L1_BOARD_BLANK.get()));
        bath.items.setStackInSlot(1,EtchingBathTest.mask());
        for(var holder:level.getRecipeManager().getAllRecipesFor(tfc.destroy.extras.recipe.ExtrasRecipeTypes.ETCHING_TYPE.get())) {
            var recipe=holder.value();
            System.out.println("FLUIDINTERFACE RECIPE "+holder.id()+" validItems="+recipe.validItems(bath.items.getStackInSlot(0),bath.items.getStackInSlot(1))
                +" acceptsFluid="+recipe.acceptsFluid(named)+" canEtch="+EtchingChemistry.canEtch(named,recipe.input().amount(),recipe.copperMoles())
                +" amount="+recipe.input().amount()+" ingredient="+recipe.input().ingredient().getClass().getName()
                +" rawTest="+recipe.input().test(raw)+" namedTest="+recipe.input().test(named)
                +" rawTags="+raw.getFluid().builtInRegistryHolder().tags().map(net.minecraft.tags.TagKey::location).toList()
                +" duration="+recipe.getProcessingDuration());
        }
        for(int i=0;i<450;i++)bath.tick();
        System.out.println("FLUIDINTERFACE BATH "+bath.status()+" progress="+bath.progress+" batches="+bath.batches+" input="+bath.input.getFluid()+" spent="+bath.spent.getFluid()+" item="+bath.items.getStackInSlot(0));
        check(bath.items.getStackInSlot(0).is(PcbItems.L1_BOARD.get()) && bath.spent.getFluidAmount()==250,"реальный рецепт ванны дал плату из именованного раствора");
        check(!IdentifiedFluids.recognises(bath.spent.getFluid()),"отработка ванны не регенерируется интерфейсом");
        level.setBlockAndUpdate(pos,Blocks.AIR.defaultBlockState());
    }
}
