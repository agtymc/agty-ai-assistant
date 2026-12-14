package org.agty.aiassistant.ui;

import com.intellij.util.messages.MessageBusConnection;
import com.intellij.util.messages.Topic;
import java.lang.reflect.Proxy;

/** Health monitoring is optional on platform 242; renderer callbacks and watchdog remain active. */
final class JcefHealth {
    private static final String MONITOR = "com.intellij.ui.jcef.JBCefHealthMonitor";

    static boolean unhealthy() {
        try {
            var monitor = Class.forName(MONITOR);
            return unhealthyStatus(monitor.getMethod("getStatus").invoke(monitor.getMethod("getInstance").invoke(null)));
        } catch (ClassNotFoundException e) {
            return false;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return true;
        }
    }

    static boolean unhealthyStatus(Object status) {
        String name = status instanceof Enum<?> value ? value.name() : String.valueOf(status);
        return !name.equals("UNKNOWN") && !name.equals("OK");
    }

    static void subscribe(MessageBusConnection connection, Runnable failure) {
        try {
            var listener = Class.forName(MONITOR + "$JBCefHealthCheckTopic");
            subscribe(connection, listener, (Topic<?>) listener.getField("TOPIC").get(null), failure);
        } catch (ClassNotFoundException ignored) {
            // This platform predates the monitor.
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            failure.run();
        }
    }

    static <L> void subscribe(MessageBusConnection connection, Class<L> listener, Topic<?> topic, Runnable failure) {
        var handler = Proxy.newProxyInstance(listener.getClassLoader(), new Class<?>[]{listener}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) return switch (method.getName()) {
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                default -> "AGTY JCEF health listener";
            };
            if (args != null && args.length == 1 && unhealthyStatus(args[0])) failure.run();
            return null;
        });
        @SuppressWarnings("unchecked") var typedTopic = (Topic<L>) topic;
        connection.subscribe(typedTopic, listener.cast(handler));
    }

    private JcefHealth() { }
}
