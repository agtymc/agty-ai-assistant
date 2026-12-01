package org.agty.aiassistant.ui;

import com.google.gson.*;
import javax.swing.*;
import java.awt.*;

/** Server-provided operation and decisions are plain text; no grant is preselected. */
final class ApprovalForm extends JPanel {
    private final ButtonGroup selection = new ButtonGroup();
    private final java.util.List<ApprovalDecisions.Choice> choices;

    ApprovalForm(JsonObject params, boolean command) {
        super(new BorderLayout());
        choices = ApprovalDecisions.choices(params, command);
        JPanel body = ServerRequestDialog.questionPanel();
        add(body, BorderLayout.NORTH);
        String heading = !command ? "Codex запрашивает разрешение на изменение файлов."
                : text(params, "kind").equals("writeStdin") ? "Codex запрашивает разрешение на ввод в выполняющийся процесс."
                : text(params, "kind").equals("humanCommand") ? "Codex запрашивает подтверждение операции."
                : "Codex запрашивает разрешение на выполнение команды.";
        body.add(ServerRequestDialog.wrappedText(heading));
        field(body, "Причина", text(params, "reason"));
        field(body, "Рабочая папка", text(params, "cwd"));
        field(body, "Команда", text(params, "command"));
        field(body, "Запрашиваемая область записи", text(params, "grantRoot"));
        field(body, "Среда выполнения", text(params, "environmentId"));
        if (params.has("networkApprovalContext") && params.get("networkApprovalContext").isJsonObject()) {
            var network = params.getAsJsonObject("networkApprovalContext");
            field(body, "Сетевой доступ", text(network, "host") + " (" + text(network, "protocol") + ")");
        }
        body.add(ServerRequestDialog.wrappedText("Выберите решение:"));
        if (choices.isEmpty()) body.add(ServerRequestDialog.wrappedText(
                "Сервер не предоставил поддерживаемых решений. Можно ответить позже или закрыть окно."));
        for (int i = 0; i < choices.size(); i++) {
            var choice = choices.get(i);
            JRadioButton button = new JRadioButton(Integer.toString(i + 1));
            button.setName("approval-choice-" + i);
            button.setActionCommand(Integer.toString(i));
            button.getAccessibleContext().setAccessibleName(choice.label());
            selection.add(button);
            JPanel row = new JPanel(new BorderLayout(8, 0));
            row.add(button, BorderLayout.WEST);
            JTextArea explanation = ServerRequestDialog.wrappedText(choice.label() + "\n" + choice.description());
            explanation.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override public void mouseClicked(java.awt.event.MouseEvent event) { button.doClick(); }
            });
            row.add(explanation, BorderLayout.CENTER);
            body.add(row);
        }
        JCheckBox detailsToggle = PlainText.checkBox("Служебные сведения", false);
        JTextArea details = ServerRequestDialog.wrappedText(new GsonBuilder().setPrettyPrinting().create().toJson(params));
        details.setName("approval-technical-details");
        details.setVisible(false);
        detailsToggle.addActionListener(event -> { details.setVisible(detailsToggle.isSelected()); body.revalidate(); body.repaint(); });
        body.add(detailsToggle);
        body.add(details);
    }

    JsonObject response() {
        var selected = selection.getSelection();
        return selected == null ? null : choices.get(Integer.parseInt(selected.getActionCommand())).response();
    }

    private static void field(JPanel body, String title, String value) {
        if (!value.isBlank()) body.add(ServerRequestDialog.wrappedText(title + ":\n" + value));
    }
    private static String text(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }
}
