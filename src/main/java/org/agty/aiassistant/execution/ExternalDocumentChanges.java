package org.agty.aiassistant.execution;

import com.intellij.openapi.application.ApplicationManager;
import java.lang.reflect.Method;

/** Preserves external reload detection across the platform 253 write-action migration. */
final class ExternalDocumentChanges {
    private static final Method CURRENT;
    private static final Class<?> LEGACY;
    static {
        Method current = null;
        Class<?> legacy = null;
        try {
            current = Class.forName("com.intellij.psi.ExternalChangeActionUtil")
                    .getMethod("isExternalDocumentChangeInProgress");
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            try { legacy = Class.forName("com.intellij.psi.ExternalChangeAction$ExternalDocumentChange"); }
            catch (ClassNotFoundException ignored) { /* Unknown platform: count changes as edits to protect user work. */ }
        }
        CURRENT = current;
        LEGACY = legacy;
    }

    static boolean inProgress() {
        if (CURRENT != null) {
            try { return (Boolean) CURRENT.invoke(null); }
            catch (ReflectiveOperationException e) { return false; }
        }
        return LEGACY != null && ApplicationManager.getApplication().hasWriteAction(LEGACY);
    }
}
