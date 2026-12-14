package org.agty.aiassistant.ui;

import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.fileTypes.FileTypes;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.testFramework.TestApplicationManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import java.util.HashSet;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;

class CodeHighlightingTest {
    @BeforeAll static void setup() { TestApplicationManager.getInstance(); }

    @Test void highlightsLanguagesBundledWithTheCurrentIde() {
        String[][] examples = {
                {"java", "java", "public class Demo { String text = \"hello\"; // comment\n}"},
                {"golang", "go", "package main\nfunc main() { println(\"hello\") } // comment"},
                {"python", "py", "def hello():\n    return \"hello\" # comment"},
                {"php", "php", "<?php function hello() { return \"hello\"; } // comment"},
                {"json", "json", "{\"name\": \"hello\", \"count\": 42}"}
        };
        int supported = 0;
        for (var example : examples) {
            var type = FileTypeManager.getInstance().getFileTypeByExtension(example[1]);
            if (type == FileTypes.UNKNOWN || type == FileTypes.PLAIN_TEXT) continue;
            supported++;
            String html = CodeHighlighting.html(ProjectManager.getInstance().getDefaultProject(), example[0], example[2]);
            var colors = new HashSet<String>();
            var matcher = Pattern.compile("color=\"(#[a-f0-9]+)\"").matcher(html);
            while (matcher.find()) colors.add(matcher.group(1));
            assertTrue(colors.size() > 1, "Missing syntax colors for " + example[0] + ": " + html);
        }
        assertTrue(supported > 0, "At least one bundled syntax highlighter must be tested");
    }

    @Test void unknownLanguagePreservesAndEscapesCode() {
        String code = "<unknown> & \"text\"\n    next line";
        String html = CodeHighlighting.html(ProjectManager.getInstance().getDefaultProject(), "agty-unknown-language", code);
        assertEquals(MarkdownRenderer.escape(code), html);
    }
}
