package org.agty.aiassistant.settings;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.util.ui.FormBuilder;
import org.agty.aiassistant.core.WhisperModelService;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.ui.TextBrowseFolderListener;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import javax.swing.*;

public final class SpeechConfigurable implements Configurable {
    private JPanel panel;
    private TextFieldWithBrowseButton python;
    private JTextField whisperModel, wake, send;
    private JComboBox<String> device, compute;
    private JCheckBox download;
    private JSpinner loadTimeout;
    private JComboBox<String> language;
    private JSpinner threshold, silence, timeout;
    private JLabel status;
    private WhisperModelService.Lease checking;
    public String getDisplayName() { return "Голосовой ввод"; }
    public JComponent createComponent() {
        python = new TextFieldWithBrowseButton(); python.setName("speech-python");
        python.addBrowseFolderListener(new TextBrowseFolderListener(new FileChooserDescriptor(true, false, false, false, false, false).withTitle("Выберите Python из окружения с faster-whisper")));
        whisperModel = new JTextField(); whisperModel.setName("speech-whisper-model");
        device = new JComboBox<>(new String[]{"cpu", "cuda", "auto"}); compute = new JComboBox<>(new String[]{"int8", "float16", "float32", "int8_float16", "auto"});
        download = new JCheckBox("Разрешить скачивание выбранной модели, если её нет в кэше"); download.setName("speech-download");
        loadTimeout = spinner(180, 5, 900, 10);
        wake = new JTextField(); send = new JTextField();
        language = new JComboBox<>(new String[]{"ru", "en", "auto"});
        threshold = spinner(-38, -60, -15, 1); silence = spinner(700, 400, 2500, 100);
        timeout = spinner(60, 5, 180, 5);
        status = org.agty.aiassistant.ui.PlainText.label("");
        var check = new JButton("Проверить Whisper");
        check.addActionListener(event -> {
            try {
                var config = data().configuration(); var label = status;
                var client = WhisperModelService.getInstance().acquire(config); checking = client; check.setEnabled(false); label.setText("Проверяю…");
                ApplicationManager.getApplication().executeOnPooledThread(() -> {
                    String result;
                    try (client) { client.ready().get(); result = "Whisper: модель успешно загружена."; }
                    catch (Exception e) { result = "Не удалось загрузить Whisper: " + e.getMessage(); }
                    String text = result;
                    ApplicationManager.getApplication().invokeLater(() -> {
                        if (status != label) return;
                        checking = null; check.setEnabled(true); label.setText(text);
                    }, ModalityState.any());
                });
            } catch (RuntimeException e) { status.setText(e.getMessage()); }
        });
        panel = FormBuilder.createFormBuilder()
                .addLabeledComponent("Python с установленным faster-whisper:", python)
                .addLabeledComponent("Модель Whisper (имя или абсолютный каталог):", whisperModel)
                .addLabeledComponent("Устройство (cpu / cuda / auto):", device)
                .addLabeledComponent("Тип вычислений:", compute).addComponent(download)
                .addComponent(new JLabel("Whisper запускается напрямую. Отдельный сервер не нужен; пакеты Python автоматически не устанавливаются."))
                .addLabeledComponent("Ожидание загрузки модели, с:", loadTimeout)
                .addLabeledComponent("Язык (ru / en / auto):", language)
                .addLabeledComponent("Фраза активации:", wake).addLabeledComponent("Команда отправки:", send)
                .addComponent(new JLabel("Для действий говорите «Команда …» отдельной фразой, например «Команда отправить»."))
                .addComponent(new JLabel("Результат Whisper отправляется прямо в чат или очередь без отдельной коррекции."))
                .addLabeledComponent("Порог голоса, дБ:", threshold).addLabeledComponent("Пауза между фразами, мс:", silence)
                .addLabeledComponent("Ожидание распознавания, с:", timeout)
                .addComponent(check).addComponent(status)
                .addComponent(new JLabel("Микрофон включается только кнопкой в чате. Новые настройки применяются после повторного включения."))
                .addComponentFillVertically(new JPanel(), 0).getPanel();
        reset(); return panel;
    }
    private static JSpinner spinner(int value, int min, int max, int step) { return new JSpinner(new SpinnerNumberModel(value, min, max, step)); }
    private SpeechSettings.Data data() {
        var d = new SpeechSettings.Data(); d.pythonExecutable = python.getText().strip();
        d.whisperModel = whisperModel.getText().strip(); d.device = (String) device.getSelectedItem();
        d.computeType = (String) compute.getSelectedItem(); d.allowDownload = download.isSelected(); d.loadSeconds = (Integer) loadTimeout.getValue();
        d.language = (String) language.getSelectedItem();
        d.wakePhrase = wake.getText(); d.sendPhrase = send.getText();
        d.thresholdDb = (Integer) threshold.getValue(); d.silenceMs = (Integer) silence.getValue();
        d.requestSeconds = (Integer) timeout.getValue(); return d;
    }
    public boolean isModified() { return panel != null && !new com.google.gson.Gson().toJson(data()).equals(new com.google.gson.Gson().toJson(SpeechSettings.getInstance().getState())); }
    public void apply() throws ConfigurationException {
        var d = data();
        try { d.configuration(); } catch (RuntimeException e) { throw new ConfigurationException(e.getMessage()); }
        SpeechSettings.getInstance().loadState(d);
    }
    public void reset() {
        if (panel == null) return;
        var d = SpeechSettings.getInstance().getState(); python.setText(d.pythonExecutable); whisperModel.setText(d.whisperModel);
        device.setSelectedItem(d.device); compute.setSelectedItem(d.computeType); download.setSelected(d.allowDownload); loadTimeout.setValue(d.loadSeconds);
        language.setSelectedItem(d.language);
        wake.setText(d.wakePhrase); send.setText(d.sendPhrase);
        threshold.setValue(d.thresholdDb); silence.setValue(d.silenceMs); timeout.setValue(d.requestSeconds);
    }
    public void disposeUIResources() {
        if (checking != null) { var old = checking; checking = null; old.close(); }
        panel = null; status = null;
    }
}
