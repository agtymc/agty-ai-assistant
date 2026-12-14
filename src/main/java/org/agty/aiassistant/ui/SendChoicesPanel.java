package org.agty.aiassistant.ui;

import com.intellij.util.ui.JBUI;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.util.function.IntConsumer;

/** Real buttons with explicit Enter and arrow bindings, independent of a window default button. */
final class SendChoicesPanel extends JPanel {
    private final JButton[] choices = new JButton[3];
    private final IntConsumer selected;
    private int selectedIndex;
    private boolean closed;

    SendChoicesPanel(IntConsumer selected, Runnable dismiss) {
        this("Как передать сообщение?", new String[]{"Уточнить текущую задачу", "В очередь", "Оставить в черновике"}, selected, dismiss);
    }
    SendChoicesPanel(String heading, String[] labels, IntConsumer selected, Runnable dismiss) {
        super(new BorderLayout(0, 8)); this.selected = selected;
        setBorder(JBUI.Borders.empty(8));
        var title = PlainText.label(heading);
        title.setName("send-choices-title"); title.setHorizontalAlignment(SwingConstants.CENTER);
        add(title, BorderLayout.NORTH);
        var buttons = new JPanel(new GridLayout(0, 1, 0, 6));
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            var button = new JButton(labels[i]); choices[i] = button;
            button.setName("send-choice-" + i);
            button.setContentAreaFilled(true); button.setBorderPainted(true); button.setFocusPainted(true);
            button.setMargin(JBUI.insets(7, 16));
            button.addActionListener(event -> accept(index));
            button.addFocusListener(new FocusAdapter() {
                @Override public void focusGained(FocusEvent event) { if (!closed) selectedIndex = index; }
            });
            buttons.add(button);
        }
        add(buttons, BorderLayout.CENTER);
        bind("UP", "previous-choice", () -> move(-1));
        bind("DOWN", "next-choice", () -> move(1));
        bind("ENTER", "accept-choice", () -> accept(selectedIndex));
        bind("ESCAPE", "dismiss-choices", () -> { if (!closed) { deactivate(); dismiss.run(); } });
    }
    JComponent focusComponent() { return choices[selectedIndex]; }
    void deactivate() { closed = true; }
    private void move(int direction) {
        if (closed) return;
        selectedIndex = Math.floorMod(selectedIndex + direction, choices.length);
        choices[selectedIndex].requestFocusInWindow();
    }
    private void accept(int index) {
        if (closed) return;
        selectedIndex = index; deactivate(); selected.accept(index);
    }
    private void bind(String key, String name, Runnable action) {
        var handler = new AbstractAction() { public void actionPerformed(ActionEvent event) { action.run(); } };
        for (var button : choices) {
            button.getInputMap().put(KeyStroke.getKeyStroke(key), name);
            button.getActionMap().put(name, handler);
        }
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(key), name);
        getActionMap().put(name, handler);
    }
}
