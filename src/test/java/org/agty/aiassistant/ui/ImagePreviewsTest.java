package org.agty.aiassistant.ui;

import com.intellij.testFramework.TestApplicationManager;
import org.agty.aiassistant.history.ClipboardImages;
import org.agty.aiassistant.history.MessageArtifacts;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.image.BufferedImage;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ImagePreviewsTest {
    @BeforeAll static void setup() { TestApplicationManager.getInstance(); }

    @Test void thumbnailIsImageInSwingAndEmbeddedPngInBrowser() throws Exception {
        var image = new BufferedImage(800, 400, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try { graphics.setColor(java.awt.Color.RED); graphics.fillRect(0, 0, 800, 400); }
        finally { graphics.dispose(); }
        String id = MessageArtifacts.getInstance().storeImage(java.util.Base64.getEncoder().encodeToString(ClipboardImages.encode(image)));
        var preview = ImagePreviews.load(MessageArtifacts.getInstance().imagePath(id));
        assertEquals(360, preview.icon().getIconWidth());
        assertEquals(180, preview.icon().getIconHeight());
        assertTrue(preview.html(true).contains("src=\"data:image/png;base64,"));
        assertTrue(preview.html(false).contains("src=\"file:"));
        SwingUtilities.invokeAndWait(() -> {
            var pane = new JEditorPane("text/html", "<html><body>" + preview.html(false) + "</body></html>");
            pane.setSize(500, 400);
            var canvas = new BufferedImage(500, 400, BufferedImage.TYPE_INT_RGB);
            var painter = canvas.createGraphics();
            try { pane.paint(painter); } finally { painter.dispose(); }
            var view = findImage(pane.getUI().getRootView(pane));
            assertNotNull(view);
            view.setLoadsSynchronously(true);
            var loaded = view.getImage();
            assertNotNull(loaded);
            var loadedIcon = new ImageIcon(loaded);
            assertEquals(360, loadedIcon.getIconWidth(), "Swing must decode an actual image, not show a path");
        });
    }

    @Test void userTextAndImagesKeepTheirPositionsAndEscapeRawHtml() {
        var references = Map.of("[Изображение 1]", "clipboard:first", "[Изображение 2]", "clipboard:second");
        String text = "До <img src='https://untrusted.invalid'>[Изображение 1] между [Изображение 2] после";
        String html = ChatTranscript.userMessageHtml(text, references, true, id -> "<img data-id='" + id + "'>");
        assertTrue(html.contains("&lt;img"));
        assertTrue(html.indexOf("data-id='first'") < html.indexOf("между"));
        assertTrue(html.indexOf("между") < html.indexOf("data-id='second'"));
        assertTrue(html.indexOf("data-id='second'") < html.indexOf("после"));
    }

    @Test void invalidArtifactCannotCreateAnImageUrl() throws Exception {
        var previews = new ImagePreviews();
        try {
            SwingUtilities.invokeAndWait(() -> assertNull(previews.get("../../secret", () -> {})));
            SwingUtilities.invokeAndWait(() -> com.intellij.testFramework.PlatformTestUtil.waitWithEventsDispatching("Missing image error", () -> {
                var result = previews.get("../../secret", () -> {});
                return result != null && result.icon() == null && !result.html(true).contains("<img");
            }, 5));
        } finally { SwingUtilities.invokeAndWait(previews::close); }
    }

    private static javax.swing.text.html.ImageView findImage(javax.swing.text.View view) {
        if (view instanceof javax.swing.text.html.ImageView image) return image;
        for (int i = 0; i < view.getViewCount(); i++) { var found = findImage(view.getView(i)); if (found != null) return found; }
        return null;
    }
}
