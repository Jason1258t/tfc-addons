package frontier.devtest;

import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import tfc.stand.scene.Scene;

/** One integrated client in a throwaway world. No progress is awarded here. */
@EventBusSubscriber(modid="frontier_devtest", value=Dist.CLIENT)
public final class GuideScene18 {
    private static final String NAME = "frontier-guide01";
    private static final String FOLLOWUP = "frontier-guide-look18";
    private static final String FILE = "dev.ftb.mods.ftbquests.client.ClientQuestFile";
    private static final String EMI = "dev.emi.emi.api.";
    private static int original;

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested(NAME) || Scene.requested(FOLLOWUP)) event.enqueueWork(() -> Scene.launch(GuideScene18::start));
    }

    private static Minecraft mc() { return Minecraft.getInstance(); }

    private static void open(long id) {
        try {
            Class.forName(FILE).getMethod("openBookToQuestObject", long.class).invoke(null, id);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static boolean visible(long id) {
        try {
            var file = Class.forName(FILE).getField("INSTANCE").get(null);
            if (file == null || mc().screen == null) return false;
            var screen = ((Optional<?>)file.getClass().getMethod("getQuestScreen").invoke(file)).orElse(null);
            if (screen == null) return false;
            var current = screen.getClass().getMethod("getViewedQuest").invoke(screen);
            boolean overview = id == GuideBook18.CHAPTER;
            if (overview) {
                if (current != null) return false;
                current = ((Optional<?>)screen.getClass().getMethod("getSelectedChapter").invoke(screen)).orElse(null);
            }
            if (current == null || (long)current.getClass().getMethod("getId").invoke(current) != id) return false;
            var title = (Component)current.getClass().getMethod("getTitle").invoke(current);
            if (!title.getString().contains(overview ? "Первое поселение" : "Двор II"))
                throw new IllegalStateException("GUIDE01 translation: " + title.getString());
            return true;
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static void recipes(Scene scene) {
        try {
            var api = Class.forName(EMI + "EmiApi");
            var manager = api.getMethod("getRecipeManager").invoke(null);
            var recipes = (List<?>)Class.forName(EMI + "recipe.EmiRecipeManager").getMethod("getRecipes").invoke(manager);
            var recipe = Class.forName(EMI + "recipe.EmiRecipe");
            var crafting = Class.forName(EMI + "recipe.VanillaEmiRecipeCategories").getField("CRAFTING").get(null);
            var category = recipe.getMethod("getCategory");
            var getId = recipe.getMethod("getId");
            var output = Class.forName(EMI + "stack.EmiStack").getMethod("getId");
            var amount = Class.forName(EMI + "stack.EmiStack").getMethod("getAmount");
            Object mailbox = null;
            for (String name : List.of("factoria_frame", "factoria_core", "market_planner", "mailbox")) {
                var id = ResourceLocation.fromNamespaceAndPath("frontier", name);
                int hits = 0;
                for (var page : recipes) {
                    if (!id.equals(getId.invoke(page)) || category.invoke(page) != crafting) continue;
                    var products = (List<?>)recipe.getMethod("getOutputs").invoke(page);
                    if (products.size() != 1 || !id.equals(output.invoke(products.getFirst()))
                            || ((Number)amount.invoke(products.getFirst())).intValue() != (name.equals("factoria_frame") ? 4 : 1))
                        throw new IllegalStateException("EMI output " + id);
                    hits++;
                    if (name.equals("mailbox")) mailbox = page;
                }
                scene.check("EMI crafting " + id + " pages=" + hits, hits == 1);
            }
            if (mailbox != null) api.getMethod("displayRecipe", recipe).invoke(null, mailbox);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static void closePage() {
        try {
            var file = Class.forName(FILE).getField("INSTANCE").get(null);
            var screen = ((Optional<?>)file.getClass().getMethod("getQuestScreen").invoke(file)).orElseThrow();
            // Selecting the same chapter leaves its modal open in FTB Quests 2101.1.30.
            screen.getClass().getMethod("closeQuest").invoke(screen);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        mc().setScreen(null);
    }

    private static void book(Scene scene, String size) {
        scene.client("Открыть главу " + size, () -> open(GuideBook18.CHAPTER))
                .until("Выбрана русская глава " + size, 160, () -> visible(GuideBook18.CHAPTER))
                .ticks(12).shot("chapter-" + size)
                .client("Открыть Двор II " + size, () -> open(GuideBook18.P7))
                .until("Открыт P7 " + size, 160, () -> visible(GuideBook18.P7))
                .ticks(12).shot("yard-" + size)
                .client("Закрыть книгу", GuideScene18::closePage).ticks(5);
    }

    private static void start() {
        boolean followup = Scene.requested(FOLLOWUP);
        var scene = new Scene(followup ? FOLLOWUP : NAME).area(20, 12).gui(true);
        scene.client("Исходный масштаб", () -> {
            original = mc().options.guiScale().get();
            scene.note("GUI scale=" + mc().getWindow().getGuiScale() + " locale=" + mc().getLanguageManager().getSelected());
        });
        if (followup) {
            scene.client("Открыть карточку перед сменой масштаба", () -> open(GuideBook18.P7))
                    .until("Карточка открыта", 160, () -> visible(GuideBook18.P7))
                    .client("Закрыть карточку и книгу", GuideScene18::closePage).ticks(5);
        } else book(scene, "default");
        scene.client("Сменить масштаб", () -> {
            int scale = (int)mc().getWindow().getGuiScale();
            mc().options.guiScale().set(scale > 1 ? scale - 1 : 2);
            mc().resizeDisplay();
            scene.check("Масштаб изменён", scale != (int)mc().getWindow().getGuiScale());
        }).ticks(10);
        if (followup) {
            scene.client("Вернуться к карте", () -> open(GuideBook18.CHAPTER))
                    .until("Карта без карточки", 160, () -> visible(GuideBook18.CHAPTER))
                    .ticks(12).shot("chapter-alternate").client("Закрыть карту", () -> mc().setScreen(null));
        } else book(scene, "alternate");
        scene.client("Восстановить масштаб", () -> {
            mc().options.guiScale().set(original);
            mc().resizeDisplay();
        }).ticks(8);
        if (!followup) scene.client("Сверить верстак EMI", () -> recipes(scene))
                .until("Открыт рецепт EMI", 160, () -> mc().screen != null
                        && mc().screen.getClass().getName().startsWith("dev.emi.emi."))
                .ticks(12).shot("emi-mailbox").client("Закрыть рецепт", () -> mc().setScreen(null));
        new GuideOutfit18().add(scene);
        scene.start();
    }
}
