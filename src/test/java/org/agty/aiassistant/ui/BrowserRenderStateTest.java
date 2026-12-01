package org.agty.aiassistant.ui;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class BrowserRenderStateTest {
    @Test void selectedVisibleActionSurvivesManyUpdatesWithoutRetainingTheirHistory() {
        var state = new BrowserRenderState();
        update(state, "original");
        assertTrue(state.acknowledge(state.begin().id(), List.of("original")));
        for (int i = 0; i < 1000; i++) {
            update(state, "update-" + i);
            assertTrue(state.acknowledge(state.begin().id(), List.of("original")));
        }
        assertEquals("original", state.resolve("original").value());
        assertEquals("update-999", state.resolve("update-999").value(),
                "The deferred DOM can become visible on selection collapse without another Java update");
        for (int i = 0; i < 999; i++) assertNull(state.resolve("update-" + i));
        update(state, "after-collapse");
        assertTrue(state.acknowledge(state.begin().id(), List.of("after-collapse")));
        assertNull(state.resolve("original"));
        assertNull(state.resolve("update-999"));
    }

    @Test void coalescingKeepsAppliedPendingAndLatestActionsButDropsIntermediateRenders() {
        var state = new BrowserRenderState();
        update(state, "applied");
        assertTrue(state.acknowledge(state.begin().id(), List.of("applied")));
        update(state, "pending");
        var pending = state.begin();
        for (int i = 0; i < 1000; i++) update(state, "latest-" + i);
        assertNull(state.begin(), "Only one JavaScript patch may wait for acknowledgment");
        assertEquals("applied", state.resolve("applied").value());
        assertEquals("pending", state.resolve("pending").value());
        for (int i = 0; i < 999; i++) assertNull(state.resolve("latest-" + i));
        assertEquals("latest-999", state.resolve("latest-999").value());
        assertTrue(state.acknowledge(pending.id(), List.of("applied")));
        assertEquals("pending", state.resolve("pending").value(), "Deferred source must survive the ACK");
        assertEquals("latest-999", state.begin().html());
    }

    @Test void changingChatInvalidatesActionsAndStaleAcknowledgments() {
        var state = new BrowserRenderState();
        update(state, "old-chat");
        var old = state.begin();
        state.reset();
        update(state, "new-chat");
        var current = state.begin();
        assertNotEquals(old.id(), current.id());
        assertFalse(state.acknowledge(old.id(), List.of("old-chat")));
        assertNull(state.resolve("old-chat"));
        assertTrue(state.acknowledge(current.id(), List.of("new-chat")));
        assertEquals("new-chat", state.resolve("new-chat").value());
        assertFalse(state.acknowledge(current.id(), List.of("old-chat")), "Duplicate ACK cannot resurrect old actions");
    }

    @Test void browserAcknowledgmentsCannotInventActions() {
        var state = new BrowserRenderState();
        update(state, "known");
        assertTrue(state.acknowledge(state.begin().id(), List.of("known", "https://unexpected.example/", "forged")));
        assertNotNull(state.resolve("known"));
        assertNull(state.resolve("https://unexpected.example/"));
        assertNull(state.resolve("forged"));
    }

    private static void update(BrowserRenderState state, String content) {
        state.update(content, false, Map.of(content, new MarkdownRenderer.Action("copy", content)));
    }
}
