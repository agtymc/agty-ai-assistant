package org.agty.aiassistant.changes;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.*;

/** Lightweight worktree discovery; no status scan, hooks, remote access or index refresh. */
public final class GitRepositoryProbe {
    public enum State { CONNECTED, NOT_CONNECTED, UNKNOWN }
    public record Result(State state, String detail) { }
    public static Result check(Path root) {
        Process process = null;
        try {
            var builder = new ProcessBuilder("git", "--no-optional-locks", "-c", "core.fsmonitor=false",
                    "rev-parse", "--is-inside-work-tree").directory(root.toFile());
            builder.environment().put("LC_ALL", "C");
            for (String key : new String[]{"GIT_DIR", "GIT_WORK_TREE", "GIT_COMMON_DIR", "GIT_INDEX_FILE"}) builder.environment().remove(key);
            process = builder.start(); var running = process;
            var output = CompletableFuture.supplyAsync(() -> read(running.getInputStream()));
            var errors = CompletableFuture.supplyAsync(() -> read(running.getErrorStream()));
            if (!process.waitFor(2, TimeUnit.SECONDS)) return new Result(State.UNKNOWN, "Проверка Git превысила 2 секунды.");
            String text = output.get(500, TimeUnit.MILLISECONDS), error = errors.get(500, TimeUnit.MILLISECONDS);
            if (process.exitValue() == 0) return text.strip().equals("true")
                    ? new Result(State.CONNECTED, "Проект подключён к Git.")
                    : new Result(State.NOT_CONNECTED, "Проект не является рабочим каталогом Git.");
            if (error.contains("not a git repository")) return new Result(State.NOT_CONNECTED, "Git не подключён к проекту.");
            return new Result(State.UNKNOWN, "Не удалось подтвердить подключение Git. Проверьте доступность и права репозитория.");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt(); return new Result(State.UNKNOWN, "Проверка Git прервана.");
        } catch (Exception error) { return new Result(State.UNKNOWN, "Не удалось проверить Git. Убедитесь, что Git установлен и доступен IDE."); }
        finally { if (process != null && process.isAlive()) process.destroyForcibly(); }
    }
    private static String read(java.io.InputStream input) {
        try (input) {
            byte[] data = input.readNBytes(4097);
            if (data.length > 4096) throw new java.io.IOException("Слишком длинный ответ Git.");
            return new String(data, StandardCharsets.UTF_8);
        } catch (java.io.IOException error) { throw new CompletionException(error); }
    }
    private GitRepositoryProbe() { }
}
