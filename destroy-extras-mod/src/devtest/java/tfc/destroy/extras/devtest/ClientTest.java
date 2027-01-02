package tfc.destroy.extras.devtest;

import dev.emi.emi.api.EmiApi;
import dev.emi.emi.api.recipe.EmiRecipeCategory;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.common.Internal;
import net.createmod.ponder.foundation.PonderIndex;
import net.createmod.ponder.foundation.ui.PonderUI;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.compat.ponder.DestroyExtrasPonder;
import tfc.destroy.extras.electrolyzer.MembraneElectrolyzerBlock;
import tfc.stand.scene.Scene;
import tfc.destroy.extras.uv.VatUvLampBlock;
import net.minecraft.world.level.block.Blocks;

/**
 * Автоматический клиентский прогон JEI, EMI/Jemi и Ponder с настоящими экранами и скриншотами, собранная машина на
 * площадке общей заготовки сцены (src/devtest/java/tfc/stand/scene). На стенде — stand_submit scene=destroy-extras.
 */
public final class ClientTest {
    private final Scene scene;
    /** Ячейка машины: середина площадки, на 1 выше пола, машина лицом на юг */
    private BlockPos cell;

    public ClientTest() {
        String requested = Scene.requested();
        if ("industry-board".equals(requested) || "industry-board-pages".equals(requested)) {
            scene = new Scene(requested);
            scene.ticks(600).client("EMI ручная маска", () -> BoardPages.mask(scene))
                .ticks(30).client("Окно маски", () -> check("Открыта маска", recipeScreen())).shot("mask-l1")
                .client("Закрыть рецепт маски", () -> mc().setScreen(null))
                .ticks(10).client("EMI оборот раствора", () -> {
                    if ("industry-board-pages".equals(requested)) BoardPages.showReturn(scene);
                    else BoardPages.regeneration(scene);
                })
                .ticks(30).client("Окно возврата", () -> check("Открыт возврат", recipeScreen())).shot("return-l1")
                .client("Закрыть возврат", () -> mc().setScreen(null));
            Scene.launch(scene::start);
            return;
        }
        if ("industry-process".equals(requested)) {
            scene = new Scene(requested);
            scene.ticks(600).client("JEI химические процессы", () -> {
                jei("chemical_process");
                ProcessPages.check(scene);
            });
            scene.ticks(30).client("Окно химических процессов", () -> check("Открыты процессы", recipeScreen()))
                .shot("chemical-process").client("Закрыть процессы", () -> mc().setScreen(null));
            Scene.launch(scene::start);
            return;
        }
        if ("industry-wave".equals(requested)) {
            scene = IndustryScene.create();
            for (String id : List.of("centrifuge", "column")) {
                scene.client("JEI " + id, () -> {
                    jei(id);
                    IndustryScene.checkRecipes(scene, id);
                });
                scene.ticks(30).client("окно JEI " + id, () -> check("открыт список " + id, recipeScreen()))
                    .shot("jei-" + id).client("закрыть JEI", () -> mc().setScreen(null));
                scene.client("Показать пример разделения смеси " + id, () -> showFractions(id));
                scene.ticks(25).client("Окно фракций " + id, () -> check("Открыт пример " + id, recipeScreen()))
                    .shot("fractions-" + id).client("Закрыть пример", () -> mc().setScreen(null));
            }
            scene.client("Проверить рецепты анализатора", () -> {
                var manager = EmiApi.getRecipeManager();
                var category = manager.getCategories().stream()
                    .filter(c -> DestroyExtras.rl("chemical_process").equals(c.getId())).findFirst().orElseThrow();
                for (var entry : tfc.destroy.extras.fluids.ProcessFraction.values()) {
                    if (entry.molecule() == null) continue;
                    var id = BuiltInRegistries.FLUID.getKey(entry.fluid());
                    var matches = manager.getRecipes(category).stream()
                        .filter(r -> r.getOutputs().stream().anyMatch(f -> id.equals(f.getId()))).toList();
                    check("Анализатор EMI " + id, matches.size() == 1);
                    if (matches.size() == 1 && id.getPath().equals("ethanol")) EmiApi.displayRecipe(matches.getFirst());
                }
            });
            scene.ticks(25).client("Окно анализатора", () -> check("Открыт этанол", recipeScreen()))
                .shot("analysis-ethanol").client("Закрыть анализатор", () -> mc().setScreen(null));
            Scene.launch(scene::start);
            return;
        }
        if ("vat-uv".equals(requested)) {
            scene = new Scene("vat-uv");
            NeoForge.EVENT_BUS.addListener(this::screen);
            return;
        }
        if ("metallurgy".equals(requested)) {
            scene = new Scene("metallurgy");
            scene.ticks(600).client("JEI металлургия", () -> {
                jei("metallurgy");
                var manager = Internal.getJeiRuntime().getRecipeManager();
                var type = manager.getRecipeType(DestroyExtras.rl("metallurgy")).orElseThrow();
                check("JEI: все рецепты процессора", manager.createRecipeLookup(type).get().count() == BoardPages.metallurgyIds().size());
            });
            scene.ticks(35).client("окно JEI", () -> check("открыт список JEI", recipeScreen())).shot("jei");
            scene.client("EMI металлургия", () -> {
                mc().setScreen(null);
                emi("metallurgy");
                var manager = EmiApi.getRecipeManager();
                var category = manager.getCategories().stream()
                    .filter(v -> DestroyExtras.rl("metallurgy").equals(v.getId())).findFirst().orElseThrow();
                check("EMI: все рецепты процессора", manager.getRecipes(category).size() == BoardPages.metallurgyIds().size());
            });
            scene.ticks(35).client("окно EMI", () -> check("открыт список EMI", recipeScreen())).shot("emi");
            scene.client("закрыть рецепты", () -> mc().setScreen(null));
            Scene.launch(scene::start);
            return;
        }
        if ("fluid-interface".equals(requested)) {
            scene = FluidInterfaceScene.create();
            Scene.launch(scene::start);
            return;
        }
        if ("electrolyzer-feedback".equals(requested) || "electrolyzer-feedback-negative".equals(requested)
            || "electrolyzer-feedback-diagnostic".equals(requested)) {
            ElectrolyzerFeedbackScene.prepareAudio();
            scene = ElectrolyzerFeedbackScene.create(requested);
            NeoForge.EVENT_BUS.addListener(this::screen);
            return;
        }
        if ("etching-full-cycle".equals(requested)) {
            scene = new Scene("etching-full-cycle").area(36, 16);
            scene.server("независимые состояния и регрессия ванны", c ->
                EtchingBathTest.run(c.level(), c.at(-10, 0, 0), c.player()));
            scene.server("сборка полного цикла", c -> {
                DestroyExtrasTest.sceneOrigin(c.origin());
                M10Test.sceneOrigin(c.origin());
                run(c, "time set day",
                    "destroyextratest build", "destroyextratest power 300", "destroyextratest m10build");
            });
            scene.ticks(600).server("газы из электролизёра", c -> run(c, "destroyextratest report", "destroyextratest m10gas"));
            scene.ticks(60).server("хлор через стенку чана", c -> run(c, "destroyextratest m10chlorine"));
            scene.gui(false).camera(0, 2, 10, 7, 145, 25).shot("electrolysis");
            scene.ticks(1200).server("вода в чан", c -> run(c, "destroyextratest m10status", "destroyextratest m10water 1000"));
            scene.ticks(60).server("вторая порция воды", c -> run(c, "destroyextratest m10water 1000"));
            scene.ticks(300).server("семь железных пыли", c -> run(c, "destroyextratest m10iron 7"));
            scene.ticks(400).server("состав готового раствора", c -> run(c, "destroyextratest m10status"));
            scene.camera(20, 5, 23, 8, 145, 30).shot("vat-solution");
            scene.server("раствор из дна чана в ванну", c -> run(c, "destroyextratest m10etch"));
            scene.camera(20, 0.6, 15, 3, 145, 35).shot("bath-input");
            scene.ticks(500).server("получена плата L1", c -> run(c, "destroyextratest m10assert"));
            scene.camera(20, 0.6, 15, 3, 35, 40).shot("finished-board");
            scene.server("диагностика слабого раствора без комплекта", c -> {
                var bath = (tfc.destroy.extras.etching.EtchingBathBlockEntity) c.level().getBlockEntity(c.at(20, 0, 15));
                bath.input.setFluid(EtchingBathTest.solution(250, .01f));
                for (int slot : tfc.destroy.extras.etching.EtchingBathBlockEntity.BOARD_SLOTS) bath.items.setStackInSlot(slot, ItemStack.EMPTY);
                bath.items.setStackInSlot(1, ItemStack.EMPTY);
                c.player().setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new ItemStack(com.simibubi.create.AllItems.GOGGLES.get()));
                c.player().setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                scene.check("слабый раствор определяется без платы", bath.solutionState() == tfc.destroy.extras.etching.EtchingBathBlockEntity.PartState.LOW_IRON);
            });
            scene.until("состояния неполного комплекта пришли клиенту", 200, () ->
                mc().level.getBlockEntity(scene.origin().offset(20, 0, 15)) instanceof tfc.destroy.extras.etching.EtchingBathBlockEntity bath
                    && bath.solutionState() == tfc.destroy.extras.etching.EtchingBathBlockEntity.PartState.LOW_IRON
                    && bath.maskState() == tfc.destroy.extras.etching.EtchingBathBlockEntity.PartState.MISSING
                    && bath.boardState(0) == tfc.destroy.extras.etching.EtchingBathBlockEntity.PartState.MISSING);
            scene.gui(true).camera(20, 0.6, 15, 2.5, 35, 40).ticks(80).shot("diagnostics");
            NeoForge.EVENT_BUS.addListener(this::screen);
            return;
        }
        if ("etching-bath".equals(requested)) {
            scene = new Scene("etching-bath");
            scene.server("проверка ванны, жидкостей, ПКМ и механической руки", c -> {
                cell = c.at(0, 1, 0);
                EtchingBathTest.run(c.level(), cell, c.player());
            });
            scene.until("синхронизация раствора и четырёх плат", 600, () ->
                mc().level.getBlockEntity(cell) instanceof tfc.destroy.extras.etching.EtchingBathBlockEntity bath
                    && bath.input.getFluidAmount() == 3000 && !bath.items.getStackInSlot(5).isEmpty());
            scene.client("все предметы аддона доступны в креативе", () -> {
                net.minecraft.world.item.CreativeModeTabs.tryRebuildTabContents(
                    mc().level.enabledFeatures(), true, mc().level.registryAccess());
                var search = net.minecraft.world.item.CreativeModeTabs.searchTab();
                for (var entry : net.minecraft.core.registries.BuiltInRegistries.ITEM.entrySet()) {
                    if (entry.getKey().location().getNamespace().equals(DestroyExtras.MOD_ID))
                        check("поиск креатива: " + entry.getKey().location(), search.contains(new ItemStack(entry.getValue())));
                }
            });
            scene.gui(false).camera(0, 1.5, 0, 2.6, 150, 25).shot("etching-four-boards");
            scene.camera(0, 1.2, 0, 2.3, 35, 65).shot("etching-solution");
            NeoForge.EVENT_BUS.addListener(this::screen);
            return;
        }
        if ("gas-hardware-art".equals(requested)) {
            scene = new Scene("gas-hardware-art");
            NeoForge.EVENT_BUS.addListener(this::screen);
            return;
        }
        scene = new Scene("destroy-extras");
        if (requested != null && !requested.equals("destroy-extras")) return;
        System.out.println("DESTROYEXTRACLIENT INIT");
        // В dev-runtime ServiceLoader не видит service-файл exploded resources; production jar использует его штатно.
        PonderIndex.addPlugin(new DestroyExtrasPonder());
        NeoForge.EVENT_BUS.addListener(this::screen);
        // EMI ждёт JEI и переносит категории Destroy заметно дольше, чем открывается мир.
        scene.ticks(600).client("прогрев JEI и EMI", () -> jei("electrolysis"));
        scene.ticks(40).client("JEI травление", () -> jei("etching"));
        scene.ticks(25).client("скриншот JEI травления", () -> {
            check("JEI/Jemi открыл категорию травления", recipeScreen());
            shot("jei-etching");
        });
        scene.ticks(5).client("JEI электролиз", () -> jei("electrolysis"));
        scene.ticks(25).client("скриншот JEI электролиза", () -> {
            check("JEI/Jemi открыл категорию электролиза", recipeScreen());
            shot("jei-electrolysis");
        });
        scene.ticks(5).client("JEI центрифуга", () -> {
            jeiDestroy("centrifugation");
            emiDestroy("centrifugation");
        });
        scene.ticks(30).client("скриншот JEI центрифуги", () -> {
            check("JEI/Jemi открыл штатную категорию центрифуги", recipeScreen());
            shot("jei-centrifugation");
        });
        scene.ticks(5).client("EMI центрифуга", () -> {
            emiDestroy("centrifugation");
            EmiApi.getRecipeManager().getCategories().stream()
                .filter(value -> value.getId().equals(ResourceLocation.fromNamespaceAndPath("destroy", "centrifugation")))
                .findFirst().ifPresent(value -> check("EMI показывает 3 рецепта центрифуги",
                    EmiApi.getRecipeManager().getRecipes(value).size() == 3));
        });
        scene.ticks(30).client("скриншот EMI центрифуги", () -> shot("emi-centrifugation"));
        scene.ticks(5).client("EMI электролиз", () -> emi("electrolysis"));
        scene.ticks(30).client("скриншот EMI электролиза", () -> shot("emi-electrolysis"));
        scene.ticks(5).client("EMI травление", () -> emi("etching"));
        scene.ticks(25).client("скриншот EMI травления", () -> shot("emi-etching"));
        scene.ticks(5).client("поворот машины на клиенте", this::rotationChecks);
        // Окно EMI ставит одиночную игру на паузу: пока оно открыто, сервер не тикает.
        scene.client("закрыть окна", () -> mc().setScreen(null));
        scene.server("собрать электролизёр в мире", c -> {
            cell = c.at(1, 1, -5);
            ElectrolyzerRig.place(c.level(), cell, Direction.SOUTH);
            check("машина собрана в мире", ElectrolyzerRig.form(c.level(), cell, Direction.SOUTH));
        });
        scene.until("клетки машины у клиента", 600, () -> mc().level.getBlockState(cell).is(DestroyExtras.ELECTROLYZER.block().get()));
        scene.gui(false);
        scene.camera(1, 1, -5, 6, 180, 15);
        scene.client("что видит клиент", this::formedDiagnostics);
        scene.shot("formed-front");
        scene.client("очки инженера", this::goggleChecks);
        scene.camera(1, 1, -5, 7, -40, 20);
        scene.shot("formed-back");
        scene.camera(1, 1.5, -5, 5, 180, 85);
        scene.shot("formed-top");
        scene.camera(1, 1, -5, 6, 90, 14);
        scene.shot("formed-side-left");
        scene.camera(1, 1, -5, 6, -90, 14);
        scene.shot("formed-side-right");
        scene.gui(true);
        scene.server("окно машины", c -> openWindow(c));
        scene.ticks(40).client("скриншот окна машины", () -> {
            check("открыто окно электролизёра", mc().screen instanceof tfc.destroy.extras.client.ElectrolyzerScreen);
            if (mc().screen instanceof tfc.destroy.extras.client.ElectrolyzerScreen screen) {
                var menu = screen.getMenu();
                // Машина тикает: сразу переливает вход в бак смеси, поэтому сверяется сумма
                int input = menu.input.getFluidAmount() + menu.mixture.getFluidAmount();
                check("окно получило баки с сервера: вход и смесь " + input + ", католит " + menu.catholyte.getFluidAmount(),
                    input == 4000 && menu.catholyte.getFluidAmount() == 1500);
                check("окно получило мембрану: " + menu.membraneLeft(), menu.membraneLeft() == 64);
            }
            shot("formed-gui");
            mc().setScreen(null);
        });
        scene.ticks(5).client("Ponder", () -> mc().setScreen(PonderUI.of(new ItemStack(DestroyExtras.ELECTROLYZER_ITEM.get()))));
        scene.ticks(180).client("скриншот Ponder", () -> {
            check("Ponder открыт для контроллера", mc().screen instanceof PonderUI);
            shot("ponder-industrial");
        });
    }

    private void uvPanels() {
        var lamp = DestroyExtras.UV_LAMP.get();
        scene.server("Окна с накладными лампами", c -> {
            for (int x : new int[]{-1, 1}) {
                c.set(c.at(x, 0, 0), Blocks.CUT_COPPER.defaultBlockState());
                c.set(c.at(x, 1, 0), Blocks.GLASS.defaultBlockState());
                c.set(c.at(x, 1, 1), lamp.defaultBlockState());
                c.set(c.at(x, 2, 0), lamp.defaultBlockState().setValue(VatUvLampBlock.FACING, Direction.DOWN));
            }
            c.set(c.at(1, 0, 1), Blocks.REDSTONE_BLOCK.defaultBlockState());
        });
        scene.until("Клиент видит обе лампы", 600, () -> {
            var on = mc().level.getBlockState(scene.origin().offset(-1, 1, 1));
            var off = mc().level.getBlockState(scene.origin().offset(1, 1, 1));
            return on.is(lamp) && on.getValue(VatUvLampBlock.LIT) && off.is(lamp) && !off.getValue(VatUvLampBlock.LIT);
        });
        scene.client("Модели лампы", () -> {
            var missing = mc().getModelManager().getMissingModel();
            for (var state : lamp.getStateDefinition().getPossibleStates()) {
                check(state.toString(), mc().getBlockRenderer().getBlockModel(state) != missing);
            }
            check("Предмет УФ-лампы", mc().getItemRenderer().getModel(new ItemStack(lamp), mc().level, mc().player, 0) != missing);
        });
        scene.gui(false).camera(0, 1.3, 0.75, 4.1, 165, 21).shot("panels");
        scene.camera(0, 1.2, 0.3, 3.6, 8, 4).shot("windows");
    }

    private void hardwareArt() {
        var blocks = List.of(
            DestroyExtras.METALLURGY_BLOCK.get().defaultBlockState(),
            net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .get(DestroyExtras.rl("gas_tank_controller_medium")).defaultBlockState(),
            tfc.destroy.extras.gas.GasFillingStation.BLOCK.get().defaultBlockState(),
            DestroyExtras.ETCHING_BATH_BLOCK.get().defaultBlockState(),
            net.minecraft.world.level.block.Block.byItem(tfc.destroy.extras.gas.GasFillingStation.BLUE_STEEL.get()).defaultBlockState(),
            tfc.destroy.extras.gas.GasPipes.VALVE.get().defaultBlockState());
        var positions = new BlockPos[blocks.size()];
        scene.server("расставить новые блоки", ctx -> {
            for (int i = 0; i < blocks.size(); i++) {
                positions[i] = ctx.at(i % 3 * 2 - 2, 1, i / 3 * 3);
                ctx.level().setBlock(positions[i], blocks.get(i), net.minecraft.world.level.block.Block.UPDATE_ALL);
            }
        });
        scene.until("модели в клиентском чанке", 600, () -> {
            for (int i = 0; i < blocks.size(); i++) {
                if (mc().level.getBlockState(positions[i]) != blocks.get(i)) return false;
            }
            return true;
        });
        scene.client("модели всех блоков загружены", () -> {
            var renderer = mc().getBlockRenderer();
            var missing = mc().getModelManager().getMissingModel();
            for (var block : blocks) {
                check("клиент: " + block.getBlock().getDescriptionId(), renderer.getBlockModel(block) != missing);
            }
        });
        scene.gui(false).camera(0, 1.2, 1.4, 8, 25, 29).shot("gas-machines");
        scene.camera(-2, 1.3, 3, 3, 140, 32).shot("etching-bath");
    }

    private boolean recipeScreen() {
        return mc().screen != null && (mc().screen.getClass().getName().startsWith("mezz.jei")
            || mc().screen.getClass().getName().equals("dev.emi.emi.screen.RecipeScreen"));
    }

    /** Что видит клиент: игрок, блок и блок-сущность в клетках машины, грани модели на клетку. */
    private void formedDiagnostics() {
        var player = mc().player;
        System.out.println("DESTROYEXTRACLIENT POS " + player.position() + " yaw=" + player.getYRot() + " pitch=" + player.getXRot());
        var level = mc().level;
        int total = 0;
        for (var pos : net.minecraft.core.BlockPos.betweenClosed(cell.offset(-1, -1, -1), cell.offset(1, 1, 1))) {
            var state = level.getBlockState(pos);
            if (!state.is(DestroyExtras.ELECTROLYZER.block().get())) continue;
            var model = mc().getBlockRenderer().getBlockModel(state);
            var data = model.getModelData(level, pos, state, net.neoforged.neoforge.client.model.data.ModelData.EMPTY);
            int quads = model.getQuads(state, null, net.minecraft.util.RandomSource.create(), data, null).size();
            total += quads;
            System.out.println("DESTROYEXTRACLIENT CELL " + pos.toShortString() + " be=" + level.getBlockEntity(pos) + " quads=" + quads);
        }
        check("у собранной машины на клиенте есть грани модели: " + total, total > 0);
    }

    /** Очки Create: блок-сущности машины отдают строки с названием и состоянием. */
    private void goggleChecks() {
        var be = mc().level.getBlockEntity(cell);
        check("ячейка машины поддерживает очки инженера", be instanceof com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation);
        var dummy = mc().level.getBlockEntity(cell.offset(-1, -1, 0));
        check("любой блок машины поддерживает очки инженера", dummy instanceof com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation);
        if (be instanceof com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation goggles) {
            List<Component> lines = new java.util.ArrayList<>();
            boolean shown = goggles.addToGoggleTooltip(lines, true);
            lines.forEach(line -> System.out.println("DESTROYEXTRACLIENT GOGGLES " + line.getString()));
            check("очки показывают состояние и баки", shown && lines.stream().anyMatch(l -> l.getString().contains("Состояние"))
                && lines.stream().anyMatch(l -> l.getString().contains("Вход")));
        }
    }

    /** На встроенном сервере: залить баки и вставить мембрану, открыть игроку окно, как щелчком по машине. */
    private void openWindow(Scene.Ctx c) {
        var state = ElectrolyzerRig.state(c.level(), cell);
        state.input.setFluid(new net.neoforged.neoforge.fluids.FluidStack(net.dries007.tfc.common.fluids.TFCFluids.SALT_WATER.getSource(), 4000));
        state.catholyte.setFluid(new net.neoforged.neoforge.fluids.FluidStack(net.minecraft.world.level.material.Fluids.WATER, 1500));
        state.membrane.setStackInSlot(0, new ItemStack(DestroyExtras.MEMBRANE_ITEM.get()));
        var be = (blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockBE<?>) c.level().getBlockEntity(cell);
        @SuppressWarnings("unchecked")
        var ctx = (blusunrize.immersiveengineering.api.multiblocks.blocks.env.IMultiblockContext<tfc.destroy.extras.electrolyzer.ElectrolyzerLogic.State>)
            be.getHelper().getContext();
        c.player().openMenu(tfc.destroy.extras.electrolyzer.ElectrolyzerMenu.provider(
            new blusunrize.immersiveengineering.common.gui.IEContainerMenu.MultiblockMenuContext<>(ctx, cell)));
    }

    private Minecraft mc() {
        return Minecraft.getInstance();
    }

    private void jei(String category) {
        jei(DestroyExtras.MOD_ID, category);
    }

    private void jeiDestroy(String category) {
        jei("destroy", category);
    }

    private void jei(String namespace, String category) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(namespace, category);
        RecipeType<?> type = Internal.getJeiRuntime().getRecipeManager().getRecipeType(id).orElse(null);
        check("JEI зарегистрировала категорию " + category, type != null);
        if (type != null) {
            check("JEI содержит рецепты " + category,
                Internal.getJeiRuntime().getRecipeManager().createRecipeLookup(type).get().findAny().isPresent());
            mc().setScreen(null);
            Internal.getJeiRuntime().getRecipesGui().showTypes(List.of(type));
        }
    }

    // JemiRecipesGui.showRecipes открывает всю категорию. Для отдельного кадра выбираем рецепт по его выходу.
    private void showFractions(String machine) {
        var manager = EmiApi.getRecipeManager();
        var category = manager.getCategories().stream()
            .filter(c -> DestroyExtras.rl(machine).equals(c.getId())).findFirst().orElseThrow();
        var water = DestroyExtras.rl("process_water");
        var demos = manager.getRecipes(category).stream()
            .filter(r -> r.getOutputs().stream().anyMatch(f -> water.equals(f.getId()))).toList();
        check("Один пример " + machine + " с технологической водой", demos.size() == 1);
        if (demos.size() == 1) EmiApi.displayRecipe(demos.getFirst());
    }

    private void emi(String category) {
        emi(DestroyExtras.MOD_ID, category);
    }

    private void emiDestroy(String category) {
        emi("destroy", category);
    }

    private void emi(String namespace, String category) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(namespace, category);
        EmiRecipeCategory found = EmiApi.getRecipeManager().getCategories().stream()
            .filter(value -> id.equals(value.getId())).findFirst().orElse(null);
        check("EMI/Jemi зарегистрировала категорию " + category, found != null);
        if (found != null) {
            check("EMI/Jemi содержит рецепты " + category, !EmiApi.getRecipeManager().getRecipes(found).isEmpty());
            EmiApi.displayRecipeCategory(found);
        }
    }

    private void rotationChecks() {
        var block = DestroyExtras.ELECTROLYZER_BLOCK.get();
        var renderer = mc().getBlockRenderer();
        var missing = mc().getModelManager().getMissingModel();
        Map<Direction, BakedModel> models = new LinkedHashMap<>();
        for (Direction facing : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
            BakedModel model = renderer.getBlockModel(block.defaultBlockState().setValue(MembraneElectrolyzerBlock.FACING, facing));
            check("модель машины загружена для " + facing, model != null && model != missing);
            models.put(facing, model);
        }
        check("модели севера и востока различаются (поворот виден)",
            models.get(Direction.NORTH) != models.get(Direction.EAST));
        var formed = DestroyExtras.ELECTROLYZER.block().get();
        for (Direction facing : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
            BakedModel model = renderer.getBlockModel(formed.defaultBlockState()
                .setValue(blusunrize.immersiveengineering.api.IEProperties.FACING_HORIZONTAL, facing));
            check("модель собранного электролизёра загружена для " + facing, model != null && model != missing);
        }
        List<Component> tooltip = new ItemStack(DestroyExtras.ELECTROLYZER_ITEM.get()).getTooltipLines(
            Item.TooltipContext.of(mc().level), mc().player, TooltipFlag.NORMAL);
        check("подсказка ячейки говорит про молот IE", tooltip.stream()
            .anyMatch(line -> line.getString().contains("молота IE")));
    }

    private void check(String name, boolean condition) {
        scene.check(name, condition);
    }

    private void shot(String name) {
        Screenshot.grab(mc().gameDirectory, "scene-destroy-extras-" + name + ".png", mc().getMainRenderTarget(),
            message -> System.out.println("SCENE SHOT " + name + ": " + message.getString()));
    }

    /** Мир сцена создаёт сама на главном меню; запуск — после регистрации плагинов клиента. */
    private void screen(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof net.minecraft.client.gui.screens.TitleScreen) || started) return;
        started = true;
        if ("gas-hardware-art".equals(Scene.requested())) hardwareArt();
        if ("vat-uv".equals(Scene.requested())) uvPanels();
        scene.start();
    }

    private void run(Scene.Ctx c, String... commands) {
        for (String command : commands) {
            try {
                int result = c.server().getCommands().getDispatcher().execute(command,
                    c.server().createCommandSourceStack().withLevel(c.level()).withPermission(4));
                scene.check(command, result > 0);
            } catch (Exception e) {
                throw new IllegalStateException(command, e);
            }
        }
    }

    private boolean started;
}
