package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Destructive fixture on an opt-in disposable map only. Uses the public A API even on C1. */
@EventBusSubscriber(modid="frontier_devtest")
public final class C1ServerTest {
    private static final UUID OWNER = UUID.fromString("c1000000-0000-4000-8000-000000000001");
    private static final BlockPos MAIN = new BlockPos(2, 200, 2), OTHER = new BlockPos(11, 200, 2);

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("frontier.c1.disposable")) return;
        var root = Commands.literal("frontierc1").requires(s -> s.hasPermission(4));
        for (String step : new String[]{"seed", "add17", "add30", "verify16", "verify17", "verify30"}) {
            root.then(Commands.literal(step).executes(ctx -> {
                var source = ctx.getSource();
                var level = source.getLevel();
                try {
                    switch (step) {
                        case "seed" -> {
                            require(SettlementRoster.get(level).towns().isEmpty(), "empty map required");
                            for (BlockPos pos : BlockPos.betweenClosed(0,199,0,31,199,31))
                                level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
                            hire(level, MAIN, 0, 16);
                            hire(level, OTHER, 0, 1);
                        }
                        case "add17" -> hire(level, MAIN, 16, 17);
                        case "add30" -> {
                            hire(level, MAIN, 17, 30);
                            fund(level, MAIN, 29); // one wage short on day two
                        }
                        default -> {
                            int count = Integer.parseInt(step.substring(6));
                            verify(level, MAIN, count);
                            verify(level, OTHER, 1);
                        }
                    }
                    source.sendSuccess(() -> Component.literal("C1 PASS "+step+" tick="+level.getGameTime()), true);
                    return 1;
                } catch (Throwable failure) {
                    failure.printStackTrace();
                    source.sendFailure(Component.literal("C1 FAIL "+step+" "+failure));
                    return 0;
                }
            }));
        }
        event.getDispatcher().register(root);
    }

    private static void fund(ServerLevel level, BlockPos pos, int count) {
        var chest = (ChestBlockEntity)level.getBlockEntity(pos.east(2));
        chest.setItem(0, new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("numismatics:cog")), count));
        chest.setChanged();
    }

    private static void hire(ServerLevel level, BlockPos pos, int start, int end) {
        var owner = FakePlayerFactory.get(level, new GameProfile(OWNER, "FrontierC1"));
        owner.setPos(pos.getX(), pos.getY(), pos.getZ()+1);
        var roster = SettlementRoster.get(level);
        if (start == 0) {
            level.setBlock(pos, Frontier.FACTORIA_CORE.get().defaultBlockState(), 3);
            ((FactoriaCoreBlockEntity)level.getBlockEntity(pos)).setOwnerOnPlacement(owner);
            level.setBlock(pos.east(2), Blocks.CHEST.defaultBlockState(), 3);
            fund(level, pos, 60);
            roster.ensure(pos.asLong(), OWNER); // bypass market progression only in this fixture
        }
        var c = SettlementService.context(owner, pos, false);
        require(c.town().residents().size()==start, "initial size");
        if (start == 0) SettlementService.bindTreasury(c, pos.east(2));
        for (int i = start; i < end; i++) {
            BlockPos foot = pos.equals(OTHER) ? new BlockPos(26,200,3) : new BlockPos(2+5*(i%6),200,7+5*(i/6));
            var state = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST);
            level.setBlock(foot, state.setValue(BedBlock.PART, BedPart.FOOT), 2);
            level.setBlock(foot.east(), state.setValue(BedBlock.PART, BedPart.HEAD), 2);
            level.setBlock(foot.south(2), Blocks.BARREL.defaultBlockState(), 3);
            SettlementService.registerHome(c, foot);
            var vacancy = SettlementService.vacancy(c, "artisan", foot, foot.south(2));
            SettlementService.hire(c, SettlementService.invite(c, vacancy.id()));
        }
    }

    private static void verify(ServerLevel level, BlockPos pos, int count) {
        var roster = SettlementRoster.get(level);
        var town = roster.town(pos.asLong());
        var payroll = SettlementPayroll.get(level);
        var data = ResidentRoutineData.get(level);
        require(!roster.quarantined() && !payroll.quarantined() && !data.quarantined() && !payroll.held(town.core()), "blocked");
        require(town.residents().size()==count && town.homes().size()==count && town.vacancies().size()==count, "size");
        long day = level.getDayTime()/24000;
        long debt = 0;
        for (var r : town.residents()) {
            var v = town.vacancy(r.vacancy());
            var a = payroll.account(r.npc());
            var found = EasyNpcBridge.find(r.npc(),level);
            var identity = new VisitorIdentity(r.npc(), OWNER, level.dimension().location().toString(), pos);
            require(found.ok() && found.handle()!=null && EasyNpcBridge.owned(identity,level,found.handle())
                    && EasyNpcBridge.entity(found.handle())!=null, "live NPC "+r.npc());
            require(r.phase()==SettlementRoster.Phase.HIRED && roster.inhabitant(town,v.id()).equals(r)
                    && town.homes().contains(v.bed()) && level.getBlockState(BlockPos.of(v.work())).is(Blocks.BARREL)
                    && SettlementService.bedHead(level,BlockPos.of(v.bed())).asLong()==v.bed(), "binding");
            require(a.status()==SettlementPayroll.Status.OPEN && a.settledDay()==day && data.observation(r.npc())!=null, "day or observation "+r.npc());
            debt += a.owed();
        }
        var attachment = PayrollReceipts.read(level, pos.east(2));
        var receipt = SettlementPayroll.readSnapshot(TreasuryReceipts.read(attachment, town.core()));
        int coins = ((ChestBlockEntity)level.getBlockEntity(pos.east(2))).getItem(0).getCount();
        boolean main = pos.equals(MAIN);
        long wages = main ? (count==30 ? 45 : 16) : day;
        require(receipt.owner().equals(OWNER) && receipt.paidTotal()==64*wages && payroll.paidTotal(town.core())==64*wages
                && receipt.accounts().size()==(count==17 ? 16 : count) && debt==(count==30 ? 64 : 0)
                && coins==(count==30 ? 0 : 60-wages), "receipt/balance "+receipt.rev()+" "+coins+" "+debt);
        System.out.println("C1 core="+town.core()+" residents="+count+" live="+count+" day="+day+" paid="+64*wages
                +" owed="+debt+" cog="+coins+" proof="+receipt.rev()+" accounts="+receipt.accounts().size());
    }

    private static void require(boolean valid, String why) { if (!valid) throw new AssertionError(why); }
}
