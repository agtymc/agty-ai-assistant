package org.agty.aiassistant.ui;

import org.junit.jupiter.api.Test;
import javax.swing.SwingUtilities;
import static org.junit.jupiter.api.Assertions.*;

class TranscriptClipboardTest {
    @Test void selectedRenderedShellCodeContainsOrdinarySpaces() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var pane = new SwingTranscriptPane();
            pane.setEditorKit(new WrappingHtmlKit());
            pane.setText("<html><body><code>" + MarkdownRenderer.codeWhitespace("printf 'hello world'") + "</code></body></html>");
            String document;
            try { document = pane.getDocument().getText(0, pane.getDocument().getLength()); }
            catch (javax.swing.text.BadLocationException e) { throw new AssertionError(e); }
            assertTrue(document.contains("\u00a0"), "Exercise the actual presentation spaces");
            int start = document.indexOf("printf");
            pane.select(start, start + "printf 'hello world'".length());
            assertEquals("printf 'hello world'", pane.getSelectedText());
        });
    }

    @Test void selectedMultilineCodeRestoresNewlinesAndRealTabs() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            String code = "printf 'hello'\n\techo ok\n\t\tmake test\n  echo done";
            var pane = new SwingTranscriptPane();
            pane.setEditorKit(new WrappingHtmlKit());
            pane.setText("<html><body><code>" + MarkdownRenderer.codeWhitespace(MarkdownRenderer.escape(code)) + "</code></body></html>");
            String document;
            try { document = pane.getDocument().getText(0, pane.getDocument().getLength()); }
            catch (javax.swing.text.BadLocationException e) { throw new AssertionError(e); }
            pane.select(document.indexOf("printf"), document.indexOf("done") + 4);
            assertEquals(code, pane.getSelectedText());
            pane.select(document.indexOf("echo\u00a0ok"), document.indexOf("make\u00a0test") + 9);
            assertEquals("echo ok\n\t\tmake test", pane.getSelectedText());
        });
    }

    @Test void preservesUnicodeCommandsIndentationAndLineBreaks() {
        String text = "  printf 'Привет 👩‍💻'\n\tcat file\\ name\n";
        assertEquals(text, TranscriptClipboard.plainText(text));
        assertEquals("bash -c 'echo ok'", TranscriptClipboard.plainText("bash\u00a0-c\u00a0'echo\u00a0ok'"));
        assertNull(TranscriptClipboard.plainText(null));
    }
}
