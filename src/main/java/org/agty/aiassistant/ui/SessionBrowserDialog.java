package org.agty.aiassistant.ui;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.Disposer;
import com.intellij.util.ui.JBUI;
import com.intellij.util.concurrency.AppExecutorUtil;
import org.agty.aiassistant.chat.ChatSessions;
import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.*;

final class SessionBrowserDialog extends DialogWrapper {
    record Preview(List<ChatSessions.Message> messages, Map<String, String> images, String note) { }
    record Commands(Runnable create, Runnable refresh, Runnable uid, Consumer<ChatSessions.Session> rename,
                    Consumer<ChatSessions.Session> copyUid, Consumer<ChatSessions.Session> archive,
                    Consumer<ChatSessions.Session> finish, Consumer<ChatSessions.Session> delete,
                    Consumer<List<ChatSessions.Session>> deleteMarked,
                    java.util.function.BiConsumer<ChatSessions.Session, java.awt.Component> save, boolean codex) { }
    private final JPanel content = new JPanel(new BorderLayout(0, 6));
    private final JLabel status = PlainText.label("Выберите сессию для просмотра.");
    private final ChatTranscript transcript;
    private final SessionBrowserPanel browser;
    private final Function<ChatSessions.Session, Callable<Preview>> loader;
    private final Supplier<List<ChatSessions.Session>> sessions;
    private final Supplier<ChatSessions.Session> currentSession;
    private final JButton finish = new JButton("Завершить");
    private final JButton delete = new JButton("Удалить");
    private final JButton deleteMarked = new JButton("Удалить");
    private final JButton finishMarked = new JButton("Завершить");
    private final JButton save = new JButton("Сохранить как файл…");
    private final JButton archive = new JButton("Локальная история…");
    private final SessionPreviewLoader<Preview> previews;
    private boolean closed;
    private ChatSessions.Session previewed;

    void setUnrestrictedLinks(java.util.function.BooleanSupplier allowed) { transcript.setUnrestrictedLinks(allowed); }

