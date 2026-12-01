package org.agty.aiassistant.ui;

import com.intellij.ui.JBColor;
import com.intellij.ui.scale.JBUIScale;
import com.intellij.util.ui.JBUI;
import javax.swing.*;
import java.awt.*;

/** Compact composer rows; model names never determine the width of the tool window. */
final class ComposerLayout {
    private ComposerLayout() { }

    private static final Color SELECTED_BACKGROUND = JBColor.namedColor("List.selectionBackground", new JBColor(0xdbeafe, 0x294a70));

    static final class ToolbarToggle extends JToggleButton {
        @Override public boolean isOpaque() {
            return super.isOpaque() && (isEnabled() || !isSelected());
        }

        @Override protected void paintComponent(Graphics graphics) {
            // Darcula skips the background of disabled buttons. Keep the selected fill
            // underneath its disabled icon and border while the model stays disabled.
            if (isSelected() && !isEnabled()) {
                Graphics2D g = (Graphics2D) graphics.create();
                try {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    int inset = JBUI.scale(2), arc = JBUI.scale(UIManager.getInt("Button.arc"));
                    g.setColor(SELECTED_BACKGROUND);
                    g.fillRoundRect(inset, inset, getWidth() - 2 * inset, getHeight() - 2 * inset, arc, arc);
                } finally { g.dispose(); }
            }
            super.paintComponent(graphics);
        }
    }

    static JPanel toolbar(AbstractButton... buttons) {
        var row = new ComposerRow(new ToolbarLayout());
        row.setName("composer-toolbar");
        for (var button : buttons) {
            button.addItemListener(event -> highlightSelection(button));
            row.add(button);
        }
        refresh(row);
        return row;
    }

    static JPanel footer(JComponent provider, JComponent model, JComponent effort, JComponent submit) {
        var row = new ComposerRow(new FooterLayout(provider, model, effort, submit));
        row.setName("composer-footer");
        submit.putClientProperty("agty.composer.submit", true);
        for (var component : new JComponent[]{provider, model, effort, submit}) {
            component.setMinimumSize(new Dimension(0, 0));
            // Use the platform's compact combo geometry, keeping its popup,
            // keyboard handling and theme painter. Full-size preferred widths
            // otherwise reserve excess padding at the model's expense.
            if (component instanceof JComboBox<?>) component.putClientProperty("JComponent.compactHeight", true);
            row.add(component);
        }
        refresh(row);
        return row;
    }

    /** Reapply the IDE user scale after a live scale or appearance change. */
    static void refresh(Container root) {
        if (root instanceof ComposerRow) {
            for (var child : root.getComponents()) {
                Font font = child.getFont();
                if (font != null) child.setFont(font.deriveFont(Font.PLAIN, JBUIScale.scale(12f)));
                if (child instanceof AbstractButton button) {
                    button.setMargin(JBUI.insets(2, 3));
                    if (button instanceof JToggleButton) highlightSelection(button);
                    if (Boolean.TRUE.equals(button.getClientProperty("agty.composer.submit"))) {
                        button.setFont(button.getFont().deriveFont(Font.BOLD, JBUIScale.scale(18f)));
                        var background = JBColor.namedColor("Button.default.startBackground", new JBColor(0x3574f0, 0x3574f0));
                        var foreground = JBColor.namedColor("Button.default.foreground", Color.WHITE);
                        button.putClientProperty("JButton.backgroundColor", background);
                        button.putClientProperty("JButton.textColor", foreground);
                        button.setBackground(background);
                        button.setForeground(foreground);
                    }
                }
            }
            root.invalidate();
        }
        for (var child : root.getComponents()) if (child instanceof Container nested) refresh(nested);
    }

