package org.agty.aiassistant.ui;

import org.cef.browser.CefBrowser;
import org.cef.handler.CefRequestHandlerAdapter;

/** JCEF changed this callback between platforms 251 and 253; retain both entry points. */
final class RenderProcessFailureHandler extends CefRequestHandlerAdapter {
    private final Runnable failure;

    RenderProcessFailureHandler(Runnable failure) { this.failure = failure; }

    // Deliberately no @Override: each target SDK provides a different overload.
    public void onRenderProcessTerminated(CefBrowser browser, TerminationStatus status) { failure.run(); }
    public void onRenderProcessTerminated(CefBrowser browser, TerminationStatus status, int errorCode, String errorString) { failure.run(); }
}
