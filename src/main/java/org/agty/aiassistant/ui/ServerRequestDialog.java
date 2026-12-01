package org.agty.aiassistant.ui;

import com.google.gson.*;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.DialogWrapper;
import java.awt.*;
import javax.swing.*;
import java.util.*;

/** Explicit user answers only. Closing a dialog leaves the request pending. */
final class ServerRequestDialog {
    static JsonObject answer(Project project, JsonObject request) {
        String method = request.get("method").getAsString();
        JsonObject params = request.getAsJsonObject("params");
        if (method.equals("item/tool/requestUserInput")) return questions(project, params);
        if (method.equals("mcpServer/elicitation/request")) return elicitation(project, params);
        if (method.equals("item/permissions/requestApproval")) {
            int choice = Messages.showDialog(project, "Дополнительные права на этот turn:\n" + params.get("permissions")
                    + "\nПричина: " + text(params, "reason"), "Дополнительные права Codex",
                    new String[]{"Разрешить на этот turn", "Отказать", "Ответить позже"}, 2, Messages.getQuestionIcon());
            if (choice < 0 || choice == 2) return null;
            JsonObject result = new JsonObject(); result.addProperty("scope", "turn");
            result.add("permissions", choice == 0 ? params.get("permissions").deepCopy() : new JsonObject()); return result;
        }
        boolean command = method.equals("item/commandExecution/requestApproval");
        var form = new ApprovalForm(params, command);
        RequestDialog dialog = new RequestDialog(project, command ? "Разрешение на запуск команды" : "Разрешение на изменение файлов",
                form, "Отправить решение") {
            @Override protected void doOKAction() {
                if (form.response() == null) { setErrorText("Выберите решение."); return; }
                super.doOKAction();
            }
        };
        return dialog.showAndGet() ? form.response() : null;
    }

    private static JsonObject questions(Project project, JsonObject params) {
        JPanel form = questionPanel();
        Map<String, JComponent> fields = new LinkedHashMap<>();
        for (var element : params.getAsJsonArray("questions")) {
            var question = element.getAsJsonObject();
            form.add(wrappedText(text(question, "question")));
            JComponent field = questionField(question);
            form.add(field); fields.put(text(question, "id"), field);
        }
        try {
            RequestDialog dialog = new RequestDialog(project, "Вопросы Codex", form) {
                @Override protected void doOKAction() {
                    if (fields.values().stream().anyMatch(field -> field instanceof QuestionChoices choices
                            ? choices.value().isBlank() : ((JTextField) field).getDocument().getLength() == 0)) {
                        setErrorText("Ответьте на каждый вопрос.");
                        return;
                    }
                    super.doOKAction();
                }
            };
            if (!dialog.showAndGet()) return null;
            JsonObject answers = new JsonObject();
            for (var pair : fields.entrySet()) {
                String value;
                if (pair.getValue() instanceof JPasswordField password) {
                    char[] secret = password.getPassword();
                    try { value = new String(secret); } finally { Arrays.fill(secret, '\0'); }
                } else value = pair.getValue() instanceof QuestionChoices choices ? choices.value()
                        : ((JTextField) pair.getValue()).getText();
                if (value.isBlank()) return null;
                JsonArray values = new JsonArray(); values.add(value); JsonObject answer = new JsonObject(); answer.add("answers", values);
                answers.add(pair.getKey(), answer);
            }
            JsonObject result = new JsonObject(); result.add("answers", answers); return result;
        } finally {
            fields.values().forEach(field -> { if (field instanceof JPasswordField password) password.setText(""); });
        }
    }
    static JComponent questionField(JsonObject question) {
        if (question.has("isSecret") && question.get("isSecret").getAsBoolean()) return new JPasswordField(40);
        if (question.has("options") && question.get("options").isJsonArray()) {
            return new QuestionChoices(question);
        }
        return new JTextField(40);
    }
    /** Width follows the viewport; tall forms scroll instead of moving the dialog buttons off screen. */
    static JPanel questionPanel() {
        JPanel panel = new JPanel(new GridBagLayout()) {
            @Override public Component add(Component component) {
                GridBagConstraints constraints = new GridBagConstraints();
                constraints.gridx = 0; constraints.gridy = getComponentCount();
                constraints.weightx = 1; constraints.fill = GridBagConstraints.HORIZONTAL;
                constraints.anchor = GridBagConstraints.NORTHWEST;
                constraints.insets = new Insets(4, 4, 8, 4);
                super.add(component, constraints);
                return component;
            }
        };
        return panel;
    }

    static JTextArea wrappedText(String text) {
        JTextArea area = new JTextArea(text);
        area.setEditable(false); area.setLineWrap(true); area.setWrapStyleWord(true);
        area.setOpaque(false); area.setColumns(50);
        area.setMinimumSize(new Dimension(0, 20));
        return area;
    }

