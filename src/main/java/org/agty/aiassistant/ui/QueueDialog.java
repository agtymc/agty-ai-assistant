package org.agty.aiassistant.ui;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBScrollPane;
import org.agty.aiassistant.chat.ChatSessions;
import org.agty.aiassistant.execution.TaskRunner;
import javax.swing.*;
import java.awt.*;

/** The caller holds TaskRunner.pauseQueue throughout this dialog's lifetime. */
final class QueueDialog extends DialogWrapper {
    private String draft;
    String draft() { return draft; }
    private final JPanel content = new JPanel(new BorderLayout(8, 8));
    QueueDialog(Project project, TaskRunner runner, ChatSessions.Session session) {
        super(project, false);
        setTitle("Очередь · автозапуск приостановлен");
        var model = new DefaultListModel<String>();
        model.addAll(runner.queuedMessages(session));
        var list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        var renderer = PlainText.renderer();
        list.setCellRenderer((view, text, index, selected, focus) -> {
            String preview = text.replaceAll("\\s+", " ");
            if (preview.length() > 120) preview = preview.substring(0, 120) + "…";
            return renderer.getListCellRendererComponent(view, (index + 1) + ". " + preview, index, selected, focus);
        });
        var detail = new JTextArea(8, 56);
        detail.setEditable(false); detail.setLineWrap(true); detail.setWrapStyleWord(true);
        JButton remove = new JButton("Удалить выбранное");
        JButton extract = new JButton("Извлечь в черновик");
        list.addListSelectionListener(e -> {
            detail.setText(list.getSelectedValue() == null ? "Очередь пуста." : list.getSelectedValue());
            detail.setCaretPosition(0); remove.setEnabled(list.getSelectedIndex() >= 0); extract.setEnabled(list.getSelectedIndex() >= 0);
        });
        remove.addActionListener(e -> {
            int index = list.getSelectedIndex();
            if (index < 0) return;
            runner.removeQueued(session, index); model.remove(index);
            if (!model.isEmpty()) list.setSelectedIndex(Math.min(index, model.size() - 1));
        });
        extract.addActionListener(e -> {
            int index = list.getSelectedIndex();
            if (index < 0) return;
            draft = list.getSelectedValue(); runner.removeQueued(session, index); doOKAction();
        });
        content.add(PlainText.label("Порядок отправки сверху вниз. Текущая задача продолжает работу."), BorderLayout.NORTH);
        var split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JBScrollPane(list), new JBScrollPane(detail));
        split.setResizeWeight(0.45); split.setPreferredSize(new Dimension(600, 360));
        content.add(split, BorderLayout.CENTER);
        var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT)); actions.add(extract); actions.add(remove);
        content.add(actions, BorderLayout.SOUTH);
        remove.setEnabled(false); extract.setEnabled(false);
        if (!model.isEmpty()) list.setSelectedIndex(0); else detail.setText("Очередь пуста.");
        setOKButtonText("Закрыть и продолжить"); init();
    }
    @Override protected JComponent createCenterPanel() { return content; }
    @Override protected Action[] createActions() { return new Action[]{getOKAction()}; }
}
