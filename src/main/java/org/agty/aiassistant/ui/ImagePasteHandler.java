package org.agty.aiassistant.ui;

import javax.swing.*;
import java.awt.Image;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.util.function.Consumer;

/** Preserve normal text paste; intercept only clipboard image data. */
final class ImagePasteHandler extends TransferHandler {
    private final TransferHandler delegate;
    private final Consumer<Image> images;
    private final Consumer<String> errors;

    ImagePasteHandler(TransferHandler delegate, Consumer<Image> images, Consumer<String> errors) {
        this.delegate = delegate;
        this.images = images;
        this.errors = errors;
    }

    @Override public boolean canImport(JComponent component, DataFlavor[] flavors) {
        for (var flavor : flavors) if (isImageFlavor(flavor)) return true;
        return delegate != null && delegate.canImport(component, flavors);
    }

    @Override public boolean importData(JComponent component, Transferable data) {
        if (!hasImage(data) && component instanceof javax.swing.text.JTextComponent text && data.isDataFlavorSupported(DataFlavor.stringFlavor)) {
            try {
                text.replaceSelection(((String) data.getTransferData(DataFlavor.stringFlavor)).replace("\r\n", "\n").replace('\r', '\n'));
                return true;
            } catch (Exception e) { errors.accept("Не удалось вставить текст: " + e.getMessage()); return false; }
        }
        if (!hasImage(data))
            return delegate != null && delegate.importData(component, data);
        try {
            images.accept(readImage(data));
            return true;
        } catch (Exception e) {
            errors.accept("Не удалось вставить изображение: " + e.getMessage());
            return false;
        }
    }

    @Override public boolean canImport(TransferSupport support) {
        return hasImage(support.getTransferable())
                || delegate != null && delegate.canImport(support);
    }

    @Override public boolean importData(TransferSupport support) {
        if (hasImage(support.getTransferable()))
            return importData((JComponent) support.getComponent(), support.getTransferable());
        if (support.getComponent() instanceof javax.swing.text.JTextComponent)
            return importData((JComponent) support.getComponent(), support.getTransferable());
        return delegate != null && delegate.importData(support);
    }

    @Override public int getSourceActions(JComponent component) {
        return delegate == null ? NONE : delegate.getSourceActions(component);
    }

    static boolean hasImage(Transferable data) {
        for (var flavor : data.getTransferDataFlavors()) if (isImageFlavor(flavor)) return true;
        return false;
    }

    private static boolean isImageFlavor(DataFlavor flavor) {
        return DataFlavor.imageFlavor.equals(flavor) || flavor.isMimeTypeEqual("image/png")
                && (flavor.isRepresentationClassInputStream() || flavor.getRepresentationClass() == byte[].class);
    }

    private static Image readImage(Transferable data) throws Exception {
        if (data.isDataFlavorSupported(DataFlavor.imageFlavor))
            return (Image) data.getTransferData(DataFlavor.imageFlavor);
        for (var flavor : data.getTransferDataFlavors()) {
            if (!isImageFlavor(flavor)) continue;
            Object value = data.getTransferData(flavor);
            try (var source = value instanceof byte[] bytes ? new java.io.ByteArrayInputStream(bytes) : (java.io.InputStream) value) {
                byte[] bytes = source.readNBytes(20 * 1024 * 1024 + 1);
                if (bytes.length > 20 * 1024 * 1024) throw new java.io.IOException("Изображение превышает 20 MiB.");
                try (var stream = new javax.imageio.stream.MemoryCacheImageInputStream(new java.io.ByteArrayInputStream(bytes))) {
                    var readers = javax.imageio.ImageIO.getImageReaders(stream);
                    if (!readers.hasNext()) throw new java.io.IOException("Не удалось прочитать PNG из буфера.");
                    var reader = readers.next();
                    try {
                        reader.setInput(stream);
                        if ((long) reader.getWidth(0) * reader.getHeight(0) > 20_000_000)
                            throw new java.io.IOException("Изображение превышает 20 мегапикселей.");
                        return reader.read(0);
                    } finally { reader.dispose(); }
                }
            }
        }
        throw new java.io.IOException("В буфере нет изображения.");
    }

    @Override public void exportToClipboard(JComponent component, java.awt.datatransfer.Clipboard clipboard, int action) {
        if (delegate != null) delegate.exportToClipboard(component, clipboard, action);
    }
}
