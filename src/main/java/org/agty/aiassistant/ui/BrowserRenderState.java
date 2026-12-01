package org.agty.aiassistant.ui;

import java.util.HashMap;
import java.util.Map;

/** EDT-owned snapshots: one applied document, one pending patch and one coalesced update. */
final class BrowserRenderState {
    record Frame(long id, String html, boolean follow, Map<String, MarkdownRenderer.Action> actions) { }

    private long nextId;
    private Frame latest, inFlight;
    private Map<String, MarkdownRenderer.Action> sourceOfAppliedDom = Map.of(), visible = Map.of();

    void update(String html, boolean follow, Map<String, MarkdownRenderer.Action> actions) {
        latest = new Frame(++nextId, html, follow, Map.copyOf(actions));
    }

    Frame begin() {
        if (inFlight != null || latest == null) return null;
        inFlight = latest;
        latest = null;
        return inFlight;
    }

    boolean acknowledge(long id, Iterable<String> visibleKeys) {
        if (inFlight == null || inFlight.id() != id) return false;
        var retained = new HashMap<String, MarkdownRenderer.Action>();
        for (String key : visibleKeys) {
            // The browser can identify existing actions, never supply their meaning or payload.
            var action = inFlight.actions().get(key);
            if (action == null) action = visible.get(key);
            if (action == null) action = sourceOfAppliedDom.get(key);
            if (action != null) retained.put(key, action);
        }
        visible = Map.copyOf(retained);
        // Selected cards may install this patch later, when selection collapses, without another update.
        sourceOfAppliedDom = inFlight.actions();
        inFlight = null;
        return true;
    }

    MarkdownRenderer.Action resolve(String key) {
        if (key == null) return null;
        var action = visible.get(key);
        if (action == null) action = sourceOfAppliedDom.get(key);
        if (action == null && inFlight != null) action = inFlight.actions().get(key);
        if (action == null && latest != null) action = latest.actions().get(key);
        return action;
    }

    void reset() {
        // Do not reuse revision IDs: a callback from the old chat must not acknowledge its successor.
        nextId++;
        latest = null;
        inFlight = null;
        sourceOfAppliedDom = Map.of();
        visible = Map.of();
    }
}
