package ee.extras.pcb.vm;

/**
 * Ограниченный хост для интерпретатора байткода L3.
 * Реализация задачой #579 (CPU). Здесь — stub для теста.
 * <p>
 * Единственное взаимодействие VM с внешним миром — через этот интерфейс.
 * VM не имеет доступа к файловой системе, сети, reflection, System.exit.
 */
public interface HostApi {
    /** Чтение собственного вывода процессора (без шины). */
    int readPin(String name);

    /** Запись собственного вывода процессора. */
    void writePin(String name, int value);

    /**
     * Чтение шинного регистра.
     * reg==null → массив ram/strip по индексу; reg!=null → поле модуля.
     * Пример: knob.value → module="knob", reg="value", index=-1.
     */
    int readReg(String module, String reg, int index);

    /** Запись шинного регистра. */
    void writeReg(String module, String reg, int index, int value);

    /** Запись текста в шинный регистр (create.text). */
    void writeText(String module, String text);

    /** Вывод .print() на дисплей. */
    void onPrint(String text);

    /** Есть ли питание процессора (без питания процессор стоит). */
    default boolean powered() {
        return true;
    }
}
