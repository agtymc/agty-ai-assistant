package org.agty.aiassistant.ui;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.ContentFactory;
import org.jetbrains.annotations.NotNull;

// Chat, streaming and editor-text context do not require project indexes.
public final class AiAssistantToolWindowFactory implements ToolWindowFactory, DumbAware {
    @Override public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        var descriptor = com.intellij.ide.plugins.PluginManagerCore.getPlugin(
                com.intellij.openapi.extensions.PluginId.getId("org.agty.aiassistant"));
        String version = descriptor == null ? "dev" : descriptor.getVersion();
        toolWindow.setTitle("AGTY AI Assistant · " + version);
        toolWindow.setStripeTitle("AGTY AI Assistant · " + version);
        AiAssistantChatPanel panel = new AiAssistantChatPanel(project);
        var content = ContentFactory.getInstance().createContent(panel, "", false);
        content.setDisposer(panel);
        toolWindow.getContentManager().addContent(content);
    }
}
