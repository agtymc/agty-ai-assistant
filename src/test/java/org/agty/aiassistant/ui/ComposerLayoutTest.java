package org.agty.aiassistant.ui;

import com.intellij.testFramework.TestApplicationManager;
import com.intellij.ui.scale.JBUIScale;
import com.intellij.util.ui.JBUI;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import static org.junit.jupiter.api.Assertions.*;

class ComposerLayoutTest {
    @Test void footerKeepsWideControlsInsideResponsiveRowsEvenWithLongModelNames() throws Exception {
        TestApplicationManager.getInstance();
        SwingUtilities.invokeAndWait(() -> {
            float previousScale = JBUIScale.scale(1f);
            try {
                for (float scale : new float[]{1f, 1.5f, 2f}) {
                    JBUIScale.setUserScaleFactor(scale);
                    var provider = new JComboBox<>(new String[]{"Codex"});
                    var model = new JComboBox<>(new String[]{"A very long model display name that must not widen the composer"});
                    var effort = new JComboBox<>(new String[]{"medium"});
                    var submit = new JButton("↑");
                    var footer = ComposerLayout.footer(provider, model, effort, submit);
                    for (int logicalWidth : new int[]{290, 320, 360, 480}) {
                        int width = JBUI.scale(logicalWidth);
                        footer.setSize(width, footer.getPreferredSize().height);
                        footer.setSize(width, footer.getPreferredSize().height);
                        footer.doLayout();
                        int right = 0, row = -1;
                        for (var component : footer.getComponents()) {
                            if (component.getY() != row) { row = component.getY(); right = 0; }
                            assertTrue(component.getX() >= right, "Footer controls overlap at " + logicalWidth + "/" + scale);
                            assertTrue(component.getY() >= 0 && component.getY() + component.getHeight() <= footer.getHeight());
                            assertTrue(component.getWidth() > 0);
                            right = component.getX() + component.getWidth();
                            assertTrue(right <= width);
                        }
                        assertEquals(width, submit.getX() + submit.getWidth());
                        assertEquals(JBUI.scale(64), submit.getWidth());
                        assertTrue(model.getWidth() >= JBUI.scale(140));
                        assertTrue(effort.getWidth() >= JBUI.scale(112));
                        assertEquals(logicalWidth < 420, effort.getY() > model.getY());
                    }
                    footer.setSize(JBUI.scale(50), footer.getPreferredSize().height);
                    footer.doLayout();
                    for (var component : footer.getComponents()) {
                        assertTrue(component.getWidth() >= 0);
                        assertTrue(component.getX() + component.getWidth() <= footer.getWidth());
                    }
                }
            } finally { JBUIScale.setUserScaleFactor(previousScale); }
        });
    }

    @Test void toolbarWrapsAllButtonsAndUpdatesItsPreferredHeightOnResize() throws Exception {
        TestApplicationManager.getInstance();
        SwingUtilities.invokeAndWait(() -> {
            float previousScale = JBUIScale.scale(1f);
            try {
                for (float scale : new float[]{1f, 1.5f, 2f}) {
                    JBUIScale.setUserScaleFactor(scale);
                    var edit = new JToggleButton("Редактирование", true);
                    var toolbar = ComposerLayout.toolbar(edit, new JToggleButton("Без ограничений"),
                            new JToggleButton("Просмотр"), new JToggleButton("Контекст"), new JToggleButton("+"), new JToggleButton("/"));
                    var parent = new JPanel(new BorderLayout());
                    parent.setBorder(JBUI.Borders.empty(8));
                    parent.add(toolbar, BorderLayout.NORTH);
                    parent.setSize(JBUI.scale(320), JBUI.scale(200));
                    parent.doLayout(); toolbar.doLayout();
                    assertContained(toolbar);
                    assertTrue(edit.isSelected(), "Layout must preserve selected state");
                    int narrowHeight = toolbar.getPreferredSize().height;
                    assertTrue(toolbar.getComponent(5).getY() > toolbar.getComponent(0).getY(), "The narrow toolbar should wrap");

                    parent.setSize(JBUI.scale(480), JBUI.scale(200));
                    parent.doLayout(); toolbar.doLayout(); parent.doLayout();
                    assertContained(toolbar);
                    assertTrue(toolbar.getPreferredSize().height <= narrowHeight);

                    parent.setSize(JBUI.scale(320), JBUI.scale(200));
                    parent.doLayout(); toolbar.doLayout();
                    assertContained(toolbar);
                    assertEquals(narrowHeight, toolbar.getPreferredSize().height);

                    JBUIScale.setUserScaleFactor(scale == 1f ? 1.5f : 1f);
                    ComposerLayout.refresh(parent);
                    assertEquals(JBUIScale.scale(12f), edit.getFont().getSize2D());
                }
            } finally { JBUIScale.setUserScaleFactor(previousScale); }
        });
    }

