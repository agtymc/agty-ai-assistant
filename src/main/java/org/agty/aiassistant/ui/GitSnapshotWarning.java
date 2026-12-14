package org.agty.aiassistant.ui;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import org.agty.aiassistant.settings.ProjectTaskSettings;
import com.intellij.ui.JBColor;
import com.intellij.util.ui.JBUI;
import org.agty.aiassistant.changes.GitRepositoryProbe;
import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;

/** Checks only when snapshots are disabled; all Git I/O stays off the EDT and task dispatch path. */
final class GitSnapshotWarning extends JButton implements Disposable {
    private final Path root;
    private final Project project;
    private boolean snapshotsEnabled = true, checking, disposed, dismissed;
    private JBPopup popup;
    private long revision;
    private GitRepositoryProbe.Result result;
    private final Timer timer = new Timer(10_000, event -> refresh());
    GitSnapshotWarning(Path root, Project project) {
        super("Git"); this.root = root; this.project = project;
        setName("git-snapshot-warning"); setVisible(false); setMargin(JBUI.insets(4, 10));
        setIcon(com.intellij.icons.AllIcons.General.Warning); setIconTextGap(JBUI.scale(6));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        getAccessibleContext().setAccessibleName("Git: предупреждение об учёте изменений");
        var background = new JBColor(0xffc7c7, 0x873b44); var foreground = new JBColor(0x8c1f24, 0xffe6e8);
        setOpaque(true); setContentAreaFilled(true); setBackground(background); setForeground(foreground);
        putClientProperty("JButton.backgroundColor", background); putClientProperty("JButton.textColor", foreground);
        setFont(getFont().deriveFont(Font.BOLD));
        addActionListener(event -> showExplanation());
        timer.start();
    }
    static String explanation(GitRepositoryProbe.Result result) {
        return result.detail() + " Другая система контроля версий может быть подключена: автоматическая проверка сейчас проверяет Git.\n\nСнимки проекта отключены. Изменения файлов не учитываются для автоматического отката: "
                + "плагин не сохраняет исходные версии.\n\nЕсли используется другая система контроля версий, восстанавливайте файлы её средствами. Отмена через LLM зависит от поддержки её инструментов "
                + "и не гарантируется.\n\nВключите снимки или используйте свою систему контроля версий. Это предупреждение можно скрыть для проекта.";
    }
    private void showExplanation() {
        if (result == null || !isShowing()) return;
        if (popup != null && !popup.isDisposed()) { popup.getContent().requestFocusInWindow(); return; }
        popup = JBPopupFactory.getInstance().createComponentPopupBuilder(explanationPanel(() -> {
            if (popup != null) popup.cancel();
        }), null).setRequestFocus(true).setCancelOnClickOutside(true).createPopup();
        popup.showUnderneathOf(this);
    }
    JPanel explanationPanel(Runnable close) {
        var panel = new JPanel(new BorderLayout(0, JBUI.scale(10))); panel.setBorder(JBUI.Borders.empty(12));
        var title = new JLabel("Учёт изменений проекта"); title.setFont(title.getFont().deriveFont(Font.BOLD)); panel.add(title, BorderLayout.NORTH);
        var text = new JTextArea(explanation(result), 12, 52);
        text.setEditable(false); text.setLineWrap(true); text.setWrapStyleWord(true); text.setCaretPosition(0);
        text.setFont(UIManager.getFont("Label.font")); text.setBackground(panel.getBackground());
        var scroll = new com.intellij.ui.components.JBScrollPane(text); scroll.setBorder(JBUI.Borders.empty()); panel.add(scroll, BorderLayout.CENTER);
        var bottom = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        var error = PlainText.label(""); bottom.add(error, BorderLayout.NORTH);
        var buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0));
        var dismiss = new JButton("Закрыть"); dismiss.addActionListener(event -> close.run());
        var never = new JButton("Закрыть и не показывать больше");
        never.addActionListener(event -> {
            never.setEnabled(false);
            ApplicationManager.getApplication().executeOnPooledThread(() -> {
                try {
                    new ProjectTaskSettings(root).saveVersionControlWarningDismissed(true);
                    ApplicationManager.getApplication().invokeLater(() -> {
                        if (disposed || project.isDisposed()) return;
                        dismissed = true; revision++; timer.stop(); setVisible(false); close.run();
                    });
                } catch (Exception failure) {
                    ApplicationManager.getApplication().invokeLater(() -> {
                        if (disposed || project.isDisposed()) return;
                        error.setText("Не удалось сохранить настройку: " + failure.getMessage()); never.setEnabled(true);
                    });
                }
            });
        });
        buttons.add(dismiss); buttons.add(never); bottom.add(buttons, BorderLayout.SOUTH); panel.add(bottom, BorderLayout.SOUTH);
        return panel;
    }
    void snapshotsEnabled(boolean enabled) {
        snapshotsEnabled = enabled; revision++;
        if (enabled) setVisible(false); else refresh();
    }
    private void refresh() {
        if (disposed || project.isDisposed() || snapshotsEnabled || dismissed || root == null || checking) return;
        checking = true; long version = revision;
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            boolean hidden = false;
            GitRepositoryProbe.Result checked;
            try {
                hidden = new ProjectTaskSettings(root).versionControlWarningDismissed();
                checked = hidden ? null : GitRepositoryProbe.check(root);
            } catch (java.io.IOException error) { checked = new GitRepositoryProbe.Result(GitRepositoryProbe.State.UNKNOWN, "Не удалось прочитать настройки предупреждения проекта."); }
            boolean savedHidden = hidden; var probe = checked;
            ApplicationManager.getApplication().invokeLater(() -> {
                checking = false;
                if (disposed || project.isDisposed() || snapshotsEnabled || dismissed) return;
                if (version != revision) { refresh(); return; }
                if (savedHidden) { dismissed = true; timer.stop(); setVisible(false); return; }
                result = probe;
                setToolTipText(probe.detail() + " Снимки отключены. Нажмите для пояснения.");
                setVisible(probe.state() != GitRepositoryProbe.State.CONNECTED);
                revalidate();
            });
        });
    }
    @Override public void dispose() { disposed = true; revision++; timer.stop(); if (popup != null) popup.cancel(); }
}
