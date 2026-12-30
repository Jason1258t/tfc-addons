package ee.extras.pcb;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Клиентский экран «Программа L3»: редактор кода, компиляция, запись ПЗУ,
 * управление CPU и показ ошибок. Открывается от блока схемной платы как экран
 * серверного меню {@link PcbProgramMenu}: каждый запрос несёт идентификатор
 * контейнера, ответы сервера применяются только к экрану того же контейнера.
 */
public final class PcbProgramScreen extends Screen implements MenuAccess<PcbProgramMenu> {
    private enum Request { COMPILE, WRITE, CONTROL }

    private final PcbProgramMenu menu;
    private final int containerId;
    private final BlockPos boardPos;
    private MultiLineEditBox codeInput;
    private Request pending;

    private String errorMessage = null;
    private int errorLine = -1;

    private String statusText = "";
    private int statusColor = 0xFFE3E9DE;

    private boolean cpuKnown;
    private boolean cpuRunning = false;
    private boolean cpuErrored = false;
    private int cpuPc = 0;
    private int cpuBudget = 0;
    private String runtimeError = null;

    public PcbProgramScreen(PcbProgramMenu menu, Inventory inventory, Component title) {
        super(Component.literal("Программа L3"));
        this.menu = menu;
        this.containerId = menu.containerId;
        this.boardPos = menu.pos();
    }

    /** Идентификатор открытого меню программы: ответы с другим значением игнорируются. */
    int containerId() {
        return containerId;
    }

    @Override
    public PcbProgramMenu getMenu() {
        return menu;
    }

    @Override
    protected void init() {
        super.init();
        int panel = Math.min(484, width - 12);
        int x = (width - panel) / 2 + 6;
        int y = Math.max(4, (height - 300) / 2);
        int inner = panel - 12;
        int editorHeight = Math.max(36, Math.min(155, height - 145));
        // Изменение масштаба окна сохраняет черновик. Новое меню читает синхронизированную плату.
        var board = menu.boardEntity();
        String source = codeInput != null ? codeInput.getValue() : board == null ? "" : board.programSource();
        codeInput = new MultiLineEditBox(font, x, y + 20, inner, editorHeight,
                Component.literal("Введите программу L3…"), Component.literal("Код программы L3"));
        codeInput.setCharacterLimit(65536);
        codeInput.setValue(source);
        addRenderableWidget(codeInput);
        setInitialFocus(codeInput);

        int buttons = codeInput.getBottom() + 14;
        int half = (inner - 4) / 2;
        int third = (inner - 8) / 3;
        button("Скомпилировать", x, buttons, half, () -> sendProgram(false));
        button("Записать ПЗУ", x + half + 4, buttons, half, () -> sendProgram(true));
        button("Пуск", x, buttons + 22, third, () -> onCpuControl(PcbProgramPackets.CPU_START));
        button("Стоп", x + third + 4, buttons + 22, third, () -> onCpuControl(PcbProgramPackets.CPU_STOP));
        button("Сброс", x + 2 * (third + 4), buttons + 22, third, () -> onCpuControl(PcbProgramPackets.CPU_RESET));
    }

    private void button(String label, int x, int y, int width, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> action.run()).bounds(x, y, width, 20).build());
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        int x = codeInput.getX();
        int y = codeInput.getY() - 20;
        int w = codeInput.getWidth();
        int status = codeInput.getBottom() + 61;
        graphics.fill(x - 6, y, x + w + 6, status + 52, 0xFF20252A);
        graphics.drawString(font, title, x, y + 6, 0xFFE3E9DE, false);
        graphics.drawString(font, "Shift + Enter", x + w - font.width("Shift + Enter"), y + 6, 0xFFB8C6CC, false);
        graphics.drawString(font, statusText, x, status, statusColor, false);
        if (cpuKnown) {
            String state = cpuErrored ? "ошибка" : cpuRunning ? "работает" : "остановлен";
            graphics.drawString(font, "CPU: " + state + "   PC " + cpuPc + "   Бюджет " + cpuBudget, x, status + 12, 0xFFE3E9DE, false);
        }
        String diagnostic = errorMessage != null
                ? (errorLine > 0 ? "Строка " + errorLine + ": " : "") + errorMessage : runtimeError;
        if (diagnostic != null) {
            graphics.drawWordWrap(font, Component.literal(diagnostic), x, status + 24, w, 0xFFFF9888);
        }
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER && hasShiftDown()) {
            sendProgram(false);
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (minecraft.player != null && minecraft.player.containerMenu == menu) minecraft.player.closeContainer();
        else super.onClose();
    }

    /* ---------- Обработчики действий ---------- */

    private void sendProgram(boolean write) {
        if (pending != null) return;
        String source = codeInput.getValue();
        if (source.isBlank()) {
            setStatus("Исходный код пуст", 0xFFFFD56A);
            return;
        }
        errorMessage = null;
        pending = write ? Request.WRITE : Request.COMPILE;
        int x = boardPos.getX(), y = boardPos.getY(), z = boardPos.getZ();
        if (write) {
            PacketDistributor.sendToServer(new PcbProgramPackets.WriteEeprom(containerId, x, y, z, source));
            setStatus("Код отправлен на запись в ПЗУ…", 0xFF8A959E);
        } else {
            PacketDistributor.sendToServer(new PcbProgramPackets.ProgramCode(containerId, x, y, z, source));
            setStatus("Код отправлен на компиляцию…", 0xFF8A959E);
        }
    }

    private void onCpuControl(int action) {
        if (pending != null) return;
        errorMessage = null;
        pending = Request.CONTROL;
        PacketDistributor.sendToServer(new PcbProgramPackets.CpuControl(containerId, boardPos.getX(), boardPos.getY(), boardPos.getZ(), action));
        setStatus("Команда отправлена…", 0xFF8A959E);
    }

    /** Результат компиляции или записи от сервера этого меню. */
    void onCompileResult(boolean ok, String error, int errorLine) {
        if (pending == null) return;
        this.errorMessage = error == null || error.isEmpty() ? null : error;
        this.errorLine = errorLine;
        if (ok) {
            String result = switch (pending) {
                case WRITE -> "Программа записана в ПЗУ";
                case CONTROL -> "Команда выполнена";
                default -> "Код скомпилирован без ошибок";
            };
            setStatus(result, 0xFF7FD97F);
        } else {
            setStatus("Запрос отклонён", 0xFFE57C72);
        }
        pending = null;
    }

    /** Фактическое состояние CPU от сервера: исполнение, остановка и ошибка исполнения со строкой. */
    void onCpuStatus(PcbProgramPackets.CpuStatus status) {
        cpuKnown = true;
        cpuRunning = status.running() && !status.halted() && !status.errored();
        cpuErrored = status.errored();
        cpuPc = status.pc();
        cpuBudget = status.budget();
        runtimeError = status.errored()
                ? (status.errorLine() >= 0 ? "строка " + status.errorLine() + ": " : "") + status.error()
                : status.loadError() != null && !status.loadError().isEmpty()
                ? "программа из ПЗУ не загружена: " + (status.loadErrorLine() >= 0 ? "строка " + status.loadErrorLine() + ": " : "") + status.loadError()
                : null;
    }

    private void setStatus(String text, int color) {
        this.statusText = text;
        this.statusColor = color;
    }
}
