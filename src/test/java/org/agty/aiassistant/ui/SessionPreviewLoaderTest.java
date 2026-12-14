package org.agty.aiassistant.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class SessionPreviewLoaderTest {
    @Test void delayedPreviousSelectionCannotReplaceNewPreview() throws Exception {
        var callbacks = new LinkedBlockingQueue<Runnable>();
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var received = new ArrayList<String>();
        try (var workers = Executors.newFixedThreadPool(2);
             var loader = new SessionPreviewLoader<String>(workers, callbacks::add)) {
            try {
                loader.load(() -> {
                    entered.countDown();
                    while (true) { try { release.await(); break; } catch (InterruptedException ignored) { } }
                    return "old";
                }, received::add, error -> fail(error));
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                loader.load(() -> "new", received::add, error -> fail(error));
                var latest = callbacks.poll(2, TimeUnit.SECONDS); assertNotNull(latest); latest.run();
                assertEquals(List.of("new"), received);
                release.countDown();
                var old = callbacks.poll(2, TimeUnit.SECONDS); assertNotNull(old); old.run();
                assertEquals(List.of("new"), received);
            } finally { release.countDown(); }
        }
    }
    @Test void closingWindowDiscardsAlreadyQueuedSuccessAndErrors() throws Exception {
        for (boolean failure : new boolean[]{false, true}) {
            var callbacks = new LinkedBlockingQueue<Runnable>();
            try (var workers = Executors.newSingleThreadExecutor()) {
                var loader = new SessionPreviewLoader<String>(workers, callbacks::add);
                loader.load(() -> { if (failure) throw new IllegalStateException("read failed"); return "result"; },
                        result -> fail("Window is closed"), error -> fail("Window is closed"));
                var callback = callbacks.poll(2, TimeUnit.SECONDS); assertNotNull(callback);
                loader.close(); callback.run();
            }
        }
    }
}
