package org.agty.aiassistant.ui;

import com.intellij.testFramework.TestApplicationManager;
import com.intellij.testFramework.PlatformTestUtil;
import org.agty.aiassistant.history.ClipboardImages;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import javax.swing.text.StyleConstants;
import java.awt.image.BufferedImage;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ChatComposerInputTest {
    @BeforeAll static void setup() { TestApplicationManager.getInstance(); }

    @Test void imagesAreVisibleWhileDraftTextKeepsStableAttachmentMarkers() throws Exception {
        var screenshot = new BufferedImage(80, 40, BufferedImage.TYPE_INT_RGB);
        var painter = screenshot.createGraphics();
        try { painter.setColor(java.awt.Color.MAGENTA); painter.fillRect(0, 0, 80, 40); }
        finally { painter.dispose(); }
        String reference = ClipboardImages.store(screenshot);
        SwingUtilities.invokeAndWait(() -> {
            var input = new ChatComposerInput(() -> null);
            String marker = "[Изображение 1]", draft = "До\n" + marker + "\nПосле";
            try {
                input.setImageReferences(() -> Map.of(marker, reference));
                input.setSize(300, 400); input.setText(draft);
                awaitIcon(input, draft.indexOf(marker));
                assertEquals(draft, input.getText());
                var image = StyleConstants.getIcon(input.getStyledDocument().getCharacterElement(draft.indexOf(marker)).getAttributes());
                assertEquals(80, image.getIconWidth()); assertEquals(40, image.getIconHeight());
                assertTrue(countImageViews(input.getUI().getRootView(input)) > 0, "Editor must render a real inline image view");
                var canvas = new BufferedImage(300, 400, BufferedImage.TYPE_INT_RGB);
                var graphics = canvas.createGraphics();
                try { input.paint(graphics); } finally { graphics.dispose(); }
                int pixels = 0;
                for (int y = 0; y < canvas.getHeight(); y++) for (int x = 0; x < canvas.getWidth(); x++)
                    if (canvas.getRGB(x, y) == java.awt.Color.MAGENTA.getRGB()) pixels++;
                assertTrue(pixels >= 80 * 40, "Screenshot pixels must actually be painted in the editor");
                input.setText(""); input.setText(draft); // Restore a saved draft after switching chats.
                awaitIcon(input, draft.indexOf(marker));
                assertEquals(draft, input.getText());
            } finally { input.close(); }
        });
    }

    @Test void typingAfterPictureStaysTextAndDeletingPictureRemovesWholeMarker() throws Exception {
        String reference = ClipboardImages.store(new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB));
        SwingUtilities.invokeAndWait(() -> {
            var input = new ChatComposerInput(() -> null);
            String marker = "[Изображение 1]";
            try {
                input.setImageReferences(() -> Map.of(marker, reference));
                input.setSize(300, 300); input.setText("До\n" + marker + "\n");
                awaitIcon(input, 3);
                int end = input.getDocument().getLength();
                input.setCaretPosition(end); input.replaceSelection("Пояснение");
                assertNull(StyleConstants.getIcon(input.getStyledDocument().getCharacterElement(end).getAttributes()));
                assertEquals("До\n" + marker + "\nПояснение", input.getText());
                try { input.getDocument().remove(4, 1); }
                catch (javax.swing.text.BadLocationException e) { throw new AssertionError(e); }
                assertEquals("До\n\nПояснение", input.getText());
            } finally { input.close(); }
        });
    }

    @Test void viewportStaysCompactButCanScrollPastTallPicturesAndLongText() throws Exception {
        String reference = ClipboardImages.store(new BufferedImage(80, 400, BufferedImage.TYPE_INT_RGB));
        SwingUtilities.invokeAndWait(() -> {
            var input = new ChatComposerInput(() -> null);
            try {
                input.setSize(300, 1000);
                input.setImageReferences(() -> Map.of("[Изображение 1]", reference));
                input.setText("До\n[Изображение 1]\nПосле картинки");
                awaitIcon(input, 3);
                assertTrue(input.getPreferredSize().height > input.getPreferredScrollableViewportSize().height,
                        "Tall picture must be scrollable, rather than clipped to the editor height");
                input.setText("Строка\n".repeat(50)); input.refreshImages();
                assertTrue(input.getPreferredSize().height > input.getPreferredScrollableViewportSize().height);
                assertTrue(input.getPreferredScrollableViewportSize().height < 100, "Plain text must preserve compact row settings");
            } finally { input.close(); }
        });
    }

    private static void awaitIcon(ChatComposerInput input, int offset) {
        PlatformTestUtil.waitWithEventsDispatching("Inline image did not load", () -> {
            input.refreshImages();
            var canvas = new BufferedImage(300, 400, BufferedImage.TYPE_INT_RGB);
            var graphics = canvas.createGraphics();
            try { input.paint(graphics); } finally { graphics.dispose(); }
            return StyleConstants.getIcon(input.getStyledDocument().getCharacterElement(offset).getAttributes()) != null;
        }, 5);
    }
    private static int countImageViews(javax.swing.text.View view) {
        int count = view instanceof javax.swing.text.IconView ? 1 : 0;
        for (int i = 0; i < view.getViewCount(); i++) count += countImageViews(view.getView(i));
        return count;
    }
}
