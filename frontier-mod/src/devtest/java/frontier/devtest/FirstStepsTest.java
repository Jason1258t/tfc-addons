package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.FactoriaCoreBlockEntity;
import frontier.FactoriaCoreMenu;
import frontier.MarketZoneRegistry;
import frontier.PlannerService;
import frontier.FactoriaCoreBlockEntity.ActiveNpc;
import frontier.FormedBlock;
import frontier.Frontier;
import frontier.MarketZone;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Сценарий первых шагов на полном сервере сборки: реальные рецепты, установка игроком, данные и рестарт. */
@EventBusSubscriber(modid = "frontier_devtest")
public final class FirstStepsTest {
    public static final UUID OWNER = UUID.fromString("342eb62c-692d-45cf-b49d-1e728dc93d83");
    public static final UUID NPC = UUID.fromString("4c92ac02-e54e-452d-836c-954abfa15f04");
    private static final GameProfile PROFILE = new GameProfile(OWNER, "FrontierTest");

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontiertest").requires(src -> src.hasPermission(2))
                .then(Commands.literal("guide01").executes(c -> guide(c.getSource())))
                .then(Commands.literal("build").executes(c -> run(c.getSource(), true, false)))
                .then(Commands.literal("check").executes(c -> run(c.getSource(), false, false)))
                .then(Commands.literal("negative").executes(c -> run(c.getSource(), false, true))));
    }

    /** Observe the loaded recipes without building the historical pavilion or modifying the world. */
    private static int guide(CommandSourceStack src) {
        try {
            var level = src.getLevel();
            String plank = "tfc:wood/planks/oak", rod = "tfc:metal/rod/wrought_iron", paper = "minecraft:paper";
            String frame = "frontier:factoria_frame", copper = "tfc:metal/sheet/copper";
            check(SupplyTest.item(plank).is(net.minecraft.tags.ItemTags.PLANKS), "oak absent from minecraft:planks");
            craft(level, "factoria_frame", 3, 3, plank, plank, plank, rod, "", rod, plank, plank, plank);
            craft(level, "factoria_core", 3, 3, rod, paper, rod, plank, frame, plank, plank, plank, plank);
            craft(level, "market_planner", 3, 3, "", paper, "", paper, rod, paper, "", paper, "");
            craft(level, "mailbox", 3, 3, plank, plank, plank, copper, "", copper, "", frame, "");
            for (String id : List.of("tfc:rope", "tfc:ceramic/bowl", "tfc:food/carrot", "tfc:food/cabbage"))
                check(BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(id)), "missing item " + id);
            String marker = "FRONTIER GUIDE01 recipes=frame,core,planner,mailbox oak=planks registry=rope,bowl,carrot,cabbage";
            System.out.println(marker);
            src.sendSuccess(() -> Component.literal(marker), false);
            return 1;
        } catch (RuntimeException | AssertionError error) {
            System.out.println("ASSERTFAIL FRONTIER GUIDE01 " + error);
            src.sendFailure(Component.literal("ASSERTFAIL FRONTIER GUIDE01 " + error.getMessage()));
            return 0;
        }
    }

    private static int run(CommandSourceStack src, boolean build, boolean negative) {
        try {
            ServerLevel level = src.getLevel();
            if (build) build(level);
            FactoriaCoreBlockEntity core = core(level);
            if (negative) {
                // Заведомо неверное ожидание доказывает, что контроль действительно обнаруживает ошибку.
                check(core.turnover() == 999, "отрицательный контроль: оборот отличается от ожидаемого");
            } else verify(level, core);
            src.sendSuccess(() -> Component.literal("FRONTIER FIRST STEPS PASS: рецепты, владелец, площадь, NPC, оборот, расписание, сформированность"), false);
            return 1;
        } catch (Throwable error) {
            System.out.println("ASSERTFAIL FRONTIER FIRST STEPS FAIL: " + error.getMessage());
            src.sendFailure(Component.literal("FRONTIER FIRST STEPS FAIL: " + error.getMessage()));
            return 0;
        }
    }

    public static BlockPos position(ServerLevel level) {
        return level.getSharedSpawnPos().above(5);
    }

    private static void build(ServerLevel level) {
        BlockPos pos = position(level);
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            level.setChunkForced((pos.getX() >> 4) + x, (pos.getZ() >> 4) + z, true);
        }
        for (BlockPos p : BlockPos.betweenClosed(pos.offset(-8, -2, -8), pos.offset(8, 4, 8))) {
            level.setBlock(p, p.getY() == pos.getY() - 2 ? Blocks.SMOOTH_STONE.defaultBlockState()
                    : Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
        // Входы — реальные предметы TFC; RecipeManager уже применил скрипты KubeJS и теги сборки.
        ItemStack frames = new ItemStack(Frontier.FRAME_ITEM.get(), 0);
        for (int i = 0; i < 5; i++) frames.grow(craft(level, "factoria_frame", 3, 3,
                "tfc:wood/planks/oak", "tfc:wood/planks/oak", "tfc:wood/planks/oak",
                "tfc:metal/rod/wrought_iron", "", "tfc:metal/rod/wrought_iron",
                "tfc:wood/planks/oak", "tfc:wood/planks/oak", "tfc:wood/planks/oak").getCount());
        ItemStack roofs = new ItemStack(Frontier.ROOF_ITEM.get(), 0);
        for (int i = 0; i < 3; i++) roofs.grow(craft(level, "factoria_roof", 3, 2,
                "tfc:burlap_cloth", "tfc:burlap_cloth", "tfc:burlap_cloth",
                "tfc:metal/rod/wrought_iron", "", "tfc:metal/rod/wrought_iron").getCount());
        ItemStack coreStack = craft(level, "factoria_core", 3, 3,
                "tfc:metal/rod/wrought_iron", "minecraft:paper", "tfc:metal/rod/wrought_iron",
                "tfc:wood/planks/oak", "frontier:factoria_frame", "tfc:wood/planks/oak",
                "tfc:wood/planks/oak", "tfc:wood/planks/oak", "tfc:wood/planks/oak");
        ItemStack stall = craft(level, "market_stall", 3, 3,
                "tfc:burlap_cloth", "tfc:burlap_cloth", "tfc:burlap_cloth",
                "", "frontier:factoria_frame", "",
                "frontier:factoria_frame", "frontier:factoria_frame", "frontier:factoria_frame");
        ItemStack planner = craft(level, "market_planner", 3, 3,
                "", "minecraft:paper", "",
                "minecraft:paper", "tfc:metal/rod/wrought_iron", "minecraft:paper",
                "", "minecraft:paper", "");
        check(planner.is(Frontier.MARKET_PLANNER.get()) && planner.getCount() == 1, "рецепт планировщика рынка");
        frames.shrink(5); // Один каркас ушёл в ядро, ещё четыре — в лавку.
        var player = FakePlayerFactory.get(level, PROFILE);
        player.setPos(Vec3.atCenterOf(pos.offset(0, 0, -4)));
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            place(level, pos.offset(x, -1, z), frames.split(1));
            place(level, pos.offset(x, 1, z), roofs.split(1));
        }
        for (int x : new int[] {-1, 1}) for (int z : new int[] {-1, 1}) {
            place(level, pos.offset(x, 0, z), frames.split(1));
        }
        place(level, pos, coreStack);
        place(level, pos.offset(5, -1, 0), stall);
        FactoriaCoreBlockEntity core = core(level);
        check(core.canManage(player), "установивший ядро игрок — владелец");
        var stranger = FakePlayerFactory.get(level, new GameProfile(UUID.fromString("5e8a1064-b0cc-479e-a538-36e5ac4a0fea"), "Stranger"));
        check(!core.canManage(stranger), "посторонний не управляет ядром");
        check(core.isFormed(), "23 части сформированы");
        BlockPos gap = pos.east();
        level.setBlock(gap, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
        check(!core.refresh(), "занятая клетка воздуха ломает форму");
        level.setBlock(gap, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        check(core.refresh(), "после очистки форма восстановлена");
        MarketZone zone = zone(pos);
        BlockPos first = new BlockPos(zone.minX(), zone.y(), zone.minZ());
        BlockPos last = new BlockPos(zone.maxX(), zone.y(), zone.maxZ());
        PlannerService.useOnBlock(level, stranger, pos, false);
        PlannerService.useOnBlock(level, stranger, first, false);
        PlannerService.useOnBlock(level, stranger, last, false);
        check(core.marketZone() == null, "посторонний не привязал планировщик");
        PlannerService.useOnBlock(level, player, pos, false);
        PlannerService.useOnBlock(level, player, first, false);
        PlannerService.useOnBlock(level, player, last.above(), false);
        check(core.marketZone() == null, "углы на разных Y не приняты");
        PlannerService.useOnBlock(level, player, last, false);
        check(zone.equals(core.marketZone()) && zone.equals(MarketZoneRegistry.get(level).zoneAt(pos)), "валидная разметка и реестр");
        PlannerService.useOnBlock(level, stranger, pos, true);
        check(zone.equals(core.marketZone()), "чужая зона не сброшена");
        // Отказ в GUI, включая специально вызванный серверный обработчик.
        stranger.setPos(Vec3.atCenterOf(pos.offset(0, 0, -3)));
        var deniedMenu = new FactoriaCoreMenu(1, stranger.getInventory(), pos);
        check(!deniedMenu.clickMenuButton(stranger, FactoriaCoreMenu.ACTION_CLEAR_ZONE), "сервер отклоняет чужую кнопку");
        player.setPos(Vec3.atCenterOf(pos.offset(0, 0, -3)));
        var ownerMenu = new FactoriaCoreMenu(2, player.getInventory(), pos);
        check(ownerMenu.clickMenuButton(player, FactoriaCoreMenu.ACTION_REFRESH), "владелец имеет право проверить сборку");
        check(ownerMenu.clickMenuButton(player, FactoriaCoreMenu.ACTION_CLEAR_ZONE) && core.marketZone() == null, "владелец может очистить площадь");
        PlannerService.useOnBlock(level, player, pos, false);
        PlannerService.useOnBlock(level, player, first, false);
        PlannerService.useOnBlock(level, player, last, false);
        check(zone.equals(core.marketZone()), "разметка после сброса работает");
        BlockPos secondPos = pos.offset(12, 0, 0);
        // Проверка пересечения реального реестра без присвоения владельца через /setblock.
        level.setBlock(secondPos, Frontier.FACTORIA_CORE.get().defaultBlockState(), Block.UPDATE_ALL);
        var second = (FactoriaCoreBlockEntity) level.getBlockEntity(secondPos);
        check(second.owner() == null, "ядро из setblock без владельца");
        rejected(() -> MarketZoneRegistry.get(level).claim(secondPos, zone));
        check(zone.equals(MarketZoneRegistry.get(level).zoneAt(pos)) && MarketZoneRegistry.get(level).zoneAt(secondPos) == null, "пересечение не изменило реестр");
        level.setBlock(secondPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        PlannerService.clearSession(player.getUUID());
        PlannerService.clearSession(stranger.getUUID());
        core.setActiveNpcs(List.of(new ActiveNpc(NPC, "trader_supplier", 100, 24000, pos.offset(5, -1, 0))));
        core.setTurnover(37);
        core.setSchedule(48000, 12000);
        verifyInvalidData(level, core);
        level.setDefaultSpawnPos(level.getSharedSpawnPos(), 0);
    }

    private static ItemStack craft(ServerLevel level, String name, int width, int height, String... ids) {
        List<ItemStack> stacks = new ArrayList<>();
        for (String id : ids) {
            ItemStack stack = id.isEmpty() ? ItemStack.EMPTY : new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id)));
            check(id.isEmpty() || !stack.isEmpty(), "вход рецепта существует: " + id);
            stacks.add(stack);
        }
        CraftingInput input = CraftingInput.of(width, height, stacks);
        var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level)
                .orElseThrow(() -> new IllegalStateException("рецепт недоступен: " + name));
        check(recipe.id().equals(ResourceLocation.fromNamespaceAndPath("frontier", name)), "рецепт не перехвачен другим модом: " + name);
        ItemStack result = recipe.value().assemble(input, level.registryAccess());
        check(BuiltInRegistries.ITEM.getKey(result.getItem()).equals(ResourceLocation.fromNamespaceAndPath("frontier", name)),
                "выход крафта: " + name);
        check(result.getCount() == (name.equals("factoria_frame") ? 4 : name.equals("factoria_roof") ? 3 : 1), "число предметов: " + name);
        return result;
    }

    private static void place(ServerLevel level, BlockPos pos, ItemStack stack) {
        var player = FakePlayerFactory.get(level, PROFILE);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        var context = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, stack, hit);
        check(stack.getItem() instanceof BlockItem, "предмет блока");
        check(((BlockItem) stack.getItem()).place(context).consumesAction(), "установка предметом: " + pos.toShortString());
    }

    public static MarketZone zone(BlockPos pos) {
        return new MarketZone(pos.getX() + 3, pos.getY() - 2, pos.getZ() - 3, pos.getX() + 8, pos.getZ() + 2);
    }

    public static FactoriaCoreBlockEntity core(ServerLevel level) {
        if (!(level.getBlockEntity(position(level)) instanceof FactoriaCoreBlockEntity core)) throw new IllegalStateException("ядро не найдено");
        return core;
    }

    public static void verify(ServerLevel level, FactoriaCoreBlockEntity core) {
        verify(level, core, 48000, 12000);
    }

    static void verify(ServerLevel level, FactoriaCoreBlockEntity core, long traderAt, long guestAt) {
        BlockPos pos = position(level);
        check(core.owner() != null && core.owner().equals(OWNER), "UUID владельца");
        check(zone(pos).equals(core.marketZone()), "координаты площади");
        check(core.activeNpcs().equals(List.of(new ActiveNpc(NPC, "trader_supplier", 100, 24000, pos.offset(5, -1, 0)))), "данные NPC и лавки");
        check(core.turnover() == 37 && core.nextTraderAt() == traderAt && core.nextGuestAt() == guestAt,
                "оборот и расписание: " + core.turnover() + "/" + core.nextTraderAt() + "/" + core.nextGuestAt() + " at " + level.getGameTime());
        check(level.getBlockState(pos).getValue(FormedBlock.FORMED), "сформированность после загрузки");
        check(zone(pos).equals(MarketZoneRegistry.get(level).zoneAt(pos)), "реестр площади пережил перезапуск");
        check(core.getUpdatePacket() != null && core.getUpdateTag(level.registryAccess()).hasUUID("Owner"), "пакет и начальный тег синхронизации");
    }

    private static void verifyInvalidData(ServerLevel level, FactoriaCoreBlockEntity core) {
        var copy = new FactoriaCoreBlockEntity(core.getBlockPos(), core.getBlockState());
        CompoundTag valid = core.saveCustomOnly(level.registryAccess());
        copy.loadCustomOnly(valid, level.registryAccess());
        check(copy.owner().equals(core.owner()) && copy.marketZone().equals(core.marketZone())
                && copy.activeNpcs().equals(core.activeNpcs()) && copy.turnover() == 37, "roundtrip NBT");
        copy.loadCustomOnly(new CompoundTag(), level.registryAccess());
        check(copy.owner() == null && copy.marketZone() == null && copy.activeNpcs().isEmpty() && copy.turnover() == 0, "старое ядро без данных");
        CompoundTag corrupt = valid.copy();
        corrupt.putString("Owner", "invalid");
        corrupt.getCompound("MarketZone").putInt("MaxX", Integer.MAX_VALUE);
        ListTag npcs = new ListTag();
        CompoundTag missingUuid = new CompoundTag();
        missingUuid.putString("Role", "guest");
        npcs.add(missingUuid);
        npcs.add(valid.getList("ActiveNpcs", 10).getCompound(0).copy());
        npcs.add(valid.getList("ActiveNpcs", 10).getCompound(0).copy());
        corrupt.put("ActiveNpcs", npcs);
        corrupt.putLong("Turnover", -37);
        corrupt.putLong("NextTraderAt", -1);
        copy.loadCustomOnly(corrupt, level.registryAccess());
        check(copy.owner() == null && copy.marketZone() == null && copy.activeNpcs().size() == 1
                && copy.turnover() == 0 && copy.nextTraderAt() == 0, "повреждённые записи пропущены, дубликат UUID удалён");
        rejected(() -> core.setTurnover(-1));
        rejected(() -> core.setSchedule(-1, 0));
        rejected(() -> new MarketZone(0, 0, 0, 2, 3));
        rejected(() -> new ActiveNpc(NPC, "guest", 5, 4, null));
        rejected(() -> core.setActiveNpcs(List.of(core.activeNpcs().getFirst(), core.activeNpcs().getFirst())));
        rejected(() -> core.setMarketZone(new MarketZone(Integer.MAX_VALUE - 4, 0, 0, Integer.MAX_VALUE, 4)));
        try {
            core.activeNpcs().clear();
            throw new IllegalStateException("список NPC изменяется снаружи");
        } catch (UnsupportedOperationException expected) { }
        check(core.turnover() == 37 && core.activeNpcs().size() == 1 && zone(core.getBlockPos()).equals(core.marketZone()), "отказ не изменил данные ядра");
    }

    private static void rejected(Runnable mutation) {
        try {
            mutation.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new IllegalStateException("некорректные данные были приняты");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
