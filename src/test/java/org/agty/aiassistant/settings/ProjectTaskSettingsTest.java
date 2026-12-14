package org.agty.aiassistant.settings;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class ProjectTaskSettingsTest {
    @TempDir Path root;
    @Test void hidingVersionControlWarningIsProjectScopedAndPreservesSnapshots() throws Exception {
        var first = new ProjectTaskSettings(root); assertFalse(first.versionControlWarningDismissed());
        first.saveSnapshotsEnabled(false);
        var second = new ProjectTaskSettings(root); second.saveVersionControlWarningDismissed(true);
        assertTrue(new ProjectTaskSettings(root).versionControlWarningDismissed());
        assertFalse(first.snapshotsEnabled());
        first.saveSnapshotsEnabled(true); assertTrue(second.versionControlWarningDismissed());
        assertFalse(new ProjectTaskSettings(Files.createDirectory(root.resolve("other"))).versionControlWarningDismissed());
    }
    @Test void defaultsOnPersistsPerProjectAndPreservesOtherSettings() throws Exception {
        var settings = new ProjectTaskSettings(root); assertTrue(settings.snapshotsEnabled());
        Files.createDirectories(settings.file().getParent());
        Files.writeString(settings.file(), "{\"otherSetting\":42}");
        settings.saveSnapshotsEnabled(false);
        assertFalse(new ProjectTaskSettings(root).snapshotsEnabled());
        assertTrue(Files.readString(settings.file()).contains("\"otherSetting\": 42"));
        assertTrue(new ProjectTaskSettings(Files.createDirectory(root.resolve("other-project"))).snapshotsEnabled());
        settings.beginUpdate(true);
        try { assertTrue(new ProjectTaskSettings(root).snapshotsEnabled()); }
        finally { settings.finishUpdate(); }
        assertFalse(settings.snapshotsEnabled());
    }
    @Test void corruptConfigurationIsNotSilentlyOverwritten() throws Exception {
        var settings = new ProjectTaskSettings(root); Files.createDirectories(settings.file().getParent()); Files.writeString(settings.file(), "broken");
        assertThrows(java.io.IOException.class, settings::snapshotsEnabled);
        assertThrows(java.io.IOException.class, () -> settings.saveSnapshotsEnabled(false));
        assertEquals("broken", Files.readString(settings.file()));
    }
}
