package org.agty.aiassistant.ui;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.event.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class ChatWheelScrollingTest {
    @Test void usesTextLinesAndLiveSpeedAndPreservesSmallTrackpadMotion() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var pane = new JScrollPane(); var speed = new AtomicInteger(50);
            pane.getVerticalScrollBar().setValues(500, 100, 0, 5000);
            ChatWheelScrolling.install(pane, speed::get, () -> 20);
            wheel(pane, 1, 0); assertEquals(530, pane.getVerticalScrollBar().getValue());
            speed.set(100); wheel(pane, 1, 0); assertEquals(590, pane.getVerticalScrollBar().getValue());
            speed.set(10); wheel(pane, .1, 0); wheel(pane, .1, 0); assertEquals(591, pane.getVerticalScrollBar().getValue());
            wheel(pane, 1, InputEvent.CTRL_DOWN_MASK); assertEquals(591, pane.getVerticalScrollBar().getValue());
        });
    }
    private static void wheel(JScrollPane pane, double rotation, int modifiers) {
        var event = new MouseWheelEvent(pane, MouseEvent.MOUSE_WHEEL, 0, modifiers, 1, 1, 1, 1, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, (int) Math.signum(rotation), rotation);
        for (var listener : pane.getMouseWheelListeners()) listener.mouseWheelMoved(event);
    }
}
