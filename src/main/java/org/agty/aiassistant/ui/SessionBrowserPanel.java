package org.agty.aiassistant.ui;

import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import org.agty.aiassistant.chat.ChatSessions;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;

/** Marking, previewing and opening are independent actions. All state belongs to this window. */
final class SessionBrowserPanel extends JPanel {
    static final Color EVEN = new JBColor(0xf4f5f7, 0x303236);
    static final Color ODD = new JBColor(0xffffff, 0x383a3e);
    static final Color CLOSED_EVEN = new JBColor(0xe9e5ef, 0x40394a);
    static final Color CLOSED_ODD = new JBColor(0xf1edf5, 0x494152);
    static final Color MARKED = new JBColor(0xc9ead2, 0x28583b);
    static final Color CURRENT = new JBColor(0xe1f0e5, 0x2d4435);
    static final Color CURRENT_TEXT = new JBColor(0x288a48, 0x79c58e);
    static final Color OPEN = new JBColor(0x56745f, 0x465e4f);
    static final Color FINISH = new JBColor(0x86724e, 0x6d6048);
    static final Color SAVE = new JBColor(0x5c7389, 0x4c6074);
    static final Color DELETE = new JBColor(0x8c5d5d, 0x715151);
    private final JPanel rows = new Rows();
    private final Set<String> marked = new LinkedHashSet<>();
    private final JLabel count = PlainText.label("Выбрано: 0");
    private final Consumer<ChatSessions.Session> preview;
    private final Map<String, JPanel> cards = new LinkedHashMap<>();
    private List<ChatSessions.Session> sessions = List.of();
    private ChatSessions.Session previewed;
    private String currentId = "";
    private long currentAccessAt;
    private Runnable selectionChanged = () -> {};
    private final JButton open = new JButton("Открыть");

    SessionBrowserPanel(JComponent transcript, Consumer<ChatSessions.Session> preview,
                        Consumer<ChatSessions.Session> onOpen, List<? extends JComponent> actions) {
        this(transcript, preview, onOpen, actions, List.of());
    }
    SessionBrowserPanel(JComponent transcript, Consumer<ChatSessions.Session> preview,
                        Consumer<ChatSessions.Session> onOpen, List<? extends JComponent> actions, List<JButton> sessionActions) {
        super(new BorderLayout(8, 8));
        this.preview = preview;
        var toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        for (var action : actions) toolbar.add(action);
        add(toolbar, BorderLayout.NORTH);
        var left = new JPanel(new BorderLayout(0, 6));
        count.setName("session-selection-count");
        left.add(count, BorderLayout.NORTH);
        var scroll = new JBScrollPane(rows); scroll.setName("session-list-scroll");
        scroll.setBorder(null);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        left.add(scroll, BorderLayout.CENTER);
        var right = new JPanel(new BorderLayout(0, 8));
        var heading = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        open.setName("open-session"); open.setEnabled(false);
        styleAction(open, OPEN);
        for (var action : sessionActions) styleAction(action, "delete-session".equals(action.getName()) ? DELETE : "save-session".equals(action.getName()) ? SAVE : FINISH);
        open.addActionListener(e -> { if (previewed != null) onOpen.accept(previewed); });
        heading.setName("session-preview-actions");
        sessionActions.forEach(heading::add); heading.add(open); right.add(heading, BorderLayout.SOUTH);
        var history = new JPanel(new BorderLayout()) {
            @Override public Insets getInsets() {
                var insets = super.getInsets();
                if (count.isVisible()) insets.top += count.getPreferredSize().height + ((BorderLayout) left.getLayout()).getVgap();
                return insets;
            }
        };
        history.setOpaque(false); history.add(transcript, BorderLayout.CENTER);
        right.add(history, BorderLayout.CENTER);
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setName("session-columns"); split.setDividerSize(0);
        split.setResizeWeight(0.38); split.setDividerLocation(JBUI.scale(430));
        left.setMinimumSize(JBUI.size(280, 200)); right.setMinimumSize(JBUI.size(400, 200));
        split.setBorder(null); add(split, BorderLayout.CENTER);
    }

