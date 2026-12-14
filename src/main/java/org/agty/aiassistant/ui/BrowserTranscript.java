package org.agty.aiassistant.ui;

import com.google.gson.Gson;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.ui.jcef.*;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefLoadHandlerAdapter;
import com.intellij.util.messages.MessageBusConnection;
import javax.swing.*;
import java.util.function.Consumer;

/** Local document only: no remote scripts, images, frames or network connections. */
final class BrowserTranscript implements TranscriptBrowser {
    private final JBCefBrowser browser;
    private final JBCefJSQuery actions;
    private final JBCefJSQuery rendered;
    private final MessageBusConnection health;
    private final Timer startup;
    private final Runnable unavailable;
    private final java.util.concurrent.atomic.AtomicBoolean failed = new java.util.concurrent.atomic.AtomicBoolean();
    private final BrowserRenderState renders = new BrowserRenderState();
    private boolean resetScroll;
    private volatile boolean ready, disposed;
    static TranscriptBrowser createIfAvailable(Consumer<String> activate, Runnable failure) {
        if (ApplicationManager.getApplication().isHeadlessEnvironment()
                || JcefHealth.unhealthy() || !JBCefApp.isSupported()) return null;
        return new BrowserTranscript(activate, false, failure);
    }
    BrowserTranscript(Consumer<String> activate) { this(activate, false); }
    BrowserTranscript(Consumer<String> activate, boolean offscreen) { this(activate, offscreen, () -> {}); }
    private BrowserTranscript(Consumer<String> activate, boolean offscreen, Runnable failure) {
        browser = JBCefBrowser.createBuilder().setOffScreenRendering(offscreen).build();
        try { actions = JBCefJSQuery.create((JBCefBrowserBase) browser); }
        catch (RuntimeException | LinkageError e) { browser.dispose(); throw e; }
        try { rendered = JBCefJSQuery.create((JBCefBrowserBase) browser); }
        catch (RuntimeException | LinkageError e) {
            try { actions.dispose(); } finally { browser.dispose(); }
            throw e;
        }
        unavailable = () -> {
            if (failed.compareAndSet(false, true)) onEdt(failure, ModalityState.any());
        };
        health = ApplicationManager.getApplication().getMessageBus().connect();
        startup = new Timer(15000, e -> unavailable.run());
        startup.setRepeats(false);
        try {
            JcefHealth.subscribe(health, unavailable);
            browser.getJBCefClient().addRequestHandler(new RenderProcessFailureHandler(unavailable), browser.getCefBrowser());
            startup.start();
            actions.addHandler(value -> {
                onEdt(() -> activate.accept(value));
                return new JBCefJSQuery.Response("");
            });
            rendered.addHandler(value -> {
                try {
                    var acknowledgement = com.google.gson.JsonParser.parseString(value).getAsJsonObject();
                    long revision = acknowledgement.get("revision").getAsLong();
                    var keys = new java.util.ArrayList<String>();
                    for (var key : acknowledgement.getAsJsonArray("visible")) {
                        if (key.isJsonPrimitive() && key.getAsJsonPrimitive().isString()) keys.add(key.getAsString());
                    }
                    onEdt(() -> {
                        if (renders.acknowledge(revision, keys)) {
                            startup.stop();
                            try { flush(); } catch (RuntimeException | LinkageError e) { unavailable.run(); }
                        }
                    }, ModalityState.any());
                } catch (RuntimeException ignored) {
                    // Missing/invalid acknowledgements expire through the watchdog, without retrying JCEF.
                }
                return new JBCefJSQuery.Response("");
            });
            browser.getJBCefClient().addLoadHandler(new CefLoadHandlerAdapter() {
                @Override public void onLoadEnd(CefBrowser b, CefFrame frame, int status) {
                    if (frame.isMain()) onEdt(() -> {
                        startup.stop();
                        ready = true;
                        try {
                            browser.getCefBrowser().executeJavaScript("document.addEventListener('click',e=>{const a=e.target.closest('a');if(a){e.preventDefault();const href=a.getAttribute('href');"
                                    + actions.inject("href") + "}});", b.getURL(), 0);
                            browser.getCefBrowser().executeJavaScript(TranscriptClipboard.browserScript(), b.getURL(), 0);
                            browser.getCefBrowser().executeJavaScript(wheelScript(wheelSpeed), b.getURL(), 0);
                            flush();
                        } catch (RuntimeException | LinkageError e) { unavailable.run(); }
                    }, ModalityState.any());
                }
            }, browser.getCefBrowser());
            browser.loadHTML("<!doctype html><html><head><meta charset='UTF-8'><meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:; connect-src 'none'; frame-src 'none'; base-uri 'none'; form-action 'none'\"><style id='chat-style'></style></head><body><main id='chat'></main></body></html>");
        } catch (RuntimeException | LinkageError e) { dispose(); throw e; }
    }
    private int wheelSpeed = 50;
    @Override public void wheelSpeed(int percent) {
        int value = Math.max(10, Math.min(300, percent));
        if (wheelSpeed == value) return;
        wheelSpeed = value;
        if (ready && !disposed) {
            try { browser.getCefBrowser().executeJavaScript("window.agtyWheelSpeed=" + value + ";", browser.getCefBrowser().getURL(), 0); }
            catch (RuntimeException | LinkageError e) { unavailable.run(); }
        }
    }
    public JComponent component() { return browser.getComponent(); }
    public void update(String html, boolean autoScroll) { update(html, autoScroll, java.util.Map.of()); }
    public void update(String html, boolean autoScroll, java.util.Map<String, MarkdownRenderer.Action> actionMap) {
        renders.update(html, autoScroll, actionMap); flush();
    }
    public MarkdownRenderer.Action resolveAction(String href) { return renders.resolve(href); }
    public void resetScroll() {
        renders.reset(); resetScroll = true;
        if (ready && !disposed) {
            startup.stop();
            try {
                browser.getCefBrowser().executeJavaScript(
                        "window.agtyDeferred=new Map();getSelection().removeAllRanges();document.getElementById('chat').replaceChildren();",
                        browser.getCefBrowser().getURL(), 0);
            } catch (RuntimeException | LinkageError e) { unavailable.run(); }
        }
    }
    static String wheelScript(int percent) {
        return "window.agtyWheelSpeed=" + Math.max(10, Math.min(300, percent)) + ";"
                + "document.addEventListener('wheel',e=>{if(e.ctrlKey||e.metaKey||e.shiftKey||!e.deltaY||Math.abs(e.deltaX)>Math.abs(e.deltaY)||window.agtyWheelSpeed===100)return;"
                + "const line=parseFloat(getComputedStyle(document.body).lineHeight)||20;"
                + "const pixels=e.deltaY*(e.deltaMode===1?line:e.deltaMode===2?innerHeight:1);"
                + "document.scrollingElement.scrollTop+=pixels*window.agtyWheelSpeed/100;e.preventDefault();},{passive:false});";
    }
    private void onEdt(Runnable action) {
        onEdt(action, ModalityState.nonModal());
    }
    private void onEdt(Runnable action, ModalityState modality) {
        var application = ApplicationManager.getApplication();
        if (disposed || application == null || application.isDisposed()) return;
        application.invokeLater(() -> { if (!disposed && !application.isDisposed()) action.run(); }, modality);
    }
    private void flush() {
        if (!ready || disposed) return;
        var frame = renders.begin();
        if (frame == null) return;
        String script = "(()=>{const root=document.scrollingElement;const old=root.scrollTop;const bottom=root.scrollHeight-old-innerHeight<60;"
                + "const doc=new DOMParser().parseFromString(" + new Gson().toJson(frame.html()) + ",'text/html');"
                + "const style=document.getElementById('chat-style');const css=doc.querySelector('style').textContent;if(style.textContent!==css)style.textContent=css;"
                + "const chat=document.getElementById('chat');const existing=new Map([...chat.children].map(n=>[n.dataset.entryId,n]));"
                + "const selected=n=>{const s=getSelection();if(!s||s.isCollapsed)return false;for(let i=0;i<s.rangeCount;i++){if(s.getRangeAt(i).intersectsNode(n))return true;}return false;};"
                + "window.agtyDeferred=window.agtyDeferred||new Map();let cursor=chat.firstElementChild;"
                + "for(const fresh of doc.body.children){const id=fresh.dataset.entryId;let node=existing.get(id);existing.delete(id);"
                + "if(!node){node=document.importNode(fresh,true);}else if(node.outerHTML!==fresh.outerHTML){"
                + "if(selected(node)){window.agtyDeferred.set(id,fresh.outerHTML);}else{node.innerHTML=fresh.innerHTML;node.className=fresh.className;window.agtyDeferred.delete(id);}}else{window.agtyDeferred.delete(id);}"
                + "if(node!==cursor)chat.insertBefore(node,cursor);cursor=node.nextElementSibling;}"
                + "for(const [id,node] of existing){if(selected(node))window.agtyDeferred.set(id,null);else node.remove();}"
                + "if(!window.agtySelectionListener){window.agtySelectionListener=true;document.addEventListener('selectionchange',()=>{"
                + "if(!getSelection().isCollapsed)return;for(const [id,html] of window.agtyDeferred){const node=[...chat.children].find(n=>n.dataset.entryId===id);"
                + "if(node){if(html===null)node.remove();else{const box=document.createElement('div');box.innerHTML=html;node.replaceWith(box.firstElementChild);}}}window.agtyDeferred.clear();});}"
                + "root.scrollTop=" + (resetScroll ? "root.scrollHeight" : "(" + frame.follow() + "&&bottom)?root.scrollHeight:old") + ";"
                + rendered.inject("JSON.stringify({revision:" + frame.id() + ",visible:[...chat.querySelectorAll('a[href]')].map(a=>a.getAttribute('href'))})")
                + "})();";
        resetScroll = false;
        startup.restart();
        browser.getCefBrowser().executeJavaScript(script, browser.getCefBrowser().getURL(), 0);
    }
    @Override public void dispose() {
        if (disposed) return;
        disposed = true; startup.stop(); renders.reset();
        try { health.disconnect(); }
        finally { try { rendered.dispose(); } finally { try { actions.dispose(); } finally { browser.dispose(); } } }
    }
}
