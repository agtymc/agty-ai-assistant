package org.agty.aiassistant.history;

import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/** Clipboard attachments use immutable private blobs, never arbitrary external paths. */
public final class ClipboardImages {
    public static final String PREFIX = "clipboard:";
    private ClipboardImages() { }

    public static String store(Image image) throws IOException {
        byte[] png = encode(image);
        return PREFIX + MessageArtifacts.getInstance().storeImage(java.util.Base64.getEncoder().encodeToString(png));
    }

    public static byte[] encode(Image image) throws IOException {
        // Native clipboards may return a lazily loaded Toolkit image.
        // Encoding runs on a worker, so finish loading before querying dimensions or drawing.
        if (!(image instanceof BufferedImage)) {
            var loaded = new javax.swing.ImageIcon(image);
            if (loaded.getImageLoadStatus() != java.awt.MediaTracker.COMPLETE)
                throw new IOException("Не удалось загрузить изображение из буфера.");
        }
        int width = image.getWidth(null), height = image.getHeight(null);
        if (width <= 0 || height <= 0 || (long) width * height > 20_000_000)
            throw new IOException("Изображение не загружено или превышает 20 мегапикселей.");
        var pixels = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        var graphics = pixels.createGraphics();
        try {
            if (!graphics.drawImage(image, 0, 0, null)) throw new IOException("Изображение ещё не загружено.");
        } finally { graphics.dispose(); }
        var output = new ByteArrayOutputStream();
        try (var stream = new javax.imageio.stream.MemoryCacheImageOutputStream(output)) {
            if (!ImageIO.write(pixels, "png", stream)) throw new IOException("Не удалось сохранить PNG.");
        }
        if (output.size() > 20 * 1024 * 1024) throw new IOException("Изображение превышает 20 MiB.");
        return output.toByteArray();
    }
}
