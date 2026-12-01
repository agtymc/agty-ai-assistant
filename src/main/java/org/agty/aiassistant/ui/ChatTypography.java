package org.agty.aiassistant.ui;

import com.intellij.ui.scale.JBUIScale;
import org.agty.aiassistant.settings.ChatAppearance;
import javax.swing.SwingUtilities;
import java.awt.Font;
import java.beans.PropertyChangeListener;
import java.util.concurrent.atomic.AtomicBoolean;

/** Chat sizes are logical pixels; only the IDE user scale is applied here. */
final class ChatTypography {
    private ChatTypography() { }

    static Font font(ChatAppearance.Data appearance) {
        return new Font(appearance.font, Font.PLAIN, size(appearance.fontSize));
    }

    static int size(int logicalPixels) {
        // Java2D and Chromium apply the monitor scale themselves. Applying it here
        // as well would enlarge text twice on HiDPI displays.
        return JBUIScale.scale(logicalPixels);
    }

    /** Returns an idempotent unsubscribe action that also cancels queued EDT callbacks. */
    static Runnable onScaleChange(Runnable update) {
        var active = new AtomicBoolean(true);
        Runnable dispatch = () -> { if (active.get()) update.run(); };
        PropertyChangeListener listener = event -> {
            if (!active.get()) return;
            if (SwingUtilities.isEventDispatchThread()) dispatch.run();
            else SwingUtilities.invokeLater(dispatch);
        };
        JBUIScale.addUserScaleChangeListener(listener);
        return () -> {
            if (active.compareAndSet(true, false)) JBUIScale.removeUserScaleChangeListener(listener);
        };
    }
}
