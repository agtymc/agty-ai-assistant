package org.agty.aiassistant.ui;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.IconLoader;
import com.intellij.util.ui.JBUI;
import com.intellij.ui.components.JBScrollPane;
import javax.swing.*;
import java.awt.*;

final class VoiceDictationDialog extends DialogWrapper {
    private final JPanel content = new JPanel(new CardLayout());
    private final JPanel normal = new JPanel(new BorderLayout(0, 10)), loadingView = new JPanel(new GridBagLayout());
    private final JTextArea original = new JTextArea(10, 48);
    private final JLabel status = PlainText.label(""), recognitionStatus = PlainText.label("");
    private final JButton send = new JButton("Отправить");
    private final Runnable onClose;
    private final JProgressBar microphoneLevel = new JProgressBar(0, 60);
    private final JLabel microphoneStatus = PlainText.label("Микрофон · тишина");
    private final JButton stopDictation = new JButton("Стоп"), clear = new JButton("Очистить");
    private final JLabel warmup = PlainText.label("Прогрев модели… Пожалуйста, подождите.");
    private boolean sent, loading = true, busy, dictationActive, literalMode, changing;
    private final JButton literal = new JButton("Чистая диктовка"), help = new JButton("Помощь");
    private Runnable literalAction = () -> {};
    private final java.util.ArrayDeque<String> appendHistory = new java.util.ArrayDeque<>();
    private record Removal(String before, String after) { }
    private Removal removal;
    private int previewStart = -1;
    private Object previewHighlight;
    private final JLabel transcriptionLabel = PlainText.label("Распознано — можно редактировать:");
    VoiceDictationDialog(Project project, Runnable stopRecognition, Runnable clearText, Runnable submit, Runnable onClose) {
        super(project, false, IdeModalityType.MODELESS); this.onClose = onClose;
        setTitle("Голосовой ввод · AGTY AI Assistant"); setResizable(true);
        var heading = new JLabel("Ассистент", IconLoader.getIcon("/icons/voice-assistant.svg", getClass()), SwingConstants.CENTER);
        heading.setHorizontalTextPosition(SwingConstants.CENTER); heading.setVerticalTextPosition(SwingConstants.BOTTOM);
        heading.setIconTextGap(JBUI.scale(8));
        var header = new JPanel(new BorderLayout(0, JBUI.scale(8))); header.add(heading, BorderLayout.NORTH);
        var meter = new JPanel(new BorderLayout(JBUI.scale(8), 0));
        microphoneLevel.setName("voice-microphone-level");
        microphoneLevel.getAccessibleContext().setAccessibleName("Уровень звука микрофона");
        microphoneLevel.setPreferredSize(JBUI.size(180, 12));
        microphoneStatus.setPreferredSize(JBUI.size(210, 24));
        meter.add(microphoneStatus, BorderLayout.WEST); meter.add(microphoneLevel, BorderLayout.CENTER);
        header.add(meter, BorderLayout.CENTER);
        normal.add(header, BorderLayout.NORTH);
        normal.setName("voice-ready-panel"); loadingView.setName("voice-loading-panel");
        var warming = new JPanel(); warming.setLayout(new BoxLayout(warming, BoxLayout.Y_AXIS));
        var assistant = new JLabel("Ассистент", IconLoader.getIcon("/icons/voice-assistant.svg", getClass()), SwingConstants.CENTER);
        assistant.setHorizontalTextPosition(SwingConstants.CENTER); assistant.setVerticalTextPosition(SwingConstants.BOTTOM);
        assistant.setAlignmentX(Component.CENTER_ALIGNMENT); warmup.setAlignmentX(Component.CENTER_ALIGNMENT);
        warmup.setName("voice-warmup");
        warming.add(assistant); warming.add(Box.createVerticalStrut(JBUI.scale(16))); warming.add(warmup);
        loadingView.add(warming); content.add(loadingView, "loading"); content.add(normal, "ready");
        var text = new JPanel(); text.setLayout(new BoxLayout(text, BoxLayout.Y_AXIS));
        original.setLineWrap(true); original.setWrapStyleWord(true); original.setFont(UIManager.getFont("TextArea.font"));
        original.setName("voice-transcription"); original.getAccessibleContext().setAccessibleName("Распознанная речь");
        original.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent event) { edited(); }
            public void removeUpdate(javax.swing.event.DocumentEvent event) { edited(); }
            public void changedUpdate(javax.swing.event.DocumentEvent event) { }
        });
        text.add(transcriptionLabel); text.add(new JBScrollPane(original));
        normal.add(text, BorderLayout.CENTER);
        var bottom = new JPanel(new BorderLayout(0, 6));
        var statuses = new JPanel(new GridLayout(0, 1, 0, JBUI.scale(4)));
        recognitionStatus.setName("voice-recognition-status");
        statuses.add(recognitionStatus); statuses.add(status); bottom.add(statuses, BorderLayout.NORTH);
        var buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0));
        stopDictation.setName("voice-stop"); clear.setName("voice-clear"); send.setName("voice-send");
        stopDictation.setToolTipText("Завершить диктовку и сохранить текст. Микрофон будет ждать новую активацию; команда: «Команда стоп».");
        clear.setToolTipText("Очистить текст диктовки; голосовая команда: «Команда очистить».");
        stopDictation.addActionListener(event -> stopRecognition.run()); clear.addActionListener(event -> clearText.run());
        literal.setName("voice-literal-mode"); help.setName("voice-help");
        literal.setToolTipText("Все слова становятся текстом, включая команды. Выход — кнопкой «Стоп».");
        literal.addActionListener(event -> literalAction.run());
        help.addActionListener(event -> new VoiceHelpDialog(project).show());
        buttons.add(literal); buttons.add(stopDictation); buttons.add(clear); buttons.add(send); buttons.add(help); bottom.add(buttons, BorderLayout.SOUTH);
        send.addActionListener(event -> submit.run()); normal.add(bottom, BorderLayout.SOUTH);
        content.setPreferredSize(JBUI.size(700, 500)); init(); loading(true);
    }
    void loading(boolean value) {
        loading = value; ((CardLayout) content.getLayout()).show(content, value ? "loading" : "ready"); updateControls();
        if (value) {
            status("Загрузка и прогрев Whisper. Дождитесь готовности — микрофон пока выключен.");
            microphoneLevel(-96, -38, true);
        }
        content.revalidate(); content.repaint();
    }
    private void updateControls() {
        boolean available = !loading && !busy;
        original.setBackground(dictationActive && !loading
                ? com.intellij.ui.JBColor.namedColor("AGTY.VoiceDictation.activeBackground", new com.intellij.ui.JBColor(0xe8f4ee, 0x253f36))
                : com.intellij.ui.JBColor.namedColor("TextArea.background", com.intellij.ui.JBColor.background()));
        original.setEditable(available && previewStart < 0); stopDictation.setEnabled(available && dictationActive);
        transcriptionLabel.setText(literalMode ? "Чистая диктовка: всё — текст. Выход — кнопкой «Стоп»." : previewStart < 0 ? "Распознано — можно редактировать:" : "Распознаётся… Текущая фраза уточняется.");
        literal.setEnabled(available && !literalMode); clear.setEnabled(available); send.setEnabled(available);
    }
    void microphoneLevel(double decibels, int thresholdDb, boolean paused) {
        if (loading) {
            microphoneLevel.setValue(0); microphoneLevel.setEnabled(false); microphoneStatus.setText("Микрофон · прогрев"); return;
        }
        microphoneLevel.setValue(paused ? 0 : (int) Math.round(Math.max(0, Math.min(60, decibels + 60))));
        boolean speaking = !paused && decibels >= thresholdDb;
        microphoneLevel.setForeground(speaking ? new com.intellij.ui.JBColor(new Color(70, 145, 95), new Color(90, 165, 115)) : UIManager.getColor("ProgressBar.foreground"));
        microphoneLevel.setEnabled(!paused);
        microphoneStatus.setText(paused ? "Микрофон · пауза" : speaking ? "Микрофон · слышу речь" : "Микрофон · тишина");
    }
    void preview(String text) {
        discardPreview();
        if (text.isBlank()) return;
        if (original.getText().length() + text.length() + 1 > 20000) { status("Лимит диктовки — 20 000 символов."); return; }
        previewStart = original.getDocument().getLength();
        change(() -> original.append(separator(text) + text));
        try {
            previewHighlight = original.getHighlighter().addHighlight(previewStart, original.getDocument().getLength(),
                    new javax.swing.text.DefaultHighlighter.DefaultHighlightPainter(new com.intellij.ui.JBColor(new Color(198, 224, 212), new Color(59, 95, 80))));
        } catch (javax.swing.text.BadLocationException e) { throw new IllegalStateException(e); }
        original.setCaretPosition(original.getDocument().getLength()); updateControls();
    }
    boolean commitPreview() {
        if (previewStart < 0) return false;
        if (previewHighlight != null) original.getHighlighter().removeHighlight(previewHighlight);
        remember(original.getText().substring(0, previewStart));
        previewHighlight = null; previewStart = -1; updateControls(); return true;
    }
    void discardPreview() {
        if (previewStart < 0) return;
        if (previewHighlight != null) original.getHighlighter().removeHighlight(previewHighlight);
        previewHighlight = null;
        change(() -> original.replaceRange("", previewStart, original.getDocument().getLength()));
        previewStart = -1; updateControls();
    }
    private void edited() { sent = false; if (!changing) { appendHistory.clear(); removal = null; } }
    private void change(Runnable action) { changing = true; try { action.run(); } finally { changing = false; } }
    private String separator(String next) {
        String current = original.getText();
        return current.isEmpty() || Character.isWhitespace(current.charAt(current.length() - 1)) || next.matches("^[,.:;!?].*") ? "" : " ";
    }
    private void remember(String prefix) { appendHistory.addLast(prefix); while (appendHistory.size() > 30) appendHistory.removeFirst(); removal = null; }
    void begin() { discardPreview(); change(() -> original.setText("")); appendHistory.clear(); removal = null; sent = false; }
    void append(String text) { remember(original.getText()); change(() -> original.append(separator(text) + text)); original.setCaretPosition(original.getDocument().getLength()); }
    boolean removeLastPhrase() {
        commitPreview(); if (appendHistory.isEmpty()) return false;
        String before = original.getText(), after = appendHistory.removeLast();
        change(() -> original.setText(after)); removal = new Removal(before, after); return true;
    }
    boolean undoRemoval() {
        if (removal == null || !original.getText().equals(removal.after())) return false;
        var last = removal; remember(last.after()); change(() -> original.setText(last.before())); return true;
    }
    void insertFormatting(String value) {
        commitPreview(); removal = null;
        String current = original.getText().replaceFirst("[ \t]+$", "");
        if (!value.contains("\n")) current = current.replaceFirst("[.,:;!?]+$", "");
        String formatted = current + value;
        change(() -> original.setText(formatted)); original.setCaretPosition(original.getDocument().getLength());
    }
    void literalAction(Runnable action) { literalAction = action; }
    void literalMode(boolean value) { literalMode = value; updateControls(); }
    String text() { return original.getText(); }
    String draft() { return sent ? "" : original.getText(); }
    void dictating(boolean value) { dictationActive = value; updateControls(); }
    void busy(boolean value) { busy = value; updateControls(); }
    void recognition(String text) { recognitionStatus.setText(text); }
    void recognitionModel(String model, String device) {
        recognitionStatus.setToolTipText("Модель: " + model + "; устройство: " + device);
    }
    void status(String text) { status.setText(text); }
    void sent() { begin(); literalMode(false); dictating(false); sent = true; }
    @Override protected JComponent createCenterPanel() { return content; }
    @Override public JComponent getPreferredFocusedComponent() { return original; }
    @Override public void doCancelAction() { onClose.run(); }
    @Override protected Action[] createActions() { setCancelButtonText("Отмена"); getCancelAction().putValue(Action.SHORT_DESCRIPTION, "Выключить микрофон и закрыть. Неотправленный текст сохраняется в черновике чата."); return new Action[]{getCancelAction()}; }
}