    static void styleAction(JButton button, Color background) {
        button.setUI(new javax.swing.plaf.basic.BasicButtonUI());
        button.setBackground(background); button.setForeground(Color.WHITE);
        button.setOpaque(true); button.setContentAreaFilled(true); button.setBorderPainted(false);
        button.setBorder(JBUI.Borders.empty(9, 24));
    }
    boolean setCurrentSession(ChatSessions.Session current) {
        String id = current == null ? "" : current.id;
        long accessed = current == null ? 0 : current.recentAtMillis();
        if (id.equals(currentId) && accessed == currentAccessAt) return false;
        currentId = id; currentAccessAt = accessed; setSessions(sessions);
        return true;
    }
    static String formatLastAccess(long millis, java.time.ZoneId zone) {
        if (millis <= 0) return "Дата обращения неизвестна";
        return java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", java.util.Locale.ROOT)
                .withZone(zone).format(java.time.Instant.ofEpochMilli(millis));
    }

    void setSessions(List<ChatSessions.Session> sources) {
        sessions = sources.stream().sorted(Comparator.comparingLong(ChatSessions.Session::recentAtMillis).reversed()).toList();
        marked.retainAll(sessions.stream().map(s -> s.id).toList());
        if (previewed != null && sessions.stream().noneMatch(s -> s.id.equals(previewed.id))) {
            previewed = null; open.setEnabled(false);
        }
        rows.removeAll(); cards.clear();
        for (int i = 0; i < sessions.size(); i++) {
            var source = sessions.get(i); var row = card(source, i);
            cards.put(source.id, row); rows.add(row);
        }
        if (sessions.isEmpty()) rows.add(PlainText.label("Сессий пока нет."));
        rows.add(Box.createVerticalGlue());
        count.setText("Выбрано: " + marked.size()); selectionChanged.run();
        rows.revalidate(); rows.repaint();
    }
    void preview(ChatSessions.Session source) {
        previewed = source; open.setEnabled(true);
        cards.forEach((id, card) -> card.setBorder(BorderFactory.createCompoundBorder(
                id.equals(source.id) ? BorderFactory.createLineBorder(JBColor.BLUE, JBUI.scale(2)) : JBUI.Borders.empty(2),
                JBUI.Borders.empty())));
        preview.accept(source);
    }
    void onSelectionChanged(Runnable listener) { selectionChanged = listener; listener.run(); }
    List<ChatSessions.Session> markedSessions() { return sessions.stream().filter(s -> marked.contains(s.id)).toList(); }
    Set<String> markedIds() { return Set.copyOf(marked); }
    ChatSessions.Session previewed() { return previewed; }

