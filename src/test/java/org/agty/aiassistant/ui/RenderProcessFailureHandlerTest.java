package org.agty.aiassistant.ui;

import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RenderProcessFailureHandlerTest {
    @Test void bothJcefCallbackSignaturesReportFailure() {
        var failures = new AtomicInteger();
        var handler = new RenderProcessFailureHandler(failures::incrementAndGet);
        handler.onRenderProcessTerminated(null, null);
        handler.onRenderProcessTerminated(null, null, 1, "renderer crashed");
        assertEquals(2, failures.get());
    }
}
