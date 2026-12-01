package org.agty.aiassistant.ui;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ServerRequestDialogTest {
    @Test void serverOptionLabelsRemainPlainTextAndSecretQuestionsUsePasswordFields() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            String label = "<html><img src='https://example.invalid/tracking'>Разрешить</html>";
            var question = new com.google.gson.JsonObject();
            var option = new com.google.gson.JsonObject(); option.addProperty("label", label);
            var options = new com.google.gson.JsonArray(); options.add(option); question.add("options", options);
            var choices = (ServerRequestDialog.QuestionChoices) ServerRequestDialog.questionField(question);
            assertEquals("", choices.value());
            var rows = (javax.swing.JPanel) choices.getComponent(0);
            var row = (javax.swing.JPanel) rows.getComponent(0);
            var detail = (javax.swing.JTextArea) row.getComponent(1);
            assertEquals(label, detail.getText());
            assertTrue(detail.getLineWrap());
            assertNull(detail.getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey));
            ((javax.swing.JRadioButton) row.getComponent(0)).doClick();
            assertEquals(label, choices.value());
            for (var component : java.util.List.of(PlainText.label(label), PlainText.menuItem(label), PlainText.checkBox(label, true)))
                assertNull(component.getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey));
            question.addProperty("isSecret", true);
            assertInstanceOf(javax.swing.JPasswordField.class, ServerRequestDialog.questionField(question));
        });
    }
    @Test void longFormsScrollAtNarrowWidthsAndIncludeOptionDescriptions() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var question = JsonParser.parseString("""
                    {"isOther":true,"options":[{"label":"Выбрать", "description":"Пояснение выбора"}]}
                    """).getAsJsonObject();
            var choices = (ServerRequestDialog.QuestionChoices) ServerRequestDialog.questionField(question);
            var rows = (javax.swing.JPanel) choices.getComponent(0);
            var row = (javax.swing.JPanel) rows.getComponent(0);
            assertEquals("Выбрать\nПояснение выбора", ((javax.swing.JTextArea) row.getComponent(1)).getText());
            var otherRow = (javax.swing.JPanel) rows.getComponent(1);
            ((javax.swing.JRadioButton) otherRow.getComponent(0)).doClick();
            ((javax.swing.JTextField) otherRow.getComponent(1)).setText("Мой вариант");
            assertEquals("Мой вариант", choices.value());

            var form = ServerRequestDialog.questionPanel();
            for (int i = 0; i < 30; i++) form.add(ServerRequestDialog.wrappedText("Длинный вопрос ".repeat(25)));
            var scroll = ServerRequestDialog.scrollContent(form);
            scroll.setSize(380, 240); scroll.doLayout();
            var viewport = scroll.getViewport(); viewport.doLayout();
            var view = (javax.swing.JComponent) viewport.getView();
            view.doLayout(); form.doLayout();
            // Wrapping changes preferred height after the viewport supplies the actual width.
            viewport.doLayout(); view.doLayout(); form.doLayout(); scroll.doLayout();
            assertEquals(viewport.getExtentSize().width, view.getWidth());
            assertTrue(view.getPreferredSize().height > viewport.getHeight());
            assertEquals(javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER, scroll.getHorizontalScrollBarPolicy());
            assertTrue(scroll.getVerticalScrollBar().getMaximum() > scroll.getVerticalScrollBar().getVisibleAmount());
        });
    }

    @Test void validatesMcpPrimitiveFormsAndRejectsUnknownConstraints() {
        var schema = JsonParser.parseString("""
                {"type":"object","required":["count"],"properties":{
                "count":{"type":"integer","minimum":1,"maximum":3},
                "name":{"type":"string","enum":["a","b"]}}}
                """).getAsJsonObject();
        assertTrue(ServerRequestDialog.validForm(schema, JsonParser.parseString("{\"count\":2,\"name\":\"a\"}")));
        assertFalse(ServerRequestDialog.validForm(schema, JsonParser.parseString("{\"count\":2.5}")));
        assertFalse(ServerRequestDialog.validForm(schema, JsonParser.parseString("{\"count\":4}")));
        assertFalse(ServerRequestDialog.validForm(schema, JsonParser.parseString("{}")));
        assertFalse(ServerRequestDialog.validForm(schema, JsonParser.parseString("{\"count\":2,\"name\":\"c\"}")));
        schema.getAsJsonObject("properties").getAsJsonObject("count").addProperty("multipleOf", 2);
        assertFalse(ServerRequestDialog.supportedSchema(schema));
    }
}
