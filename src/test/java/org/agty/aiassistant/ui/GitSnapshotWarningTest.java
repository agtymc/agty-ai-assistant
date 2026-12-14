package org.agty.aiassistant.ui;

import com.intellij.openapi.project.ProjectManager;
import com.intellij.testFramework.TestApplicationManager;
import com.intellij.testFramework.PlatformTestUtil;
import org.agty.aiassistant.changes.GitRepositoryProbe;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import javax.swing.*;
import static org.junit.jupiter.api.Assertions.*;

class GitSnapshotWarningTest {
    @TempDir Path root;
    @BeforeAll static void setup() { TestApplicationManager.getInstance(); }
    @Test void warningAppearsOnlyWhenSnapshotsAreOffAndRepositoryMissing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var warning = new GitSnapshotWarning(root, ProjectManager.getInstance().getDefaultProject());
            try {
                assertFalse(warning.isVisible()); warning.snapshotsEnabled(false);
                PlatformTestUtil.waitWithEventsDispatching("Git warning missing", warning::isVisible, 5);
                assertEquals("Git", warning.getText()); assertNotNull(warning.getIcon());
                assertTrue(warning.getBackground().getRed() > warning.getBackground().getGreen());
                warning.snapshotsEnabled(true); assertFalse(warning.isVisible());
            } finally { warning.dispose(); }
        });
    }
    @Test void dismissingPopupLeavesIndicatorButNeverAgainPersistsAndHidesIt() throws Exception {
        var settings = new org.agty.aiassistant.settings.ProjectTaskSettings(root); settings.saveSnapshotsEnabled(false);
        SwingUtilities.invokeAndWait(() -> {
            var warning = new GitSnapshotWarning(root, ProjectManager.getInstance().getDefaultProject());
            try {
                warning.snapshotsEnabled(false);
                PlatformTestUtil.waitWithEventsDispatching("Git warning missing", warning::isVisible, 5);
                var closes = new java.util.concurrent.atomic.AtomicInteger();
                var panel = warning.explanationPanel(closes::incrementAndGet);
                button(panel, "Закрыть").doClick(); assertEquals(1, closes.get()); assertTrue(warning.isVisible());
                button(panel, "Закрыть и не показывать больше").doClick();
                PlatformTestUtil.waitWithEventsDispatching("Dismissal not saved", () -> closes.get() == 2, 5);
                assertFalse(warning.isVisible());
                assertTrue(settings.versionControlWarningDismissed()); assertFalse(settings.snapshotsEnabled());
                warning.snapshotsEnabled(true); warning.snapshotsEnabled(false); assertFalse(warning.isVisible());
            } catch (Exception error) { throw new AssertionError(error); }
            finally { warning.dispose(); }
        });
    }
    private static JButton button(java.awt.Container root, String text) {
        for (var child : root.getComponents()) {
            if (child instanceof JButton b && b.getText().equals(text)) return b;
            if (child instanceof java.awt.Container c) { var result = button(c, text); if (result != null) return result; }
        }
        return null;
    }
    @Test void explanationDescribesActualRollbackLimitsAndUnknownGitState() {
        String message = GitSnapshotWarning.explanation(new GitRepositoryProbe.Result(GitRepositoryProbe.State.NOT_CONNECTED, "Git не подключён к проекту."));
        assertTrue(message.contains("Git не подключён")); assertTrue(message.contains("Снимки проекта отключены"));
        assertTrue(message.contains("LLM")); assertTrue(message.contains("не гарантируется"));
        String unknown = GitSnapshotWarning.explanation(new GitRepositoryProbe.Result(GitRepositoryProbe.State.UNKNOWN, "Не удалось проверить Git."));
        assertTrue(unknown.startsWith("Не удалось проверить Git."));
    }
}
