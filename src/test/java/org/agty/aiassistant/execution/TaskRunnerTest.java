package org.agty.aiassistant.execution;

import org.agty.aiassistant.chat.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class TaskRunnerTest {
    @TempDir Path directory;
    static final class Request implements ChatProvider.Request {
        final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        final AtomicInteger cancellations = new AtomicInteger();
        @Override public void run(Path path, String prompt, java.util.function.Consumer<ChatEvent> events) throws Exception {
            entered.countDown(); release.await();
            events.accept(new ChatEvent(ChatEvent.Kind.MESSAGE, "answer", "", prompt, true));
        }
        @Override public void cancel() { cancellations.incrementAndGet(); release.countDown(); }
    }
    @Test void snapshotsCanBeDisabledForAllSessionsThroughProjectPolicy() throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            runner.snapshotsEnabled(() -> false);
            for (int i = 0; i < 2; i++) {
                var session = new ChatSessions.Session(); var request = new Request();
                var task = runner.start(session, request, directory, "question", "question", "Fixture", true);
                assertTrue(request.entered.await(2, TimeUnit.SECONDS)); assertNull(task.workspace);
                request.release.countDown();
            }
        }
    }
    @Test void deletingTheEditedTaskResumesQueueButHonorsManualPause() throws Exception {
        for (boolean manualPause : new boolean[]{false, true}) {
            try (var runner = new TaskRunner(Runnable::run)) {
                var session = new ChatSessions.Session(); var blocked = new Request(); var next = new Request();
                String key;
                try (var lease = runner.pauseQueue(session)) {
                    runner.enqueue(session, () -> blocked, directory, "blocked", "blocked", "Fixture", false);
                    runner.enqueue(session, () -> next, directory, "next", "next", "Fixture", false);
                    key = runner.queueMessages(session).getFirst().id();
                    runner.setQueueEditing(session, key, true);
                }
                assertTrue(runner.queueWaitingForEdits(session));
                if (manualPause) runner.setQueuePaused(session, true);
                try (var lease = runner.pauseQueue(session)) { runner.removeQueued(session, runner.queueIndex(session, key)); }
                assertFalse(runner.queueWaitingForEdits(session)); assertEquals(1, blocked.entered.getCount());
                if (manualPause) {
                    assertFalse(next.entered.await(100, TimeUnit.MILLISECONDS));
                    runner.setQueuePaused(session, false);
                }
                assertTrue(next.entered.await(2, TimeUnit.SECONDS)); next.release.countDown();
            }
        }
    }
    @Test void queueRunsEarlierTasksButPausesAtTheEditedTaskUsingStableIdentity() throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session(); var first = new Request(); var second = new Request(); var edited = new Request();
            runner.start(session, first, directory, "first", "first", "Fixture", false);
            assertTrue(first.entered.await(2, TimeUnit.SECONDS));
            runner.enqueue(session, () -> second, directory, "second", "second", "Fixture", false);
            runner.enqueue(session, () -> edited, directory, "edited", "edited", "Fixture", false);
            String key = runner.queueMessages(session).get(1).id();
            assertTrue(runner.setQueueEditing(session, key, true));
            first.release.countDown(); assertTrue(second.entered.await(2, TimeUnit.SECONDS));
            assertEquals(0, runner.queueIndex(session, key));
            assertFalse(session.queuePaused); assertEquals(1, edited.entered.getCount());
            var paused = new CountDownLatch(1); runner.subscribe(task -> { if (runner.queueWaitingForEdits(session)) paused.countDown(); });
            second.release.countDown(); assertTrue(paused.await(2, TimeUnit.SECONDS));
            assertEquals(1, edited.entered.getCount()); assertEquals(key, runner.queueMessages(session).getFirst().id());
            try (var lease = runner.pauseQueue(session)) {
                runner.editQueued(session, runner.queueIndex(session, key), "saved edit");
                runner.setQueueEditing(session, key, false);
            }
            assertFalse(session.queuePaused, "Editing must not enable the user's manual pause");
            assertFalse(runner.queueWaitingForEdits(session));
            assertTrue(edited.entered.await(2, TimeUnit.SECONDS)); edited.release.countDown();
        }
    }
    @Test void manualPauseSurvivesInspectorClosureUntilExplicitResume() throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session(); var request = new Request();
            try (var inspector = runner.pauseQueue(session)) {
                runner.setQueuePaused(session, true);
                runner.enqueue(session, () -> request, directory, "question", "question", "Fixture", false);
                runner.editQueued(session, 0, "saved edit");
            }
            assertFalse(request.entered.await(100, TimeUnit.MILLISECONDS));
            assertEquals(java.util.List.of("saved edit"), runner.queuedMessages(session));
            runner.setQueuePaused(session, false);
            assertTrue(request.entered.await(2, TimeUnit.SECONDS)); request.release.countDown();
        }
    }
    @Test void queuedEditsPreserveContextAndReorderingControlsActualExecution() throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session();
            var seen = new java.util.concurrent.CopyOnWriteArrayList<String>();
            var done = new CountDownLatch(2);
            java.util.function.Supplier<ChatProvider.Request> factory = () -> new ChatProvider.Request() {
                public void run(Path root, String prompt, java.util.function.Consumer<ChatEvent> events) {
                    seen.add(prompt); events.accept(new ChatEvent(ChatEvent.Kind.DONE, "", "", "", true)); done.countDown();
                }
                public void cancel() { }
            };
            try (var pause = runner.pauseQueue(session)) {
                runner.enqueue(session, factory, directory, org.agty.aiassistant.chat.UserMessageEnvelope.wrap("context\nUSER:\n", "old"), "old", "Fixture", false);
                runner.enqueue(session, factory, directory, "second", "second", "Fixture", false);
                runner.editQueued(session, 0, "edited\nUSER:\nliteral");
                runner.moveQueued(session, 1, 0);
                assertEquals(java.util.List.of("second", "edited\nUSER:\nliteral"), runner.queuedMessages(session));
                assertThrows(IllegalArgumentException.class, () -> runner.editQueued(session, 0, "  "));
                assertTrue(seen.isEmpty());
            }
            assertTrue(done.await(3, TimeUnit.SECONDS));
            assertEquals("second", seen.get(0));
            assertEquals("edited\nUSER:\nliteral", org.agty.aiassistant.chat.UserMessageEnvelope.extract(seen.get(1)));
            assertTrue(seen.get(1).contains("context\nUSER:\n"));
        }
    }
    @Test void serverRejectsClarificationBeforeLocalCompletionEvent() throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session(); var entered = new CountDownLatch(1); var release = new CountDownLatch(1); var fallback = new CountDownLatch(1);
            var request = new ChatProvider.Request() {
                public void run(Path root, String prompt, java.util.function.Consumer<ChatEvent> events) throws Exception { entered.countDown(); release.await(); }
                public void steer(String prompt) throws Exception { throw new java.io.IOException("no active turn: already completed"); }
                public void cancel() { release.countDown(); }
            };
            var task = runner.start(session, request, directory, "first", "first", "Fixture", false);
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            runner.steer(session.id, "clarification", "clarification", null, fallback::countDown);
            assertTrue(fallback.await(2, TimeUnit.SECONDS));
            assertSame(task, runner.task(session.id)); assertTrue(task.active());
            assertEquals(1, session.messages.stream().filter(m -> m.title.equals("Вы")).count());
            release.countDown();
        }
    }
    @Test void completedClarificationCallsFallbackWithoutStartingAnotherTask() {
        try (var runner = new TaskRunner(Runnable::run)) {
            var fallback = new java.util.concurrent.atomic.AtomicInteger();
            runner.steer("missing", "prompt", "question", null, fallback::incrementAndGet);
            assertEquals(1, fallback.get()); assertNull(runner.task("missing"));
        }
    }
    @Test void deletedSessionsDisappearFromTaskHistoryAndActiveOnesAreProtected() throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session(); var request = new Request();
            var done = new CountDownLatch(1);
            runner.subscribe(task -> { if (!task.active()) done.countDown(); });
            var task = runner.start(session, request, directory, "q", "q", "Fixture", false);
            assertTrue(request.entered.await(2, TimeUnit.SECONDS));
            assertThrows(IllegalStateException.class, () -> runner.forgetSessions(java.util.Set.of(session.id)));
            request.release.countDown(); assertTrue(done.await(2, TimeUnit.SECONDS));
            runner.forgetSessions(java.util.Set.of(session.id));
            assertNull(runner.task(session.id)); assertNull(runner.taskByRequest(task.id));
        }
    }

    @Test void lateAnswerWriteDoesNotReplaceCompletedTaskStatus() throws Exception {
        var ready = new CountDownLatch(1); var finishTurn = new CountDownLatch(1);
        var allowAnswerReturn = new CountDownLatch(1); var finished = new CountDownLatch(1);
        var lateDispatch = new CountDownLatch(1);
        var awaitingLateDispatch = new java.util.concurrent.atomic.AtomicBoolean();
        try (var runner = new TaskRunner(action -> {
            boolean late = awaitingLateDispatch.get();
            action.run();
            if (late) lateDispatch.countDown();
        })) {
            var session = new ChatSessions.Session();
            runner.subscribe(task -> { if (task.state == TaskRunner.State.SUCCEEDED) finished.countDown(); });
            var task = runner.start(session, new ChatProvider.Request() {
                public void run(Path path, String prompt, java.util.function.Consumer<ChatEvent> events) throws Exception {
                    events.accept(new ChatEvent(ChatEvent.Kind.SERVER_REQUEST, "question", "item/tool/requestUserInput",
                            "{\"method\":\"item/tool/requestUserInput\",\"params\":{}}", false));
                    ready.countDown(); finishTurn.await();
                }
                public void respond(String id, com.google.gson.JsonObject answer) throws Exception {
                    finishTurn.countDown(); allowAnswerReturn.await();
                }
                public void cancel() { finishTurn.countDown(); allowAnswerReturn.countDown(); }
            }, directory, "", "", "Fixture", false);
            try {
                assertTrue(ready.await(2, TimeUnit.SECONDS));
                runner.respond(session.id, "question", new com.google.gson.JsonObject());
                assertTrue(finished.await(2, TimeUnit.SECONDS));
                awaitingLateDispatch.set(true); allowAnswerReturn.countDown();
                assertTrue(lateDispatch.await(2, TimeUnit.SECONDS));
                assertEquals("Готово", task.status);
                assertEquals(TaskRunner.State.SUCCEEDED, task.state);
            } finally { finishTurn.countDown(); allowAnswerReturn.countDown(); }
        }
    }

    @Test void deliveredAnswersAndClosedRequestsHaveDifferentCards() throws Exception {
        for (boolean responseSent : new boolean[]{false, true}) {
            try (var runner = new TaskRunner(Runnable::run)) {
                var session = new ChatSessions.Session(); var finished = new CountDownLatch(1);
                runner.subscribe(task -> { if (task.state == TaskRunner.State.SUCCEEDED) finished.countDown(); });
                runner.start(session, new ChatProvider.Request() {
                    public void run(Path path, String prompt, java.util.function.Consumer<ChatEvent> events) {
                        events.accept(new ChatEvent(ChatEvent.Kind.SERVER_REQUEST, "question", "item/tool/requestUserInput",
                                "{\"method\":\"item/tool/requestUserInput\",\"params\":{}}", false));
                        var details = new com.google.gson.JsonObject(); details.addProperty("responseSent", responseSent);
                        events.accept(new ChatEvent(ChatEvent.Kind.SERVER_RESOLVED, "question", "", "", true, "", details));
                    }
                    public void cancel() { }
                }, directory, "", "", "Fixture", false);
                assertTrue(finished.await(2, TimeUnit.SECONDS));
                var card = session.messages.stream().filter(m -> m.id.endsWith(":server:question")).findFirst().orElseThrow();
                assertTrue(card.complete);
                assertEquals(responseSent ? "Ответ отправлен" : "Запрос закрыт", card.title);
                assertEquals(responseSent, card.markdown.contains("Ответ передан Codex"));
            }
        }
    }

    @Test void inspectorPausesDispatchAndDeletionKeepsIdenticalMessagesDistinct() throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session(); var first = new Request();
            var second = new Request(); var third = new Request();
            var completed = new CountDownLatch(1);
            runner.subscribe(task -> { if (task.question.equals("first") && task.state == TaskRunner.State.SUCCEEDED) completed.countDown(); });
            runner.start(session, first, directory, "first", "first", "Fixture", false);
            assertTrue(first.entered.await(2, TimeUnit.SECONDS));
            runner.enqueue(session, () -> second, directory, "second", "same question", "Fixture", false);
            runner.enqueue(session, () -> third, directory, "third", "same question", "Fixture", false);
            var pause = runner.pauseQueue(session);
            try {
                first.release.countDown(); assertTrue(completed.await(2, TimeUnit.SECONDS));
                assertEquals(2, runner.queuedCount(session.id));
                assertEquals(1, second.entered.getCount()); assertEquals(1, third.entered.getCount());
                runner.removeQueued(session, 0);
                assertEquals(java.util.List.of("same question"), runner.queuedMessages(session));
            } finally { pause.close(); }
            assertTrue(third.entered.await(2, TimeUnit.SECONDS));
            assertEquals(1, second.entered.getCount(), "Deleted message must never execute");
            assertTrue(runner.queuedMessages(session).isEmpty());
            third.release.countDown();
        }
    }
    @Test void nestedInspectorsAndSavedDraftDeletionDoNotResumeEarly() throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session(); session.queuedMessages.add("saved after restart");
            var request = new Request();
            var outer = runner.pauseQueue(session); var inner = runner.pauseQueue(session);
            runner.enqueue(session, () -> request, directory, "q", "q", "Fixture", false);
            assertThrows(IllegalStateException.class, () -> runner.removeQueued(new ChatSessions.Session(), 0));
            runner.removeQueued(session, 0);
            outer.close(); outer.close();
            assertEquals(1, request.entered.getCount());
            assertEquals(java.util.List.of("q"), runner.queuedMessages(session));
            inner.close(); assertTrue(request.entered.await(2, TimeUnit.SECONDS)); request.release.countDown();
        }
    }
    @Test void closingInspectorAfterFailureDoesNotRestartQueue() throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session(); var first = new Request(); var next = new Request();
            var completed = new CountDownLatch(1);
            runner.subscribe(task -> { if (task.state == TaskRunner.State.CANCELLED) completed.countDown(); });
            runner.start(session, first, directory, "first", "first", "Fixture", false);
            assertTrue(first.entered.await(2, TimeUnit.SECONDS));
            runner.enqueue(session, () -> next, directory, "next", "next", "Fixture", false);
            var pause = runner.pauseQueue(session);
            runner.cancel(session.id); assertTrue(completed.await(2, TimeUnit.SECONDS)); pause.close();
            assertEquals(1, next.entered.getCount());
            assertEquals(java.util.List.of("next"), runner.queuedMessages(session));
        }
    }

    @Test void queuedMessageStartsAfterCompletionUsingUpdatedNativeSession() throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session(); var first = new Request();
            var finished = new CountDownLatch(1);
            runner.start(session, first, directory, "first", "first", "Fixture", false);
            assertTrue(first.entered.await(2, TimeUnit.SECONDS));
            runner.enqueue(session, () -> {
                assertEquals("native-latest", session.nativeSessionId);
                return new ChatProvider.Request() {
                    public void run(Path path, String prompt, java.util.function.Consumer<ChatEvent> events) {
                        events.accept(new ChatEvent(ChatEvent.Kind.MESSAGE, "queued", "", prompt, true)); finished.countDown();
                    }
                    public void cancel() { }
                };
            }, directory, "queued", "queued question", "Fixture", false);
            session.nativeSessionId = "native-latest"; session.draft = "queued question"; first.release.countDown();
            assertTrue(finished.await(3, TimeUnit.SECONDS)); assertTrue(session.queuedMessages.isEmpty());
            assertEquals("queued question", session.draft, "A queued task must preserve even an identical unsent draft");
        }
    }
    @Test void queuedFactoryFailurePreservesUserMessage() throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session(); var first = new Request(); var failed = new CountDownLatch(1);
            runner.start(session, first, directory, "first", "first", "Fixture", false);
            assertTrue(first.entered.await(2, TimeUnit.SECONDS));
            runner.enqueue(session, () -> { failed.countDown(); throw new IllegalStateException("provider unavailable"); }, directory,
                    "private prompt", "user queued draft", "Fixture", false);
            first.release.countDown(); assertTrue(failed.await(2, TimeUnit.SECONDS));
            assertTrue(session.queuedMessages.contains("user queued draft"));
        }
    }
    @Test void queuedTaskRechecksProjectOptOutBeforeSavingOrSending() throws Exception {
        var prepared = new AtomicInteger();
        try (var runner = new TaskRunner(Runnable::run, task -> prepared.incrementAndGet())) {
            var session = new ChatSessions.Session(); var first = new Request(); var second = new Request();
            var failed = new CountDownLatch(1);
            runner.subscribe(task -> { if (task.state == TaskRunner.State.FAILED) failed.countDown(); });
            runner.start(session, first, directory, "first", "first", "Fixture", false);
            assertTrue(first.entered.await(2, TimeUnit.SECONDS));
            runner.enqueue(session, () -> second, directory, "must not send", "queued", "Fixture", true);
            Files.writeString(directory.resolve(".noai"), ""); first.release.countDown();
            assertTrue(failed.await(2, TimeUnit.SECONDS));
            assertEquals(1, second.entered.getCount()); assertEquals(0, prepared.get());
        }
    }
    @Test void writePreparationHappensBeforeProviderStartsAndCanAbortSafely() throws Exception {
        var request = new Request();
        var failed = new CountDownLatch(1);
        try (var runner = new TaskRunner(Runnable::run, task -> { throw new IllegalStateException("unsaved file"); })) {
            runner.subscribe(task -> { if (task.state == TaskRunner.State.FAILED) failed.countDown(); });
            runner.start(new ChatSessions.Session(), request, directory, "", "", "Fixture", true);
            assertTrue(failed.await(2, TimeUnit.SECONDS));
            assertEquals(1, request.entered.getCount());
        }
    }
    @Test void cancellingBeforeUiPreparationDoesNotHoldTheWorkspaceLease() throws Exception {
        var dispatch = new LinkedBlockingQueue<Runnable>(); var prepared = new AtomicInteger(); var request = new Request();
        try (var runner = new TaskRunner(dispatch::add, task -> prepared.incrementAndGet());
             var otherProject = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session();
            runner.start(session, request, directory, "cancelled", "cancelled", "Fixture", true);
            var running = dispatch.poll(2, TimeUnit.SECONDS); assertNotNull(running); running.run();
            var prepare = dispatch.poll(2, TimeUnit.SECONDS); assertNotNull(prepare);
            runner.cancel(session.id);
            var finished = dispatch.poll(2, TimeUnit.SECONDS); assertNotNull(finished); finished.run();
            assertEquals(TaskRunner.State.CANCELLED, runner.task(session.id).state);
            var next = new Request();
            otherProject.start(new ChatSessions.Session(), next, directory, "next", "next", "Fixture", true);
            assertTrue(next.entered.await(2, TimeUnit.SECONDS)); next.release.countDown();
            prepare.run();
            assertEquals(0, prepared.get()); assertEquals(1, request.entered.getCount());
        }
    }
    @Test void failedRequestReleasesWriterAndTheSameChatCanRunAgain() throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session(); var failed = new CountDownLatch(1);
            runner.subscribe(task -> { if (task.state == TaskRunner.State.FAILED) failed.countDown(); });
            runner.start(session, new ChatProvider.Request() {
                public void run(Path path, String prompt, java.util.function.Consumer<ChatEvent> events) {
                    throw new IllegalStateException("fixture failure");
                }
                public void cancel() { }
            }, directory, "first", "first question", "Fixture", true);
            assertTrue(failed.await(2, TimeUnit.SECONDS));
            var next = new Request();
            runner.start(session, next, directory, "next", "next question", "Fixture", true);
            assertTrue(next.entered.await(2, TimeUnit.SECONDS));
            // Inspect history while the fixture is paused, before its worker appends the reply.
            assertTrue(session.messages.stream().anyMatch(message -> message.markdown.equals("first question")));
            next.release.countDown();
        }
    }
    @Test void diagnosticStackKeepsLocationsWithoutExceptionMessagesOrSuppressedData() {
        var failure = new IllegalStateException("private prompt", new java.io.IOException("private configuration"));
        failure.addSuppressed(new RuntimeException("secret token"));
        var diagnostic = TaskRunner.failureStack(failure);
        assertTrue(diagnostic.contains("java.lang.IllegalStateException"));
        assertTrue(diagnostic.contains("java.io.IOException")); assertTrue(diagnostic.contains("TaskRunnerTest.java:"));
        assertFalse(diagnostic.contains("private prompt")); assertFalse(diagnostic.contains("private configuration"));
        assertFalse(diagnostic.contains("secret token"));
    }
    @Test void writerRejectionRestoresOnlyEmptyDraftWithoutContextOrAutomaticRetry() throws Exception {
        for (String newDraft : new String[]{"", "new unsent text", " "}) {
            var dispatch = new LinkedBlockingQueue<Runnable>(); var calls = new AtomicInteger();
            try (var runner = new TaskRunner(dispatch::add)) {
                var session = new ChatSessions.Session(); session.draft = "user question";
                var other = new ChatSessions.Session(); other.draft = "other chat draft";
                var request = new ChatProvider.Request() {
                    public void run(Path path, String prompt, java.util.function.Consumer<ChatEvent> events) throws Exception {
                        calls.incrementAndGet(); throw new org.agty.aiassistant.core.ThreadWriterBusyException("019e309f-5fe7-7a93-90d0-ce794686cdfd");
                    }
                    public void cancel() { fail("A rejected resume must not cancel another client's task"); }
                };
                var task = runner.start(session, request, directory, "private automatic context\nuser question", "user question", "Fixture", false);
                assertEquals("", session.draft);
                var running = dispatch.poll(2, TimeUnit.SECONDS); assertNotNull(running); running.run();
                var finished = dispatch.poll(2, TimeUnit.SECONDS); assertNotNull(finished);
                session.draft = newDraft; finished.run();
                assertEquals(TaskRunner.State.FAILED, task.state); assertTrue(task.notSubmitted);
                assertEquals(newDraft.isEmpty() ? "user question" : newDraft, session.draft);
                assertEquals("other chat draft", other.draft); assertEquals(1, calls.get());
                assertTrue(session.messages.stream().anyMatch(message -> message.markdown.equals("user question")));
                assertTrue(session.messages.stream().noneMatch(message -> message.markdown.contains("private automatic context")));
            }
        }
    }
    @Test void rejectedWriterDoesNotClaimOrUndoAnotherClientsConcurrentFiles() throws Exception {
        var path = directory.resolve("shared.txt"); Files.writeString(path, "before\n");
        try (var runner = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session(); var finished = new CountDownLatch(1);
            runner.subscribe(task -> { if (task.state == TaskRunner.State.FAILED) finished.countDown(); });
            var task = runner.start(session, new ChatProvider.Request() {
                public void run(Path root, String prompt, java.util.function.Consumer<ChatEvent> events) throws Exception {
                    // Model an external client changing a file while our resume is being rejected.
                    Files.writeString(path, "other client's change\n");
                    throw new org.agty.aiassistant.core.ThreadWriterBusyException("019e309f-5fe7-7a93-90d0-ce794686cdfd");
                }
                public void cancel() { }
            }, directory, "question", "question", "Fixture", true);
            assertTrue(finished.await(2, TimeUnit.SECONDS));
            assertNull(task.workspace, "A rejected turn must not expose external changes as its own rollback candidates");
            assertEquals("other client's change\n", Files.readString(path));
        }
    }
    @Test void detachedViewDoesNotCancelAndNewViewReceivesOriginalSession() throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            var session = new ChatSessions.Session(); var request = new Request();
            var subscription = runner.subscribe(task -> {});
            runner.start(session, request, directory, "answer", "question", "Fixture", false);
            assertTrue(request.entered.await(2, TimeUnit.SECONDS));
            subscription.close();
            assertEquals(0, request.cancellations.get());
            var done = new CountDownLatch(1);
            runner.subscribe(task -> { if (!task.active()) done.countDown(); });
            request.release.countDown(); assertTrue(done.await(2, TimeUnit.SECONDS));
            assertEquals("answer", session.messages.getLast().markdown);
            assertEquals(TaskRunner.State.SUCCEEDED, runner.task(session.id).state);
        }
    }
    @Test void writersQueueAndCancellationTargetsOnlySelectedTask() throws Exception {
        try (var runner = new TaskRunner(Runnable::run)) {
            var a = new ChatSessions.Session(); var b = new ChatSessions.Session();
            var first = new Request(); var second = new Request();
            runner.start(a, first, directory, "a", "a", "Fixture", true);
            assertTrue(first.entered.await(2, TimeUnit.SECONDS));
            runner.start(b, second, directory, "b", "b", "Fixture", true);
            assertFalse(second.entered.await(200, TimeUnit.MILLISECONDS));
            runner.cancel(a.id);
            assertTrue(second.entered.await(2, TimeUnit.SECONDS));
            assertEquals(0, second.cancellations.get());
            second.release.countDown();
        }
    }
    @Test void nestedDirectoriesShareWriterLeaseInBothDirections() throws Exception {
        var child = Files.createDirectory(directory.resolve("nested"));
        for (boolean parentFirst : new boolean[]{true, false}) {
            try (var runner = new TaskRunner(Runnable::run)) {
                var first = new Request(); var second = new Request();
                runner.start(new ChatSessions.Session(), first, parentFirst ? directory : child, "a", "a", "Fixture", true);
                assertTrue(first.entered.await(2, TimeUnit.SECONDS));
                runner.start(new ChatSessions.Session(), second, parentFirst ? child : directory, "b", "b", "Fixture", true);
                assertFalse(second.entered.await(200, TimeUnit.MILLISECONDS));
                first.release.countDown();
                assertTrue(second.entered.await(2, TimeUnit.SECONDS)); second.release.countDown();
            }
        }
    }
    @Test void separateProjectsShareOverlappingWorkspaceLocksWithoutSharingCancellation() throws Exception {
        var child = Files.createDirectory(directory.resolve("shared-child"));
        for (Path secondRoot : java.util.List.of(directory, child)) {
            try (var firstProject = new TaskRunner(Runnable::run); var secondProject = new TaskRunner(Runnable::run)) {
                var first = new Request(); var second = new Request();
                firstProject.start(new ChatSessions.Session(), first, directory, "a", "a", "Fixture", true);
                assertTrue(first.entered.await(2, TimeUnit.SECONDS));
                secondProject.start(new ChatSessions.Session(), second, secondRoot, "b", "b", "Fixture", true);
                assertFalse(second.entered.await(200, TimeUnit.MILLISECONDS));
                firstProject.close();
                assertTrue(second.entered.await(2, TimeUnit.SECONDS));
                assertEquals(0, second.cancellations.get()); second.release.countDown();
            }
        }
    }
    @Test void undoLeaseAlsoWaitsForNestedWriter() throws Exception {
        try (var runner = new TaskRunner(Runnable::run); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var request = new Request(); var undo = new CountDownLatch(1);
            runner.start(new ChatSessions.Session(), request, Files.createDirectory(directory.resolve("nested")), "", "", "Fixture", true);
            assertTrue(request.entered.await(2, TimeUnit.SECONDS));
            var future = executor.submit(() -> { runner.withWorkspaceLock(directory, undo::countDown); return null; });
            assertFalse(undo.await(200, TimeUnit.MILLISECONDS)); request.release.countDown();
            future.get(2, TimeUnit.SECONDS); assertEquals(0, undo.getCount());
        }
    }
    @Test void independentDirectoriesRunInParallelAndCloseCancelsOwnedTasks() throws Exception {
        var runner = new TaskRunner(Runnable::run);
        var first = new Request(); var second = new Request();
        runner.start(new ChatSessions.Session(), first, Files.createDirectory(directory.resolve("main")), "a", "a", "Fixture", true);
        runner.start(new ChatSessions.Session(), second, Files.createDirectory(directory.resolve("worktree")), "b", "b", "Fixture", true);
        assertTrue(first.entered.await(2, TimeUnit.SECONDS)); assertTrue(second.entered.await(2, TimeUnit.SECONDS));
        runner.close();
        assertTrue(first.release.await(2, TimeUnit.SECONDS)); assertTrue(second.release.await(2, TimeUnit.SECONDS));
        assertThrows(IllegalStateException.class, () -> runner.start(new ChatSessions.Session(), new Request(), directory, "", "", "Fixture", false));
    }
}
