package org.agty.aiassistant.core;

import com.google.gson.JsonObject;
import org.agty.aiassistant.chat.ChatEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CodexCompatibilityTest {
    @Test void diagnosticVersionDoesNotRetainAnEarlierVersionIfTheFormatChanges() {
        String binary = "codex-fixture";
        CodexCompatibility.recordServerVersion(binary, "agty_codex/1.4.0-rc.1+dev (Linux)");
        assertEquals("1.4.0-rc.1+dev", CodexCompatibility.observed(binary));
        CodexCompatibility.recordServerVersion(binary, "unknown format");
        assertEquals("неизвестна", CodexCompatibility.observed(binary));
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void updatedCliServesItsOwnModelsCommandsAndChat(@TempDir Path directory) throws Exception {
        Path wrapper = directory.resolve("updated codex");
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Files.writeString(wrapper, """
                #!/bin/sh
                case "$1" in
                  --version) echo 'codex-cli 1.4.0-rc.1' ;;
                  app-server) exec %s -cp %s %s model ;;
                  *) exit 1 ;;
                esac
                """.formatted(shellQuote(java), shellQuote(System.getProperty("fixture.classes")), RpcFixture.class.getName()));
        assertTrue(wrapper.toFile().setExecutable(true));
        String binary = wrapper.toString();
        try (var pool = new CodexConnectionPool()) {
            var models = pool.models(binary, directory);
            assertEquals(List.of("engine-a", "engine-b"), models.stream().map(CodexModels.Model::model).toList());
            assertEquals("1.4.0-rc.1", CodexCompatibility.observed(binary));
            assertTrue(pool.call(binary, directory, false, "fixture/pid", new JsonObject()).has("pid"));
            var model = models.getLast();
            var request = new CodexChatProvider(binary, pool).newRequest("", false, model.model(), model.defaultEffort());
            var events = new ArrayList<ChatEvent>();
            request.run(directory, "test", events::add);
            assertEquals(ChatEvent.Kind.DONE, events.getLast().kind());
        }
    }

    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }
}
