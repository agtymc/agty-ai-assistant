package org.agty.aiassistant.changes;

import com.google.gson.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Captures real pre-task bytes, never Git HEAD. Unattributed changes remain visible but cannot be rolled back automatically. */
public final class WorkspaceChanges implements AutoCloseable {
    public enum Operation { CREATE, MODIFY, DELETE, RENAME }
    public record Version(boolean exists, Path backup, String sha256, boolean trustworthy, String mode) {
        public Version(boolean exists, Path backup, String sha256, boolean trustworthy) { this(exists, backup, sha256, trustworthy, ""); }
    }
    public record Change(String source, String target, Operation operation, Version before, Version after,
                         Version targetBefore, String patch, boolean proven) {
        @Override public String toString() { return operation + " · " + source + (source.equals(target) ? "" : " → " + target) + (proven ? "" : " · откат недоступен"); }
    }
    private final Path root, stash;
    private final Map<String, Version> baseline = new LinkedHashMap<>();
    private final Map<String, JsonObject> items = new LinkedHashMap<>();
    private final Set<String> edited = ConcurrentHashMap.newKeySet();
    private final List<Change> changes = new ArrayList<>();
    private long scanBudgetNanos = java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
    private long scanStarted;
    private boolean limited;
    public boolean snapshotLimited() { return limited; }
    private boolean withinBudget() {
        if (System.nanoTime() - scanStarted < scanBudgetNanos && !Thread.currentThread().isInterrupted()) return true;
        limited = true; inventoryComplete = false; return false;
    }
    private boolean targeted;
    private final Map<String, JsonObject> planned = new LinkedHashMap<>();
    /** No project traversal: collect only explicit file-change paths. */
    public static WorkspaceChanges targeted(Path directory) throws IOException {
        var tracker = new WorkspaceChanges(directory.toRealPath(), Files.createTempDirectory("agty-task-versions-"));
        tracker.targeted = true; tracker.inventoryComplete = false; tracker.scanStarted = System.nanoTime();
        return tracker;
    }
    public synchronized void plan(String itemId, JsonObject item) {
        if (item != null && item.has("changes")) planned.put(itemId, item.deepCopy());
    }
    /** Called while the server is waiting for approval, before its response releases the write. */
    public synchronized void captureBeforeApproval(String itemId) throws IOException {
        var item = planned.get(itemId);
        if (item == null || items.containsKey(itemId)) return;
        scanStarted = System.nanoTime();
        for (var element : item.getAsJsonArray("changes")) {
            var change = element.getAsJsonObject();
            capturePath(change.get("path").getAsString());
            var kind = change.getAsJsonObject("kind");
            if (kind != null && kind.has("move_path") && !kind.get("move_path").isJsonNull()) capturePath(kind.get("move_path").getAsString());
        }
    }
    private void capturePath(String name) throws IOException {
        Path path = safe(name); String relative = relative(path);
        if (eligible(relative) && !baseline.containsKey(relative)) baseline.put(relative, version(path));
    }
    private boolean inventoryComplete = true;
    private long stored;
    private static final long MAX_BYTES = 256L * 1024 * 1024;
    private static final Set<String> EXCLUDED = Set.of(".git", ".agty", ".idea", ".gradle", "build", "node_modules", ".venv", "venv", ".intellijPlatform", "out", "target", "__pycache__");
    private WorkspaceChanges(Path root, Path stash) { this.root = root; this.stash = stash; }
    public static WorkspaceChanges capture(Path directory) throws IOException { return capture(directory, java.time.Duration.ofSeconds(2)); }
    public static WorkspaceChanges capture(Path directory, java.time.Duration budget) throws IOException {
        var tracker = new WorkspaceChanges(directory.toRealPath(), Files.createTempDirectory("agty-task-versions-"));
        tracker.scanBudgetNanos = Math.max(0, budget.toNanos()); tracker.scanStarted = System.nanoTime();
        try {
            Files.walkFileTree(tracker.root, new SimpleFileVisitor<>() {
                @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (!tracker.withinBudget()) return FileVisitResult.TERMINATE;
                    return !dir.equals(tracker.root) && EXCLUDED.contains(dir.getFileName().toString()) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    if (!tracker.withinBudget()) return FileVisitResult.TERMINATE;
                    if (EXCLUDED.contains(file.getFileName().toString())) return FileVisitResult.CONTINUE;
                    if (tracker.baseline.size() >= 100_000) { tracker.inventoryComplete = false; return FileVisitResult.TERMINATE; }
                    tracker.baseline.put(tracker.relative(file), tracker.version(file)); return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFileFailed(Path file, IOException e) { tracker.inventoryComplete = false; return FileVisitResult.CONTINUE; }
            });
            return tracker;
        } catch (Exception e) { tracker.close(); throw e; }
    }
    public Path root() { return root; }
    /** Resolve existing aliases/junctions while retaining the suffix of a not-yet-existing file. */
    public static Path canonical(Path file) throws IOException {
        Path absolute = file.toAbsolutePath().normalize(), existing = absolute;
        while (existing != null && !Files.exists(existing)) existing = existing.getParent();
        if (existing == null) throw new IOException("Путь недоступен: " + file);
        return existing.toRealPath().resolve(existing.relativize(absolute)).normalize();
    }
    public void markEdited(Path file) {
        try { edited.add(relative(safe(canonical(file).toString()))); }
        catch (IOException ignored) { }
    }
    public synchronized void report(String itemId, JsonObject item) {
        if (item != null && item.has("changes")) items.put(itemId, item.deepCopy());
    }
    private Version original(String name) {
        return baseline.getOrDefault(name, new Version(false, null, "", inventoryComplete && eligible(name)));
    }
    private boolean eligible(String name) {
        for (Path part : Path.of(name)) if (EXCLUDED.contains(part.toString())) return false;
        return true;
    }
    private String relative(Path path) { return root.relativize(path.toAbsolutePath().normalize()).toString(); }
    private Path safe(String name) throws IOException {
        if (Files.isSymbolicLink(root) || !root.toRealPath().equals(root)) throw new IOException("Рабочий каталог заменён ссылкой; автоматическая запись запрещена.");
        Path path = root.resolve(name).toAbsolutePath().normalize();
        if (!path.startsWith(root) || path.equals(root)) throw new IOException("Путь вне рабочего каталога.");
        for (Path part : root.relativize(path)) if (part.toString().equalsIgnoreCase(".git")) throw new IOException("Автоматический откат метаданных Git запрещён.");
        Path parent = path;
        while (parent != null && !parent.equals(root)) {
            if (Files.isSymbolicLink(parent) || Files.exists(parent, LinkOption.NOFOLLOW_LINKS) && !parent.toRealPath().startsWith(root))
                throw new IOException("Откат через ссылку вне рабочего каталога запрещён."); parent = parent.getParent();
        }
        return path;
    }
    private Version version(Path file) throws IOException {
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return new Version(false, null, "", true);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !withinBudget()) return new Version(true, null, "", false);
        Path copy = null; String hash = "";
        try {
            try {
                if (((Number) Files.getAttribute(file, "unix:nlink", LinkOption.NOFOLLOW_LINKS)).longValue() > 1)
                    return new Version(true, null, "", false);
            } catch (UnsupportedOperationException ignored) { }
            long size = Files.size(file);
            if (size > MAX_BYTES - stored) return new Version(true, null, "", false);
            FileMetadata.capture(file); // reject EFS/special metadata before any plaintext is read or persisted
            hash = snapshotHash(file);
            copy = Files.createTempFile(stash, "version-", ".bin");
            copyBounded(file, copy, MAX_BYTES - stored, () -> withinBudget());
            stored += Files.size(copy);
            return new Version(true, copy, hash, hash.equals(snapshotHash(copy)) && hash.equals(snapshotHash(file)) && mode(copy).equals(mode(file)), mode(file));
        } catch (IOException e) {
            // Unsupported ACL/streams/privileged metadata remove only this file's right to automatic undo.
            // A project can still run a task and show other, fully captured files.
            if (copy != null) try { Files.deleteIfExists(copy); } catch (IOException ignored) { }
            return new Version(Files.exists(file, LinkOption.NOFOLLOW_LINKS), null, hash, false);
        }
    }
    private static String mode(Path path) throws IOException { return FileMetadata.fingerprint(path); }
    private String snapshotHash(Path path) throws IOException { return hash(path, this::withinBudget); }
    private static String hash(Path path) throws IOException { return hash(path, () -> true); }
    private static String hash(Path path, java.util.function.BooleanSupplier allowed) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                byte[] buffer = new byte[65536]; int count; long total = 0;
                while ((count = input.read(buffer)) >= 0) {
                    if (!allowed.getAsBoolean()) throw new IOException("Исчерпан бюджет снимка изменений.");
                    total += count; if (total > MAX_BYTES) throw new IOException("Файл превышает лимит снимка 256 MiB.");
                    digest.update(buffer, 0, count);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    public static byte[] bytes(Version version) throws IOException {
        if (!version.exists) return new byte[0];
        if (version.backup == null) throw new IOException("Полная исходная версия не сохранена.");
        byte[] value;
        try (var input = Files.newInputStream(version.backup, LinkOption.NOFOLLOW_LINKS)) { value = readBounded(input, (int) MAX_BYTES); }
        try {
            if (!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)).equals(version.sha256))
                throw new IOException("Сохранённая версия повреждена; автоматический откат запрещён.");
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        return value;
    }
    private static String text(Version version) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes(version))).toString();
    }
    public synchronized void finish() throws IOException {
        scanStarted = System.nanoTime();
        changes.clear();
        Map<String, String> expected = new HashMap<>(); Set<String> unproven = new HashSet<>();
        Map<String, String> sourceForTarget = new LinkedHashMap<>(); Map<String, String> patches = new HashMap<>();
        Map<String, String> reportedKinds = new HashMap<>();
        for (var item : items.values()) for (var element : item.getAsJsonArray("changes")) {
            var change = element.getAsJsonObject();
            try {
                String source = relative(safe(change.get("path").getAsString()));
                var kind = change.getAsJsonObject("kind"); String type = kind.get("type").getAsString();
                String target = kind.has("move_path") && !kind.get("move_path").isJsonNull() ? relative(safe(kind.get("move_path").getAsString())) : source;
                String patch = change.get("diff").getAsString();
                reportedKinds.put(target, type);
                String origin = sourceForTarget.getOrDefault(source, source);
                if (!source.equals(target) && sourceForTarget.containsKey(source)) {
                    // An overwritten intermediate destination has its own user baseline. A flattened
                    // A→B→C change cannot restore B, so it must never claim a complete reversible change.
                    if (original(source).exists) unproven.add(target);
                    sourceForTarget.remove(source);
                    String earlier = patches.remove(source); if (earlier != null) patches.put(target, earlier);
                    if (unproven.remove(source)) unproven.add(target);
                }
                sourceForTarget.put(target, origin); patches.merge(target, patch, (a, b) -> a + "\n" + b);
                try {
                    String before = expected.containsKey(source) ? expected.get(source) : text(original(source));
                    String after = StrictPatch.apply(before, patch);
                    if (type.equals("delete") && !after.isEmpty()) throw new IllegalStateException();
                    expected.put(target, after);
                    if (!source.equals(target) || type.equals("delete")) expected.put(source, "");
                } catch (Exception e) { unproven.add(target); }
            } catch (IOException | RuntimeException e) { inventoryComplete = false; }
        }
        for (var pair : sourceForTarget.entrySet()) {
            String target = pair.getKey(), source = pair.getValue();
            Version before = original(source), after = version(safe(target)), targetBefore = original(target);
            boolean rename = !source.equals(target);
            Operation operation = rename ? Operation.RENAME : targeted && !baseline.containsKey(source)
                    ? "add".equals(reportedKinds.get(target)) ? Operation.CREATE : "delete".equals(reportedKinds.get(target)) ? Operation.DELETE : Operation.MODIFY
                    : !before.exists ? Operation.CREATE : !after.exists ? Operation.DELETE : Operation.MODIFY;
            boolean proven = !unproven.contains(target) && before.trustworthy && after.trustworthy && targetBefore.trustworthy
                    && !edited.contains(source) && !edited.contains(target);
            try { proven &= expected.containsKey(target) && expected.get(target).equals(text(after)); }
            catch (IOException e) { proven = false; }
            if (rename) proven &= !Files.exists(safe(source), LinkOption.NOFOLLOW_LINKS);
            changes.add(new Change(source, target, operation, before, after, targetBefore, patches.get(target), proven));
        }
        if (targeted) return;
        // Shell tools can change files without emitting fileChange items. Show those bytes too,
        // but never infer ownership over concurrent edits merely from a before/after difference.
        Set<String> reported = new HashSet<>();
        for (var change : changes) { reported.add(change.source); reported.add(change.target); }
        Set<String> observed = new LinkedHashSet<>(baseline.keySet());
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (!withinBudget()) return FileVisitResult.TERMINATE;
                return !dir.equals(root) && EXCLUDED.contains(dir.getFileName().toString()) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) {
                if (!withinBudget()) return FileVisitResult.TERMINATE;
                String name = relative(path);
                if (eligible(name) && observed.size() < 100_000) observed.add(name);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFileFailed(Path path, IOException e) { inventoryComplete = false; return FileVisitResult.CONTINUE; }
        });
        for (String name : observed) {
            if (!withinBudget()) break;
            if (reported.contains(name) || !eligible(name)) continue;
            Version before = original(name);
            Path path;
            try { path = safe(name); } catch (IOException e) { continue; }
            boolean exists = Files.exists(path, LinkOption.NOFOLLOW_LINKS);
            if (exists == before.exists && (!exists || Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                    && !before.sha256.isEmpty() && Files.size(path) <= MAX_BYTES && snapshotHash(path).equals(before.sha256) && (!before.trustworthy || mode(path).equals(before.mode)))) continue;
            Version after = version(path);
            Operation operation = !before.exists ? Operation.CREATE : !after.exists ? Operation.DELETE : Operation.MODIFY;
            changes.add(new Change(name, name, operation, before, after, before, "", false));
        }
    }
    public String diff(Change change) throws IOException {
        Path empty = Files.createTempFile(stash, "empty-", ".txt");
        Path before = change.before.exists ? change.before.backup : empty;
        Path after = change.after.exists ? change.after.backup : empty;
        if (before == null || after == null) { Files.deleteIfExists(empty); throw new IOException("Для этого файла не сохранены полные версии."); }
        try {
            var process = new ProcessBuilder(ReadOnlyGit.command(stash, "-c", "core.quotePath=false", "diff", "--no-index", "--no-ext-diff", "--no-textconv", "--", before.toString(), after.toString()))
                    .directory(stash.toFile()).redirectErrorStream(true).start();
            var output = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try { return new String(readBounded(process.getInputStream(), 64 * 1024 * 1024), StandardCharsets.UTF_8); }
                catch (IOException e) { throw new java.util.concurrent.CompletionException(e); }
            });
            try {
                if (!process.waitFor(20, java.util.concurrent.TimeUnit.SECONDS)) { process.destroyForcibly(); throw new IOException("Git diff превысил 20 секунд."); }
                String value = output.get(5, java.util.concurrent.TimeUnit.SECONDS);
                if (process.exitValue() > 1) throw new IOException(value); return value;
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); process.destroyForcibly(); throw new IOException(e); }
            catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) { process.destroyForcibly(); throw new IOException(e); }
        } finally { Files.deleteIfExists(empty); }
    }
    public synchronized void rollbackHunk(Change change, int index) throws IOException {
        if (!changes.contains(change) || !change.proven || change.operation != Operation.MODIFY)
            throw new IOException("Откат hunk доступен только для достоверного изменения обычного файла.");
        verifyCurrent(change.target, change.after);
        var hunks = StrictPatch.hunks(diff(change));
        if (index < 0 || index >= hunks.size()) throw new IOException("Фрагмент не найден.");
        String restored = StrictPatch.apply(text(change.after), StrictPatch.reverse(hunks.get(index)));
        Path backup = Files.createTempFile(stash, "partial-", ".bin");
        copyBounded(change.after.backup, backup, MAX_BYTES);
        Files.writeString(backup, restored, StandardCharsets.UTF_8);
        Version version = new Version(true, backup, hash(backup), true, change.after.mode);
        verifyCurrent(change.target, change.after); write(change.target, version, change.after);
        int position = changes.indexOf(change);
        if (version.sha256.equals(change.before.sha256)) changes.remove(position);
        else changes.set(position, new Change(change.source, change.target, change.operation, change.before, version, change.targetBefore, "", true));
    }
    public synchronized List<Change> changes() { return List.copyOf(changes); }
    private void verifyCurrent(String name, Version expected) throws IOException {
        Path path = safe(name);
        boolean exists = Files.exists(path, LinkOption.NOFOLLOW_LINKS);
        if (exists != expected.exists || exists && (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || !expected.mode.isEmpty() && !mode(path).equals(expected.mode) || !hash(path).equals(expected.sha256)))
            throw new IOException("После задачи изменён файл " + name + ". Откройте сравнение; автоматический откат запрещён.");
        if (edited.contains(name)) throw new IOException("Файл редактировался пользователем: " + name);
    }
    public synchronized void rollback(List<Change> selected) throws IOException {
        if (selected.isEmpty()) return;
        Map<String, Version> restore = new LinkedHashMap<>(), current = new LinkedHashMap<>();
        for (var change : selected) {
            if (!changes.contains(change) || !change.proven) throw new IOException("Нет достоверной базы для отката " + change.source);
            verifyCurrent(change.target, change.after);
            restore.put(change.target, change.targetBefore); current.put(change.target, change.after);
            if (!change.source.equals(change.target)) {
                verifyCurrent(change.source, new Version(false, null, "", true));
                restore.put(change.source, change.before); current.put(change.source, new Version(false, null, "", true));
            }
        }
        // Check every recovery copy before the first mutation; a corrupt later backup must not
        // leave an earlier file reverted merely because recovery also needs a damaged snapshot.
        for (Version version : restore.values()) if (version.exists) bytes(version);
        for (Version version : current.values()) if (version.exists) bytes(version);
        List<String> applied = new ArrayList<>();
        try {
            for (var pair : restore.entrySet()) {
                verifyCurrent(pair.getKey(), current.get(pair.getKey())); write(pair.getKey(), pair.getValue(), current.get(pair.getKey())); applied.add(pair.getKey());
            }
        } catch (IOException e) {
            for (String name : applied.reversed()) {
                try { verifyCurrent(name, restore.get(name)); write(name, current.get(name), restore.get(name)); } catch (IOException recovery) { e.addSuppressed(recovery); }
            }
            throw e;
        }
        changes.removeAll(selected);
    }
    private void write(String name, Version version, Version expected) throws IOException {
        Path path = safe(name);
        if (!version.exists) { verifyCurrent(name, expected); Files.deleteIfExists(path); return; }
        if (version.backup == null) throw new IOException("Нет сохранённой версии " + name);
        if (!hash(version.backup).equals(version.sha256)) throw new IOException("Повреждена сохранённая версия " + name);
        Files.createDirectories(path.getParent()); Path temporary = Files.createTempFile(path.getParent(), ".agty-rollback-", ".tmp");
        try {
            copyBounded(version.backup, temporary, MAX_BYTES);
            if (!hash(temporary).equals(version.sha256) || !version.mode.isEmpty() && !mode(temporary).equals(version.mode))
                throw new IOException("Сохранённая версия изменилась при копировании; автоматический откат запрещён.");
            verifyCurrent(name, expected);
            if (!expected.exists) Files.createLink(path, temporary); // do not clobber a concurrently created user file
            else Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temporary); }
    }
    private static byte[] readBounded(InputStream input, int limit) throws IOException {
        byte[] value = input.readNBytes(limit + 1);
        if (value.length > limit) throw new IOException("Результат превышает безопасный лимит " + limit / (1024 * 1024) + " MiB.");
        return value;
    }
    private static void copyBounded(Path source, Path target, long limit) throws IOException { copyBounded(source, target, limit, () -> true); }
    private static void copyBounded(Path source, Path target, long limit, java.util.function.BooleanSupplier allowed) throws IOException {
        var access = FileMetadata.capture(source);
        try (var input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS);
             var output = Files.newOutputStream(target, StandardOpenOption.TRUNCATE_EXISTING)) {
            byte[] buffer = new byte[65536]; int count; long total = 0;
            while ((count = input.read(buffer)) >= 0) {
                if (!allowed.getAsBoolean()) throw new IOException("Исчерпан бюджет снимка изменений.");
                total += count; if (total > limit) throw new IOException("Снимок превысил лимит 256 MiB.");
                output.write(buffer, 0, count);
            }
        }
        FileMetadata.apply(access, target);
        Files.setLastModifiedTime(target, Files.getLastModifiedTime(source, LinkOption.NOFOLLOW_LINKS));
    }
    @Override public void close() throws IOException {
        try (var paths = Files.walk(stash)) { for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path); }
    }
}
