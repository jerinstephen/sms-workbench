package app.smsworkbench.core.executors;

import java.util.ArrayDeque;
import java.util.function.Consumer;

/**
 * Pure-JVM serial task queue coordinating user-initiated busy indicators and background work.
 */
public final class TaskQueueRunner {
    @FunctionalInterface
    public interface Task<T> {
        T run() throws Exception;
    }

    public interface Host {
        boolean isDestroyed();
        void executeBackground(Runnable action);
        void runOnUi(Runnable action);
        void onBusyChanged(boolean busy, String busyLabel);
        void onTaskFailed(boolean userInitiated, Exception error);
    }

    private record QueuedTask(String label, boolean userInitiated, Runnable execute) {}

    private final Host host;
    private final ArrayDeque<QueuedTask> queue = new ArrayDeque<>();
    private boolean running;

    public TaskQueueRunner(Host host) {
        this.host = host;
    }

    public <T> void enqueue(String label, boolean userInitiated, Task<T> task, Consumer<T> done) {
        queue.addLast(new QueuedTask(label, userInitiated, () -> host.executeBackground(() -> {
            try {
                T value = task.run();
                host.runOnUi(() -> {
                    running = false;
                    host.onBusyChanged(false, "");
                    if (!host.isDestroyed()) done.accept(value);
                    drain();
                });
            } catch (Exception error) {
                host.runOnUi(() -> {
                    running = false;
                    host.onBusyChanged(false, "");
                    if (!host.isDestroyed()) {
                        host.onTaskFailed(userInitiated, error);
                    }
                    drain();
                });
            }
        })));
        drain();
    }

    public void drain() {
        if (running || queue.isEmpty() || host.isDestroyed()) return;
        var next = queue.removeFirst();
        running = true;
        host.onBusyChanged(next.userInitiated(), next.label());
        next.execute().run();
    }

    public boolean hasPendingUserTask() {
        for (var queued : queue) {
            if (queued.userInitiated()) return true;
        }
        return false;
    }

    public void clear() {
        queue.clear();
    }
}
