package org.agty.aiassistant.chat;

import com.intellij.openapi.components.*;
import org.jetbrains.annotations.NotNull;
import java.util.*;

/** Local, non-roaming conversations, partitioned by stable project identity. */
@Service(Service.Level.APP)
@State(name = "AgtyChatSessions", storages = @Storage(value = "agty-chat-sessions.xml", roamingType = RoamingType.DISABLED))
public final class ChatSessions implements PersistentStateComponent<ChatSessions.Data> {
    public static final class Message {
        public String id = "", title = "", markdown = "", artifact = "", imageArtifact = "";
        @com.intellij.util.xmlb.annotations.Transient public String imageData = "";
        public boolean activity, complete = true;
    }
    public static final class ContextSource {
        public String title = "", path = "", text = "";
        public int startLine, endLine;
    }
    public static final class Session {
        public String id = UUID.randomUUID().toString(), title = "Новая сессия", history = "", draft = "";
        public String codexId = ""; // Legacy state from 0.4.
        public String providerId = "codex", nativeSessionId = "";
        public String remoteId() { return !nativeSessionId.isEmpty() ? nativeSessionId : providerId.equals("codex") ? codexId : ""; }
        public boolean customTitle;
        public boolean planMode;
        public String workingDirectory = "";
        public String serviceTier = "", cyberAccessProgram = "";
        public boolean closed, archived;
        public String parentThreadId = "";
        public List<ContextSource> contextSources = new ArrayList<>();
        public List<String> imagePaths = new ArrayList<>();
        public java.util.Map<String, String> imageMarkers = new java.util.LinkedHashMap<>();
        public int nextImageNumber = 1;
        public boolean includeContext, autoEditorContext = true;
        @com.intellij.util.xmlb.annotations.Transient
        public final org.agty.aiassistant.context.ContextDelivery contextDelivery = new org.agty.aiassistant.context.ContextDelivery();
        public List<String> queuedMessages = new ArrayList<>();
        public boolean queuePaused;
        public List<String> promptHistory = new ArrayList<>();
        public String historyCursor = "";
        public long lastAccessedAtMillis, updatedAtMillis;
        public long recentAtMillis() { return Math.max(lastAccessedAtMillis, updatedAtMillis); }
        public void touch() { lastAccessedAtMillis = Math.max(lastAccessedAtMillis, System.currentTimeMillis()); }
        public long lastSuccessfulTaskMillis = -1;
        public long totalTaskMillis;
        public String tokenUsage = "", effectiveModel = "", selectedModel = "", reasoningEffort = "", confirmedThreadId = "";
        public List<Message> messages = new ArrayList<>();
        public List<Message> localArchive = new ArrayList<>();
        public void replaceNativeMessages(List<Message> nativeMessages) {
            var preserved = new HashSet<String>(); localArchive.forEach(message -> preserved.add(message.id));
            if (messages.isEmpty() && !history.isBlank() && preserved.add("legacy-transcript-" + id)) {
                var legacy = new Message(); legacy.id = "legacy-transcript-" + id;
                legacy.title = "Прежняя локальная история"; legacy.markdown = history; localArchive.add(legacy);
            }
            for (var message : messages) {
                if (message.id.startsWith("codex:")) continue;
                if (message.id.isBlank()) message.id = "legacy-" + UUID.randomUUID();
                if (preserved.add(message.id)) localArchive.add(message);
            }
            messages = new ArrayList<>(nativeMessages);
        }
        @Override public String toString() { return title + "  ·  " + (remoteId().isEmpty() ? "локальная " + id.substring(0, 8) : remoteId()); }
    }
    public static final class ProjectSessions {
        @com.intellij.util.xmlb.annotations.Transient public final Set<String> deletedThreads = new HashSet<>();
        public String selected = "";
        public boolean writeAccess;
        public boolean unrestrictedAccess;
        public boolean interactiveApprovals;
        public boolean experimentalApi;
        public Map<String, String> presets = new LinkedHashMap<>();
        public Map<String, String> providerSelections = new LinkedHashMap<>();
        public List<Session> sessions = new ArrayList<>();
        public Session current() {
            for (Session session : sessions) if (session.id.equals(selected)) return session;
            if (sessions.isEmpty()) return create();
            selected = sessions.getLast().id;
            return sessions.getLast();
        }
        public Session create() {
            Session session = new Session(); session.touch();
            sessions.add(session);
            selected = session.id;
            return session;
        }
    }
    public static final class Data {
        public Map<String, ProjectSessions> projects = new LinkedHashMap<>();
    }
    private Data data = new Data();
    public ProjectSessions project(String directory) {
        return data.projects.computeIfAbsent(directory, key -> freshProject());
    }
    public ProjectSessions project(String identity, Collection<String> legacyKeys) {
        ProjectSessions current = data.projects.get(identity);
        if ((current == null || current.sessions.isEmpty()) && legacyKeys != null) {
            for (String legacyKey : legacyKeys) {
                if (legacyKey == null || legacyKey.isBlank() || legacyKey.equals(identity)) continue;
                ProjectSessions legacy = data.projects.get(legacyKey);
                if (legacy != null && !legacy.sessions.isEmpty()) {
                    data.projects.put(identity, legacy);
                    data.projects.remove(legacyKey);
                    return legacy;
                }
            }
        }
        return data.projects.computeIfAbsent(identity, key -> freshProject());
    }
    private static ProjectSessions freshProject() {
        var project = new ProjectSessions(); project.writeAccess = true; project.interactiveApprovals = true;
        return project;
    }
    @Override public @NotNull Data getState() { return data; }
    @Override public void loadState(@NotNull Data state) { data = state; }
}
