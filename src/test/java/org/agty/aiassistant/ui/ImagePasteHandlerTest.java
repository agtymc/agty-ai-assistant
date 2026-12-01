package org.agty.aiassistant.ui;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.datatransfer.*;
import java.awt.image.BufferedImage;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class ImagePasteHandlerTest {
    @Test void textOnlyUiHandlerCannotReplaceInstalledImagePasteHandler() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var input = new ChatComposerInput(() -> null);
            var handler = new ImagePasteHandler(input.getTransferHandler(), image -> {}, error -> fail(error));
            input.setTransferHandler(handler);
            input.setTransferHandler(new TransferHandler("text"));
            assertSame(handler, input.getTransferHandler());
            SwingUtilities.updateComponentTreeUI(input);
            assertSame(handler, input.getTransferHandler());
            input.close();
        });
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "composer.gui.smoke", matches = "true")
    void actualSystemClipboardEnablesImagePasteWithoutIdeTextHistory() throws Exception {
        var contents = ChatComposerInput.clipboardContents();
        org.junit.jupiter.api.Assumptions.assumeTrue(contents != null && ImagePasteHandler.hasImage(contents), "Native clipboard must currently contain an image");
        SwingUtilities.invokeAndWait(() -> {
            var input = new ChatComposerInput();
            var received = new AtomicReference<java.awt.Image>();
            try {
                input.setTransferHandler(new ImagePasteHandler(input.getTransferHandler(), received::set, error -> fail(error)));
                assertTrue(input.pasteProvider.isPasteEnabled(com.intellij.openapi.actionSystem.DataContext.EMPTY_CONTEXT));
                input.paste();
                assertNotNull(received.get(), "Actual native clipboard image must reach the editor handler");
            } finally { input.close(); }
        });
    }

    @Test void pngOnlyClipboardIsAcceptedAndDecoded() throws Exception {
        byte[] png = org.agty.aiassistant.history.ClipboardImages.encode(new BufferedImage(12, 8, BufferedImage.TYPE_INT_RGB));
        var flavor = new DataFlavor("image/png;class=java.io.InputStream");
        Transferable contents = new Transferable() {
            public DataFlavor[] getTransferDataFlavors() { return new DataFlavor[]{flavor}; }
            public boolean isDataFlavorSupported(DataFlavor candidate) { return flavor.equals(candidate); }
            public Object getTransferData(DataFlavor candidate) { return new java.io.ByteArrayInputStream(png); }
        };
        SwingUtilities.invokeAndWait(() -> {
            var input = new ChatComposerInput(() -> contents);
            var image = new AtomicReference<java.awt.Image>();
            input.setTransferHandler(new ImagePasteHandler(input.getTransferHandler(), image::set, error -> fail(error)));
            assertTrue(input.pasteProvider.isPasteEnabled(com.intellij.openapi.actionSystem.DataContext.EMPTY_CONTEXT));
            input.paste();
            assertEquals(12, image.get().getWidth(null));
            assertEquals(8, image.get().getHeight(null));
        });
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "composer.gui.smoke", matches = "true")
    void rightClickActuallyOpensMenuWithoutPlatformPopupFlag() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var frame = new JFrame("AGTY composer menu smoke");
            var input = new ChatComposerInput(() -> new StringSelection("clipboard text"));
            try {
                frame.add(input); frame.setSize(420, 160); frame.setLocation(80, 80); frame.setVisible(true);
                input.setText("draft");
                input.dispatchEvent(new java.awt.event.MouseEvent(input, java.awt.event.MouseEvent.MOUSE_RELEASED,
                        System.currentTimeMillis(), 0, 25, 25, 1, false, java.awt.event.MouseEvent.BUTTON3));
                assertTrue(input.getComponentPopupMenu().isVisible(), "Right-click menu must really be displayed");
                assertEquals("draft", input.getText());
            } finally { input.getComponentPopupMenu().setVisible(false); frame.dispose(); }
        });
    }

    @Test void contextMenuPastesTextAndUpdatesSelectionActions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var input = new ChatComposerInput(() -> new StringSelection(" extra"));
            input.setText("draft");
            input.setCaretPosition(5);
            var menu = input.getComponentPopupMenu();
            Runnable update = () -> {
                var event = new javax.swing.event.PopupMenuEvent(menu);
                for (var listener : menu.getPopupMenuListeners()) listener.popupMenuWillBecomeVisible(event);
            };
            update.run();
            assertFalse(menu.getComponent(0).isEnabled(), "Cut needs a selection");
            assertTrue(menu.getComponent(2).isEnabled());
            ((JMenuItem) menu.getComponent(2)).doClick();
            assertEquals("draft extra", input.getText());
            ((JMenuItem) menu.getComponent(5)).doClick();
            update.run();
            assertTrue(menu.getComponent(0).isEnabled());
            assertTrue(menu.getComponent(1).isEnabled());
            input.setEditable(false);
            update.run();
            assertFalse(menu.getComponent(0).isEnabled());
            assertTrue(menu.getComponent(1).isEnabled(), "Read-only text can still be copied");
            assertFalse(menu.getComponent(2).isEnabled());
            assertFalse(menu.getComponent(3).isEnabled());
        });
    }

    @Test void ideaPasteActionAcceptsImageClipboardAndKeepsDraft() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var image = new BufferedImage(20, 10, BufferedImage.TYPE_INT_RGB);
            Transferable contents = new Transferable() {
                public DataFlavor[] getTransferDataFlavors() { return new DataFlavor[]{DataFlavor.imageFlavor}; }
                public boolean isDataFlavorSupported(DataFlavor flavor) { return DataFlavor.imageFlavor.equals(flavor); }
                public Object getTransferData(DataFlavor flavor) { return image; }
            };
            var clipboard = new AtomicReference<Transferable>(contents);
            var input = new ChatComposerInput(clipboard::get);
            input.setText("Исправь эту ошибку");
            var attached = new AtomicReference<java.awt.Image>();
            input.setTransferHandler(new ImagePasteHandler(input.getTransferHandler(), attached::set, error -> fail(error)));
            var context = com.intellij.openapi.actionSystem.DataContext.EMPTY_CONTEXT;
            assertTrue(input.pasteProvider.isPasteEnabled(context), "IDEA must enable Paste for an image-only clipboard");
            input.pasteProvider.performPaste(context);
            assertSame(image, attached.get());
            assertEquals("Исправь эту ошибку", input.getText());
            clipboard.set(new StringSelection("!"));
            input.setCaretPosition(input.getText().length());
            input.pasteProvider.performPaste(context);
            assertEquals("Исправь эту ошибку!", input.getText());
            input.setEditable(false);
            assertFalse(input.pasteProvider.isPasteEnabled(context));
        });
    }

    @Test void imagePasteAttachesWithoutReplacingExplanation() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var input = new JTextArea("Пояснение");
            var attached = new AtomicReference<java.awt.Image>();
            var image = new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB);
            var handler = new ImagePasteHandler(input.getTransferHandler(), attached::set, error -> fail(error));
            Transferable clipboard = new Transferable() {
                public DataFlavor[] getTransferDataFlavors() { return new DataFlavor[]{DataFlavor.imageFlavor}; }
                public boolean isDataFlavorSupported(DataFlavor flavor) { return DataFlavor.imageFlavor.equals(flavor); }
                public Object getTransferData(DataFlavor flavor) { return image; }
            };
            assertTrue(handler.importData(new TransferHandler.TransferSupport(input, clipboard)));
            assertSame(image, attached.get());
            assertEquals("Пояснение", input.getText());
        });
    }

    @Test void textPasteAndCopyStillWork() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var input = new JTextArea("before");
            input.setCaretPosition(6);
            var handler = new ImagePasteHandler(input.getTransferHandler(), image -> fail("Unexpected image"), error -> fail(error));
            assertTrue(handler.importData(input, new StringSelection(" after")));
            assertEquals("before after", input.getText());
            input.selectAll();
            var clipboard = new Clipboard("test");
            handler.exportToClipboard(input, clipboard, TransferHandler.COPY);
            try { assertEquals("before after", clipboard.getData(DataFlavor.stringFlavor)); }
            catch (Exception e) { throw new AssertionError(e); }
        });
    }

    @Test void pngRetainsPixelsAndRejectsOversizedImage() throws Exception {
        var source = new BufferedImage(2, 3, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(1, 2, 0x80402010);
        byte[] png = org.agty.aiassistant.history.ClipboardImages.encode(source);
        var restored = javax.imageio.ImageIO.read(new javax.imageio.stream.MemoryCacheImageInputStream(new java.io.ByteArrayInputStream(png)));
        assertEquals(0x80402010, restored.getRGB(1, 2));
        var oversized = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB) {
            @Override public int getWidth(java.awt.image.ImageObserver observer) { return 20_000_001; }
        };
        assertThrows(java.io.IOException.class, () -> org.agty.aiassistant.history.ClipboardImages.encode(oversized));
    }
}
