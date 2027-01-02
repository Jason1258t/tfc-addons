package frontier;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** The restaurant owes the original payer. A decision is durable before touching the physical till.
 * A debit intent without corresponding wallet evidence always requires review, never a retry. */
record RefundJournal(Path folder, UUID receipt) {
    private Path file(String suffix) { return folder.resolve(receipt+suffix); }
    private boolean exists(String suffix) {
        return !Files.notExists(file(suffix),LinkOption.NOFOLLOW_LINKS);
    }
    boolean locked() {return exists(".due") || held();}
    boolean held() {return exists(".debit");}

    private void write(String suffix,String signature) {
        try {
            Files.createDirectories(folder);
            Files.writeString(file(suffix),signature,StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE,StandardOpenOption.SYNC);
        } catch (IOException|SecurityException ex) {
            throw new IllegalStateException("Сверьте квитанции возмещения",ex);
        }
    }

    private boolean matches(String signature) {
        try {
            var p=file(".due");
            return Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)
                    && Files.size(p)==signature.length() && Files.readString(p).equals(signature);
        } catch (IOException|SecurityException ex) {
            throw new IllegalStateException("Нет доступа к долговой записи",ex);
        }
    }

    void due(String signature) {
        if (held()) throw new IllegalStateException("Начат возврат денег. Нужна сверка");
        if (!exists(".due")) write(".due",signature);
        if (!matches(signature)) throw new IllegalStateException("Не совпадают стороны возврата");
    }

    void debit(String signature) {
        if (!matches(signature)) throw new IllegalStateException("Сначала подтвердите долг ресторана");
        write(".debit",signature);
    }
}
