package org.agty.aiassistant.chat;

import java.util.*;

/** Resolve native copies and descendants before confirmation, without touching unrelated local chats. */
public final class SessionRemoval {
    public static List<ChatSessions.Session> affected(List<ChatSessions.Session> sessions, ChatSessions.Session target) {
        Set<String> threads = new HashSet<>();
        if (!target.remoteId().isBlank()) threads.add(target.remoteId());
        boolean changed;
        do {
            changed = false;
            for (var candidate : sessions) if (candidate.providerId.equals(target.providerId)
                    && !candidate.parentThreadId.isBlank() && threads.contains(candidate.parentThreadId)
                    && !candidate.remoteId().isBlank()) changed |= threads.add(candidate.remoteId());
        } while (changed);
        return sessions.stream().filter(s -> s == target || s.providerId.equals(target.providerId)
                && !s.remoteId().isBlank() && threads.contains(s.remoteId())).toList();
    }
    public static void remove(ChatSessions.ProjectSessions store, List<ChatSessions.Session> affected) {
        Set<String> ids = new HashSet<>(); affected.forEach(s -> {
            ids.add(s.id);
            if (!s.remoteId().isBlank()) store.deletedThreads.add(s.providerId + "\n" + s.remoteId());
        });
        store.sessions.removeIf(s -> ids.contains(s.id));
        store.providerSelections.values().removeIf(ids::contains);
    }
    private SessionRemoval() { }
}