    @Test void darculaPaintsCompleteToolbarLabelsInsteadOfEllipses() throws Exception {
        TestApplicationManager.getInstance();
        SwingUtilities.invokeAndWait(() -> {
            float previousScale = JBUIScale.scale(1f);
            var previousLaf = UIManager.getLookAndFeel();
            try {
                UIManager.setLookAndFeel(new com.intellij.ide.ui.laf.darcula.DarculaLaf());
                var layout = com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI.class.getDeclaredMethod("layout",
                        AbstractButton.class, String.class, Icon.class, FontMetrics.class, int.class, int.class);
                layout.setAccessible(true);
                for (float scale : new float[]{1f, 1.5f, 2f}) {
                    JBUIScale.setUserScaleFactor(scale);
                    var toolbar = ComposerLayout.toolbar(new JToggleButton("Редактирование", true),
                            new JToggleButton("Без ограничений"), new JToggleButton("Просмотр"),
                            new JToggleButton("Контекст", true), new JToggleButton("+"), new JToggleButton("/"));
                    toolbar.setSize(JBUI.scale(290), toolbar.getPreferredSize().height);
                    toolbar.doLayout();
                    for (var component : toolbar.getComponents()) {
                        var button = (AbstractButton) component;
                        assertInstanceOf(com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI.class, button.getUI());
                        var paintedText = layout.invoke(button.getUI(), button, button.getText(), button.getIcon(),
                                button.getFontMetrics(button.getFont()), button.getWidth(), button.getHeight());
                        assertEquals(button.getText(), paintedText, "Clipped native button at scale " + scale);
                    }
                }
            } catch (ReflectiveOperationException | UnsupportedLookAndFeelException e) { throw new AssertionError(e); }
            finally {
                JBUIScale.setUserScaleFactor(previousScale);
                try { UIManager.setLookAndFeel(previousLaf); }
                catch (UnsupportedLookAndFeelException e) { throw new AssertionError(e); }
            }
        });
    }

