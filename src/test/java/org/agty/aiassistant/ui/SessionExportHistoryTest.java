package org.agty.aiassistant.ui;

import org.agty.aiassistant.chat.ChatSessions;
import org.agty.aiassistant.core.CodexSessionClient.HistoryPage;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SessionExportHistoryTest {
    @Test void usesSessionTitleForFileNameAndEscapesMarkdownHeading() {
        assertEquals("Работа над плагином.md", SessionCommandActions.exportFileName("Работа над плагином"));
        assertEquals("План_ UI_плагин.md", SessionCommandActions.exportFileName("План: UI/плагин"));
        assertEquals("_CON.md", SessionCommandActions.exportFileName("CON"));
        assertEquals("Сессия.md", SessionCommandActions.exportFileName("..."));
        assertEquals("План \\[UI\\] проверка", SessionCommandActions.exportHeading("План [UI]\nпроверка"));
    }

    @Test void keepsArchiveThenAllNativePagesInChronologicalOrder() throws Exception {
        var archive = new ChatSessions.Message(); var latest = new ChatSessions.Message();
        var older = new ChatSessions.Message(); var oldest = new ChatSessions.Message();
        var messages = new ArrayList<>(List.of(archive, latest));
        var requested = new ArrayList<String>();
        SessionCommandActions.cursorHistory(messages, 1, "older", cursor -> {
            requested.add(cursor);
            return cursor.equals("older") ? new HistoryPage(List.of(older), "oldest") : new HistoryPage(List.of(oldest), "");
        });
        assertEquals(List.of("older", "oldest"), requested);
        assertEquals(List.of(archive, oldest, older, latest), messages);
    }

    @Test void rejectsCyclesRatherThanSavingIncompleteOrRepeatedHistory() {
        assertThrows(java.io.IOException.class, () -> SessionCommandActions.cursorHistory(new ArrayList<>(), 0, "a",
                cursor -> new HistoryPage(List.of(), cursor.equals("a") ? "b" : "a")));
    }

    @Test void completeHistoryNeedsNoServerRequest() throws Exception {
        SessionCommandActions.cursorHistory(new ArrayList<>(), 0, "", cursor -> { fail("Unexpected history request"); return null; });
    }
}
