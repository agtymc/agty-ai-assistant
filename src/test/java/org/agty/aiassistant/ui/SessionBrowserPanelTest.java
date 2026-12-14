package org.agty.aiassistant.ui;

import org.agty.aiassistant.chat.ChatSessions;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class SessionBrowserPanelTest {
    @Test void checkingWholeColumnDoesNotPreviewOrOpenAndNameDoesNotCheck() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var a = session("First"); var b = session("Second");
            var preview = new AtomicReference<ChatSessions.Session>();
            var opened = new AtomicReference<ChatSessions.Session>();
            var panel = new SessionBrowserPanel(new JPanel(), preview::set, opened::set, List.of());
            panel.setSessions(List.of(a, b));
            var checkbox = (SessionBrowserPanel.SelectionMark) find(panel, "session-check-" + a.id);
            checkbox.setSize(40, 68);
            // Far from the glyph, at the bottom right corner of the full-height selection area.
            checkbox.dispatchEvent(new MouseEvent(checkbox, MouseEvent.MOUSE_CLICKED, 1, 0, 38, 66, 1, false, MouseEvent.BUTTON1));
            assertTrue(checkbox.isMarked());
            assertEquals(SessionBrowserPanel.MARKED, checkbox.getBackground());
            assertEquals(java.util.Set.of(a.id), panel.markedIds());
            assertNull(preview.get()); assertNull(opened.get());
            var name = (JButton) find(panel, "session-name-" + b.id);
            name.doClick();
            assertSame(b, preview.get()); assertSame(b, panel.previewed());
            assertFalse(((SessionBrowserPanel.SelectionMark) find(panel, "session-check-" + b.id)).isMarked());
            assertNull(opened.get());
            ((JButton) find(panel, "open-session")).doClick(); assertSame(b, opened.get());
            checkbox.toggle(); assertTrue(panel.markedIds().isEmpty());
            assertEquals(find(panel, "session-card-" + a.id).getBackground(), checkbox.getBackground());
        });
    }
    @Test void clickingEveryCardSurfacePreviewsOnceButMarkingStaysIndependent() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var current = session("Current"); var other = session("Other");
            var shown = new AtomicReference<ChatSessions.Session>(); var count = new java.util.concurrent.atomic.AtomicInteger();
            var panel = new SessionBrowserPanel(new JPanel(), source -> { shown.set(source); count.incrementAndGet(); },
                    source -> fail("Preview must not open the chat"), List.of());
            panel.setCurrentSession(current); panel.setSessions(List.of(current, other));
            for (String part : List.of("session-card-", "session-body-", "session-meta-", "session-footer-", "session-date-", "session-current-")) {
                shown.set(null); count.set(0);
                var target = find(panel, part + current.id); assertNotNull(target, part);
                target.dispatchEvent(new MouseEvent(target, MouseEvent.MOUSE_CLICKED, 1, 0, 3, 3, 1, false, MouseEvent.BUTTON1));
                assertSame(current, shown.get(), part); assertEquals(1, count.get(), part);
                assertTrue(panel.markedIds().isEmpty());
            }
            count.set(0);
            ((JButton) find(panel, "session-name-" + current.id)).doClick(); assertEquals(1, count.get());
            panel.preview(other); count.set(0);
            var mark = (SessionBrowserPanel.SelectionMark) find(panel, "session-check-" + current.id);
            mark.dispatchEvent(new MouseEvent(mark, MouseEvent.MOUSE_CLICKED, 1, 0, 3, 3, 1, false, MouseEvent.BUTTON1));
            assertTrue(mark.isMarked()); assertEquals(0, count.get()); assertSame(other, panel.previewed());
            var metadata = find(panel, "session-meta-" + current.id);
            metadata.dispatchEvent(new MouseEvent(metadata, MouseEvent.MOUSE_CLICKED, 1, 0, 3, 3, 1, true, MouseEvent.BUTTON3));
            assertEquals(0, count.get()); assertSame(other, panel.previewed());
        });
    }

    @Test void rowsAlternateAndRefreshPreservesMarksAndPreviewWithoutOpening() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var a = session("<html><img src='https://invalid.invalid/pixel'>"); var b = session("Second");
            var opened = new AtomicReference<ChatSessions.Session>();
            var panel = new SessionBrowserPanel(new JPanel(), source -> {}, opened::set, List.of(new JButton("Обновить")));
            panel.setSessions(List.of(a, b));
            assertNotEquals(find(panel, "session-card-" + a.id).getBackground(), find(panel, "session-card-" + b.id).getBackground());
            assertEquals(a.title, ((JButton) find(panel, "session-name-" + a.id)).getText());
            ((SessionBrowserPanel.SelectionMark) find(panel, "session-check-" + a.id)).toggle(); panel.preview(b);
            a.title = "Renamed"; panel.setSessions(List.of(a, b));
            assertTrue(((SessionBrowserPanel.SelectionMark) find(panel, "session-check-" + a.id)).isMarked());
            assertEquals("Renamed", ((JButton) find(panel, "session-name-" + a.id)).getText());
            assertSame(b, panel.previewed()); assertNull(opened.get());
            panel.setSessions(List.of(b)); assertTrue(panel.markedIds().isEmpty());
        });
    }
    @Test void keyboardCanPreviewAndOpenWithoutMarking() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var a = session("Keyboard session"); var shown = new AtomicReference<ChatSessions.Session>();
            var opened = new AtomicReference<ChatSessions.Session>();
            var panel = new SessionBrowserPanel(new JPanel(), shown::set, opened::set, List.of());
            assertFalse(((JButton) find(panel, "open-session")).isEnabled());
            panel.setSessions(List.of(a));
            var name = (JButton) find(panel, "session-name-" + a.id);
            name.getActionMap().get("preview-session").actionPerformed(new ActionEvent(name, 0, ""));
            assertSame(a, shown.get()); assertNull(opened.get()); assertTrue(panel.markedIds().isEmpty());
            ((JButton) find(panel, "open-session")).doClick(); assertSame(a, opened.get());
        });
    }
    @Test void compactCardsSortByLastAccessAndHighlightClosedSessions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var old = session("Old"); old.lastAccessedAtMillis = 10;
            var recent = session("Recent"); recent.updatedAtMillis = 30;
            var closed = session("Closed"); closed.closed = true; closed.lastAccessedAtMillis = 20;
            var finish = new JButton("Завершить"); finish.setName("finish-session");
            var delete = new JButton("Удалить"); delete.setName("delete-session");
            var panel = new SessionBrowserPanel(new JPanel(), source -> {}, source -> {}, List.of(), List.of(delete, finish));
            panel.setSessions(List.of(old, recent, closed));
            var recentCard = (JPanel) find(panel, "session-card-" + recent.id);
            var rows = recentCard.getParent(); assertSame(recentCard, rows.getComponent(0));
            assertSame(find(panel, "session-card-" + closed.id), rows.getComponent(1));
            assertTrue(recentCard.getPreferredSize().height < 80);
            assertEquals(SessionBrowserPanel.CLOSED_ODD, find(panel, "session-card-" + closed.id).getBackground());
            assertFalse(find(panel, "session-check-" + old.id) instanceof JCheckBox);
            assertNotNull(((SessionBrowserPanel.SelectionMark) find(panel, "session-check-" + old.id)).getIcon());
            assertEquals(0, ((JSplitPane) find(panel, "session-columns")).getDividerSize());
            var heading = (JPanel) find(panel, "session-preview-actions");
            assertEquals(FlowLayout.RIGHT, ((FlowLayout) heading.getLayout()).getAlignment());
            assertEquals(BorderLayout.SOUTH, ((BorderLayout) heading.getParent().getLayout()).getConstraints(heading));
            assertEquals(3, heading.getComponentCount());
            assertSame(delete, heading.getComponent(0)); assertSame(finish, heading.getComponent(1));
            var open = (JButton) find(panel, "open-session"); assertSame(open, heading.getComponent(2));
            assertEquals(open.getBorder().getBorderInsets(open), finish.getBorder().getBorderInsets(finish));
            assertEquals(open.getBorder().getBorderInsets(open), delete.getBorder().getBorderInsets(delete));
            assertNotEquals(open.getBackground(), finish.getBackground()); assertNotEquals(finish.getBackground(), delete.getBackground());
            old.lastAccessedAtMillis = 40; panel.setSessions(List.of(old, recent, closed));
            assertSame(find(panel, "session-card-" + old.id), rows.getComponent(0));
        });
    }
    @Test void currentChatIsIndependentOfPreviewAndUsesBackgroundAndFooterLabel() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var current = session("Текущая сессия"); var other = session("Просматриваемая сессия");
            var panel = new SessionBrowserPanel(new JPanel(), source -> {}, source -> {}, List.of());
            panel.setCurrentSession(current); panel.setSessions(List.of(current, other)); panel.preview(other);
            var currentCard = (JPanel) find(panel, "session-card-" + current.id);
            assertEquals(SessionBrowserPanel.CURRENT, currentCard.getBackground());
            assertEquals("текущая", ((JLabel) find(panel, "session-current-" + current.id)).getText());
            assertNull(find(panel, "session-current-" + other.id));
            assertFalse(hasLineBorder(currentCard.getBorder()));
            assertTrue(hasLineBorder(((JPanel) find(panel, "session-card-" + other.id)).getBorder()));
            assertFalse(find(panel, "session-check-" + current.id) instanceof AbstractButton);
            var mark = (SessionBrowserPanel.SelectionMark) find(panel, "session-check-" + current.id);
            mark.getActionMap().get("toggle-mark").actionPerformed(new ActionEvent(mark, 0, ""));
            assertTrue(mark.isMarked()); assertSame(other, panel.previewed());
            panel.setCurrentSession(other);
            assertNull(find(panel, "session-current-" + current.id));
            assertEquals(SessionBrowserPanel.CURRENT, find(panel, "session-card-" + other.id).getBackground());
            assertNotNull(find(panel, "session-current-" + other.id));
        });
    }
    @Test void lastAccessDateIsVisibleAndUsesTheRequestedTimeZone() throws Exception {
        assertEquals("14.11.2023 22:13", SessionBrowserPanel.formatLastAccess(1700000000000L, java.time.ZoneId.of("UTC")));
        assertEquals("15.11.2023 01:13", SessionBrowserPanel.formatLastAccess(1700000000000L, java.time.ZoneId.of("Europe/Moscow")));
        assertEquals("Дата обращения неизвестна", SessionBrowserPanel.formatLastAccess(0, java.time.ZoneId.of("UTC")));
        SwingUtilities.invokeAndWait(() -> {
            var source = session("Date"); source.lastAccessedAtMillis = 1700000000000L;
            var panel = new SessionBrowserPanel(new JPanel(), s -> {}, s -> {}, List.of()); panel.setSessions(List.of(source));
            assertEquals(SessionBrowserPanel.formatLastAccess(source.recentAtMillis(), java.time.ZoneId.systemDefault()),
                    ((JLabel) find(panel, "session-date-" + source.id)).getText());
        });
    }
    @Test void historyTopAlignsWithSessionScrollAndTracksTheCounterFontHeight() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var history = new JPanel();
            var panel = new SessionBrowserPanel(history, s -> {}, s -> {}, List.of(new JButton("Новая сессия")));
            panel.setSessions(List.of(session("Session"))); panel.setSize(1280, 480); layoutTree(panel);
            var scroll = find(panel, "session-list-scroll");
            int initial = SwingUtilities.convertPoint(history, 0, 0, panel).y;
            assertEquals(SwingUtilities.convertPoint(scroll, 0, 0, panel).y, initial);
            var counter = (JLabel) find(panel, "session-selection-count");
            counter.setFont(counter.getFont().deriveFont(counter.getFont().getSize2D() + 10));
            layoutTree(panel);
            int resized = SwingUtilities.convertPoint(history, 0, 0, panel).y;
            assertTrue(resized > initial);
            assertEquals(SwingUtilities.convertPoint(scroll, 0, 0, panel).y, resized);
        });
    }

    @Test void markedActionsTrackChecksWithoutUsingThePreviewSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var a = session("Marked"); var b = session("Previewed");
            var delete = new JButton("Удалить"); var finish = new JButton("Завершить");
            var panel = new SessionBrowserPanel(new JPanel(), source -> {}, source -> {}, List.of(delete, finish));
            panel.onSelectionChanged(() -> {
                delete.setEnabled(!panel.markedSessions().isEmpty());
                finish.setEnabled(panel.markedSessions().stream().anyMatch(source -> !source.closed));
            });
            panel.setSessions(List.of(a, b)); panel.preview(b);
            assertFalse(delete.isEnabled()); assertFalse(finish.isEnabled());
            ((SessionBrowserPanel.SelectionMark) find(panel, "session-check-" + a.id)).toggle();
            assertEquals(List.of(a), panel.markedSessions()); assertTrue(delete.isEnabled()); assertTrue(finish.isEnabled());
            a.closed = true; panel.setSessions(List.of(a, b));
            assertTrue(delete.isEnabled()); assertFalse(finish.isEnabled());
            panel.setSessions(List.of(b)); assertTrue(panel.markedSessions().isEmpty()); assertFalse(delete.isEnabled());
        });
    }

    @Test void finishingMarkedChatsLeavesTheCurrentChatUntilLastAndSkipsClosedChats() {
        var current = session("Current"); var other = session("Other"); var closed = session("Closed"); closed.closed = true;
        var untouched = session("Untouched"); var finished = new java.util.ArrayList<ChatSessions.Session>();
        SessionBrowserDialog.finishMarkedSessions(List.of(current, closed, other), current, target -> { target.closed = true; finished.add(target); });
        assertEquals(List.of(other, current), finished); assertFalse(untouched.closed);
    }

    @Test void renderBrowserPreviewForVisualInspection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var current = session("Работа над интерфейсом плагина"); current.lastAccessedAtMillis = 1700000100000L;
            var recent = session("Проверка сессий и истории"); recent.lastAccessedAtMillis = 1700000200000L;
            var closed = session("Исправление загрузки контекста"); closed.closed = true; closed.lastAccessedAtMillis = 1700000000000L;
            var finish = new JButton("Завершить"); finish.setName("finish-session");
            var delete = new JButton("Удалить"); delete.setName("delete-session");
            var save = new JButton("Сохранить как файл…"); save.setName("save-session");
            var preview = new JPanel(new BorderLayout()); preview.add(PlainText.label("История выбранной сессии"), BorderLayout.NORTH);
            var panel = new SessionBrowserPanel(preview, s -> {}, s -> {}, List.of(new JButton("Новая сессия"), new JButton(com.intellij.icons.AllIcons.Actions.Refresh), new JButton("Ещё…"),
                    new JSeparator(SwingConstants.VERTICAL), PlainText.label("Отмеченные:"), new JButton("Удалить"), new JButton("Завершить")), List.of(save, delete, finish));
            panel.setCurrentSession(current); panel.setSessions(List.of(recent, current, closed)); panel.preview(recent);
            ((SessionBrowserPanel.SelectionMark) find(panel, "session-check-" + recent.id)).toggle();
            panel.setSize(1280, 480); layoutTree(panel);
            var image = new java.awt.image.BufferedImage(1280, 480, java.awt.image.BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics(); panel.paint(graphics); graphics.dispose();
            try {
                var path = java.nio.file.Path.of("build/reports/session-browser-0.15.32.png");
                java.nio.file.Files.createDirectories(path.getParent()); javax.imageio.ImageIO.write(image, "png", path.toFile());
            } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        });
    }
    private static void layoutTree(Container root) {
        root.doLayout(); for (var child : root.getComponents()) if (child instanceof Container container) layoutTree(container);
    }
    private static boolean hasLineBorder(javax.swing.border.Border border) {
        if (border instanceof javax.swing.border.LineBorder) return true;
        if (border instanceof javax.swing.border.CompoundBorder compound)
            return hasLineBorder(compound.getOutsideBorder()) || hasLineBorder(compound.getInsideBorder());
        return false;
    }
    private static ChatSessions.Session session(String title) { var s = new ChatSessions.Session(); s.title = title; return s; }
    private static Component find(Component root, String name) {
        if (name.equals(root.getName())) return root;
        if (root instanceof Container container) for (var child : container.getComponents()) {
            var match = find(child, name); if (match != null) return match;
        }
        return null;
    }
}
