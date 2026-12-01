package org.agty.aiassistant.ui;

import com.intellij.testFramework.*;
import com.intellij.openapi.util.registry.Registry;
import com.intellij.ui.jcef.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import javax.swing.*;
import java.lang.reflect.Field;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

/** Real JBR/CEF integration; opt in on a host providing a supported native runtime. */
@EnabledIfSystemProperty(named = "jcef.smoke", matches = "true")
@Timeout(60)
class JcefTranscriptTest {
    @Test void updatesKeepUnchangedDomNodesAndSelectionUntilUserCollapsesIt() throws Exception {
        TestApplicationManager.getInstance();
        var sdkExtensions = java.nio.file.Path.of(com.intellij.openapi.application.PathManager.getHomePath(), "jbr", "lib", "extensions");
        boolean extensionsExisted = java.nio.file.Files.exists(sdkExtensions, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        Registry.get("ide.browser.jcef.enabled").setValue(true);
        Registry.get("ide.browser.jcef.headless.enabled").setValue(true);
        // This isolated test runtime must not compete with the user's IDE for GPU resources.
        Registry.get("ide.browser.jcef.gpu.disable").setValue(true);
        assertTrue(JBCefApp.isSupported(), "JBR must provide JCEF");
        var view = new AtomicReference<BrowserTranscript>();
        var result = new LinkedBlockingQueue<String>();
        var bridge = new AtomicReference<JBCefJSQuery>();
        var nativeBrowser = new AtomicReference<JBCefBrowser>();
        SwingUtilities.invokeAndWait(() -> {
            var transcript = new BrowserTranscript(value -> {}, true); view.set(transcript);
            try { Field field = BrowserTranscript.class.getDeclaredField("browser"); field.setAccessible(true); nativeBrowser.set((JBCefBrowser) field.get(transcript)); }
            catch (Exception e) { throw new AssertionError(e); }
            var query = JBCefJSQuery.create((JBCefBrowserBase) nativeBrowser.get()); bridge.set(query);
            query.addHandler(value -> { result.add(value); return new JBCefJSQuery.Response(""); });
            nativeBrowser.get().getCefBrowser().createImmediately();
            transcript.update(page("original"), false);
        });
        try {
            assertEquals("ready", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "document.querySelector('[data-entry-id=one]')?'ready':'loading'", "ready"));
            assertEquals("original", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "(()=>{window.saved=document.querySelector('[data-entry-id=one]');const s=getSelection(),r=document.createRange();r.selectNodeContents(saved);s.removeAllRanges();s.addRange(r);return s.toString()})()", null));
            SwingUtilities.invokeAndWait(() -> view.get().update(page("changed"), false));
            assertEquals("true:original", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "(window.saved===document.querySelector('[data-entry-id=one]'))+':'+getSelection().toString()", null));
            evaluate(nativeBrowser.get(), bridge.get(), result, "(getSelection().removeAllRanges(),'collapsed')", null);
            assertEquals("changed", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "document.querySelector('[data-entry-id=one]').textContent", "changed"));
            assertEquals("true", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "(window.stable=document.querySelector('[data-entry-id=two]'),true)", null));
            SwingUtilities.invokeAndWait(() -> view.get().update(page("final"), false));
            assertEquals("true", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "window.stable===document.querySelector('[data-entry-id=two]')", null));
            assertEquals("final", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "document.querySelector('[data-entry-id=one]').textContent", "final"));
            assertEquals("true", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "(()=>{window.crossFirst=document.querySelector('[data-entry-id=one]');window.crossLast=document.querySelector('[data-entry-id=two]');"
                            + "const s=getSelection(),r=document.createRange();r.setStart(crossFirst.firstChild,1);r.setEnd(crossLast.firstChild,3);"
                            + "s.removeAllRanges();s.addRange(r);window.crossSelection=s.toString();return !s.isCollapsed&&r.commonAncestorContainer===document.getElementById('chat')})()", null));
            SwingUtilities.invokeAndWait(() -> view.get().update(page("cross-updated").replace(">stable<", ">other<"), false));
            assertEquals("true:true:true:final:stable", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "(window.crossFirst===document.querySelector('[data-entry-id=one]'))+':'"
                            + "+(window.crossLast===document.querySelector('[data-entry-id=two]'))+':'"
                            + "+(getSelection().toString()===window.crossSelection)+':'+crossFirst.textContent+':'+crossLast.textContent", null));
            evaluate(nativeBrowser.get(), bridge.get(), result, "(getSelection().removeAllRanges(),'collapsed')", null);
            assertEquals("cross-updated:other", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "document.querySelector('[data-entry-id=one]').textContent+':'+document.querySelector('[data-entry-id=two]').textContent", "cross-updated:other"));
            var initialCopy = copyPage("visible original");
            SwingUtilities.invokeAndWait(() -> view.get().update(initialCopy.html(), false, initialCopy.actions()));
            assertEquals("visible original", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "document.querySelector('[data-entry-id=copy] .content')?.textContent", "visible original"));
            assertEquals("visible original", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "(()=>{const s=getSelection(),r=document.createRange();r.selectNodeContents(document.querySelector('[data-entry-id=copy] .content'));s.removeAllRanges();s.addRange(r);return s.toString()})()", null));
            // Several acknowledged batches, each with coalesced intermediate updates, outlive any two-render history.
            for (int batch = 0; batch < 4; batch++) {
                int first = batch * 12;
                SwingUtilities.invokeAndWait(() -> {
                    for (int i = first; i < first + 12; i++) {
                        var next = copyPage("stream " + i);
                        view.get().update(next.html(), false, next.actions());
                    }
                });
                assertEquals("true", evaluate(nativeBrowser.get(), bridge.get(), result,
                        "window.agtyDeferred.get('copy')?.includes('stream " + (first + 11) + "')", "true"));
                SwingUtilities.invokeAndWait(() -> assertEquals("visible original", view.get().resolveAction(initialCopy.href()).value()));
            }
            assertEquals("visible original", evaluate(nativeBrowser.get(), bridge.get(), result, "getSelection().toString()", null));
            evaluate(nativeBrowser.get(), bridge.get(), result, "(getSelection().removeAllRanges(),'collapsed')", null);
            assertEquals("stream 47", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "document.querySelector('[data-entry-id=copy] .content').textContent", "stream 47"));
            SwingUtilities.invokeAndWait(() -> {
                assertEquals("stream 47", view.get().resolveAction(copyPage("stream 47").href()).value());
                assertNull(view.get().resolveAction("https://agty.invalid/action/unregistered?copy=arbitrary"));
            });
            evaluate(nativeBrowser.get(), bridge.get(), result,
                    "(()=>{const s=getSelection(),r=document.createRange();r.selectNodeContents(document.querySelector('[data-entry-id=copy] .content'));s.removeAllRanges();s.addRange(r);return 'selected'})()", null);
            var obsolete = copyPage("must not reappear");
            SwingUtilities.invokeAndWait(() -> view.get().update(obsolete.html(), false, obsolete.actions()));
            assertEquals("true", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "window.agtyDeferred.get('copy')?.includes('must not reappear')", "true"));
            SwingUtilities.invokeAndWait(() -> {
                view.get().resetScroll();
                view.get().update(page("new chat"), false);
                assertNull(view.get().resolveAction(initialCopy.href()));
                assertNull(view.get().resolveAction(obsolete.href()));
            });
            assertEquals("new chat:true:0", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "document.querySelector('[data-entry-id=one]')?.textContent+':'+getSelection().isCollapsed+':'+window.agtyDeferred.size", "new chat:true:0"));
            StringBuilder cards = new StringBuilder();
            for (int i = 0; i < 1000; i++) cards.append("<div data-entry-id='large-").append(i).append("'>").append("result ".repeat(100)).append("</div>");
            String large = "<html><head><style>body{color:black}</style></head><body>" + cards + "</body></html>";
            long started = System.nanoTime();
            SwingUtilities.invokeAndWait(() -> view.get().update(large, false));
            assertEquals("1000", evaluate(nativeBrowser.get(), bridge.get(), result, "document.getElementById('chat').children.length", "1000"));
            assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(15));
            float previousScale = com.intellij.ui.scale.JBUIScale.scale(1f);
            try {
                for (float scale : new float[]{1f, 1.5f, 2f}) {
                    var expectedSize = new java.util.concurrent.atomic.AtomicInteger();
                    SwingUtilities.invokeAndWait(() -> {
                        com.intellij.ui.scale.JBUIScale.setUserScaleFactor(scale);
                        var appearance = new org.agty.aiassistant.settings.ChatAppearance.Data();
                        expectedSize.set(ChatTypography.font(appearance).getSize());
                        view.get().update("<html><head><style>" + ChatStyles.css(appearance, true)
                                + "</style></head><body><div data-entry-id='font'>Font sample</div></body></html>", false);
                    });
                    assertEquals(expectedSize.get() + "px", evaluate(nativeBrowser.get(), bridge.get(), result,
                            "getComputedStyle(document.body).fontSize", expectedSize.get() + "px"));
                }
            } finally { SwingUtilities.invokeAndWait(() -> com.intellij.ui.scale.JBUIScale.setUserScaleFactor(previousScale)); }
            String png = java.util.Base64.getEncoder().encodeToString(org.agty.aiassistant.history.ClipboardImages.encode(
                    new java.awt.image.BufferedImage(12, 8, java.awt.image.BufferedImage.TYPE_INT_RGB)));
            String imagePage = page("preview<img id='attachment-preview' width='12' height='8' src='data:image/png;base64," + png + "'>");
            SwingUtilities.invokeAndWait(() -> view.get().update(imagePage, false));
            assertEquals("12:8", evaluate(nativeBrowser.get(), bridge.get(), result,
                    "(()=>{const i=document.getElementById('attachment-preview');return i?.complete?i.naturalWidth+':'+i.naturalHeight:'loading'})()", "12:8"));
        } finally { SwingUtilities.invokeAndWait(() -> { bridge.get().dispose(); view.get().dispose(); }); }
        assertTrue(extensionsExisted || java.nio.file.Files.notExists(sdkExtensions, java.nio.file.LinkOption.NOFOLLOW_LINKS),
                "JCEF smoke must not create extensions in the immutable Gradle SDK cache");
    }
    private static String page(String text) {
        return "<html><head><style>body{color:black}</style></head><body><div data-entry-id='one'>" + text + "</div><div data-entry-id='two'>stable</div></body></html>";
    }
    private record CopyPage(String html, String href, java.util.Map<String, MarkdownRenderer.Action> actions) { }
    private static CopyPage copyPage(String text) {
        var renderer = new MarkdownRenderer((language, code) -> code);
        String href = renderer.action("copy", text);
        return new CopyPage("<html><head><style>body{color:black}</style></head><body><div data-entry-id='copy'><span class='content'>"
                + MarkdownRenderer.escape(text) + "</span><a href='" + href + "'>Copy</a></div></body></html>", href, renderer.actions());
    }
    private static final java.util.concurrent.atomic.AtomicInteger sequence = new java.util.concurrent.atomic.AtomicInteger();
    private static String evaluate(JBCefBrowser browser, JBCefJSQuery bridge, BlockingQueue<String> result, String expression, String expected) throws Exception {
        String prefix = sequence.incrementAndGet() + ":";
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        do {
            SwingUtilities.invokeAndWait(() -> browser.getCefBrowser().executeJavaScript(bridge.inject("'" + prefix + "'+String(" + expression + ")"), browser.getCefBrowser().getURL(), 0));
            String value = result.poll(1, TimeUnit.SECONDS);
            if (value != null && value.startsWith(prefix)) {
                value = value.substring(prefix.length());
                if (expected == null || expected.equals(value)) return value;
            }
        } while (System.nanoTime() < deadline);
        throw new AssertionError("CEF did not return expected value: " + expected);
    }
}
