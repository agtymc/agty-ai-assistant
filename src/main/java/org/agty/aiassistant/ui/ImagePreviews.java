package org.agty.aiassistant.ui;

import com.intellij.openapi.application.ApplicationManager;
import org.agty.aiassistant.history.MessageArtifacts;
import javax.swing.ImageIcon;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.*;

/** Decode and scale trusted local blobs off the UI thread. Never load user-supplied URLs. */
final class ImagePreviews implements AutoCloseable {
    private static final java.util.concurrent.Executor WORKERS = com.intellij.util.concurrency.AppExecutorUtil
            .createBoundedApplicationPoolExecutor("AGTY image previews", 2);
    record Preview(ImageIcon icon, String fileUrl, String dataUrl, String error) {
        String html(boolean browser) {
            return html(browser, 360);
        }
        String html(boolean browser, int availableWidth) {
            if (!error.isEmpty()) return "<em>" + MarkdownRenderer.escape(error) + "</em>";
            int width = Math.min(icon.getIconWidth(), Math.max(1, availableWidth));
            int height = Math.max(1, icon.getIconHeight() * width / icon.getIconWidth());
            return "<img src=\"" + MarkdownRenderer.escape(browser ? dataUrl : fileUrl)
                    + "\" width=\"" + width + "\" height=\"" + height + "\" alt=\"Изображение\">";
        }
    }
    private final Map<String, Preview> cache = new HashMap<>();
    private final Set<String> pending = new HashSet<>();
    private boolean closed;
    private int generation;

    Preview get(String id, Runnable ready) {
        var cached = cache.get(id);
        if (cached != null || closed || pending.contains(id)) return cached;
        if (cache.size() + pending.size() >= 64)
            return new Preview(null, "", "", "Откройте изображение для просмотра");
        pending.add(id);
        int revision = generation;
        WORKERS.execute(() -> {
            Preview result;
            try { result = load(MessageArtifacts.getInstance().imagePath(id)); }
            catch (Exception e) { result = new Preview(null, "", "", "Изображение недоступно: " + e.getMessage()); }
            var preview = result;
            ApplicationManager.getApplication().invokeLater(() -> {
                if (revision != generation) return;
                pending.remove(id);
                if (closed) return;
                cache.put(id, preview); ready.run();
            });
        });
        return null;
    }

    static Preview load(Path path) throws Exception {
        if (java.nio.file.Files.size(path) > 20L * 1024 * 1024)
            throw new java.io.IOException("Изображение превышает 20 MiB.");
        try (var input = javax.imageio.ImageIO.createImageInputStream(path.toFile())) {
            var readers = javax.imageio.ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new java.io.IOException("Неподдерживаемый формат изображения.");
            var reader = readers.next();
            BufferedImage image;
            try {
                reader.setInput(input);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || (long) width * height > 20_000_000)
                    throw new java.io.IOException("Размер изображения превышает 20 мегапикселей.");
                image = reader.read(0);
            } finally { reader.dispose(); }
            BufferedImage thumbnail = scale(image);
            byte[] bytes = org.agty.aiassistant.history.ClipboardImages.encode(thumbnail);
            String encoded = Base64.getEncoder().encodeToString(bytes);
            String id = MessageArtifacts.getInstance().storeImage(encoded);
            return new Preview(new ImageIcon(thumbnail), MessageArtifacts.getInstance().imagePath(id).toUri().toString(),
                    "data:image/png;base64," + encoded, "");
        }
    }

    static BufferedImage scale(BufferedImage image) {
        double scale = Math.min(1, Math.min(360.0 / image.getWidth(), 240.0 / image.getHeight()));
        int width = Math.max(1, (int) (image.getWidth() * scale)), height = Math.max(1, (int) (image.getHeight() * scale));
        var result = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        var graphics = result.createGraphics();
        try {
            graphics.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(image, 0, 0, width, height, null);
        } finally { graphics.dispose(); }
        return result;
    }

    void clear() { generation++; cache.clear(); pending.clear(); }
    @Override public void close() { closed = true; clear(); }
}
