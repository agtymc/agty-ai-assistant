package org.agty.aiassistant.ui;

import com.intellij.util.messages.MessageBusConnection;
import com.intellij.util.messages.Topic;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class JcefHealthTest {
    enum Status { UNKNOWN, OK, GPU_FAILURE }
    public interface Listener { void changed(Status status); }

    @Test void unknownAndHealthyStatusAllowBrowserButFailuresDoNot() {
        assertFalse(JcefHealth.unhealthyStatus(Status.UNKNOWN));
        assertFalse(JcefHealth.unhealthyStatus(Status.OK));
        assertTrue(JcefHealth.unhealthyStatus(Status.GPU_FAILURE));
        assertTrue(JcefHealth.unhealthyStatus(null));
    }

    @Test void optionalListenerRetainsFailureNotificationsAndIdentity() {
        var subscribed = new AtomicReference<Listener>();
        var failures = new AtomicInteger();
        var topic = Topic.create("test JCEF health", Listener.class);
        var connection = (MessageBusConnection) Proxy.newProxyInstance(MessageBusConnection.class.getClassLoader(),
                new Class<?>[]{MessageBusConnection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("subscribe")) {
                        assertSame(topic, args[0]); subscribed.set((Listener) args[1]);
                    }
                    return null;
                });
        JcefHealth.subscribe(connection, Listener.class, topic, failures::incrementAndGet);
        var listener = subscribed.get(); assertNotNull(listener);
        listener.changed(Status.UNKNOWN); listener.changed(Status.OK); assertEquals(0, failures.get());
        listener.changed(Status.GPU_FAILURE); assertEquals(1, failures.get());
        assertEquals(listener, listener); assertNotEquals(listener, new Object());
        assertEquals(System.identityHashCode(listener), listener.hashCode()); assertNotNull(listener.toString());
    }
}
