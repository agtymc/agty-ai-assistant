package org.agty.aiassistant.ui;

import com.intellij.openapi.Disposable;
import javax.swing.JComponent;

/** Optional browser renderer; transcript state stays outside the native browser. */
interface TranscriptBrowser extends Disposable {
    JComponent component();
    void update(String html, boolean autoScroll);
    default void update(String html, boolean autoScroll, java.util.Map<String, MarkdownRenderer.Action> actions) {
        update(html, autoScroll);
    }
    default MarkdownRenderer.Action resolveAction(String href) { return null; }
    default void wheelSpeed(int percent) { }
    void resetScroll();
}
