package org.agty.aiassistant.execution;

import org.agty.aiassistant.chat.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Execution belongs to the project; views may attach and detach without cancelling tasks. */
public final class TaskRunner implements AutoCloseable {
    public enum State { QUEUED, RUNNING, WAITING_USER, SUCCEEDED, FAILED, CANCELLED }
    public static final class Task {
        public final String id = UUID.randomUUID().toString();
        public final ChatSessions.Session session;
        public final ChatProvider.Request request;
        public final String question, provider;
        public final Path directory;
        public final long startedAt = System.nanoTime();
        private volatile long finishedDurationMillis = -1;
        public volatile State state = State.QUEUED;
        public volatile org.agty.aiassistant.changes.WorkspaceChanges workspace;
        public volatile String changeWarning = "";
        public volatile String status = "В очереди";
        public boolean notSubmitted;
        public final Map<String, com.google.gson.JsonObject> denials = new ConcurrentHashMap<>();
        public final Map<String, com.google.gson.JsonObject> pending = new LinkedHashMap<>();
        private volatile boolean cancelled;
        private boolean failed;
        private Task(ChatSessions.Session session, ChatProvider.Request request, String question, String provider, Path directory) {
            this.session = session; this.request = request; this.question = question; this.provider = provider; this.directory = directory;
        }
        public boolean active() { return state == State.QUEUED || state == State.RUNNING || state == State.WAITING_USER; }
        public long elapsedMillis() {
            long finished = finishedDurationMillis;
            return finished >= 0 ? finished : TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
        }
    }
    private record Queued(ChatSessions.Session session, java.util.function.Supplier<ChatProvider.Request> factory, Path directory,
                          String prompt, String question, String provider, boolean write) { }
    private final Map<String, java.util.concurrent.ConcurrentLinkedDeque<Queued>> queued = new ConcurrentHashMap<>();
    private final Map<String, Integer> queuePauses = new HashMap<>();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<String, Task> allTasks = new ConcurrentHashMap<>();
    private final Map<String, Task> tasks = new ConcurrentHashMap<>();
    // One plugin classloader is shared by all IDEA projects. A cwd may be opened in more than one project.
    private static final WorkspaceLocks WRITERS = new WorkspaceLocks();
    private final CopyOnWriteArrayList<Consumer<Task>> listeners = new CopyOnWriteArrayList<>();
    private final Consumer<Runnable> dispatch;
    private final Consumer<Task> beforeWrite;
    private final java.util.function.UnaryOperator<ChatEvent> eventProcessor;
    private final java.util.function.Function<ChatSessions.Message, String> fullText;
    private volatile boolean closed;
    public TaskRunner(Consumer<Runnable> dispatch) { this(dispatch, task -> {}); }
    public TaskRunner(Consumer<Runnable> dispatch, Consumer<Task> beforeWrite) { this(dispatch, beforeWrite, message -> message.markdown); }
    public TaskRunner(Consumer<Runnable> dispatch, Consumer<Task> beforeWrite, java.util.function.Function<ChatSessions.Message, String> fullText) {
        this(dispatch, beforeWrite, fullText, java.util.function.UnaryOperator.identity());
    }
    public TaskRunner(Consumer<Runnable> dispatch, Consumer<Task> beforeWrite, java.util.function.Function<ChatSessions.Message, String> fullText,
                      java.util.function.UnaryOperator<ChatEvent> eventProcessor) {
        this.dispatch = dispatch; this.beforeWrite = beforeWrite; this.fullText = fullText; this.eventProcessor = eventProcessor;
    }
    public AutoCloseable subscribe(Consumer<Task> listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }
    public void markEdited(Path path) {
        for (var task : tasks.values()) {
            var snapshot = task.workspace;
            if (task.active() && snapshot != null) snapshot.markEdited(path);
        }
    }
    @FunctionalInterface public interface WorkspaceAction { void run() throws Exception; }
    public void withWorkspaceLock(Path directory, WorkspaceAction action) throws Exception {
        if (closed) throw new IllegalStateException("Проект закрыт.");
        try (var lock = WRITERS.acquire(directory.toRealPath(), () -> closed)) {
            if (closed) throw new IllegalStateException("Проект закрыт."); action.run();
        }
    }
    public boolean anyActive() { return tasks.values().stream().anyMatch(Task::active); }
    public List<com.google.gson.JsonObject> denials(String sessionId) {
        return allTasks.values().stream().filter(task -> task.session.id.equals(sessionId))
                .sorted(java.util.Comparator.comparingLong((Task task) -> task.startedAt).reversed())
                .flatMap(task -> task.denials.values().stream()).limit(10).map(com.google.gson.JsonObject::deepCopy).toList();
    }
    public void consumeDenial(String sessionId, String id) {
        allTasks.values().stream().filter(task -> task.session.id.equals(sessionId)).forEach(task -> task.denials.remove(id));
    }
    public Task taskByRequest(String id) { return allTasks.get(id); }
    public Task task(String sessionId) { return tasks.get(sessionId); }
    public synchronized Task start(ChatSessions.Session session, ChatProvider.Request request, Path directory,
                                   String prompt, String question, String provider, boolean write) throws Exception {
        return startTask(session, request, directory, prompt, question, provider, write, true);
    }
    private synchronized Task startTask(ChatSessions.Session session, ChatProvider.Request request, Path directory,
                                       String prompt, String question, String provider, boolean write, boolean consumeDraft) throws Exception {
        if (closed) throw new IllegalStateException("Проект закрыт.");
        Task previous = tasks.get(session.id);
        if (previous != null && previous.active()) throw new IllegalStateException("В этом чате уже выполняется задача.");
        Path canonical = directory.toRealPath();
        Task task = new Task(session, request, question, provider, canonical);
        tasks.put(session.id, task); allTasks.put(task.id, task);
        append(session, "Вы", question);
        if (consumeDraft && session.draft.equals(question)) session.draft = "";
        publish(task);
        workers.submit(() -> execute(task, canonical, prompt, write));
        return task;
    }
    public synchronized void enqueue(ChatSessions.Session session, java.util.function.Supplier<ChatProvider.Request> factory, Path directory,
                                     String prompt, String question, String provider, boolean write) throws Exception {
        if (closed) throw new IllegalStateException("Проект закрыт.");
        Task current = tasks.get(session.id);
        if ((current == null || !current.active()) && !queuePauses.containsKey(session.id)) { start(session, factory.get(), directory, prompt, question, provider, write); return; }
        queued.computeIfAbsent(session.id, key -> new java.util.concurrent.ConcurrentLinkedDeque<>()).add(new Queued(session, factory, directory, prompt, question, provider, write));
        session.queuedMessages.add(question); if (current != null) publish(current);
    }
    public int queuedCount(String sessionId) { var queue = queued.get(sessionId); return queue == null ? 0 : queue.size(); }
    /** Hold dispatch across the queue inspector, including a completion racing with opening it. */
    public synchronized AutoCloseable pauseQueue(ChatSessions.Session session) {
        queuePauses.merge(session.id, 1, Integer::sum);
        var released = new java.util.concurrent.atomic.AtomicBoolean();
        return () -> {
            if (!released.compareAndSet(false, true)) return;
            synchronized (TaskRunner.this) {
                int count = queuePauses.getOrDefault(session.id, 1) - 1;
                if (count > 0) queuePauses.put(session.id, count);
                else { queuePauses.remove(session.id); dispatch.accept(() -> advanceQueue(session.id)); }
            }
        };
    }
    public synchronized List<String> queuedMessages(ChatSessions.Session session) { return List.copyOf(session.queuedMessages); }
    public synchronized void removeQueued(ChatSessions.Session session, int index) {
        if (!queuePauses.containsKey(session.id)) throw new IllegalStateException("Сначала приостановите очередь.");
        if (index < 0 || index >= session.queuedMessages.size()) return;
        var queue = queued.get(session.id);
        if (queue != null) {
            var pending = List.copyOf(queue);
            int runnableIndex = index - (session.queuedMessages.size() - pending.size());
            if (runnableIndex >= 0 && runnableIndex < pending.size()) queue.remove(pending.get(runnableIndex));
        }
        session.queuedMessages.remove(index);
        var task = tasks.get(session.id); if (task != null) publish(task);
    }
    public void steer(String sessionId, String prompt) {
        steer(sessionId, prompt, prompt, null);
    }
    public void steer(String sessionId, String prompt, String question, ChatProvider.Request preparedRequest) {
        Task task = tasks.get(sessionId);
        if (task == null || !task.active()) throw new IllegalStateException("Нет активной задачи.");
        workers.submit(() -> {
            try {
                (preparedRequest == null ? task.request : preparedRequest).steer(prompt);
                dispatch.accept(() -> { append(task.session, "Уточнение", question); publish(task); });
            } catch (Exception e) { dispatch.accept(() -> { task.status = "Уточнение не доставлено: " + e.getMessage(); publish(task); }); }
        });
    }
    private void execute(Task task, Path directory, String prompt, boolean write) {
        WorkspaceLocks.Lease lease = null;
        try {
            if (write) lease = WRITERS.acquire(directory, () -> task.cancelled || closed);
            if (task.cancelled) throw new CancellationException();
            new org.agty.aiassistant.security.ProjectAccessPolicy(directory).request(write).requireAllowed();
            dispatch.accept(() -> { if (!task.cancelled) { task.state = State.RUNNING; task.status = "Выполняется"; publish(task); } });
            if (write) {
                var prepared = new CompletableFuture<Void>();
                dispatch.accept(() -> {
                    try {
                        if (task.cancelled) throw new CancellationException();
                        beforeWrite.accept(task); prepared.complete(null);
                    } catch (Exception e) { prepared.completeExceptionally(e); }
                });
                while (true) {
                    if (task.cancelled || closed) throw new CancellationException();
                    try { prepared.get(100, TimeUnit.MILLISECONDS); break; }
                    catch (TimeoutException ignored) { /* A modal or busy UI must not prevent cancellation. */ }
                }
            }
            if (task.cancelled) throw new CancellationException();
            if (write) task.workspace = org.agty.aiassistant.changes.WorkspaceChanges.capture(directory);
            if (task.cancelled || closed) throw new CancellationException();
            task.request.run(directory, prompt, event -> {
                if (task.workspace != null && event.complete() && event.details() != null
                        && event.details().has("type") && event.details().get("type").getAsString().equals("fileChange"))
                    task.workspace.report(event.id(), event.details());
                var prepared = eventProcessor.apply(event);
                dispatch.accept(() -> reduce(task, prepared));
            });
            collectChanges(task);
            task.finishedDurationMillis = task.elapsedMillis();
            dispatch.accept(() -> finish(task, task.cancelled ? State.CANCELLED : task.failed ? State.FAILED : State.SUCCEEDED, task.cancelled ? "Остановлено" : task.failed ? task.status : "Готово"));
        } catch (Exception e) {
            if (!task.cancelled && !(e instanceof CancellationException))
                com.intellij.openapi.diagnostic.Logger.getInstance(TaskRunner.class).warn("Codex task failed:\n" + failureStack(e));
            if (e instanceof org.agty.aiassistant.core.ThreadWriterBusyException) {
                // Resume was rejected before any turn: concurrent files belong to the other writer.
                var snapshot = task.workspace; task.workspace = null;
                if (snapshot != null) try { snapshot.close(); }
                catch (java.io.IOException cleanupFailure) {
                    task.changeWarning = "Не удалось удалить временный снимок неотправленной задачи.";
                    com.intellij.openapi.diagnostic.Logger.getInstance(TaskRunner.class).warn("Codex snapshot cleanup failed:\n" + failureStack(cleanupFailure));
                }
            } else collectChanges(task);
            task.finishedDurationMillis = task.elapsedMillis();
            dispatch.accept(() -> {
                if (!task.cancelled && e instanceof org.agty.aiassistant.core.ThreadWriterBusyException) {
                    task.notSubmitted = true;
                    if (task.session.draft.isEmpty()) task.session.draft = task.question;
                }
                finish(task, task.cancelled || e instanceof CancellationException ? State.CANCELLED : State.FAILED,
                        task.cancelled ? "Остановлено" : "Ошибка: " + e.getMessage());
            });
        } finally { if (lease != null) lease.close(); }
    }
    /** Exception messages may echo prompts, config values or credentials. Log stack locations only. */
    static String failureStack(Throwable failure) {
        StringBuilder diagnostic = new StringBuilder();
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (int depth = 0; failure != null && depth < 8 && seen.add(failure); depth++, failure = failure.getCause()) {
            if (depth > 0) diagnostic.append("Caused by: ");
            diagnostic.append(failure.getClass().getName()).append('\n');
            var frames = failure.getStackTrace();
            for (int i = 0; i < Math.min(frames.length, 40); i++) diagnostic.append("  at ").append(frames[i]).append('\n');
        }
        return diagnostic.toString();
    }
    private void collectChanges(Task task) {
        if (task.workspace != null) {
            try { task.workspace.finish(); }
            catch (Exception e) { task.changeWarning = "Не удалось зафиксировать версии: " + e.getMessage(); }
        }
    }
    private void reduce(Task task, ChatEvent event) {
        if (!task.active()) return;
        var session = task.session;
        if (event.details() != null && event.details().has("eventType") && event.details().get("eventType").getAsString().equals("guardianDenial")) {
            var denial = event.details().deepCopy(); denial.remove("eventType"); task.denials.put(event.id(), denial);
        }
        if (org.agty.aiassistant.context.ContextGuard.isCompaction(event)) session.contextDelivery.clear();
        switch (event.kind()) {
            case SESSION -> { if (!event.text().isBlank()) { if (!session.remoteId().isEmpty() && !session.remoteId().equals(event.text())) session.contextDelivery.clear(); session.nativeSessionId = event.text(); session.history = ""; } }
            case MODEL -> { session.effectiveModel = event.text(); session.confirmedThreadId = session.remoteId(); }
            case USAGE -> session.tokenUsage = event.text();
            case STATUS -> task.status = event.text();
            case SERVER_REQUEST -> {
                task.state = State.WAITING_USER;
                task.pending.put(event.id(), com.google.gson.JsonParser.parseString(event.text()).getAsJsonObject());
                task.status = "Требуется ответ (" + task.pending.size() + ")";
                serverCard(task, event.id(), "Требуется ответ", "Запрос Codex: `" + event.title() + "`. Откройте «Ответить» для просмотра операции и допустимых решений.", false);
            }
            case SERVER_RESOLVED -> {
                task.pending.remove(event.id());
                boolean responseSent = event.details() != null && event.details().has("responseSent")
                        && event.details().get("responseSent").getAsBoolean();
                serverCard(task, event.id(), responseSent ? "Ответ отправлен" : "Запрос закрыт",
                        responseSent ? "Ответ передан Codex. Работа продолжается."
                                : "Ожидание ответа завершено. Этот запрос больше не активен.", true);
                task.state = task.pending.isEmpty() ? State.RUNNING : State.WAITING_USER;
                task.status = task.pending.isEmpty() ? "Выполняется" : "Требуется ответ (" + task.pending.size() + ")";
            }
            case ERROR -> { task.failed = true; append(session, "Ошибка", event.text()); task.status = event.text(); }
            case MESSAGE, ACTIVITY -> {
                boolean activity = event.kind() == ChatEvent.Kind.ACTIVITY;
                String id = task.id + ":" + (event.id().isEmpty() ? UUID.randomUUID() : event.id());
                var message = session.messages.stream().filter(m -> m.id.equals(id)).findFirst().orElse(null);
                if (activity && event.title().startsWith("Пояснение") && event.text().isBlank()) {
                    if (message != null) session.messages.remove(message);
                    break;
                }
                if (message == null) { message = new ChatSessions.Message(); message.id = id; session.messages.add(message); }
                message.title = activity ? event.title() : task.provider;
                message.markdown = event.text(); message.artifact = event.artifact();
                message.imageArtifact = event.details() != null && event.details().has("imageArtifact") ? event.details().get("imageArtifact").getAsString() : ""; message.activity = activity; message.complete = event.complete();
            }
            default -> { }
        }
        publish(task);
    }
    private static void serverCard(Task task, String requestId, String title, String text, boolean complete) {
        String id = task.id + ":server:" + requestId;
        var message = task.session.messages.stream().filter(candidate -> candidate.id.equals(id)).findFirst().orElse(null);
        if (message == null) { if (complete) return; message = new ChatSessions.Message(); message.id = id; task.session.messages.add(message); }
        message.title = title; message.markdown = text; message.activity = true; message.complete = complete;
    }
    private synchronized void finish(Task task, State state, String status) {
        if (!task.active()) return;
        if (state != State.SUCCEEDED) task.session.contextDelivery.clear();
        task.session.messages.stream().filter(message -> message.id.startsWith(task.id + ":server:") && !message.complete).forEach(message -> {
            message.title = "Ожидание закрыто"; message.markdown = "Задача завершена; этот запрос больше не принимает ответы."; message.complete = true;
        });
        task.pending.clear();
        task.status = status;
        task.session.lastSuccessfulTaskMillis = state == State.SUCCEEDED ? task.finishedDurationMillis : -1;
        task.session.totalTaskMillis += task.finishedDurationMillis;
        task.state = state;
        task.session.messages.stream().filter(m -> m.id.startsWith(task.id + ":")).forEach(m -> m.complete = true);
        if (state == State.FAILED || state == State.CANCELLED) append(task.session, "Запрос не завершён", status);
        if (state == State.SUCCEEDED && task.session.remoteId().isEmpty()) {
            String answer = String.join("\n", task.session.messages.stream()
                    .filter(m -> m.id.startsWith(task.id + ":") && !m.activity).map(fullText).toList());
            task.session.history += "USER:\n" + task.question + "\nASSISTANT:\n" + answer + "\n";
        }
        publish(task);
        if (!closed && state == State.SUCCEEDED) {
            advanceQueue(task.session.id);
        } else if (state == State.FAILED || state == State.CANCELLED) {
            queued.remove(task.session.id);
            if (!task.session.queuedMessages.isEmpty()) append(task.session, "Очередь", "Автозапуск остановлен; подготовленные сообщения сохранены. Откройте /queue.");
        }
    }
    private synchronized void advanceQueue(String sessionId) {
        Task current = tasks.get(sessionId);
        if (closed || queuePauses.containsKey(sessionId) || current != null
                && (current.active() || current.state != State.SUCCEEDED)) return;
        var queue = queued.get(sessionId);
        var next = queue == null ? null : queue.poll();
        if (next == null) return;
        int index = next.session.queuedMessages.size() - queue.size() - 1;
        boolean removed = false;
        try {
            var request = next.factory.get();
            if (index >= 0) { next.session.queuedMessages.remove(index); removed = true; }
            startTask(next.session, request, next.directory, next.prompt, next.question, next.provider, next.write, false);
        } catch (Exception e) {
            if (removed) next.session.queuedMessages.add(index, next.question);
            queued.remove(sessionId);
            append(next.session, "Очередь", "Не удалось запустить сообщение; подготовленные сообщения сохранены в /queue: " + e.getMessage());
            if (current != null) publish(current);
        }
    }
    private static void append(ChatSessions.Session session, String title, String text) {
        var message = new ChatSessions.Message(); message.id = "local-" + UUID.randomUUID();
        message.title = title; message.markdown = text; session.messages.add(message);
    }
    private void publish(Task task) { listeners.forEach(listener -> listener.accept(task)); }
    public void respond(String sessionId, String requestId, com.google.gson.JsonObject answer) {
        Task task = tasks.get(sessionId);
        if (task == null || !task.active() || !task.pending.containsKey(requestId))
            throw new IllegalStateException("Запрос больше не ожидает ответа.");
        // Remove before the asynchronous write so repeated clicks cannot send a second answer.
        task.pending.remove(requestId);
        task.state = task.pending.isEmpty() ? State.RUNNING : State.WAITING_USER; publish(task);
        workers.submit(() -> {
            try {
                task.request.respond(requestId, answer);
                dispatch.accept(() -> {
                    if (!task.active()) return;
                    if (task.pending.isEmpty()) task.status = "Ответ отправлен";
                    publish(task);
                });
            } catch (Exception e) {
                dispatch.accept(() -> { task.status = "Ответ не доставлен: " + e.getMessage(); publish(task); });
            }
        });
    }
    public void cancel(String sessionId) {
        Task task = tasks.get(sessionId);
        if (task == null || !task.active()) return;
        task.cancelled = true;
        workers.submit(task.request::cancel);
    }
    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        tasks.values().stream().filter(Task::active).forEach(task -> { task.cancelled = true; workers.submit(task.request::cancel); });
        listeners.clear();
        workers.shutdown();
        Thread.startVirtualThread(() -> {
            try {
                if (workers.awaitTermination(30, TimeUnit.SECONDS)) for (var task : allTasks.values())
                    if (task.workspace != null) task.workspace.close();
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            catch (java.io.IOException ignored) { }
        });
    }
}
