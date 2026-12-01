package org.agty.aiassistant.execution;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.testFramework.TestApplicationManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.*;

class ExternalDocumentChangesTest {
    @TempDir Path root;

    @Test void distinguishesUserEditsFromExternalFileReloads() throws Exception {
        TestApplicationManager.getInstance();
        Path path = root.resolve("reload.txt");
        Files.writeString(path, "original");
        com.intellij.openapi.application.TransactionGuard.getInstance().submitTransactionAndWait(() -> {
            var file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
            assertNotNull(file);
            var manager = FileDocumentManager.getInstance();
            var document = manager.getDocument(file);
            assertNotNull(document);
            var changes = new ArrayList<Boolean>();
            DocumentListener listener = new DocumentListener() {
                @Override public void documentChanged(DocumentEvent event) { changes.add(ExternalDocumentChanges.inProgress()); }
            };
            document.addDocumentListener(listener);
            try {
                ApplicationManager.getApplication().runWriteAction(() -> document.setText("user edit"));
                assertEquals(java.util.List.of(false), changes);
                manager.saveDocument(document);
                changes.clear();
                try { Files.writeString(path, "external edit with different length"); }
                catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
                file.refresh(false, false);
                manager.reloadFromDisk(document);
                assertEquals("external edit with different length", document.getText());
                assertFalse(changes.isEmpty());
                assertTrue(changes.stream().allMatch(Boolean::booleanValue), "Disk reloads must not count as user edits");
            } finally { document.removeDocumentListener(listener); }
        });
    }
}
