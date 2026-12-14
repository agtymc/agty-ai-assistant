package org.agty.aiassistant.ui;

import com.intellij.openapi.project.ProjectManager;
import com.intellij.testFramework.TestApplicationManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import static org.junit.jupiter.api.Assertions.*;

class VoiceCommandUiTest {
    @BeforeAll static void setup() { TestApplicationManager.getInstance(); }
    @Test void phraseRemovalUndoFormattingAndManualEditsPreserveUserWork() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var dialog = new VoiceDictationDialog(ProjectManager.getInstance().getDefaultProject(), () -> {}, () -> {}, () -> {}, () -> {});
            try {
                dialog.loading(false); dialog.append("Первый фрагмент."); dialog.append("Второй фрагмент.");
                assertTrue(dialog.removeLastPhrase()); assertEquals("Первый фрагмент.", dialog.text());
                assertTrue(dialog.undoRemoval()); assertEquals("Первый фрагмент. Второй фрагмент.", dialog.text());
                dialog.insertFormatting(","); assertTrue(dialog.text().endsWith("фрагмент,"));
                dialog.insertFormatting("\n\n"); dialog.append("Новый абзац"); assertTrue(dialog.text().endsWith(",\n\nНовый абзац"));
                assertTrue(dialog.removeLastPhrase());
                find(dialog.createCenterPanel(), JTextArea.class).append("ручная правка"); assertFalse(dialog.undoRemoval());
                dialog.preview("Предварительно"); dialog.discardPreview();
                assertTrue(dialog.text().endsWith("ручная правка"));
            } finally { dialog.close(0); }
        });
    }
    @Test void helpDescribesActualCommandsAndLiteralMode() {
        String help = VoiceHelpDialog.instructions("Слушай", "Готово");
        for (String text : new String[]{"Слушай", "Команда Готово", "Команда в очередь", "Команда прикрепить текущий файл", "ЧИСТАЯ ДИКТОВКА", "Буквально"}) assertTrue(help.contains(text), text);
    }
    private static <T> T find(Container root, Class<T> type) {
        for (var child : root.getComponents()) {
            if (type.isInstance(child)) return type.cast(child);
            if (child instanceof Container container) { var result = find(container, type); if (result != null) return result; }
        }
        return null;
    }
}
