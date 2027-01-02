package frontier.devtest;

import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import static frontier.devtest.SupplyTest.*;

/** FTB Quests 2101.1.30. Detached TeamData keeps this probe out of real team saves. */
final class GuideBook18 {
    static final long CHAPTER = 0x435852C03BB6A5C5L, P7 = 0x36C6E5CABFEAC001L;
    private static final long P0 = 0x2359463898171ED7L, P1 = 0x738E62A4F7C82F64L,
            P2 = 0x0EDC995D4F27857AL, P3 = 0x278BC7A4EE236E70L, P4 = 0x1C1F4ED30CBCF473L,
            P5 = 0x1F61F6BBB9D3CEE9L, P6 = 0x3498AF5E64F7BFF7L, T1 = 0x5D2930F1FA50CCE7L,
            D1 = 0x2E0AF16D3B8EA87EL;
    private static final String FTB = "dev.ftb.mods.ftbquests.";
    private final Class<?> team = type("TeamData"), task = type("task.Task");
    private final Object file = type("ServerQuestFile").getField("INSTANCE").get(null);
    private final Object progress;

    private static Class<?> type(String name) throws Exception {
        return Class.forName(FTB + "quest." + name);
    }

    GuideBook18(UUID id) throws Exception {
        var chapter = file.getClass().getMethod("getChapter", long.class).invoke(file, CHAPTER);
        require(chapter != null && ((List<?>)chapter.getClass().getMethod("getQuests").invoke(chapter)).size() == 25,
                "GUIDE01 chapter missing or wrong size");
        progress = team.getConstructor(UUID.class, type("BaseQuestFile")).newInstance(id, file);
    }

    private Object quest(long id) throws Exception {
        var q = file.getClass().getMethod("getQuest", long.class).invoke(file, id);
        require(q != null, "missing quest " + Long.toHexString(id));
        return q;
    }

    private List<?> tasks(long id) throws Exception {
        return (List<?>)type("Quest").getMethod("getTasksAsList").invoke(quest(id));
    }

    private boolean done(long id) throws Exception {
        return (boolean)team.getMethod("isCompleted", type("QuestObject")).invoke(progress, quest(id));
    }

    private boolean unlocked(long id) throws Exception {
        return (boolean)team.getMethod("areDependenciesComplete", type("Quest")).invoke(progress, quest(id));
    }

    // Only simulate reading a checkmark. P1 must pass the mod's own inventory test.
    private void read(long id) throws Exception {
        var steps = tasks(id);
        require(steps.size() == 1 && type("task.CheckmarkTask").isInstance(steps.getFirst())
                && unlocked(id) && !done(id), "unexpected checkmark state " + Long.toHexString(id));
        team.getMethod("setProgress", task, long.class).invoke(progress, steps.getFirst(), 1L);
        require(done(id), "checkmark rejected " + Long.toHexString(id));
    }

    private void detect(ServerPlayer player) throws Exception {
        Class.forName(FTB + "util.PlayerInventorySummary").getMethod("build", ServerPlayer.class).invoke(null, player);
        for (var t : tasks(P1)) {
            require(type("task.ItemTask").isInstance(t), "P1 is not an inventory task");
            task.getMethod("submitTask", team, ServerPlayer.class).invoke(t, progress, player);
        }
    }

    void begin(ServerPlayer actor) throws Exception {
        var inv = actor.getInventory();
        require(inv.isEmpty() && !done(P0) && !unlocked(P1) && tasks(P1).size() == 2, "not a fresh book");
        read(P0);
        inv.setItem(0, item("frontier:factoria_core"));
        detect(actor);
        var get = team.getMethod("getProgress", task);
        require(!done(P1) && (long)get.invoke(progress, tasks(P1).get(0)) == 1
                && (long)get.invoke(progress, tasks(P1).get(1)) == 0, "P1 without planner");
        inv.setItem(1, item("frontier:market_planner"));
        detect(actor);
        require(done(P1) && inv.getItem(0).getCount() == 1 && inv.getItem(1).getCount() == 1, "P1 consumed items");
        inv.setItem(0, ItemStack.EMPTY);
        inv.setItem(1, ItemStack.EMPTY);
        detect(actor);
        read(P2);
        read(P3);
        require(!unlocked(P5), "P5 missing P4");
    }

    void finish() throws Exception {
        read(P4);
        read(P5);
        read(P6);
        read(T1);
        require(!unlocked(P7), "P7 missing D1");
        read(D1);
        read(P7);
    }

    void independent() throws Exception {
        require(!done(P0) && !done(P1) && !done(P7), "personal progress leaked to another team");
    }

    CompoundTag save() throws Exception {
        return (CompoundTag)team.getMethod("serializeNBT").invoke(progress);
    }

    void restore(CompoundTag saved) throws Exception {
        var nbt = save();
        nbt.merge(saved);
        team.getMethod("deserializeNBT", nbt.getClass()).invoke(progress, nbt);
        for (long id : new long[]{P0,P1,P2,P3,P4,P5,P6,T1,D1,P7}) require(done(id), "lost progress " + id);
    }
}
