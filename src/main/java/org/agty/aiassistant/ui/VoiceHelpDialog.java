package org.agty.aiassistant.ui;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import org.agty.aiassistant.settings.SpeechSettings;
import javax.swing.*;

final class VoiceHelpDialog extends DialogWrapper {
    private final JTextArea text = new JTextArea();
    VoiceHelpDialog(Project project) {
        super(project, false, IdeModalityType.MODELESS); setTitle("Голосовой ввод — помощь"); setResizable(true);
        var settings = SpeechSettings.getInstance().getState();
        text.setText(instructions(settings.wakePhrase, settings.sendPhrase)); text.setEditable(false);
        text.setLineWrap(true); text.setWrapStyleWord(true); text.setCaretPosition(0);
        text.getAccessibleContext().setAccessibleName("Правила голосовых команд"); init();
    }
    static String instructions(String wake, String send) {
        return "НАЧАЛО И ОСТАНОВКА\n"
                + "Включите микрофон и дождитесь прогрева. Скажите «" + wake + "» отдельной фразой после паузы. Фон поля станет выделенным.\n"
                + "В обычном режиме: «Команда стоп» или «Команда пауза» сохраняет текст и останавливает диктовку; «" + wake + "» или «Команда продолжить» возобновляет её.\n\n"
                + "КАК ОТЛИЧИТЬ КОМАНДУ ОТ ТЕКСТА\n"
                + "Действие выполняется только по завершённой отдельной фразе «Команда …». Не соединяйте команду с предложением. Пунктуация Whisper сама по себе не считается границей команды.\n"
                + "«Добавь кнопку отправить» и «Ассистент должен обработать команду стоп» — обычный текст. Во время диктовки даже отдельные «Стоп», «Очистить», «Ассистент» записываются как текст.\n"
                + "«Буквально команда отправить» вставляет слова «команда отправить» без выполнения действия.\n\n"
                + "КОМАНДЫ\n"
                + "Команда " + send + " — отправить текст в чат, а если он занят — в очередь.\n"
                + "Команда в очередь — передать в очередь чата; свободный чат начнёт обработку сразу.\n"
                + "Команда вставить в редактор — добавить текст в поле запроса без отправки, сохранив ручной черновик.\n"
                + "Команда очистить — удалить всю диктовку.\n"
                + "Команда убери последнюю фразу — удалить последний распознанный фрагмент.\n"
                + "Команда отмени удаление — восстановить удалённый фрагмент, если текст после удаления не изменялся.\n"
                + "Команда новая строка / команда новый абзац — вставить перенос строки / пустую строку.\n"
                + "Команда запятая / команда точка / команда двоеточие — поставить соответствующий знак.\n"
                + "Команда прикрепить текущий файл — добавить открытый файл к контексту следующего запроса с учётом исключений проекта.\n"
                + "Команда отмена — выключить микрофон и закрыть окно, сохранив черновик.\n\n"
                + "ЧИСТАЯ ДИКТОВКА\n"
                + "Нажмите «Чистая диктовка». Все фразы, включая «Команда отправить», «Буквально» и «Ассистент», записываются дословно. Голосовые команды отключены. Выход — кнопкой «Стоп»; текст сохраняется, фон становится обычным. Кнопки отправки, очистки и отмены остаются доступны.\n\n"
                + "ОТПРАВКА И ПРЕДВАРИТЕЛЬНЫЙ ТЕКСТ\n"
                + "Перед передачей текста сначала распознаётся захваченный остаток аудио. Дополнительной коррекции Codex нет. После успешной передачи поле очищается; при ошибке текст остаётся. Предварительная часть уточняется Whisper и временно не редактируется.\n";
    }
    @Override protected JComponent createCenterPanel() { var pane = new JBScrollPane(text); pane.setPreferredSize(JBUI.size(680, 560)); return pane; }
    @Override public JComponent getPreferredFocusedComponent() { return text; }
    @Override protected Action[] createActions() { setCancelButtonText("Закрыть"); return new Action[]{getCancelAction()}; }
}