    @Test void darculaShowsFullEffortAndDistinctSelectedToggle() throws Exception {
        TestApplicationManager.getInstance();
        SwingUtilities.invokeAndWait(() -> {
            float previousScale = JBUIScale.scale(1f);
            var previousLaf = UIManager.getLookAndFeel();
            try {
                UIManager.setLookAndFeel(new com.intellij.ide.ui.laf.darcula.DarculaLaf());
                for (float scale : new float[]{1f, 1.5f, 2f}) {
                    JBUIScale.setUserScaleFactor(scale);
                    var selected = new ComposerLayout.ToolbarToggle();
                    selected.setText("Контекст");
                    var toolbar = ComposerLayout.toolbar(selected);
                    toolbar.setSize(JBUI.scale(290), toolbar.getPreferredSize().height);
                    toolbar.doLayout();
                    int[] ordinaryPixels = pixels(selected);
                    selected.setSelected(true);
                    int[] selectedPixels = pixels(selected);
                    int changed = 0;
                    for (int i = 0; i < ordinaryPixels.length; i++) if (ordinaryPixels[i] != selectedPixels[i]) changed++;
                    assertTrue(changed > ordinaryPixels.length / 4, "A selected toggle must have a visible native fill");
                    selected.setEnabled(false);
                    ComposerLayout.refresh(toolbar);
                    assertFalse(selected.isEnabled(), "Styling must not enable an access mode disabled by policy");
                    int fill = ((Color) selected.getClientProperty("JButton.backgroundColor")).getRGB();
                    long filled = java.util.Arrays.stream(pixels(selected)).filter(pixel -> pixel == fill).count();
                    assertTrue(filled > ordinaryPixels.length / 4, "Disabled selection must keep its highlight");
                    selected.doClick(0);
                    assertTrue(selected.isSelected());
                    selected.setEnabled(true);
                    selected.setSelected(false);
                    assertArrayEquals(ordinaryPixels, pixels(selected), "Clearing selection must restore the normal appearance");

                    var providerText = new PaintedLabel();
                    var modelText = new PaintedLabel();
                    var effortText = new PaintedLabel();
                    var provider = new com.intellij.openapi.ui.ComboBox<>(new String[]{"Codex"});
                    var model = new com.intellij.openapi.ui.ComboBox<>(new String[]{"GPT-6.1 Sol"});
                    var effort = new com.intellij.openapi.ui.ComboBox<>(new String[]{"medium"});
                    provider.setRenderer(providerText); model.setRenderer(modelText); effort.setRenderer(effortText);
                    var footer = ComposerLayout.footer(provider, model, effort, new JButton("↑"));
                    for (int width : new int[]{290, 450}) {
                        footer.setSize(JBUI.scale(width), footer.getPreferredSize().height);
                        footer.setSize(JBUI.scale(width), footer.getPreferredSize().height);
                        footer.doLayout();
                        for (var combo : new JComboBox<?>[]{provider, model, effort}) {
                            combo.doLayout(); pixels(combo);
                            assertInstanceOf(com.intellij.ide.ui.laf.darcula.ui.DarculaComboBoxUI.class, combo.getUI());
                        }
                        String location = " at width " + width + "/" + scale;
                        assertEquals("Codex", providerText.paintedText, "The provider must remain readable" + location);
                        assertEquals("medium", effortText.paintedText, "The effort must remain readable" + location);
                        assertTrue(modelText.paintedText.startsWith("GPT") && modelText.paintedText.contains("Sol"), "The model must remain identifiable" + location
                                + ": " + modelText.paintedText);
                    }
                }
            } catch (UnsupportedLookAndFeelException e) { throw new AssertionError(e); }
            finally {
                JBUIScale.setUserScaleFactor(previousScale);
                try { UIManager.setLookAndFeel(previousLaf); }
                catch (UnsupportedLookAndFeelException e) { throw new AssertionError(e); }
            }
        });
    }

    private static final class PaintedLabel extends DefaultListCellRenderer {
        private String paintedText;
        @Override protected void paintComponent(Graphics graphics) {
            var insets = getInsets();
            var bounds = new Rectangle(insets.left, insets.top,
                    getWidth() - insets.left - insets.right, getHeight() - insets.top - insets.bottom);
            paintedText = SwingUtilities.layoutCompoundLabel(this, graphics.getFontMetrics(getFont()),
                    getText(), getIcon(), getVerticalAlignment(), getHorizontalAlignment(),
                    getVerticalTextPosition(), getHorizontalTextPosition(), bounds, new Rectangle(), new Rectangle(), getIconTextGap());
            super.paintComponent(graphics);
        }
    }

    private static int[] pixels(JComponent component) {
        var image = new java.awt.image.BufferedImage(component.getWidth(), component.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try { component.paint(graphics); } finally { graphics.dispose(); }
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static void assertContained(JPanel toolbar) {
        int height = toolbar.getPreferredSize().height;
        Rectangle previous = null;
        for (var component : toolbar.getComponents()) {
            Rectangle bounds = component.getBounds();
            assertTrue(bounds.width > 0 && bounds.height > 0);
            assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= toolbar.getWidth());
            assertTrue(bounds.y >= 0 && bounds.y + bounds.height <= height);
            if (previous != null && previous.y == bounds.y) assertTrue(previous.x + previous.width <= bounds.x);
            previous = bounds;
        }
    }
}