    private static void highlightSelection(AbstractButton button) {
        // DarculaToggleButtonUI shares the ordinary button painter and does not
        // supply a distinct selected fill. Keep its painter, using native overrides.
        button.putClientProperty("JButton.backgroundColor", button.isSelected() ? SELECTED_BACKGROUND : null);
        button.putClientProperty("JButton.textColor", button.isSelected()
                ? JBColor.namedColor("List.selectionForeground", new JBColor(0x0f3d6e, 0xe5efff)) : null);
        button.repaint();
    }

    private static final class ComposerRow extends JPanel {
        ComposerRow(LayoutManager layout) { super(layout); setOpaque(false); }
        @Override public void setBounds(int x, int y, int width, int height) {
            boolean changed = width != getWidth();
            super.setBounds(x, y, width, height);
            // A BorderLayout parent must request the new wrapped height after a resize.
            if (changed) revalidate();
        }
    }

    private abstract static class RowLayout implements LayoutManager {
        @Override public void addLayoutComponent(String name, Component component) { }
        @Override public void removeLayoutComponent(Component component) { }
        @Override public Dimension minimumLayoutSize(Container parent) {
            return new Dimension(0, preferredLayoutSize(parent).height);
        }
    }

    private static final class ToolbarLayout extends RowLayout {
        @Override public Dimension preferredLayoutSize(Container parent) {
            int width = availableWidth(parent);
            return arrange(parent, width, false);
        }

        @Override public void layoutContainer(Container parent) { arrange(parent, parent.getWidth(), true); }

        private static int availableWidth(Container parent) {
            int width = parent.getWidth();
            int nestedInsets = 0;
            // Ancestors already resized to a narrower width must win over stale child bounds.
            for (Container ancestor = parent.getParent(); ancestor != null; ancestor = ancestor.getParent()) {
                var insets = ancestor.getInsets();
                nestedInsets += insets.left + insets.right;
                if (ancestor.getWidth() > 0) {
                    int available = Math.max(1, ancestor.getWidth() - nestedInsets);
                    width = width > 0 ? Math.min(width, available) : available;
                }
            }
            return width > 0 ? width : JBUI.scale(290);
        }

        private static Dimension arrange(Container parent, int width, boolean apply) {
            var insets = parent.getInsets();
            int available = Math.max(0, width - insets.left - insets.right);
            int gap = JBUI.scale(4), x = 0, y = 0, rowHeight = 0, usedWidth = 0;
            boolean occupied = false;
            for (var component : parent.getComponents()) {
                if (!component.isVisible()) continue;
                Dimension preferred = compactSize(component);
                int componentWidth = Math.min(available, preferred.width);
                if (occupied && x + gap + componentWidth > available) {
                    usedWidth = Math.max(usedWidth, x);
                    y += rowHeight + gap;
                    x = 0; rowHeight = 0; occupied = false;
                }
                if (occupied) x += gap;
                if (apply) component.setBounds(insets.left + x, insets.top + y, componentWidth, preferred.height);
                x += componentWidth;
                rowHeight = Math.max(rowHeight, preferred.height);
                occupied = true;
            }

            if (apply) {
                // Находим правую границу каждой строки кнопок.
                var rowEnds = new java.util.HashMap<Integer, Integer>();
                for (var component : parent.getComponents()) {
                    if (!component.isVisible()) continue;
                    rowEnds.merge(component.getY(),
                            component.getX() + component.getWidth(), Math::max);
                }

                // Сдвигаем каждую строку к правому краю панели.
                int rightEdge = width - insets.right;
                for (var component : parent.getComponents()) {
                    if (!component.isVisible()) continue;
                    int offset = rightEdge - rowEnds.get(component.getY());
                    component.setLocation(component.getX() + offset, component.getY());
                }
            }

            return new Dimension(insets.left + Math.max(usedWidth, x) + insets.right,
                    insets.top + y + rowHeight + insets.bottom);
        }

