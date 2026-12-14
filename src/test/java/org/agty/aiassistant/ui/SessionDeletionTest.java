package org.agty.aiassistant.ui;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.testFramework.TestApplicationManager;
import org.agty.aiassistant.chat.ChatSessions;
import org.junit.jupiter.api.*;
import javax.swing.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class SessionDeletionTest {
    private static Project project;
    @BeforeAll static void setup() throws Exception {
        TestApplicationManager.getInstance();
        SwingUtilities.invokeAndWait(() -> project = ProjectManager.getInstance().getDefaultProject());
    }
    @Test void cancelNeverDeletesLocalOrNativeSession() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (String id : new String[]{"", "native-must-not-be-called"}) {
                var store = new ChatSessions.ProjectSessions(); var target = store.create(); target.nativeSessionId = id;
                var changed = new AtomicInteger(); var warnings = new AtomicInteger();
                var previous = TestDialogManager.setTestDialog(message -> { warnings.incrementAndGet(); assertTrue(message.contains("Безвозвратно")); return 1; });
                try {
                    actions(store, target).deleteSession(target, changed::incrementAndGet, error -> fail(error));
                    assertEquals(1, warnings.get()); assertTrue(store.sessions.contains(target)); assertEquals(0, changed.get());
                } finally { TestDialogManager.setTestDialog(previous); }
            }
        });
    }
    @Test void confirmedLocalDeletionWarnsEveryTimeAndRemovesOnlyTarget() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var store = new ChatSessions.ProjectSessions(); var target = store.create(); var other = store.create();
            var changed = new AtomicInteger(); var warnings = new AtomicInteger();
            var previous = TestDialogManager.setTestDialog(message -> { warnings.incrementAndGet(); return 0; });
            try {
                actions(store, target).deleteSession(target, changed::incrementAndGet, error -> fail(error));
                assertEquals(1, warnings.get()); assertEquals(1, changed.get()); assertEquals(java.util.List.of(other), store.sessions);
                actions(store, other).deleteSession(other, changed::incrementAndGet, error -> fail(error));
                assertEquals(2, warnings.get()); assertEquals(2, changed.get()); assertTrue(store.sessions.isEmpty());
            } finally { TestDialogManager.setTestDialog(previous); }
        });
    }
    @Test void bulkCancellationPreservesEverySelectedSession() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var store = new ChatSessions.ProjectSessions(); var first = store.create(); var second = store.create();
            var warnings = new AtomicInteger(); var changed = new AtomicInteger();
            var previous = TestDialogManager.setTestDialog(message -> { warnings.incrementAndGet(); assertTrue(message.contains("(2)")); return 1; });
            try {
                actions(store, first).deleteSessions(java.util.List.of(first, second), changed::incrementAndGet, error -> fail(error));
                assertEquals(1, warnings.get()); assertEquals(0, changed.get()); assertEquals(2, store.sessions.size());
            } finally { TestDialogManager.setTestDialog(previous); }
        });
    }
    @Test void bulkDeletionWarnsOnceAndPreservesUnmarkedSession() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var store = new ChatSessions.ProjectSessions(); var first = store.create(); var second = store.create(); var untouched = store.create();
            var warnings = new AtomicInteger(); var changed = new AtomicInteger();
            var previous = TestDialogManager.setTestDialog(message -> { warnings.incrementAndGet(); return 0; });
            try {
                actions(store, untouched).deleteSessions(java.util.List.of(first, second, first), changed::incrementAndGet, error -> fail(error));
                assertEquals(1, warnings.get()); assertEquals(2, changed.get()); assertEquals(java.util.List.of(untouched), store.sessions);
            } finally { TestDialogManager.setTestDialog(previous); }
        });
    }
    @Test void busyMemberBlocksTheWholeBatchBeforeAnyDeletion() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var store = new ChatSessions.ProjectSessions(); var first = store.create(); var second = store.create();
            var service = project.getService(org.agty.aiassistant.execution.ChatExecutionService.class);
            service.reserve(second.id); var failures = new AtomicInteger(); var warnings = new AtomicInteger();
            var previous = TestDialogManager.setTestDialog(message -> { warnings.incrementAndGet(); return 0; });
            try {
                actions(store, first).deleteSessions(java.util.List.of(first, second), () -> fail("Unexpected deletion"), error -> failures.incrementAndGet());
                assertEquals(1, failures.get()); assertEquals(0, warnings.get()); assertEquals(2, store.sessions.size());
            } finally { service.release(second.id); TestDialogManager.setTestDialog(previous); }
        });
    }
    private SessionCommandActions actions(ChatSessions.ProjectSessions store, ChatSessions.Session current) {
        return new SessionCommandActions(new SessionCommandActions.Host(project, () -> current, () -> store,
                source -> {}, () -> {}, () -> {}, () -> {}, text -> {}, message -> {}, text -> {}, text -> {}, () -> false));
    }
}
