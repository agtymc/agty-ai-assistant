package org.agty.aiassistant.context;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.testFramework.TestApplicationManager;
import org.agty.aiassistant.security.ProjectAccessPolicy;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.lang.reflect.Proxy;
import static org.junit.jupiter.api.Assertions.*;

class VoiceFileContextTest {
    @TempDir Path root;
    @BeforeAll static void setup() { TestApplicationManager.getInstance(); }
    @Test void voiceAttachmentUsesTheWholeUnsavedFileAndRespectsExclusions() throws Exception {
        var path = root.resolve("sample.txt"); Files.writeString(path, "disk version");
        ApplicationManager.getApplication().invokeAndWait(() -> {
            var file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
            var manager = FileDocumentManager.getInstance(); var document = ApplicationManager.getApplication().runReadAction((com.intellij.openapi.util.Computable<com.intellij.openapi.editor.Document>) () -> manager.getDocument(file)); assertNotNull(document);
            String disk = document.getText();
            try {
                WriteAction.run(() -> document.setText("unsaved entire file\nsecond line"));
                var editor = (Editor) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{Editor.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getDocument")) return document;
                    if (method.getName().equals("getSelectionModel")) return null; // Whole-file collection must ignore selection.
                    return null;
                });
                var method = ProjectContextCollector.class.getDeclaredMethod("collect", Project.class, Path.class, ProjectAccessPolicy.class, Editor.class, boolean.class); method.setAccessible(true);
                var result = ApplicationManager.getApplication().runReadAction((com.intellij.openapi.util.Computable<CollectedContext>) () -> {
                    try { return (CollectedContext) method.invoke(null, ProjectManager.getInstance().getDefaultProject(), root, new ProjectAccessPolicy(root), editor, true); }
                    catch (Exception e) { throw new AssertionError(e); }
                });
                assertEquals("unsaved entire file\nsecond line", result.items().getFirst().text());
                Files.writeString(root.resolve(".aiignore"), "sample.txt\n");
                var blocked = ApplicationManager.getApplication().runReadAction((com.intellij.openapi.util.Computable<CollectedContext>) () -> {
                    try { return (CollectedContext) method.invoke(null, ProjectManager.getInstance().getDefaultProject(), root, new ProjectAccessPolicy(root), editor, true); }
                    catch (Exception e) { throw new AssertionError(e); }
                });
                assertTrue(blocked.items().isEmpty()); assertFalse(blocked.notes().isEmpty());
            } catch (Exception e) { throw new AssertionError(e); }
            finally { WriteAction.run(() -> document.setText(disk)); manager.saveDocument(document); }
        });
    }
}