        private static Dimension compactSize(Component component) {
            if (!(component instanceof AbstractButton button)) return component.getPreferredSize();
            if (Boolean.TRUE.equals(button.getClientProperty("agty.composer.square")))
                return JBUI.size(30, 30);
            if (button.getIcon() != null && (button.getText() == null || button.getText().isEmpty()))
                return new Dimension(Math.max(JBUI.scale(30), button.getIcon().getIconWidth() + JBUI.scale(14)),
                        Math.max(JBUI.scale(30), button.getIcon().getIconHeight() + JBUI.scale(14)));
            var metrics = button.getFontMetrics(button.getFont());
            String text = button.getText();
            int width = text == null ? 0 : metrics.stringWidth(text);
            int height = metrics.getHeight();
            if (button.getIcon() != null) {
                width += button.getIcon().getIconWidth();
                if (text != null && !text.isEmpty()) width += button.getIconTextGap();
                height = Math.max(height, button.getIcon().getIconHeight());
            }
            var border = button.getInsets();
            var margin = button.getMargin();
            // Darcula subtracts both the border insets and the button margin from
            // its text rectangle; counting just one makes even "+" turn into "…".
            int horizontal = border.left + border.right + margin.left + margin.right;
            int vertical = border.top + border.bottom + margin.top + margin.bottom;
            return new Dimension(Math.max(JBUI.scale(24), width + Math.max(JBUI.scale(12), horizontal)),
                    Math.max(JBUI.scale(24), height + Math.max(JBUI.scale(6), vertical)));
        }
    }

    private static final class FooterLayout extends RowLayout {
        private final JComponent provider, model, effort, submit;
        FooterLayout(JComponent provider, JComponent model, JComponent effort, JComponent submit) {
            this.provider = provider; this.model = model; this.effort = effort; this.submit = submit;
        }

        @Override public Dimension preferredLayoutSize(Container parent) {
            var insets = parent.getInsets();
            boolean stacked = ToolbarLayout.availableWidth(parent) < JBUI.scale(420);
            return new Dimension(JBUI.scale(290) + insets.left + insets.right,
                    (stacked ? 2 * height() + JBUI.scale(4) : height()) + insets.top + insets.bottom);
        }

        private int height() {
            int height = JBUI.scale(34);
            for (var component : new JComponent[]{provider, model, effort, submit})
                height = Math.max(height, component.getPreferredSize().height);
            return height;
        }

        @Override public void layoutContainer(Container parent) {
            var insets = parent.getInsets();
            int width = Math.max(0, parent.getWidth() - insets.left - insets.right);
            int height = Math.max(0, parent.getHeight() - insets.top - insets.bottom);
            int gap = Math.min(JBUI.scale(4), width / 3);
            if (width < JBUI.scale(420)) {
                int rowHeight = Math.max(0, (height - gap) / 2);
                int providerWidth = Math.min(JBUI.scale(110), Math.max(0, width - gap));
                int submitWidth = Math.min(JBUI.scale(64), Math.max(0, width - gap));
                provider.setBounds(insets.left, insets.top, providerWidth, rowHeight);
                model.setBounds(insets.left + providerWidth + gap, insets.top, Math.max(0, width - providerWidth - gap), rowHeight);
                effort.setBounds(insets.left, insets.top + rowHeight + gap, Math.max(0, width - submitWidth - gap), rowHeight);
                submit.setBounds(insets.left + width - submitWidth, insets.top + rowHeight + gap, submitWidth, rowHeight);
                return;
            }
            int submitWidth = JBUI.scale(64);
            int providerWidth = JBUI.scale(110);
            int effortWidth = JBUI.scale(112);
            int modelWidth = width - providerWidth - effortWidth - submitWidth - 3 * gap;
            int x = insets.left;
            provider.setBounds(x, insets.top, providerWidth, height); x += providerWidth + gap;
            model.setBounds(x, insets.top, modelWidth, height); x += modelWidth + gap;
            effort.setBounds(x, insets.top, effortWidth, height); x += effortWidth + gap;
            submit.setBounds(x, insets.top, submitWidth, height);
        }
    }
}