    private JPanel card(ChatSessions.Session source, int index) {
        var row = new JPanel(new BorderLayout());
        row.setName("session-card-" + source.id); row.setBackground(source.id.equals(currentId) ? CURRENT : source.closed || source.archived
                ? index % 2 == 0 ? CLOSED_EVEN : CLOSED_ODD : index % 2 == 0 ? EVEN : ODD);
        row.setBorder(previewed != null && previewed.id.equals(source.id)
                ? BorderFactory.createLineBorder(JBColor.BLUE, JBUI.scale(2)) : JBUI.Borders.empty(2));
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, JBUI.scale(72)));
        row.setPreferredSize(JBUI.size(420, 72));
        var checkbox = new SelectionMark(marked.contains(source.id), row.getBackground(), selected -> {
            if (selected) marked.add(source.id); else marked.remove(source.id);
            count.setText("Выбрано: " + marked.size()); selectionChanged.run();
        });
        checkbox.setName("session-check-" + source.id);
        checkbox.getAccessibleContext().setAccessibleName("Отметить сессию «" + source.title + "»");
        row.add(checkbox, BorderLayout.WEST);
        var name = PlainText.disableHtml(new JButton()); name.setText(source.title);
        name.setUI(new javax.swing.plaf.basic.BasicButtonUI()); name.setOpaque(false); name.setBorderPainted(false);
        name.setName("session-name-" + source.id); name.setContentAreaFilled(false);
        name.setHorizontalAlignment(SwingConstants.LEADING); name.setBorder(JBUI.Borders.empty(6, 8, 2, 8));
        name.setFont(UIManager.getFont("Label.font"));
        name.setMaximumSize(new Dimension(Integer.MAX_VALUE, name.getPreferredSize().height)); name.setAlignmentX(0);
        name.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        name.getAccessibleContext().setAccessibleName("Просмотреть сессию «" + source.title + "»");
        Runnable choose = () -> preview(source);
        name.addActionListener(e -> choose.run());
        name.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "preview-session");
        name.getActionMap().put("preview-session", new AbstractAction() { public void actionPerformed(ActionEvent e) { choose.run(); } });
        var body = new JPanel(); body.setName("session-body-" + source.id); body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS)); body.setOpaque(false);
        body.add(name);
        var metadata = PlainText.label(source.providerId + (source.archived ? " · Архив" : source.closed ? " · Завершена" : "")
                + " · " + (source.remoteId().isBlank() ? source.id : source.remoteId()));
        metadata.setName("session-meta-" + source.id);
        metadata.setBorder(JBUI.Borders.empty(0, 8, 0, 8)); metadata.setAlignmentX(0);
        metadata.setMaximumSize(new Dimension(Integer.MAX_VALUE, metadata.getPreferredSize().height));
        body.add(metadata);
        var footer = new JPanel(new BorderLayout(8, 0)); footer.setName("session-footer-" + source.id); footer.setOpaque(false);
        footer.setBorder(JBUI.Borders.empty(2, 8, 6, 8)); footer.setAlignmentX(0);
        var date = PlainText.label(formatLastAccess(source.recentAtMillis(), java.time.ZoneId.systemDefault()));
        date.setName("session-date-" + source.id);
        date.setForeground(JBColor.GRAY); footer.add(date, BorderLayout.CENTER);
        if (source.id.equals(currentId)) {
            var current = PlainText.label("текущая"); current.setName("session-current-" + source.id);
            current.setForeground(CURRENT_TEXT); footer.add(current, BorderLayout.EAST);
        }
        footer.setMaximumSize(new Dimension(Integer.MAX_VALUE, footer.getPreferredSize().height));
        body.add(footer); row.add(body, BorderLayout.CENTER);
        bindRowPreview(row, new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                if (SwingUtilities.isLeftMouseButton(event)) { name.requestFocusInWindow(); choose.run(); }
            }
        });
        return row;
    }
    private static void bindRowPreview(Component component, MouseAdapter listener) {
        // Swing mouse events do not bubble: labels and padding panels each need the handler.
        // The title button already previews through its action, and the mark has its own toggle.
        if (component instanceof SelectionMark || component instanceof AbstractButton) return;
        component.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        component.addMouseListener(listener);
        if (component instanceof Container container)
            for (var child : container.getComponents()) bindRowPreview(child, listener);
    }

    /** A clickable icon area, with no checkbox or button UI delegate. */
    static final class SelectionMark extends JLabel {
        private boolean marked;
        private final Color background;
        private final Consumer<Boolean> change;
        SelectionMark(boolean marked, Color background, Consumer<Boolean> change) {
            this.background = background; this.change = change;
            setHorizontalAlignment(SwingConstants.CENTER); setOpaque(true); setFocusable(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setPreferredSize(JBUI.size(40, 68)); setMarked(marked);
            addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent event) {
                    if (SwingUtilities.isLeftMouseButton(event)) { requestFocusInWindow(); toggle(); }
                }
            });
            getInputMap().put(KeyStroke.getKeyStroke("SPACE"), "toggle-mark");
            getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "toggle-mark");
            getActionMap().put("toggle-mark", new AbstractAction() { public void actionPerformed(ActionEvent event) { toggle(); } });
        }
        boolean isMarked() { return marked; }
        void toggle() { setMarked(!marked); change.accept(marked); }
        private void setMarked(boolean selected) {
            marked = selected; setIcon(new CheckIcon(selected)); setBackground(selected ? MARKED : background);
            getAccessibleContext().setAccessibleDescription(selected ? "Отмечена" : "Не отмечена");
        }
    }
    private record CheckIcon(boolean selected) implements Icon {
        public int getIconWidth() { return JBUI.scale(20); }
        public int getIconHeight() { return JBUI.scale(20); }
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.translate(x, y); g.scale(getIconWidth() / 20.0, getIconHeight() / 20.0);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(selected ? CURRENT_TEXT : new JBColor(0x8a8d91, 0x969ba1));
                g.setStroke(new BasicStroke(selected ? 2.6f : 1.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(3, 10, 8, 15); g.drawLine(8, 15, 17, 5);
            } finally { g.dispose(); }
        }
    }
    private static final class Rows extends JPanel implements Scrollable {
        Rows() { setLayout(new BoxLayout(this, BoxLayout.Y_AXIS)); }
        public Dimension getPreferredScrollableViewportSize() { return JBUI.size(430, 560); }
        public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return JBUI.scale(32); }
        public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) { return Math.max(32, visible.height - 32); }
        public boolean getScrollableTracksViewportWidth() { return true; }
        public boolean getScrollableTracksViewportHeight() { return false; }
    }
}
