package org.agty.aiassistant.core;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.UUID;

/** A rejected resume: no user turn was submitted and the other writer must remain untouched. */
public final class ThreadWriterBusyException extends IOException {
    private final String threadId;

    public ThreadWriterBusyException(String threadId) {
        super("Сессия " + UUID.fromString(threadId) + " открыта для записи в другом процессе Codex. "
                + "Сообщение не отправлено. Закройте эту сессию во владеющем ею клиенте и повторите отправку "
                + "либо выполните /fork, чтобы создать отдельный чат с её историей. "
                + "Остановка задачи кнопкой ■ сама по себе не освобождает сессию.");
        this.threadId = threadId;
    }

    public String threadId() { return threadId; }

    static ThreadWriterBusyException fromRpc(String method, JsonObject params, JsonObject error) {
        // CLI 0.169.0 reports an InvalidRequest with this exact message, without typed error data.
        // Restrict recovery to resume and its exact thread; never infer that an ambiguous turn/start failed.
        if (!"thread/resume".equals(method) || params == null || error == null) return null;
        String id = CodexStream.string(params, "threadId");
        try { UUID.fromString(id); } catch (IllegalArgumentException ignored) { return null; }
        if (!CodexStream.string(error, "code").equals("-32600")
                || !CodexStream.string(error, "message").equals("thread " + id + " already has an active writer")) return null;
        return new ThreadWriterBusyException(id);
    }
}
