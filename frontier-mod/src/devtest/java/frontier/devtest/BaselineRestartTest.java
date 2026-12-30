package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import static frontier.ResidentRoutinePolicy.Activity;

/** Disposable server world. The expected values are carried in devtest NBT, never used to repair the world. */
@EventBusSubscriber(modid = "frontier_devtest")
public final class BaselineRestartTest {
    private static final String KEY = "FrontierDevtestBaseline";
    private static final UUID PROCESS = UUID.randomUUID();

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("frontierbaseline").requires(source -> source.hasPermission(2));
        for (String step : List.of("hire", "save", "reload", "arrive")) {
            root.then(Commands.literal(step).executes(c -> run(c.getSource(), step)));
        }
        event.getDispatcher().register(root);
    }

    private static int run(CommandSourceStack source, String step) {
        var level = source.getLevel();
        var owner = FakePlayerFactory.get(level, new GameProfile(FirstStepsTest.OWNER, "FrontierTest"));
        boolean start = step.equals("hire") || step.equals("reload");
        try {
            var core = FirstStepsTest.core(level);
            var pos = core.getBlockPos();
            owner.setPos(Vec3.atCenterOf(pos.offset(0, 0, -4)));
            if (start) {
                check(level.players().isEmpty(), "requires an empty test server");
                boolean seed = step.equals("hire");
                check(IntegratedEconomyTest.run(source, seed, 191) == 1, "shared economy");
                if (seed) hire(level, owner, core);
                else {
                    verify(level, owner, core, null);
                    StandCalendar.set(level, 10600);
                }
                // FakePlayerFactory alone does not satisfy the proximity check. Expose this observer
                // only during the route window, without creating a network connection or moving the NPC.
                level.players().add(owner);
            } else {
                check(level.players().contains(owner), "missing route observer");
                verify(level, owner, core, step.equals("save") ? Activity.WORK : Activity.LEISURE);
            }
            String result = "FRONTIER JOINT " + step + " PASS tick=" + level.getGameTime()
                    + " process=" + PROCESS + " " + details(level, core, owner);
            System.out.println(result);
            source.sendSuccess(() -> Component.literal(result), false);
            return 1;
        } catch (Exception failure) {
            failure.printStackTrace();
            level.players().remove(owner);
            source.sendFailure(Component.literal("ASSERTFAIL FRONTIER JOINT " + step + " " + failure));
            return 0;
        } finally {
            if (!start) level.players().remove(owner);
        }
    }

    static String outfit(ServerLevel level,UUID id,String job) {
        var npc=level.getEntity(id);
        check(npc!=null && id.equals(npc.getUUID()) && BuiltInRegistries.ENTITY_TYPE.getKey(npc.getType())
                .equals(ResourceLocation.parse("easy_npc:humanoid")),"Classic identity "+id);
        var tag=npc.saveWithoutId(new CompoundTag()).getCompound("SkinData");
        var texture=tag.getString("Texture");
        check("RESOURCE_LOCATION".equals(tag.getString("Type")) && !tag.getBoolean("DisableLayers")
                && texture.startsWith("frontier:textures/entity/humanoid/wardrobe/")
                && texture.endsWith("/"+job+".png"),"Classic outfit "+job+" "+tag);
        return texture.substring(0,texture.lastIndexOf('/'));
    }

    private static void hire(ServerLevel level, ServerPlayer owner, FactoriaCoreBlockEntity core) {
        var pos = core.getBlockPos();
        var foot = pos.offset(-6, -1, -5);
        var work = pos.offset(-5, -1, 5);
        var leisure = pos.offset(4, -1, 5);
        var cash = pos.offset(-7, -1, 0);
        var bed = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST);
        level.setBlock(foot, bed.setValue(BedBlock.PART, BedPart.FOOT), Block.UPDATE_CLIENTS);
        level.setBlock(foot.east(), bed.setValue(BedBlock.PART, BedPart.HEAD), Block.UPDATE_CLIENTS);
        level.setBlock(work, Blocks.BARREL.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(leisure, Blocks.OAK_PLANKS.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(cash, Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
        var chest = (ChestBlockEntity) level.getBlockEntity(cash);
        chest.setItem(0, new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("numismatics:cog")), 3));
        chest.setChanged();
        var context = SettlementService.context(owner, pos, true);
        SettlementService.registerHome(context, foot);
        SettlementService.bindTreasury(context, cash);
        var vacancy = SettlementService.vacancy(context, "artisan", foot, work);
        var npc = SettlementService.invite(context, vacancy.id());
        String identity=outfit(level,npc,"applicant");
        SettlementService.hire(context, npc);
        check(identity.equals(outfit(level,npc,"artisan")),"face changed on hire");
        ResidentRoutines.configure(context, ResidentRoutineData.PointKind.LEISURE, leisure);
        var account = SettlementPayroll.get(level).account(npc);
        check(account.paidTotal() == 0 && SettlementService.balance(context) == 192, "free hire day");
        var expected = new CompoundTag();
        expected.putString("FrontierFace",identity);
        expected.putString("FrontierNpcType", "easy_npc:humanoid");
        expected.putUUID("Process", PROCESS);
        expected.putUUID("Resident", npc);
        expected.putUUID("Vacancy", vacancy.id());
        expected.putLong("DueDay", account.settledDay() + 1);
        expected.put("Visit", visit(level, core));
        core.getPersistentData().put(KEY, expected);
        core.setChanged();
        // Advance the frozen TFC clock across midnight without ticking the trader through the night.
        StandCalendar.set(level, 8000);
        StandCalendar.set(level, 2000);
    }

    private static CompoundTag visit(ServerLevel level, FactoriaCoreBlockEntity core) {
        var data = core.saveCustomOnly(level.registryAccess());
        var result = new CompoundTag();
        result.put("Active", data.getList("ActiveNpcs", Tag.TAG_COMPOUND).copy());
        var receipts = data.getList("TradeReceipts", Tag.TAG_COMPOUND);
        check(receipts.size() == 3, "three receipts");
        for (int i = 0; i < receipts.size(); i++) {
            var row = receipts.getCompound(i);
            String key = "Slot" + row.getInt("Slot");
            check(!result.contains(key) && row.getInt("Uses") == 3, "unique exhausted slots");
            result.put(key, row.copy());
        }
        return result;
    }

    private static void verify(ServerLevel level, ServerPlayer owner, FactoriaCoreBlockEntity core, Activity route) {
        var pos = core.getBlockPos();
        var expected = core.getPersistentData().getCompound(KEY);
        check(expected.getUUID("Process").equals(PROCESS) == (route == Activity.WORK), "process boundary");
        var npc = expected.getUUID("Resident");
        var trader = core.activeNpcs().getFirst().uuid();
        check(core.turnover() == 200 && expected.getCompound("Visit").equals(visit(level, core)), "visit, slots and actions");
        var claim = MarketStallRegistry.get(level).claimForNpc(trader);
        var intent = VisitorRecoveryRegistry.get(level).get(trader);
        check(claim != null && claim.corePos().equals(pos) && claim.stallPos().equals(core.activeNpcs().getFirst().stallPos())
                && intent != null && !intent.retiring() && claim.stallPos().equals(intent.stall()), "live stall");
        var context = SettlementService.context(owner, pos, true);
        var town = context.town();
        check(town.residents().size() == 1 && town.vacancies().size() == 1 && town.homes().size() == 1
                && town.resident(npc).phase() == SettlementRoster.Phase.HIRED
                && town.resident(npc).vacancy().equals(expected.getUUID("Vacancy")), "one original hire");
        // A pre-Classic fixture lacks this marker. Both original UUIDs must keep its exact type.
        String model = expected.contains("FrontierNpcType") ? "easy_npc:humanoid" : "easy_npc:villager";
        if (expected.contains("FrontierNpcType")) check(model.equals(expected.getString("FrontierNpcType")), "fixture model");
        if (expected.contains("FrontierFace"))
            check(expected.getString("FrontierFace").equals(outfit(level,npc,"artisan")),"face changed on reload");
        var nearby = new java.util.ArrayList<UUID>();
        for (var e : level.getEntitiesOfClass(LivingEntity.class, new AABB(pos).inflate(32))) {
            String type = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
            if (!type.equals("easy_npc:villager") && !type.equals("easy_npc:humanoid")) continue;
            check(model.equals(type), "expected " + model + " for " + e.getUUID() + ", found " + type);
            nearby.add(e.getUUID());
        }
        check(nearby.size() == 2 && !trader.equals(npc) && nearby.containsAll(List.of(npc, trader)), "NPC census " + nearby);
        for (var id : nearby) {
            var identity = new VisitorIdentity(id, core.owner(), level.dimension().location().toString(), pos);
            var handle = EasyNpcBridge.find(id, level).handle();
            check(handle != null && EasyNpcBridge.owned(identity, level, handle)
                    && EasyNpcBridge.entity(handle) == level.getEntity(id), "live marked entity " + id);
        }
        var ledger = SettlementPayroll.get(level);
        var account = ledger.account(npc);
        check(!ledger.held(town.core()) && account.status() == SettlementPayroll.Status.OPEN
                && account.settledDay() == expected.getLong("DueDay") && account.settledDay() == Math.floorDiv(level.getDayTime(), 24000L)
                && account.paidTotal() == 64 && account.owed() == 0 && ledger.paidTotal(town.core()) == 64
                && SettlementService.balance(context) == 128, "one debit with enough coins for a second");
        var proof = TreasuryReceipts.read(PayrollReceipts.read(level, BlockPos.of(town.treasury())), town.core());
        check(proof != null && SettlementPayroll.readSnapshot(proof).equals(ledger.snapshot(town.core(), town.owner())),
                "chunk receipt matches ledger");
        var routines = ResidentRoutineData.get(level);
        var obs = routines.observation(npc);
        var leisure = pos.offset(4, -1, 5);
        check(!routines.quarantined() && routines.places(town.core(), town.owner()).leisure().pos() == leisure.asLong()
                && obs != null && obs.phase().equals(ResidentRoutinePolicy.get().phase(level.getDayTime())), "routine anchors");
        if (route == null) return; // Server has no observer yet. The next command must prove a fresh arrival.
        var anchor = route == Activity.WORK ? pos.offset(-5, -1, 5) : leisure;
        check(obs.phase().activity() == route && obs.state() == ResidentRoutinePolicy.State.ARRIVED && obs.target() != null
                && obs.retry().requests() > 0 && BlockPos.of(obs.target()).distManhattan(anchor) == 1
                && level.getEntity(npc).position().distanceToSqr(Vec3.atBottomCenterOf(BlockPos.of(obs.target()))) <= 2.25,
                "physical arrival " + obs);
    }

    private static String details(ServerLevel level, FactoriaCoreBlockEntity core, ServerPlayer owner) {
        var context = SettlementService.context(owner, core.getBlockPos(), false);
        var resident = context.town().residents().getFirst();
        var account = SettlementPayroll.get(level).account(resident.npc());
        var obs = ResidentRoutineData.get(level).observation(resident.npc());
        return "resident=" + resident.npc() + " vacancy=" + resident.vacancy() + " trader=" + core.activeNpcs().getFirst().uuid()
                + " turnover=" + core.turnover() + " settled=" + account.settledDay() + " paid=" + account.paidTotal()
                + " treasury=" + SettlementService.balance(context) + " route=" + (obs == null ? "-" : obs.phase().activity() + "/" + obs.state());
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
