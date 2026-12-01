package org.agty.aiassistant.ui;

import com.google.gson.*;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.*;

class ApprovalFormTest {
    private static JsonObject commandRequest() {
        return JsonParser.parseString("""
                {"kind":"command","threadId":"private-thread","turnId":"private-turn",
                 "reason":"Разрешить чтение исходников вне песочницы?",
                 "command":"/usr/bin/bash -lc \\"rg -n 'Не оплачен' app/src; cat AGENTS.md\\"",
                 "cwd":"/project/android",
                 "availableDecisions":["accept",{"acceptWithExecpolicyAmendment":{
                    "execpolicy_amendment":["rg","-n","Не оплачен","app/src"]}},"cancel"]}
                """).getAsJsonObject();
    }

    @Test void presentsReadableOperationAndOnlyServerDecisionsWithoutPreselectingAGrant() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var params = commandRequest();
            var form = new ApprovalForm(params, true);
            assertNull(form.response());
            var all = descendants(form);
            String visible = String.join("\n", all.stream().filter(c -> c instanceof JTextArea && c.isVisible())
                    .map(c -> ((JTextArea) c).getText()).toList());
            assertTrue(visible.contains("Причина:\nРазрешить чтение исходников вне песочницы?"));
            assertTrue(visible.contains("Команда:\n" + params.get("command").getAsString()));
            assertTrue(visible.contains("Рабочая папка:\n/project/android"));
            assertTrue(visible.contains("rg\n-n\nНе оплачен\napp/src"));
            assertFalse(visible.contains("private-thread"));
            assertFalse(visible.contains("execpolicy_amendment"));
            var buttons = all.stream().filter(c -> c instanceof JRadioButton).map(c -> (JRadioButton) c).toList();
            assertEquals(3, buttons.size());
            for (int i = 0; i < buttons.size(); i++) {
                buttons.get(i).doClick();
                assertEquals(params.getAsJsonArray("availableDecisions").get(i), form.response().get("decision"));
            }
            buttons.get(1).doClick();
            form.response().getAsJsonObject("decision").addProperty("mutated", true);
            assertEquals(params.getAsJsonArray("availableDecisions").get(1), form.response().get("decision"));
            var details = all.stream().filter(c -> "approval-technical-details".equals(c.getName())).findFirst().orElseThrow();
            assertFalse(details.isVisible());
            all.stream().filter(c -> c instanceof JCheckBox).map(c -> (JCheckBox) c).findFirst().orElseThrow().doClick();
            assertTrue(details.isVisible());
        });
    }

    @Test void untrustedCommandStaysPlainTextAndUnsupportedChoicesCannotGrant() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var params = commandRequest();
            String command = "<html><img src='https://example.invalid/tracking'>";
            params.addProperty("command", command);
            params.add("availableDecisions", JsonParser.parseString("[\"unknownFutureAllow\"]"));
            var form = new ApprovalForm(params, true);
            assertNull(form.response());
            assertTrue(descendants(form).stream().noneMatch(c -> c instanceof JRadioButton));
            var commandArea = descendants(form).stream().filter(c -> c instanceof JTextArea)
                    .map(c -> (JTextArea) c).filter(c -> c.getText().equals("Команда:\n" + command)).findFirst().orElseThrow();
            assertTrue(commandArea.getLineWrap());
            assertNull(commandArea.getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey));
        });
    }

    @Test void networkAndWriteScopeAreVisibleWithoutOpeningTechnicalDetails() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var params = commandRequest();
            params.addProperty("grantRoot", "/project/shared");
            params.add("networkApprovalContext", JsonParser.parseString("{\"host\":\"example.org\",\"protocol\":\"https\"}"));
            var form = new ApprovalForm(params, true);
            String visible = String.join("\n", descendants(form).stream().filter(c -> c instanceof JTextArea && c.isVisible())
                    .map(c -> ((JTextArea) c).getText()).toList());
            assertTrue(visible.contains("Сетевой доступ:\nexample.org (https)"));
            assertTrue(visible.contains("Запрашиваемая область записи:\n/project/shared"));
        });
    }

    private static java.util.List<Component> descendants(Container container) {
        var result = new ArrayList<Component>();
        for (Component component : container.getComponents()) {
            result.add(component);
            if (component instanceof Container child) result.addAll(descendants(child));
        }
        return result;
    }
}
