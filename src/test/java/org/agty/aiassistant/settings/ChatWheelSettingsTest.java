package org.agty.aiassistant.settings;

import com.intellij.testFramework.TestApplicationManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import static org.junit.jupiter.api.Assertions.*;

class ChatWheelSettingsTest {
    @BeforeAll static void setup() { TestApplicationManager.getInstance(); }
    @Test void wheelSpeedIsSavedAndResetFromTheAppearancePage() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var settings = ChatAppearance.getInstance(); var previous = settings.getState(); settings.update(new ChatAppearance.Data());
            var configurable = new ChatAppearanceConfigurable();
            try {
                var panel = configurable.createComponent(); var speed = find(panel);
                assertNotNull(speed); assertEquals(50, speed.getValue());
                speed.setValue(20); assertTrue(configurable.isModified());
                configurable.apply(); assertEquals(20, settings.getState().wheelSpeedPercent); assertFalse(configurable.isModified());
                speed.setValue(200); configurable.reset(); assertEquals(20, speed.getValue());
            } catch (Exception e) { throw new AssertionError(e); }
            finally { configurable.disposeUIResources(); settings.update(previous); }
        });
    }
    private static JSpinner find(Container root) {
        for (var child : root.getComponents()) {
            if (child instanceof JSpinner spinner && "chat-wheel-speed".equals(child.getName())) return spinner;
            if (child instanceof Container container) { var result = find(container); if (result != null) return result; }
        }
        return null;
    }
}
