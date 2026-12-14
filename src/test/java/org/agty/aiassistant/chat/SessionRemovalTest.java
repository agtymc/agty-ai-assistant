package org.agty.aiassistant.chat;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SessionRemovalTest {
    @Test void localRemovalNeverIncludesOtherUnsavedChats() {
        var a = session("", ""); var b = session("", "");
        assertEquals(List.of(a), SessionRemoval.affected(List.of(a, b), a));
    }
    @Test void removesNativeCopiesAndDescendantsButPreservesOtherProviders() {
        var root = session("root", ""); var copy = session("root", "");
        var child = session("child", "root"); var grandchild = session("grandchild", "child");
        var other = session("other", ""); var foreign = session("root", ""); foreign.providerId = "other-provider";
        var store = new ChatSessions.ProjectSessions();
        store.sessions.addAll(List.of(grandchild, other, child, root, copy, foreign));
        store.providerSelections.put("codex", root.id); store.providerSelections.put("other-provider", foreign.id);
        var affected = SessionRemoval.affected(store.sessions, root);
        assertEquals(Set.of(root, copy, child, grandchild), Set.copyOf(affected));
        SessionRemoval.remove(store, affected);
        assertEquals(List.of(other, foreign), store.sessions);
        assertTrue(store.deletedThreads.contains("codex\nroot"));
        assertFalse(store.deletedThreads.contains("other-provider\nroot"));
        assertFalse(store.providerSelections.containsKey("codex"));
        assertEquals(foreign.id, store.providerSelections.get("other-provider"));
    }
    private static ChatSessions.Session session(String id, String parent) {
        var s = new ChatSessions.Session(); s.nativeSessionId = id; s.parentThreadId = parent; return s;
    }
}