    static final class QuestionChoices extends JPanel {
        private final ButtonGroup group = new ButtonGroup();
        private final JTextField other = new JTextField(40);
        QuestionChoices(JsonObject question) {
            super(new BorderLayout());
            JPanel options = questionPanel();
            int number = 0;
            for (var element : question.getAsJsonArray("options")) {
                JsonObject option = element.getAsJsonObject();
                String label = text(option, "label");
                JRadioButton button = new JRadioButton(Integer.toString(++number));
                button.setActionCommand(label);
                button.getAccessibleContext().setAccessibleName(label);
                group.add(button);
                JPanel row = new JPanel(new BorderLayout(8, 0));
                row.add(button, BorderLayout.WEST);
                String description = text(option, "description");
                JTextArea detail = wrappedText(label + (description.isBlank() ? "" : "\n" + description));
                detail.addMouseListener(new java.awt.event.MouseAdapter() {
                    @Override public void mouseClicked(java.awt.event.MouseEvent event) { button.doClick(); }
                });
                row.add(detail, BorderLayout.CENTER);
                options.add(row);
            }
            if (question.has("isOther") && question.get("isOther").getAsBoolean()) {
                JRadioButton button = new JRadioButton("Свой ответ");
                button.setActionCommand("other"); group.add(button);
                JPanel row = new JPanel(new BorderLayout(8, 0));
                row.add(button, BorderLayout.WEST); row.add(other, BorderLayout.CENTER);
                other.addFocusListener(new java.awt.event.FocusAdapter() {
                    @Override public void focusGained(java.awt.event.FocusEvent event) { button.setSelected(true); }
                });
                options.add(row);
                button.putClientProperty("other", Boolean.TRUE);
            }
            add(options, BorderLayout.NORTH);
        }
        String value() {
            if (group.getSelection() == null) return "";
            for (var buttons = group.getElements(); buttons.hasMoreElements();) {
                AbstractButton button = buttons.nextElement();
                if (button.isSelected()) return Boolean.TRUE.equals(button.getClientProperty("other"))
                        ? other.getText() : button.getActionCommand();
            }
            return "";
        }
    }

    static JScrollPane scrollContent(JComponent content) {
        JPanel container = new FormViewport();
        container.add(content, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(container);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(20);
        scroll.setPreferredSize(new Dimension(720, 460));
        scroll.setMinimumSize(new Dimension(200, 100));
        return scroll;
    }

    private static final class FormViewport extends JPanel implements Scrollable {
        FormViewport() { super(new BorderLayout()); }
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return 20; }
        @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) { return Math.max(20, visible.height - 20); }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    private static class RequestDialog extends DialogWrapper {
        private final JComponent content;
        RequestDialog(Project project, String title, JComponent content) {
            this(project, title, content, "Отправить ответы");
        }
        RequestDialog(Project project, String title, JComponent content, String okText) {
            super(project, true);
            this.content = content;
            setTitle(title); setResizable(true);
            setOKButtonText(okText); setCancelButtonText("Ответить позже"); init();
        }
        @Override protected JComponent createCenterPanel() { return scrollContent(content); }
        @Override protected String getDimensionServiceKey() { return "agty.codex.serverRequest." + getTitle(); }
    }

    private static JsonObject elicitation(Project project, JsonObject params) {
        String mode = text(params, "mode");
        if (mode.equals("url")) {
            int selected = Messages.showDialog(project, "MCP: " + text(params, "serverName") + "\n" + text(params, "message") + "\n" + text(params, "url"),
                    "Авторизация MCP", new String[]{"Открыть браузер", "Подтвердить завершение", "Отказать", "Отменить", "Позже"}, 4, Messages.getQuestionIcon());
            if (selected < 0 || selected == 4) return null;
            if (selected == 0) {
                java.net.URI uri;
                try { uri = org.agty.aiassistant.security.BrowserUrls.requireHttpUrl(text(params, "url")); }
                catch (IllegalArgumentException e) {
                    Messages.showErrorDialog(project, "Недопустимый URL MCP.", "MCP"); return null;
                }
                com.intellij.ide.BrowserUtil.browse(uri.toString()); return null;
            }
            JsonObject result = new JsonObject(); result.addProperty("action", selected == 1 ? "accept" : selected == 2 ? "decline" : "cancel"); return result;
        }
        boolean supported = java.util.Set.of("form", "openai/form", "openaiForm").contains(mode) && params.has("requestedSchema") && supportedSchema(params.getAsJsonObject("requestedSchema"));
        int choice = Messages.showDialog(project, "MCP: " + text(params, "serverName") + "\n" + text(params, "message")
                        + (supported ? "\nСервер просит заполнить форму данных." : "\nЭтот формат пока нельзя принять в плагине."),
                "Запрос MCP", supported ? new String[]{"Заполнить форму", "Отказать", "Отменить", "Позже"}
                        : new String[]{"Отказать", "Отменить", "Позже"}, supported ? 3 : 2, Messages.getQuestionIcon());
        if (choice < 0 || choice == (supported ? 3 : 2)) return null;
        JsonObject result = new JsonObject();
        if (supported && choice == 0) {
            JsonObject content = McpForm.ask(params.getAsJsonObject("requestedSchema"), text(params, "message"));
            if (content == null) return null;
            result.addProperty("action", "accept"); result.add("content", content); return result;
        }
        result.addProperty("action", choice == (supported ? 1 : 0) ? "decline" : "cancel"); return result;
    }
    static boolean supportedSchema(JsonObject schema) { return McpForm.supported(schema); }
    static boolean validForm(JsonObject schema, JsonElement content) { return McpForm.valid(schema, content); }
    private static String text(JsonObject object, String key) { return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : ""; }
}
