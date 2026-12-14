package org.agty.aiassistant.ui;

import javax.swing.*;
import java.awt.event.MouseWheelEvent;
import java.util.function.IntSupplier;

/** Uses actual text-line height rather than HTML block height; retains fractional trackpad motion. */
final class ChatWheelScrolling {
    private ChatWheelScrolling() { }
    static void install(JScrollPane pane, IntSupplier speed, IntSupplier lineHeight) {
        pane.setWheelScrollingEnabled(false);
        final double[] remainder = {0};
        pane.addMouseWheelListener(event -> {
            if (event.isControlDown() || event.isMetaDown()) return;
            var bar = event.isShiftDown() ? pane.getHorizontalScrollBar() : pane.getVerticalScrollBar();
            double unit = event.getScrollType() == MouseWheelEvent.WHEEL_BLOCK_SCROLL
                    ? bar.getVisibleAmount() : Math.max(1, lineHeight.getAsInt()) * event.getScrollAmount();
            double delta = event.getPreciseWheelRotation() * unit * Math.max(10, Math.min(300, speed.getAsInt())) / 100.0;
            double amount = delta + remainder[0]; int pixels = (int) amount;
            remainder[0] = amount - pixels;
            int old = bar.getValue(); bar.setValue(old + pixels);
            if (bar.getValue() == old && pixels != 0) remainder[0] = 0;
            event.consume();
        });
    }
}
