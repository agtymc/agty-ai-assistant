package org.agty.aiassistant.core;

import org.agty.aiassistant.chat.ChatEvent;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(15)
class CodexStreamingTest {
    @TempDir Path directory;
    private CodexChatProvider provider(String mode) {
        return new CodexChatProvider(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("fixture.classes"), RpcFixture.class.getName(), mode));
    }
    @Test void defaultModeQuestionsRoundTripOnNewAndResumedThreads() throws Exception {
        for (String thread : List.of("", "019e309f-5fe7-7a93-90d0-ce794686cdfd")) {
            var options = new org.agty.aiassistant.chat.RequestOptions(directory, thread, "", "",
                    org.agty.aiassistant.chat.RequestOptions.Access.READ_ONLY,
                    org.agty.aiassistant.chat.RequestOptions.Mode.WORK, List.of(), false, false);
            var request = provider("user-input").newRequest(options);
            var events = new ArrayList<ChatEvent>();
            request.run(directory, "Ask two questions", event -> {
                events.add(event);
                if (event.kind() != ChatEvent.Kind.SERVER_REQUEST) return;
                var wire = com.google.gson.JsonParser.parseString(event.text()).getAsJsonObject();
                assertEquals("item/tool/requestUserInput", wire.get("method").getAsString());
                var questions = wire.getAsJsonObject("params").getAsJsonArray("questions");
                assertEquals(2, questions.size());
                for (var question : questions) assertEquals(3, question.getAsJsonObject().getAsJsonArray("options").size());
                try { request.respond(event.id(), com.google.gson.JsonParser.parseString(
                        "{\"answers\":{\"q1\":{\"answers\":[\"B\"]},\"q2\":{\"answers\":[\"C\"]}}}").getAsJsonObject()); }
                catch (Exception e) { throw new AssertionError(e); }
            });
            assertEquals(1, events.stream().filter(e -> e.kind() == ChatEvent.Kind.SERVER_REQUEST).count());
            assertTrue(events.stream().anyMatch(e -> e.kind() == ChatEvent.Kind.SERVER_RESOLVED
                    && e.details() != null && e.details().get("responseSent").getAsBoolean()));
            assertEquals(ChatEvent.Kind.DONE, events.getLast().kind());
        }
    }

    @Test void imageAttachmentsRespectScopeBeforeStartingAppServer() throws Exception {
        Path image = directory.resolve("sample.png"); java.nio.file.Files.write(image, new byte[]{(byte) 137, 80, 78, 71, 0});
        var policy = new org.agty.aiassistant.security.ProjectAccessPolicy(directory);
        assertFalse(policy.path(image, false).allowed()); assertTrue(policy.image(image).allowed());
        var outside = java.nio.file.Files.createTempFile("agty-outside-image", ".png");
        try {
            var options = new org.agty.aiassistant.chat.RequestOptions(directory, "", "", "",
                    org.agty.aiassistant.chat.RequestOptions.Access.READ_ONLY, org.agty.aiassistant.chat.RequestOptions.Mode.WORK,
                    List.of(new org.agty.aiassistant.chat.RequestOptions.Attachment("localImage", outside.toString())), false);
            assertThrows(IllegalStateException.class, () -> provider("read").newRequest(options).run(directory, "", event -> {}));
        } finally { java.nio.file.Files.deleteIfExists(outside); }
    }
    @Test void imagePolicyIsRecheckedAfterHandshakeBeforeSendingAttachment() throws Exception {
        Path image = directory.resolve("sample.png"); java.nio.file.Files.write(image, new byte[]{(byte) 137, 80, 78, 71, 0});
        var options = new org.agty.aiassistant.chat.RequestOptions(directory, "", "engine-b", "",
                org.agty.aiassistant.chat.RequestOptions.Access.READ_ONLY, org.agty.aiassistant.chat.RequestOptions.Mode.WORK,
                List.of(new org.agty.aiassistant.chat.RequestOptions.Attachment("localImage", image.toString())), false);
        var error = assertThrows(IllegalStateException.class, () -> provider("image-swap").newRequest(options).run(directory, "", event -> {}));
        assertTrue(error.getMessage().contains(".aiignore"));
    }
    @Test void nativeReviewAndCompactionNeverBecomeOrdinaryTurnStart() throws Exception {
        var target = new com.google.gson.JsonObject(); target.addProperty("type", "uncommittedChanges");
        for (String mode : List.of("review", "compact")) {
            var options = new org.agty.aiassistant.chat.RequestOptions(directory, "", "", "",
                    org.agty.aiassistant.chat.RequestOptions.Access.READ_ONLY, org.agty.aiassistant.chat.RequestOptions.Mode.WORK,
                    List.of(), false, false, mode.equals("review") ? target : null, mode.equals("compact"));
            var events = new ArrayList<ChatEvent>(); provider(mode).newRequest(options).run(directory, "", events::add);
            assertEquals(ChatEvent.Kind.DONE, events.getLast().kind());
        }
    }
    @Test void reviewCannotInheritWiderNativePermissionsThanItsReadOnlyUi() {
        var target = new com.google.gson.JsonObject(); target.addProperty("type", "uncommittedChanges");
        var options = new org.agty.aiassistant.chat.RequestOptions(directory, "", "", "",
                org.agty.aiassistant.chat.RequestOptions.Access.READ_ONLY, org.agty.aiassistant.chat.RequestOptions.Mode.WORK,
                List.of(), false, false, target);
        for (String mode : List.of("review-wide", "review-network")) {
            var events = new ArrayList<ChatEvent>();
            var error = assertThrows(java.io.IOException.class, () -> provider(mode).newRequest(options).run(directory, "", events::add));
            assertTrue(error.getMessage().contains("не подтвердил режим")); assertTrue(events.isEmpty());
        }
        assertThrows(java.io.IOException.class, () -> CodexChatProvider.verifyReadOnlyScope(new com.google.gson.JsonObject(), directory));
    }
    @Test void observingExistingNativeSessionDoesNotStartOrReconfigureATurn() throws Exception {
        var events = new ArrayList<ChatEvent>();
        provider("observe").observeRequest("019e309f-5fe7-7a93-90d0-ce794686cdfd").run(directory, "", events::add);
        assertTrue(events.stream().anyMatch(e -> e.text().equals("Observed without turn/start")));
        assertEquals(ChatEvent.Kind.DONE, events.getLast().kind());
    }
    @Test void interactiveApprovalIsAnsweredExactlyOnceWithoutRestartingTurn() throws Exception {
        var request = provider("interactive").newRequest(new org.agty.aiassistant.chat.RequestOptions(directory, "", "", "",
                org.agty.aiassistant.chat.RequestOptions.Access.READ_ONLY,
                org.agty.aiassistant.chat.RequestOptions.Mode.WORK, List.of(), false, true));
        var events = new ArrayList<ChatEvent>();
        request.run(directory, "question", event -> {
            events.add(event);
            if (event.kind() == ChatEvent.Kind.SERVER_REQUEST) {
                var answer = new com.google.gson.JsonObject(); answer.addProperty("decision", "accept");
                try {
                    request.respond(event.id(), answer);
                    assertThrows(java.io.IOException.class, () -> request.respond(event.id(), answer));
                } catch (Exception e) { throw new AssertionError(e); }
            }
        });
        assertTrue(events.stream().anyMatch(e -> e.kind() == ChatEvent.Kind.SERVER_RESOLVED));
        assertEquals(ChatEvent.Kind.DONE, events.getLast().kind());
    }
    @Test void reconnectResolvesOldApprovalCardsAndRejectsTheirDelayedAnswers() throws Exception {
        var request = provider("reconnect-approval").newRequest();
        var events = new ArrayList<ChatEvent>(); var firstHandle = new java.util.concurrent.atomic.AtomicReference<String>();
        request.run(directory, "test", event -> {
            events.add(event);
            if (event.kind() != ChatEvent.Kind.SERVER_REQUEST) return;
            try {
                if (firstHandle.get() == null) { firstHandle.set(event.id()); request.steer("disconnect fixture"); }
                else {
                    assertNotEquals(firstHandle.get(), event.id());
                    assertTrue(events.stream().anyMatch(previous -> previous.kind() == ChatEvent.Kind.SERVER_RESOLVED && previous.id().equals(firstHandle.get())));
                    var response = new com.google.gson.JsonObject(); response.addProperty("decision", "accept");
                    assertThrows(java.io.IOException.class, () -> request.respond(firstHandle.get(), response));
                    request.respond(event.id(), response);
                }
            } catch (Exception e) { throw new AssertionError(e); }
        });
        assertEquals(2, events.stream().filter(event -> event.kind() == ChatEvent.Kind.SERVER_REQUEST).count());
        assertEquals(ChatEvent.Kind.DONE, events.getLast().kind());
    }
    @Test void deliversChunksBeforeFinalAndDoesNotDuplicateCompletedText() throws Exception {
        var events = new ArrayList<ChatEvent>();
        provider("read").newRequest().run(directory, "question", events::add);
        var messages = events.stream().filter(e -> e.kind() == ChatEvent.Kind.MESSAGE).toList();
        assertEquals(List.of("Привет", "Привет, мир", "Привет, мир!"), messages.stream().map(ChatEvent::text).toList());
        assertFalse(messages.getFirst().complete()); assertTrue(messages.getLast().complete());
        assertEquals(ChatEvent.Kind.DONE, events.getLast().kind());
        assertTrue(events.stream().anyMatch(e -> e.kind() == ChatEvent.Kind.USAGE));
    }
    @Test void writeModeIsAppliedOnResumeAndEveryTurn() throws Exception {
        var events = new ArrayList<ChatEvent>();
        provider("write").newRequest("019e309f-5fe7-7a93-90d0-ce794686cdfd", true).run(directory, "edit", events::add);
        assertEquals(ChatEvent.Kind.DONE, events.getLast().kind());
        var sandbox = CodexChatProvider.turnParams(directory, "id", "edit", true).getAsJsonObject("sandboxPolicy");
        assertEquals(directory.toString(), sandbox.getAsJsonArray("writableRoots").get(0).getAsString());
        assertTrue(sandbox.get("excludeSlashTmp").getAsBoolean());
    }
    @Test void unrestrictedModeDisablesFilesystemAndNetworkSandbox() throws Exception {
        var events = new ArrayList<ChatEvent>();
        provider("full").newRequest("", true, "", "", false, true).run(directory, "connect to db", events::add);
        assertEquals(ChatEvent.Kind.DONE, events.getLast().kind());
        var sandbox = CodexChatProvider.turnParams(directory, "id", "connect to db", true, true)
                .getAsJsonObject("sandboxPolicy");
        assertEquals("dangerFullAccess", sandbox.get("type").getAsString());
        assertFalse(sandbox.has("networkAccess"));
        assertFalse(sandbox.has("writableRoots"));
    }
    @Test void modelOverrideIsPassedToNewAndResumedThreadsAndTurns() throws Exception {
        for (String id : List.of("", "019e309f-5fe7-7a93-90d0-ce794686cdfd")) {
            var events = new ArrayList<ChatEvent>();
            provider("model").newRequest(id, false, "engine-b", "high").run(directory, "question", events::add);
            assertEquals(ChatEvent.Kind.DONE, events.getLast().kind());
        }
    }
    @Test void forksOldThreadWithSelectedModelBeforeStartingTurn() throws Exception {
        var events = new ArrayList<ChatEvent>();
        provider("fork").newRequest("019e309f-5fe7-7a93-90d0-ce794686cdfd", false, "engine-b", "high", true)
                .run(directory, "question", events::add);
        assertTrue(events.stream().anyMatch(event -> event.kind() == ChatEvent.Kind.SESSION
                && event.text().equals("019e309f-5fe7-7a93-90d0-ce794686cdfa")));
        assertEquals(ChatEvent.Kind.DONE, events.getLast().kind());
    }
    @Test void refusesUnconfirmedModelBeforeStartingTurn() {
        for (String mode : List.of("mismatch", "no-model")) {
            var events = new ArrayList<ChatEvent>();
            var error = assertThrows(IllegalStateException.class,
                    () -> provider(mode).newRequest("", false, "engine-b", "high").run(directory, "question", events::add));
            assertTrue(error.getMessage().contains("Запрос не отправлен"));
            assertFalse(events.stream().anyMatch(event -> event.kind() == ChatEvent.Kind.SESSION || event.kind() == ChatEvent.Kind.MESSAGE));
        }
    }
    @Test void stopsStreamWhenCodexReroutesAwayFromSelectedModel() {
        var events = new ArrayList<ChatEvent>();
        var error = assertThrows(IllegalStateException.class,
                () -> provider("rerouted").newRequest("", false, "engine-b", "high").run(directory, "question", events::add));
        assertTrue(error.getMessage().contains("вместо engine-b"));
        assertFalse(events.stream().anyMatch(event -> event.kind() == ChatEvent.Kind.MESSAGE || event.kind() == ChatEvent.Kind.DONE));
    }
    @Test void refusesUnsupportedReasoningEffortBeforeCreatingThread() {
        var error = assertThrows(IllegalStateException.class,
                () -> provider("model").newRequest("", false, "engine-b", "medium").run(directory, "question", event -> {}));
        assertTrue(error.getMessage().contains("не поддерживает уровень"));
    }
    @Test void failedTurnAndUnexpectedExitCannotBeReportedAsSuccess() {
        for (String mode : List.of("fail", "crash")) {
            var events = new ArrayList<ChatEvent>();
            assertThrows(Exception.class, () -> provider(mode).newRequest().run(directory, "question", events::add));
            assertFalse(events.stream().anyMatch(e -> e.kind() == ChatEvent.Kind.DONE));
        }
    }
    @Test void cancellationInterruptsStreamingProcess() throws Exception {
        var request = provider("hang").newRequest();
        var received = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var future = executor.submit(() -> {
                try { request.run(directory, "question", e -> { if (e.kind() == ChatEvent.Kind.MESSAGE) received.countDown(); }); }
                catch (Exception expected) { return; }
                fail("Cancelled stream completed successfully");
            });
            assertTrue(received.await(5, TimeUnit.SECONDS)); request.cancel(); future.get(3, TimeUnit.SECONDS);
        }
    }
    @Test void reconnectsToTheSameTurnWithoutStartingItTwice() throws Exception {
        var events = new ArrayList<ChatEvent>();
        provider("reconnect").newRequest().run(directory, "question", events::add);
        assertTrue(events.stream().anyMatch(event -> event.kind() == ChatEvent.Kind.STATUS
                && event.text().contains("Восстановление наблюдения")));
        assertTrue(events.stream().anyMatch(event -> event.kind() == ChatEvent.Kind.MESSAGE
                && event.text().equals("Привет после восстановления")));
        assertEquals(ChatEvent.Kind.DONE, events.getLast().kind());
    }
    @Test void acceptsActiveThreadBeforeItsTurnsSnapshotIsAvailable() throws Exception {
        var events = new ArrayList<ChatEvent>();
        provider("reconnect-active").newRequest().run(directory, "question", events::add);
        long attempts = events.stream().filter(event -> event.kind() == ChatEvent.Kind.STATUS
                && event.text().contains("Восстановление наблюдения")).count();
        assertEquals(1, attempts);
        assertTrue(events.stream().anyMatch(event -> event.kind() == ChatEvent.Kind.STATUS
                && event.text().equals("Наблюдение за задачей Codex восстановлено.")));
        assertEquals(ChatEvent.Kind.DONE, events.getLast().kind());
    }
}
