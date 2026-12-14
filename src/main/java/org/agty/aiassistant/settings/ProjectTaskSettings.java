package org.agty.aiassistant.settings;

import com.google.gson.*;
import java.io.IOException;
import java.nio.file.*;

/** Small project-owned configuration; preserves unrelated JSON properties. */
public final class ProjectTaskSettings {
    private static final java.util.concurrent.ConcurrentMap<Path, Boolean> pending = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentMap<Path, Object> locks = new java.util.concurrent.ConcurrentHashMap<>();
    private final Path directory, file;
    private final Object lock;
    public void beginUpdate(boolean enabled) { pending.put(file, enabled); }
    public void finishUpdate() { pending.remove(file); }
    public ProjectTaskSettings(Path root) {
        directory = root.toAbsolutePath().normalize().resolve(".agty");
        file = directory.resolve("agty-ai-assistant.json");
        lock = locks.computeIfAbsent(file, key -> new Object());
    }
    public Path file() { return file; }
    private JsonObject read() throws IOException {
        if (Files.isSymbolicLink(directory) || Files.isSymbolicLink(file)) throw new IOException("Настройки проекта не должны быть символической ссылкой.");
        if (!Files.exists(file)) return new JsonObject();
        if (Files.size(file) > 1024 * 1024) throw new IOException("Файл настроек проекта превышает 1 МиБ.");
        try { return JsonParser.parseString(Files.readString(file)).getAsJsonObject(); }
        catch (RuntimeException error) { throw new IOException("Некорректный JSON: .agty/agty-ai-assistant.json", error); }
    }
    public synchronized boolean snapshotsEnabled() throws IOException {
        var updating = pending.get(file); if (updating != null) return updating;
        var data = read();
        if (!data.has("snapshotsEnabled")) return true;
        var value = data.get("snapshotsEnabled");
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw new IOException("snapshotsEnabled должен быть true или false.");
        return value.getAsBoolean();
    }
    public synchronized void saveSnapshotsEnabled(boolean enabled) throws IOException {
        synchronized (lock) {
            var data = read(); data.addProperty("snapshotsEnabled", enabled); write(data);
        }
    }
    public synchronized boolean versionControlWarningDismissed() throws IOException {
        var data = read();
        if (!data.has("versionControlWarningDismissed")) return false;
        var value = data.get("versionControlWarningDismissed");
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw new IOException("versionControlWarningDismissed должен быть true или false.");
        return value.getAsBoolean();
    }
    public synchronized void saveVersionControlWarningDismissed(boolean dismissed) throws IOException {
        synchronized (lock) {
            var data = read(); data.addProperty("versionControlWarningDismissed", dismissed); write(data);
        }
    }
    private void write(JsonObject data) throws IOException {
        data.addProperty("version", 1);
        Files.createDirectories(directory);
        var temporary = Files.createTempFile(directory, "settings-", ".tmp");
        try {
            Files.writeString(temporary, new GsonBuilder().setPrettyPrinting().create().toJson(data) + "\n");
            try { Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException error) { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
    }
}
