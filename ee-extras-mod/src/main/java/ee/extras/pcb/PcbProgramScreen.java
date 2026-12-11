package ee.extras.pcb;

import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Клиентский экран «Программа L3»: редактор кода, компиляция, запись ПЗУ,
 * управление CPU, просмотр памяти и пинов. Открывается от блока схемной платы.
 * Не использует AbstractContainerMenu с инвентарём — только Screen.
 */
public final class PcbProgramScreen extends Screen {
    private static final int WIDTH = 520;
    private static final int HEIGHT = 340;

    private final net.minecraft.core.BlockPos boardPos;

    private EditBox codeInput;
    private Button compileButton;
    private Button writeButton;
    private Button startButton;
    private Button stopButton;
    private Button resetButton;

    private String errorMessage = null;
    private int errorLine = -1;

    private String statusText = "";
    private int statusColor = 0xFFE3E9DE;

    private boolean cpuRunning = false;
    private boolean cpuErrored = false;
    private int cpuPc = 0;
    private int cpuBudget = 0;

    public PcbProgramScreen(net.minecraft.core.BlockPos boardPos) {
        super(Component.literal("Программа L3"));
        this.boardPos = boardPos;
    }

    @Override
    protected void init() {
        super.init();
        int cx = width / 2;
        int cy = height / 2;

        // Поле кода (занимает верхнюю половину экрана).
        codeInput = new EditBox(font, cx - 240, cy - 130, 480, 110, Component.literal("Код программы L3"));
        codeInput.setMaxLength(65535);
        codeInput.setHint(Component.literal("Введите исходный код программы L3 здесь…"));
        codeInput.setTextColor(0xFFE3E9DE);
        addRenderableWidget(codeInput);
        setInitialFocus(codeInput);

        // Кнопки управления.
        int bw = 100;
        int bh = 20;
        int bx = cx - 240;
        int by = cy - 15;
        compileButton = Button.builder(Component.literal("Скомпилировать"), b -> onCompile())
                .bounds(bx, by, bw, bh).build();
        writeButton = Button.builder(Component.literal("Записать ПЗУ"), b -> onWriteEeprom())
                .bounds(bx + bw + 8, by, bw, bh).build();
        startButton = Button.builder(Component.literal("Пуск"), b -> onCpuControl(PcbProgramPackets.CPU_START))
                .bounds(bx + 2 * (bw + 8), by, bw, bh).build();
        stopButton = Button.builder(Component.literal("Стоп"), b -> onCpuControl(PcbProgramPackets.CPU_STOP))
                .bounds(bx + 3 * (bw + 8), by, bw, bh).build();
        resetButton = Button.builder(Component.literal("Сброс"), b -> onCpuControl(PcbProgramPackets.CPU_RESET))
                .bounds(bx + 4 * (bw + 8), by, bw, bh).build();
        addRenderableWidget(compileButton);
        addRenderableWidget(writeButton);
        addRenderableWidget(startButton);
        addRenderableWidget(stopButton);
        addRenderableWidget(resetButton);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.fill(width / 2 - 250, height / 2 - 150, width / 2 + 250, height / 2 + 150, 0xFF20252A);
        graphics.fill(width / 2 - 248, height / 2 - 148, width / 2 + 248, height / 2 - 132, 0xFF11191D);
        graphics.drawString(font, Component.literal("Программа L3 — плата на "
                + boardPos.getX() + "," + boardPos.getY() + "," + boardPos.getZ()),
                width / 2 - 240, height / 2 - 142, 0xFFE3E9DE, false);

        codeInput.render(graphics, mouseX, mouseY, partialTick);

        // Кнопки.
        compileButton.render(graphics, mouseX, mouseY, partialTick);
        writeButton.render(graphics, mouseX, mouseY, partialTick);
        startButton.render(graphics, mouseX, mouseY, partialTick);
        stopButton.render(graphics, mouseX, mouseY, partialTick);
        resetButton.render(graphics, mouseX, mouseY, partialTick);

        // Сообщение об ошибке компиляции.
        if (errorMessage != null) {
            int errX = width / 2 - 240;
            int errY = height / 2 + 50;
            graphics.fill(errX, errY, width / 2 + 240, errY + 36, 0x7F5A2A2A);
            graphics.drawString(font, Component.literal("Ошибка компиляции:"), errX + 4, errY + 4, 0xFFE57C72, false);
            if (errorLine >= 0) {
                graphics.drawString(font, Component.literal("строка " + errorLine + ": " + errorMessage),
                        errX + 4, errY + 18, 0xFFE3E9DE, false);
            } else {
                graphics.drawString(font, Component.literal(errorMessage), errX + 4, errY + 18, 0xFFE3E9DE, false);
            }
        }

        // Статус.
        graphics.drawString(font, Component.literal(statusText), width / 2 - 240, height / 2 + 92, statusColor, false);

        // Состояние CPU.
        int stateY = height / 2 + 108;
        graphics.drawString(font, Component.literal("CPU: " + (cpuRunning ? "работает" : "остановлен")
                + (cpuErrored ? " · ОШИБКА" : "") + "  pc=" + cpuPc + "  бюджет=" + cpuBudget),
                width / 2 - 240, stateY, 0xFFE3E9DE, false);

        // Подсказка памяти.
        graphics.drawString(font, Component.literal("ОЗУ: 256 слов · P0..P3 — выводы процессора"),
                width / 2 - 240, stateY + 14, 0xFF8A959E, false);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER && hasShiftDown()) {
            onCompile();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /* ---------- Обработчики действий ---------- */

    private void onCompile() {
        String source = codeInput.getValue();
        if (source.isEmpty()) {
            setStatus("Исходный код пуст", 0xFFFFD56A);
            return;
        }
        errorMessage = null;
        errorLine = -1;
        // Отправляем исходный код на сервер для компиляции.
        PacketDistributor.sendToServer(new PcbProgramPackets.ProgramCode(-1, boardPos.getX(), boardPos.getY(), boardPos.getZ(), source));
        setStatus("Код отправлен на компиляцию…", 0xFF8A959E);
    }

    private void onWriteEeprom() {
        String source = codeInput.getValue();
        if (source.isEmpty()) {
            setStatus("Исходный код пуст", 0xFFFFD56A);
            return;
        }
        errorMessage = null;
        errorLine = -1;
        PacketDistributor.sendToServer(new PcbProgramPackets.WriteEeprom(-1, boardPos.getX(), boardPos.getY(), boardPos.getZ(), source));
        setStatus("Код отправлен на запись в ПЗУ…", 0xFF8A959E);
    }

    private void onCpuControl(int action) {
        PacketDistributor.sendToServer(new PcbProgramPackets.CpuControl(-1, boardPos.getX(), boardPos.getY(), boardPos.getZ(), action));
        switch (action) {
            case PcbProgramPackets.CPU_START -> { cpuRunning = true; cpuErrored = false; setStatus("CPU запущен", 0xFF7FD97F); }
            case PcbProgramPackets.CPU_STOP -> { cpuRunning = false; setStatus("CPU остановлен", 0xFFFFD56A); }
            case PcbProgramPackets.CPU_RESET -> { cpuPc = 0; cpuBudget = 0; setStatus("CPU сброшен", 0xFF8A959E); }
        }
    }

    /** Вызывается клиентским пакетом CompileResult (регистрируется в PcbClient). */
    void onCompileResult(boolean ok, String error, int errorLine) {
        this.errorMessage = error;
        this.errorLine = errorLine;
        if (ok) {
            setStatus("Код скомпилирован без ошибок", 0xFF7FD97F);
        } else {
            setStatus("Ошибка компиляции", 0xFFE57C72);
        }
    }

    private void setStatus(String text, int color) {
        this.statusText = text;
        this.statusColor = color;
    }
}
