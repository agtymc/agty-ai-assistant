package org.agty.aiassistant.ui;
import com.intellij.openapi.actionSystem.CustomShortcutSet;
import com.intellij.openapi.project.DumbAwareAction;
import javax.swing.*;
import javax.swing.text.DefaultEditorKit;
import java.awt.event.ActionEvent;

public final class ChatInput {
    private ChatInput() {}
    public static void configure(javax.swing.text.JTextComponent input, Runnable send) {
        input.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "send-message");
        input.getInputMap().put(KeyStroke.getKeyStroke("ctrl ENTER"), "send-message");
        input.getInputMap().put(KeyStroke.getKeyStroke("shift ENTER"), DefaultEditorKit.insertBreakAction);
        // IDEA dispatches its actions before Swing bindings; handle both routes identically.
        for (boolean home : new boolean[]{false, true}) {
            for (boolean control : new boolean[]{false, true}) {
                for (boolean select : new boolean[]{false, true}) {
                    String key = (control ? "ctrl " : "") + (select ? "shift " : "") + (home ? "HOME" : "END");
                    bind(input, key, () -> {
                        int position = home ? 0 : input.getDocument().getLength();
                        if (!control) {
                            var lines = input.getDocument().getDefaultRootElement();
                            var line = lines.getElement(lines.getElementIndex(input.getCaretPosition()));
                            position = home ? line.getStartOffset() : Math.min(position, line.getEndOffset() - 1);
                        }
                        if (select) input.moveCaretPosition(position); else input.setCaretPosition(position);
                    });
                }
            }
        }
        bind(input, "ctrl Y", () -> {
            if (!input.isEditable() || !input.isEnabled()) return;
            int length = input.getDocument().getLength();
            if (length == 0) return;
            var lines = input.getDocument().getDefaultRootElement();
            var line = lines.getElement(lines.getElementIndex(input.getCaretPosition()));
            int start = line.getStartOffset(), end = Math.min(length, line.getEndOffset());
            // The final line has no following separator; remove its preceding separator instead.
            if (line.getEndOffset() > length && start > 0) start--;
            input.select(start, end);
            input.replaceSelection("");
        });
        input.getActionMap().put("send-message", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { send.run(); }
        });
        input.setToolTipText(null);
    }
    private static void bind(javax.swing.text.JTextComponent input, String key, Runnable action) {
        String actionId = "agty-" + key;
        input.getInputMap().put(KeyStroke.getKeyStroke(key), actionId);
        input.getActionMap().put(actionId, new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { action.run(); }
        });
        DumbAwareAction.create(event -> action.run()).registerCustomShortcutSet(
                new CustomShortcutSet(KeyStroke.getKeyStroke(key)), input);
    }

}
