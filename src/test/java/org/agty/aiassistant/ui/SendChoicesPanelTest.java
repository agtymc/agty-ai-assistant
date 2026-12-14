package org.agty.aiassistant.ui;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.event.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class SendChoicesPanelTest {
    @Test void firstChoiceRespondsToEnterAndCannotBeSubmittedTwice() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var selected = new ArrayList<Integer>();
            var panel = new SendChoicesPanel(selected::add, () -> fail("Unexpected dismissal"));
            assertEquals("send-choice-0", panel.focusComponent().getName());
            press(panel, "ENTER"); press(panel, "ENTER");
            assertEquals(List.of(0), selected);
        });
    }
    @Test void arrowKeysSelectQueueOrDraftAndEnterConfirmsSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var selected = new ArrayList<Integer>();
            var panel = new SendChoicesPanel(selected::add, () -> {});
            press(panel, "DOWN"); assertEquals("send-choice-1", panel.focusComponent().getName());
            press(panel, "DOWN"); assertEquals("send-choice-2", panel.focusComponent().getName());
            press(panel, "UP"); press(panel, "ENTER"); assertEquals(List.of(1), selected);
            var draft = new SendChoicesPanel(selected::add, () -> {});
            press(draft, "UP"); press(draft, "ENTER"); assertEquals(List.of(1, 2), selected);
        });
    }
    @Test void escapeOrPopupClosureLeavesDraftUntouchedAndDiscardsLateKeys() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var dismissed = new AtomicInteger(); var panel = new SendChoicesPanel(i -> fail("Unexpected send"), dismissed::incrementAndGet);
            press(panel, "ESCAPE"); press(panel, "ENTER"); press(panel, "ESCAPE"); assertEquals(1, dismissed.get());
            var closed = new SendChoicesPanel(i -> fail("Popup is closed"), () -> {});
            closed.deactivate(); press(closed, "ENTER");
        });
    }
    @Test void mouseSelectsTheClickedRowWithoutRequiringKeyboardFocus() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var selected = new ArrayList<Integer>(); var panel = new SendChoicesPanel(selected::add, () -> {});
            var first = (JButton) panel.focusComponent();
            var second = (JButton) first.getParent().getComponent(1);
            second.doClick();
            assertEquals(List.of(1), selected);
        });
    }
    @Test void choicesAreButtonsAndTitleIsCentered() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new SendChoicesPanel(i -> {}, () -> {});
            var title = (JLabel) panel.getComponent(0);
            assertEquals(SwingConstants.CENTER, title.getHorizontalAlignment());
            for (var component : panel.focusComponent().getParent().getComponents()) {
                var button = assertInstanceOf(JButton.class, component);
                assertTrue(button.isBorderPainted()); assertTrue(button.isContentAreaFilled());
            }
        });
    }
    @Test void tabFocusChangeUpdatesTheEnterTarget() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var selected = new ArrayList<Integer>(); var panel = new SendChoicesPanel(selected::add, () -> {});
            var third = (JButton) panel.focusComponent().getParent().getComponent(2);
            for (var listener : third.getFocusListeners()) listener.focusGained(new FocusEvent(third, FocusEvent.FOCUS_GAINED));
            press(panel, "ENTER"); assertEquals(List.of(2), selected);
        });
    }
    @Test void spaceUsesTheNativeButtonPressAndRelease() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var selected = new ArrayList<Integer>(); var panel = new SendChoicesPanel(selected::add, () -> {});
            press(panel, "SPACE"); assertTrue(selected.isEmpty());
            press(panel, "released SPACE"); assertEquals(List.of(0), selected);
        });
    }
    @Test void renderButtonsForVisualInspection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new SendChoicesPanel(i -> {}, () -> {});
            panel.setSize(panel.getPreferredSize()); panel.doLayout();
            ((java.awt.Container) panel.getComponent(1)).doLayout();
            var image = new java.awt.image.BufferedImage(panel.getWidth(), panel.getHeight(), java.awt.image.BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics(); panel.paint(graphics); graphics.dispose();
            try {
                var path = java.nio.file.Path.of("build/reports/send-choices-0.15.27.png");
                java.nio.file.Files.createDirectories(path.getParent()); javax.imageio.ImageIO.write(image, "png", path.toFile());
            } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        });
    }
    private static void press(SendChoicesPanel panel, String stroke) {
        var list = panel.focusComponent(); var key = list.getInputMap().get(KeyStroke.getKeyStroke(stroke));
        assertNotNull(key, stroke);
        var action = list.getActionMap().get(key); assertNotNull(action, stroke);
        action.actionPerformed(new ActionEvent(list, ActionEvent.ACTION_PERFORMED, stroke));
    }
}
