package ee.extras.pcb.vm;

/**
 * Ограниченный хост для интерпретатора байткода L3 (задача #579).
 * <p>
 * Единственное взаимодействие VM с внешним миром — через этот интерфейс.
 * VM не имеет доступа к файловой системе, сети, reflection, System.exit.
 * Недоступный модуль, регистр или адрес отвергаются IllegalArgumentException
 * с русским сообщением — VM останавливает программу с номером строки.
 */
public interface HostApi {
    /** Чтение собственного вывода процессора (без шины). */
    int readPin(String name);

    /** Запись в собственный вывод процессора. */
    void writePin(String name, int value);

    /**
     * Чтение шинного регистра.
     * reg==null → массив ram/strip по индексу; reg!=null → поле модуля.
     * Пример: knob.value → module="knob", reg="value", index=-1.
     */
    int readReg(String module, String reg, int index);

    /**
     * Запись шинного регистра. Возвращает число тиков, на которое шина удерживает
     * процессор после записи (медленная запись памяти); 0 — запись мгновенная.
     */
    int writeReg(String module, String reg, int index, int value);

    /** Запись текста в шинный регистр (create.text). */
    void writeText(String module, String text);

    /** Печать строкового литерала на именованный дисплей, отдельно от числового регистра. */
    default void printDisplayText(String module, String text) {
        throw new IllegalArgumentException("Модуль недоступен для печати текста: " + module);
    }

    /** Вывод print() (встроенного, не дисплея). */
    void onPrint(String text);

    /** Есть ли питание процессора (без питания процессор стоит). */
    default boolean powered() {
        return true;
    }
}
