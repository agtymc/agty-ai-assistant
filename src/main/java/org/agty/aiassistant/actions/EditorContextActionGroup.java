package org.agty.aiassistant.actions;

import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.project.DumbAware;

/** Editor text actions remain available while IDEA builds project indexes. */
public final class EditorContextActionGroup extends DefaultActionGroup implements DumbAware {
}
