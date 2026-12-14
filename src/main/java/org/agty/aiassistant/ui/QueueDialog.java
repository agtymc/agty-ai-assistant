package org.agty.aiassistant.ui;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import org.agty.aiassistant.chat.ChatSessions;
import org.agty.aiassistant.execution.TaskRunner;
import javax.swing.*;
import java.awt.*;

/** Modeless queue inspector; only individual mutations acquire a short dispatch lease. */
final class QueueDialog extends DialogWrapper {
    private final Project project;
    private final TaskRunner runner;
    private final ChatSessions.Session session;
    private final JPanel content = new JPanel(new BorderLayout());
    private final DefaultListModel<String> model = new DefaultListModel<>();
    private final JList<String> list = new JList<>(model);
    private final JTextArea detail = new JTextArea(16, 48);
    private final JButton save = new JButton("Сохранить"), remove = new JButton("Удалить"), extract = new JButton("Извлечь в черновик");
    private final JLabel note = PlainText.label("");
    private final JPanel waitingBanner = new JPanel(new BorderLayout());
    private final JLabel pauseWarning = PlainText.label("");
    private static final Color PAUSE_BACKGROUND = new JBColor(0xffe2e2, 0x592f34);
    private boolean blinkBright;
    private final Timer blink = new Timer(600, event -> {
        blinkBright = !blinkBright;
        waitingBanner.setBackground(blinkBright ? new JBColor(0xffc7c7, 0x71373f) : PAUSE_BACKGROUND);
    });
    private boolean loading;
    private int selected = -1;
    private String original = "", draft, selectedKey;
    private java.util.List<TaskRunner.QueueMessage> snapshot = java.util.List.of();
    private final JToggleButton pause = new JToggleButton("Пауза");
    private final Timer refresh = new Timer(150, event -> refreshQueue());
    private final Runnable onClosed;
    String draft() { return draft; }
    QueueDialog(Project project, TaskRunner runner, ChatSessions.Session session) { this(project, runner, session, null); }
    QueueDialog(Project project, TaskRunner runner, ChatSessions.Session session, java.util.function.Predicate<String> add) {
        this(project, runner, session, add, () -> {});
    }
    QueueDialog(Project project, TaskRunner runner, ChatSessions.Session session, java.util.function.Predicate<String> add, Runnable onClosed) {
        super(project, false, IdeModalityType.MODELESS); this.project = project; this.runner = runner; this.session = session; this.onClosed = onClosed;
        setTitle("Очередь задач"); setResizable(true);
        var left = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        var top = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0));
        var create = new JButton("Добавить"); create.setEnabled(add != null);
        create.addActionListener(e -> {
            if (!resolveChanges()) return;
            new NewTaskDialog(project, text -> {
                if (isDisposed()) return false;
                try (var lease = runner.pauseQueue(session)) {
                    if (add != null && add.test(text)) { reload(runner.queuedMessages(session).size() - 1); return true; }
                    note.setText("Не удалось добавить задачу. Проверьте настройки чата.");
                } catch (Exception error) { note.setText(error.getMessage()); }
                return false;
            }).show();
        });
        pause.setSelected(session.queuePaused);
        pause.setToolTipText("Приостановить очередь, пока открыто окно. При закрытии правки сохранятся и очередь продолжится.");
        pause.addActionListener(e -> {
            boolean stopped = session.queuePaused || runner.queueWaitingForEdits(session);
            if (stopped && runner.queueWaitingForEdits(session) && !saveChanges()) { updateNote(); return; }
            runner.setQueuePaused(session, !stopped); updateNote();
        });
        var up = new JButton("↑"); var down = new JButton("↓");
        up.setMargin(JBUI.insets(3, 8)); down.setMargin(JBUI.insets(3, 8));
        up.setName("queue-move-up"); down.setName("queue-move-down");
        up.setToolTipText("Отправить раньше"); down.setToolTipText("Отправить позже");
        up.addActionListener(e -> move(-1)); down.addActionListener(e -> move(1));
        top.add(create); top.add(pause); top.add(up); top.add(down); left.add(top, BorderLayout.NORTH);
        int listWidth = Math.max(JBUI.scale(400), top.getPreferredSize().width + JBUI.scale(24));
        left.setMinimumSize(new Dimension(listWidth, JBUI.scale(100)));
        left.setPreferredSize(new Dimension(listWidth, JBUI.scale(440)));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        var renderer = PlainText.renderer();
        list.setCellRenderer((view, text, index, active, focus) -> {
            String preview = text.replaceAll("\\s+", " ");
            if (preview.length() > 90) preview = preview.substring(0, 90) + "…";
            var label = (JLabel) renderer.getListCellRendererComponent(view, (index + 1) + ". " + preview, index, active, focus);
            label.setBorder(JBUI.Borders.empty(12, 10));
            if (!active) label.setBackground(index % 2 == 0 ? JBColor.namedColor("List.background", JBColor.background())
                    : new JBColor(0xf1f3f5, 0x34373b));
            label.setOpaque(true); return label;
        });
        list.addListSelectionListener(e -> {
            if (loading || e.getValueIsAdjusting()) return;
            int next = list.getSelectedIndex();
            String nextKey = next < 0 || next >= snapshot.size() ? null : snapshot.get(next).id();
            if (!saveChanges()) { loading = true; list.setSelectedIndex(selected); loading = false; return; }
            reload(runner.queueIndex(session, nextKey));
        });
        var listScroll = new JBScrollPane(list); listScroll.setBorder(JBUI.Borders.empty()); left.add(listScroll, BorderLayout.CENTER);
        var right = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        right.setBorder(JBUI.Borders.empty(12, 16, 12, 16));
        var heading = PlainText.label("Текст задачи"); heading.setBorder(JBUI.Borders.empty(6, 0)); right.add(heading, BorderLayout.NORTH);
        detail.setName("queue-task-text"); detail.setLineWrap(true); detail.setWrapStyleWord(true); detail.setMargin(JBUI.insets(14));
        detail.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { changed(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { changed(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { }
            private void changed() { if (!loading) updateButtons(); }
        });
        var textScroll = new JBScrollPane(detail); textScroll.setBorder(JBUI.Borders.empty()); right.add(textScroll, BorderLayout.CENTER);
        save.addActionListener(e -> saveChanges());
        remove.addActionListener(e -> {
            if (selected < 0) return;
            try (var lease = runner.pauseQueue(session)) {
                int index = runner.queueIndex(session, selectedKey);
                if (index >= 0) runner.removeQueued(session, index);
                original = detail.getText(); reload(Math.min(selected, model.size() - 2));
            } catch (Exception error) { note.setText(error.getMessage()); }
        });
        extract.addActionListener(e -> {
            if (selected < 0 || !resolveChanges()) return;
            try (var lease = runner.pauseQueue(session)) {
                int index = runner.queueIndex(session, selectedKey);
                if (index < 0) return;
                draft = detail.getText(); runner.removeQueued(session, index); original = detail.getText();
                runner.setQueuePaused(session, false); super.doOKAction();
            } catch (Exception error) { note.setText(error.getMessage()); }
        });
        var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0));
        actions.add(extract); actions.add(remove); actions.add(save);
        right.add(actions, BorderLayout.SOUTH);
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setBorder(JBUI.Borders.empty()); split.setDividerSize(JBUI.scale(8));
        split.setUI(new javax.swing.plaf.basic.BasicSplitPaneUI() {
            @Override public javax.swing.plaf.basic.BasicSplitPaneDivider createDefaultDivider() {
                return new javax.swing.plaf.basic.BasicSplitPaneDivider(this) {
                    @Override public void setBorder(javax.swing.border.Border border) { super.setBorder(null); }
                    @Override public void paint(Graphics graphics) {
                        graphics.setColor(content.getBackground()); graphics.fillRect(0, 0, getWidth(), getHeight());
                        graphics.setColor(JBColor.namedColor("Component.borderColor", JBColor.border()));
                        graphics.fillRect(getWidth() / 2, 0, JBUI.scale(1), getHeight());
                    }
                };
            }
        });
        split.setResizeWeight(0.4); split.setDividerLocation(listWidth);
        split.setPreferredSize(new Dimension(Math.max(JBUI.scale(1080), listWidth + JBUI.scale(640)), JBUI.scale(520)));
        waitingBanner.setName("queue-edit-waiting");
        waitingBanner.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, JBUI.scale(5), 0,
                        JBColor.namedColor("Panel.background", JBColor.background())),
                JBUI.Borders.empty(10, 12)));
        waitingBanner.setOpaque(true);
        pauseWarning.setHorizontalAlignment(SwingConstants.CENTER);
        pauseWarning.setFont(pauseWarning.getFont().deriveFont(Font.BOLD));
        pauseWarning.setForeground(new JBColor(0x922525, 0xffc6ca));
        waitingBanner.add(pauseWarning, BorderLayout.CENTER); waitingBanner.setVisible(false);
        content.add(waitingBanner, BorderLayout.NORTH);
        content.add(split, BorderLayout.CENTER); note.setBorder(JBUI.Borders.empty(8, 0, 0, 0)); content.add(note, BorderLayout.SOUTH);
        setOKButtonText("Закрыть"); reload(0); init(); refresh.start();
    }
    private boolean dirty() { return selectedKey != null && !detail.getText().equals(original); }
    private void updateButtons() {
        boolean exists = selectedKey != null && runner.queueIndex(session, selectedKey) >= 0;
        if (exists) runner.setQueueEditing(session, selectedKey, dirty());
        save.setEnabled(exists && dirty() && !detail.getText().isBlank()); detail.setEditable(exists || dirty());
        remove.setEnabled(exists); extract.setEnabled(exists); updateNote();
    }
    private void updateNote() {
        boolean waiting = runner.queueWaitingForEdits(session);
        boolean paused = waiting || session.queuePaused;
        pause.setSelected(paused); pause.setText(paused ? "Продолжить" : "Пауза");
        Color buttonBackground = paused ? new JBColor(0x35794e, 0x366949) : UIManager.getColor("ToggleButton.background");
        Color buttonText = paused ? Color.WHITE : UIManager.getColor("ToggleButton.foreground");
        pause.putClientProperty("JButton.backgroundColor", paused ? buttonBackground : null);
        pause.putClientProperty("JButton.textColor", paused ? buttonText : null);
        pause.setBackground(buttonBackground); pause.setForeground(buttonText);
        pause.setToolTipText(paused ? "Продолжить очередь; несохранённые правки будут сохранены перед отправкой."
                : "Приостановить очередь. Текущая задача продолжает работу.");
        pauseWarning.setText(waiting
                ? session.queuePaused ? "Очередь остановлена: сохраните правки и нажмите «Продолжить»."
                    : "Очередь остановлена, пока не сохранится редактируемая задача."
                : "Очередь на паузе. Нажмите «Продолжить», чтобы возобновить отправку задач.");
        if (waiting && !blink.isRunning()) { waitingBanner.setBackground(PAUSE_BACKGROUND); blink.start(); }
        if (!waiting) { blink.stop(); waitingBanner.setBackground(PAUSE_BACKGROUND); }
        if (waitingBanner.isVisible() != paused) {
            waitingBanner.setVisible(paused); content.revalidate(); content.repaint();
        }
        note.setText(session.queuePaused ? "Очередь на паузе. Текущая задача продолжает работу."
                : dirty() ? "Задача с несохранёнными изменениями не будет отправлена. Предыдущие задачи продолжают выполняться."
                : "Задачи отправляются сверху вниз. Открытое окно не останавливает очередь.");
    }
    private void load(int index) {
        if (selectedKey != null) runner.setQueueEditing(session, selectedKey, false);
        loading = true; selected = index >= 0 && index < model.size() ? index : -1;
        selectedKey = selected < 0 ? null : snapshot.get(selected).id();
        original = selected < 0 ? "" : model.get(selected); detail.setText(original); detail.setCaretPosition(0);
        loading = false; updateButtons();
    }
    private void populate(java.util.List<TaskRunner.QueueMessage> entries) {
        snapshot = entries; model.clear(); for (var entry : entries) model.addElement(entry.text());
    }
    private void reload(int index) {
        loading = true; populate(runner.queueMessages(session));
        list.setSelectedIndex(model.isEmpty() ? -1 : Math.max(0, Math.min(index, model.size() - 1)));
        loading = false; load(list.getSelectedIndex());
    }
    private void refreshQueue() {
        pause.setSelected(session.queuePaused);
        var entries = runner.queueMessages(session);
        if (!entries.equals(snapshot)) {
            String key = selectedKey; boolean edited = dirty();
            loading = true; populate(entries);
            int index = -1; for (int i = 0; i < entries.size(); i++) if (entries.get(i).id().equals(key)) { index = i; break; }
            list.setSelectedIndex(index >= 0 ? index : edited || entries.isEmpty() ? -1 : 0);
            loading = false;
            if (edited) { selected = index; updateButtons(); }
            else load(list.getSelectedIndex());
        } else updateNote();
    }
    private boolean saveChanges() {
        if (!dirty()) return true;
        try (var lease = runner.pauseQueue(session)) {
            int index = runner.queueIndex(session, selectedKey);
            if (index < 0) { note.setText("Задача уже запущена. Текст правок остаётся в окне."); return false; }
            runner.editQueued(session, index, detail.getText()); original = detail.getText();
            runner.setQueueEditing(session, selectedKey, false);
            reload(index); return true;
        } catch (Exception error) { loading = false; note.setText(error.getMessage()); return false; }
    }
    private boolean resolveChanges() {
        if (!dirty()) return true;
        int result = Messages.showYesNoCancelDialog(project, "Сохранить изменения задачи?", "Несохранённые изменения",
                "Сохранить", "Не сохранять", "Отмена", Messages.getQuestionIcon());
        if (result == Messages.YES) return saveChanges();
        if (result == Messages.NO) {
            runner.setQueueEditing(session, selectedKey, false); loading = true; detail.setText(original); loading = false; return true;
        }
        return false;
    }
    private void move(int delta) {
        if (selected < 0 || !resolveChanges()) return;
        try (var lease = runner.pauseQueue(session)) {
            int index = runner.queueIndex(session, selectedKey), next = index + delta;
            if (index < 0 || next < 0 || next >= runner.queuedMessages(session).size()) return;
            runner.moveQueued(session, index, next); reload(next);
        } catch (Exception error) { note.setText(error.getMessage()); }
    }
    @Override protected void dispose() {
        refresh.stop(); blink.stop(); runner.setQueueEditing(session, selectedKey, false);
        super.dispose(); onClosed.run();
    }
    private void closeQueue(boolean accepted) {
        // Save and resume as one operation: dispatch must not see the old text between them.
        try (var lease = runner.pauseQueue(session)) {
            if (!saveChanges()) return;
            runner.setQueuePaused(session, false);
            if (accepted) super.doOKAction(); else super.doCancelAction();
        } catch (Exception error) { note.setText(error.getMessage()); }
    }
    @Override protected void doOKAction() { closeQueue(true); }
    @Override public void doCancelAction() { closeQueue(false); }
    @Override protected JComponent createCenterPanel() { return content; }
    @Override protected Action[] createActions() { return new Action[]{getOKAction()}; }

    private static final class NewTaskDialog extends DialogWrapper {
        private final JTextArea text = new JTextArea(10, 52);
        private final java.util.function.Predicate<String> add;
        NewTaskDialog(Project project, java.util.function.Predicate<String> add) {
            super(project, false, IdeModalityType.MODELESS); this.add = add; setTitle("Новая задача"); setOKButtonText("Сохранить");
            text.setLineWrap(true); text.setWrapStyleWord(true);
            text.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                public void insertUpdate(javax.swing.event.DocumentEvent e) { changed(); }
                public void removeUpdate(javax.swing.event.DocumentEvent e) { changed(); }
                public void changedUpdate(javax.swing.event.DocumentEvent e) { }
                private void changed() { setOKActionEnabled(!text.getText().isBlank()); }
            });
            init(); setOKActionEnabled(false);
        }
        @Override protected void doOKAction() { if (!text.getText().isBlank() && add.test(text.getText())) super.doOKAction(); }
        @Override protected JComponent createCenterPanel() { return new JBScrollPane(text); }
        @Override public JComponent getPreferredFocusedComponent() { return text; }
    }
}
