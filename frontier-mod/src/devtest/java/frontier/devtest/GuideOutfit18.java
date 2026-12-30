package frontier.devtest;

import frontier.LandCommand;
import frontier.SettlementResidency;
import frontier.SettlementRoster;
import frontier.SettlementService;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import tfc.stand.scene.Scene;
import static frontier.devtest.SupplyTest.*;

/** Inspect the renderer after server transitions, without editing the client's skin or NPC identity. */
final class GuideOutfit18 {
    private UUID npc;
    private int entityId;
    private String face;
    private BlockPos core;
    private SettlementResidency.Person oldKeeper;

    private SettlementService.Context town(Scene.Ctx c) {
        return SettlementService.context(c.player(), core, true);
    }

    private void applicant(Scene.Ctx c) {
        level = c.level();
        owner = c.player();
        core = c.at(-6, 1, 1);
        StandCalendar.set(level, 1200);
        Wave3Post.seed(level, owner, core);
        LandCommand.found(owner, core, c.at(-16, 0, -16), c.at(16, 0, 16));
        var site = town(c);
        var cash = c.at(3, 0, -4);
        var work = c.at(6, 0, -2);
        var bed = c.at(5, 0, -6);
        for (var p : new BlockPos[]{cash, work}) c.set(p, Blocks.CHEST.defaultBlockState());
        chest(cash).setItem(0, item(SPUR).copyWithCount(64));
        SettlementService.bindTreasury(site, cash);
        SupplyTest.placeBed(level, bed);
        SettlementService.registerHome(site, bed);
        var job = SettlementService.vacancy(site, "warehouse_keeper", bed, work);
        npc = SettlementService.invite(site, job.id());
        face = BaselineRestartTest.outfit(level, npc, "applicant");
        var mob = (Mob)level.getEntity(npc);
        entityId = mob.getId();
        mob.setNoAi(true);
        pose(c, "applicant");
    }

    private void pose(Scene.Ctx c, String role) {
        var mob = (Mob)c.level().getEntity(npc);
        require(mob != null && entityId == mob.getId() && face.equals(BaselineRestartTest.outfit(c.level(), npc, role)),
                "changed resident or face " + role);
        var pos = c.at(4, 0, 6);
        mob.moveTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5, 180, 0);
        mob.setYHeadRot(180);
        mob.setYBodyRot(180);
        System.out.println("FRONTIER GUIDELOOK " + npc + " " + role + " " + face);
    }

    private void transfer(Scene.Ctx c, String role) {
        var town = town(c).town();
        var current = town.residence(npc);
        if (role.equals("courier")) oldKeeper = current;
        try {
            var method = Class.forName("frontier.MailStaff").getDeclaredMethod("transfer",
                    ServerPlayer.class, SettlementRoster.Town.class, SettlementResidency.Person.class, String.class);
            method.setAccessible(true);
            method.invoke(null, c.player(), town, current, role);
            if (role.equals("courier")) {
                try {
                    method.invoke(null, c.player(), town, oldKeeper, "warehouse_keeper");
                    throw new AssertionError("stale employee accepted");
                } catch (java.lang.reflect.InvocationTargetException denied) {
                    if (!(denied.getCause() instanceof IllegalArgumentException)) throw denied;
                }
            }
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        var after = town.residence(npc);
        require(after.profession().equals(role) && after.bed() == current.bed()
                && after.contract().id().equals(current.contract().id()), "contract changed " + role);
        pose(c, role);
    }

    private boolean visible(String role) {
        var mc = Minecraft.getInstance();
        if (!(mc.level.getEntity(entityId) instanceof Mob body) || !body.getUUID().equals(npc)) return false;
        var expected = ResourceLocation.parse(face + "/" + role + ".png");
        var actual = mc.getEntityRenderDispatcher().getRenderer(body).getTextureLocation(body);
        return expected.equals(actual) && mc.getResourceManager().getResource(actual).isPresent();
    }

    private void shot(Scene scene, String role, String name) {
        scene.until("Клиент видит форму " + role, 200, () -> visible(role)).ticks(8).shot(name);
    }

    void add(Scene scene) {
        scene.gui(false).server("Пригласить жителя", this::applicant)
                .camera(4, 1.1, 6, 2.8, 0, 4);
        shot(scene, "applicant", "applicant");
        scene.server("Нанять кладовщика", c -> {
            SettlementService.hire(town(c), npc);
            pose(c, "warehouse_keeper");
        });
        shot(scene, "warehouse_keeper", "keeper");
        scene.server("Назначить курьером и отклонить устаревшее назначение", c -> transfer(c, "courier"));
        shot(scene, "courier", "courier");
        scene.camera(4, 1.1, 6, 2.8, 110, 4);
        shot(scene, "courier", "sleeves");
        scene.server("Вернуть на склад", c -> transfer(c, "warehouse_keeper"))
                .camera(4, 1.1, 6, 2.8, 0, 4);
        shot(scene, "warehouse_keeper", "keeper-return");
    }
}
