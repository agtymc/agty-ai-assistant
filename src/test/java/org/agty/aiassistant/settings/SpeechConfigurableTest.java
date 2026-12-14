package org.agty.aiassistant.settings;

import com.intellij.testFramework.TestApplicationManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.*;
import static org.junit.jupiter.api.Assertions.*;

class SpeechConfigurableTest {
    @BeforeAll static void setup() { TestApplicationManager.getInstance(); }
    @Test void savesWhisperSettingsWithoutCorrectionControlsAndRejectsInvalidPython() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var settings = SpeechSettings.getInstance(); var previous = settings.getState(); settings.loadState(new SpeechSettings.Data());
            var ui = new SpeechConfigurable();
            try {
                var panel = ui.createComponent(); assertFalse(ui.isModified());
                var python = (com.intellij.openapi.ui.TextFieldWithBrowseButton) named(panel, "speech-python");
                var whisper = (JTextField) named(panel, "speech-whisper-model");
                assertNull(named(panel, "speech-correction-model"));
                python.setText("python3 -m package"); assertTrue(ui.isModified());
                assertThrows(com.intellij.openapi.options.ConfigurationException.class, ui::apply);
                assertEquals("small", settings.getState().whisperModel);
                python.setText("python3"); whisper.setText("large-v3-turbo");
                assertDoesNotThrow(ui::apply); assertFalse(ui.isModified());
                assertEquals("large-v3-turbo", settings.getState().configuration().whisperModel());
                assertFalse(((JCheckBox) named(panel, "speech-download")).isSelected());
                whisper.setText("changed"); ui.reset(); assertEquals("large-v3-turbo", whisper.getText());
            } finally { ui.disposeUIResources(); settings.loadState(previous); }
        });
    }
    @Test void residentModelServiceIsCreatedOnceWithoutStartingAWorker() {
        var first = org.agty.aiassistant.core.WhisperModelService.getInstance();
        assertSame(first, org.agty.aiassistant.core.WhisperModelService.getInstance());
        assertFalse(first.isWarm(new SpeechSettings.Data().configuration()));
    }
    @Test void upgradesTheOldTypoButPreservesCustomSendCommands() {
        var settings = new SpeechSettings();
        var old = new SpeechSettings.Data(); old.sendPhrase = " ОТРАВИТЬ! "; settings.loadState(old);
        assertEquals("Отправить", settings.getState().sendPhrase);
        var custom = new SpeechSettings.Data(); custom.sendPhrase = "Готово"; settings.loadState(custom);
        assertEquals("Готово", settings.getState().sendPhrase);
        assertEquals("Отправить", new SpeechSettings.Data().sendPhrase);
    }

    @Test void oldCorrectionSettingsAreIgnoredWhenReadingSavedState() {
        var state = new org.jdom.Element("state");
        for (String[] option : new String[][]{{"provider", "codex"}, {"model", "old-model"}, {"correctionSeconds", "90"}, {"whisperModel", "large-v3-turbo"}})
            state.addContent(new org.jdom.Element("option").setAttribute("name", option[0]).setAttribute("value", option[1]));
        var loaded = com.intellij.util.xmlb.XmlSerializer.deserialize(state, SpeechSettings.Data.class);
        assertEquals("large-v3-turbo", loaded.configuration().whisperModel());
        var stored = com.intellij.util.xmlb.XmlSerializer.serialize(loaded);
        assertTrue(stored.getChildren().stream().noneMatch(option -> java.util.Set.of("provider", "model", "correctionSeconds").contains(option.getAttributeValue("name"))));
    }
    private static Component named(Component component, String name) {
        if (name.equals(component.getName())) return component;
        if (component instanceof Container container) for (var child : container.getComponents()) {
            var value = named(child, name); if (value != null) return value;
        }
        return null;
    }
}
