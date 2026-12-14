package org.agty.aiassistant.ui;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MarkdownRendererTest {
    @Test void userTextPreservesLineBreaksTabsAndIndentation() {
        String message = "строка 1\n\t  строка 2 <tag>";
        assertEquals("строка 1<br><span class=\"agty-tab\" data-agty-tab=\"9\">&#160;&#160;&#160;&#160;</span>&#160;&#160;строка 2 &lt;tag&gt;",
                MarkdownRenderer.userText(message, false));
        assertEquals("строка 1\n\t  строка 2 &lt;tag&gt;", MarkdownRenderer.userText(message, true));
    }
    @Test void userMessageWrapsAtWordBoundariesInSwing() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            String message = "Проверяем обычный перенос длинного сообщения между словами";
            var pane = new javax.swing.JEditorPane("text/html", "<html><body>"
                    + MarkdownRenderer.userText(message, false) + "</body></html>");
            pane.setSize(180, 2000);
            try {
                String visible = pane.getDocument().getText(0, pane.getDocument().getLength());
                int position = 0;
                for (String word : message.split(" ")) {
                    int start = visible.indexOf(word, position);
                    assertTrue(start >= 0);
                    assertEquals(pane.modelToView2D(start).getY(), pane.modelToView2D(start + word.length() - 1).getY(),
                            "Word split across lines: " + word);
                    position = start + word.length();
                }
                assertTrue(pane.modelToView2D(visible.indexOf("словами")).getY()
                        > pane.modelToView2D(visible.indexOf("Проверяем")).getY());
            } catch (javax.swing.text.BadLocationException e) { throw new AssertionError(e); }
        });
    }
    private MarkdownRenderer renderer() { return new MarkdownRenderer((lang, text) -> MarkdownRenderer.escape(text)); }
    @Test void rendersMarkdownAndKeepsCopyTextUnchanged() {
        var r = renderer();
        String code = "public void run() { a < b; }\n";
        String html = r.render("## Title\n\n**Bold** and `File.java:42`\n\n```java\n" + code + "```\n\n|A|B|\n|-|-|\n|1|2|");
        assertTrue(html.contains("<h2>Title</h2>"));
        assertTrue(html.contains("<strong>Bold</strong>"));
        assertTrue(html.contains("<table>"));
        assertTrue(html.contains("a&#160;&lt;&#160;b"));
        assertTrue(r.actions().values().contains(new MarkdownRenderer.Action("copy", code)));
        assertTrue(r.actions().values().contains(new MarkdownRenderer.Action("open", "File.java:42")));
    }
    @Test void strikethroughPreservesNestedMarkupInBothRenderers() {
        var renderer = renderer();
        assertTrue(renderer.render("~~**старое**~~").contains("<strike><strong>старое</strong></strike>"));
        renderer.browser(true);
        assertTrue(renderer.render("~~**старое**~~").contains("<del><strong>старое</strong></del>"));
    }
    @Test void disablesHtmlAndDoesNotLoadImages() {
        var r = renderer();
        String html = r.render("<script>alert(1)</script>\n\n![tracking](https://example.org/pixel)\n\n[x](javascript:alert(1))");
        assertFalse(html.contains("<script>"));
        assertFalse(html.contains("<img"));
        assertFalse(html.contains("href=\"javascript:"));
        assertTrue(html.contains("&lt;script&gt;"));
    }
    @Test void supportsIncompleteFencesAndSourceLinks() {
        var r = renderer();
        assertTrue(r.render("```java\nclass A {").contains("class=\"codeblock\""));
        r.render("[method](src/A.java#L42)");
        assertTrue(r.actions().values().contains(new MarkdownRenderer.Action("open", "src/A.java#L42")));
        r.reset();
        assertTrue(r.actions().isEmpty());
    }
}
