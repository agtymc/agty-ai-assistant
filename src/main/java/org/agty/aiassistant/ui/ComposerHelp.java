package org.agty.aiassistant.ui;

import com.intellij.util.ui.JBUI;
import javax.swing.*;
import java.awt.*;

/** A compact, dismissible reference next to the composer toolbar. */
final class ComposerHelp {
    private ComposerHelp() { }
    static JPopupMenu menu() {
        var menu = new JPopupMenu();
        var panel = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        panel.setBorder(JBUI.Borders.empty(10, 12));
        var title = new JLabel("Редактор сообщения");
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        panel.add(title, BorderLayout.NORTH);
        var rows = new JPanel(new GridLayout(0, 2, JBUI.scale(16), JBUI.scale(6)));
        String[][] hints = {
            {"Enter / Ctrl+Enter", "Отправить сообщение"},
            {"Shift+Enter", "Новая строка"},
            {"Home / End", "Начало / конец текущей строки"},
            {"Ctrl+Home / Ctrl+End", "Начало / конец всего текста"},
            {"Shift + Home / End", "Выделить до начала / конца строки"},
            {"Ctrl+Shift + Home / End", "Выделить до начала / конца текста"},
            {"Ctrl+Y", "Удалить текущую строку"},
            {"Ctrl+V / Cmd+V", "Вставить текст или изображение"},
            {"↑ / ↓ в пустом поле", "История запросов текущей сессии"},
            {"/", "Показать команды чата"},
            {"F1", "Справка по выделенной команде"},
            {"Escape", "Закрыть список команд"}
        };
        for (var hint : hints) {
            rows.add(new JLabel(hint[0])); rows.add(new JLabel(hint[1]));
        }
        panel.add(rows, BorderLayout.CENTER);
        menu.add(panel);
        return menu;
    }
}
