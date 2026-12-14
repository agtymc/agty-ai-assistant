package org.agty.aiassistant.ui;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.event.ActionEvent;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class ChatInputTest {
    @Test void enterSendsAndShiftEnterInsertsNewline() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTextArea input = new JTextArea("hello");
            AtomicInteger sends = new AtomicInteger();
            ChatInput.configure(input, sends::incrementAndGet);
            input.setCaretPosition(input.getText().length());
            invoke(input, "shift ENTER");
            assertEquals("hello\n", input.getText());
            assertEquals(0, sends.get());
            invoke(input, "ENTER");
            assertEquals(1, sends.get());
            assertEquals("hello\n", input.getText());
        });
    }
    @Test void endUsesCurrentLineAndControlEndUsesWholeDraft() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTextArea input = new JTextArea("first line\nsecond line\nthird line");
            input.setSize(500, 200);
            // Reproduce an IDE theme that binds End to end-of-document.
            input.getInputMap().put(KeyStroke.getKeyStroke("END"), javax.swing.text.DefaultEditorKit.endAction);
            ChatInput.configure(input, () -> {});
            input.setCaretPosition(2); invoke(input, "END");
            assertEquals(10, input.getCaretPosition());
            input.setCaretPosition(13); invoke(input, "shift END");
            assertEquals("cond line", input.getSelectedText());
            input.setCaretPosition(2); invoke(input, "ctrl END");
            assertEquals(input.getText().length(), input.getCaretPosition());
            input.setCaretPosition(13); invoke(input, "ctrl shift END");
            assertEquals(input.getText().substring(13), input.getSelectedText());
        });
    }
    private void invoke(JTextArea input, String key) {
        Object action = input.getInputMap().get(KeyStroke.getKeyStroke(key));
        input.getActionMap().get(action).actionPerformed(new ActionEvent(input, 0, "test"));
    }
}