    SessionBrowserDialog(Project project, Supplier<List<ChatSessions.Session>> sessions, Supplier<ChatSessions.Session> current,
                         Function<ChatSessions.Session, Callable<Preview>> loader, Commands commands,
                         Consumer<ChatSessions.Session> opener, Runnable onClosed) {
        super(project, false, IdeModalityType.MODELESS);
        this.sessions = sessions; this.loader = loader; this.currentSession = current;
        previews = new SessionPreviewLoader<>(AppExecutorUtil.getAppExecutorService(),
                action -> ApplicationManager.getApplication().invokeLater(action, ModalityState.any()));
        setTitle("Сессии AGTY AI Assistant"); setResizable(true);
        transcript = new ChatTranscript(project, status::setText, () -> previewed != null && !previewed.workingDirectory.isBlank()
                ? Path.of(previewed.workingDirectory) : Path.of(project.getBasePath() == null ? "." : project.getBasePath()));
        var create = button("Новая сессия", () -> { close(CANCEL_EXIT_CODE); commands.create.run(); });
        var reload = button("", commands.refresh); reload.setIcon(com.intellij.icons.AllIcons.Actions.Refresh);
        reload.setToolTipText("Обновить список сессий"); reload.getAccessibleContext().setAccessibleName("Обновить список сессий"); reload.setEnabled(commands.codex);
        var uid = button("Открыть по UID…", () -> { close(CANCEL_EXIT_CODE); commands.uid.run(); }); uid.setEnabled(commands.codex);
        var rename = button("Переименовать…", () -> { if (previewed != null) { commands.rename.accept(previewed); refreshSessions(); } });
        var copy = button("Копировать UID", () -> { if (previewed != null) commands.copyUid.accept(previewed); });
        archive.addActionListener(e -> { if (previewed != null) { var target = previewed; close(CANCEL_EXIT_CODE); commands.archive.accept(target); } });
        for (var action : List.of(rename, copy, archive)) action.setToolTipText("Для просматриваемой сессии");
        save.setName("save-session");
        save.addActionListener(e -> { if (previewed != null) commands.save.accept(previewed, content); });
        finish.setName("finish-session"); delete.setName("delete-session");
        finish.addActionListener(e -> { if (previewed != null) { commands.finish.accept(previewed); refreshSessions(); } });
        delete.addActionListener(e -> { if (previewed != null) commands.delete.accept(previewed); });
        finish.setToolTipText("Завершить просматриваемую сессию; историю можно открыть снова");
        delete.setToolTipText("Безвозвратное удаление после предупреждения");
        var more = button("Ещё…", () -> {});
        var menu = new JPopupMenu();
        for (var action : List.of(uid, rename, copy, archive)) {
            var item = new JMenuItem(action.getText());
            item.addActionListener(e -> action.doClick());
            menu.add(item);
        }
        more.addActionListener(e -> {
            for (int i = 0; i < menu.getComponentCount(); i++)
                menu.getComponent(i).setEnabled(List.of(uid, rename, copy, archive).get(i).isEnabled());
            menu.show(more, 0, more.getHeight());
        });
        deleteMarked.setName("delete-marked-sessions"); finishMarked.setName("finish-marked-sessions");
        deleteMarked.setToolTipText("Удалить отмеченные галочками сессии после общего предупреждения");
        finishMarked.setToolTipText("Завершить отмеченные галочками сессии");
        deleteMarked.addActionListener(e -> commands.deleteMarked.accept(markedSessions()));
        finishMarked.addActionListener(e -> {
            finishMarkedSessions(markedSessions(), currentSession.get(), commands.finish);
            refreshSessions();
        });
        var separator = new JSeparator(SwingConstants.VERTICAL); separator.setPreferredSize(JBUI.size(1, 24));
        browser = new SessionBrowserPanel(transcript, this::preview, source -> { close(OK_EXIT_CODE); opener.accept(source); },
                List.of(create, reload, more, separator, PlainText.label("Отмеченные:"), deleteMarked, finishMarked), List.of(save, delete, finish));
        browser.onSelectionChanged(() -> {
            var selected = browser.markedSessions();
            deleteMarked.setEnabled(!selected.isEmpty());
            finishMarked.setEnabled(selected.stream().anyMatch(target -> !target.closed));
        });
        content.add(browser, BorderLayout.CENTER); content.add(status, BorderLayout.SOUTH);
        content.setPreferredSize(JBUI.size(1280, 740));
        init();
        Disposer.register(getDisposable(), () -> {
            closed = true; previews.close(); transcript.dispose(); onClosed.run();
        });
        browser.setCurrentSession(current.get()); browser.setSessions(sessions.get()); browser.preview(current.get());
    }
    static void finishMarkedSessions(List<ChatSessions.Session> selected, ChatSessions.Session current,
                                     Consumer<ChatSessions.Session> finish) {
        // Finish other chats first, so closing the current chat cannot switch into another marked chat.
        for (var target : selected) if (target != current && !target.closed) finish.accept(target);
        if (selected.contains(current) && !current.closed) finish.accept(current);
    }
    private List<ChatSessions.Session> markedSessions() { return browser.markedSessions(); }
    void syncCurrentSession() {
        if (!closed && browser.setCurrentSession(currentSession.get())) browser.setSessions(sessions.get());
    }
    void refreshSessions() {
        if (closed) return;
        browser.setCurrentSession(currentSession.get());
        var sources = sessions.get(); browser.setSessions(sources);
        if (previewed != null) finish.setEnabled(!previewed.closed);
        if (browser.previewed() == null) {
            if (!sources.isEmpty()) browser.preview(sources.stream().max(java.util.Comparator.comparingLong(ChatSessions.Session::recentAtMillis)).orElseThrow());
            else {
                previewed = null; previews.invalidate(); transcript.restore(List.of());
                archive.setEnabled(false); finish.setEnabled(false); delete.setEnabled(false); save.setEnabled(false);
                status.setText("Сессий пока нет.");
            }
        }
    }
    void showStatus(String text) { if (!closed) status.setText(text); }
    private void preview(ChatSessions.Session source) {
        previewed = source; save.setEnabled(true); finish.setEnabled(!source.closed); delete.setEnabled(true); archive.setEnabled(!source.localArchive.isEmpty());
        previews.invalidate();
        var images = Map.copyOf(source.imageMarkers);
        transcript.setUserImages(() -> images);
        transcript.restore(List.copyOf(source.messages));
        status.setText("Загружаю: " + source.title + "…");
        final Callable<Preview> snapshot;
        try { snapshot = loader.apply(source); }
        catch (RuntimeException e) { status.setText("Не удалось загрузить сессию: " + e.getMessage()); return; }
        previews.load(snapshot, result -> {
            transcript.setUserImages(result::images); transcript.restore(result.messages()); status.setText(result.note());
        }, error -> status.setText("Не удалось загрузить сессию: " + error.getMessage()));
    }
    private static JButton button(String title, Runnable action) {
        var button = new JButton(title); button.addActionListener(e -> action.run()); return button;
    }
    @Override protected JComponent createCenterPanel() { return content; }
    @Override protected Action[] createActions() { setCancelButtonText("Закрыть"); return new Action[]{getCancelAction()}; }
    @Override protected String getDimensionServiceKey() { return "org.agty.aiassistant.sessions.browser"; }
}
