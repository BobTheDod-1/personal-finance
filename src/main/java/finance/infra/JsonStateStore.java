package finance.infra;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import finance.core.Snapshot;
import finance.core.StateStore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;

/** A complete snapshot keeps both sides of transfers in one atomic file update. */
public final class JsonStateStore implements StateStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting()
            .registerTypeAdapter(LocalDate.class, (JsonSerializer<LocalDate>) (date, type, context) -> new JsonPrimitive(date.toString()))
            .registerTypeAdapter(LocalDate.class, (JsonDeserializer<LocalDate>) (json, type, context) -> LocalDate.parse(json.getAsString()))
            .create();
    private final Path file;
    public JsonStateStore(Path file) { this.file = file.toAbsolutePath().normalize(); }
    @Override public Snapshot load() throws IOException {
        if (!Files.exists(file)) { return Snapshot.empty(); }
        try {
            Snapshot snapshot = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Snapshot.class);
            if (snapshot == null || snapshot.version() != 1 || snapshot.users() == null) {
                throw new IOException("Неподдерживаемый формат файла данных");
            }
            return snapshot;
        } catch (JsonParseException | IllegalArgumentException | IllegalStateException ex) {
            throw new IOException("Не удалось прочитать JSON: " + file.getFileName(), ex);
        }
    }
    @Override public void save(Snapshot snapshot) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), ".finance-", ".tmp");
        try {
            Files.writeString(temp, GSON.toJson(snapshot), StandardCharsets.UTF_8);
            try { Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException ex) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temp); }
    }
    public static void exportWallet(Path path, finance.model.Wallet.Data data) throws IOException {
        Files.writeString(path, GSON.toJson(data), StandardCharsets.UTF_8);
    }
    public static finance.model.Wallet.Data importWallet(Path path) throws IOException {
        try { return GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), finance.model.Wallet.Data.class); }
        catch (JsonParseException | IllegalArgumentException | IllegalStateException ex) { throw new IOException("Некорректный JSON кошелька", ex); }
    }
}
