package app.smsworkbench.core.executors;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared bounded background execution pool with lifecycle-scoped serial and concurrent lanes.
 * Replaces ad-hoc per-Activity Executors.new... threads while preserving FIFO ordering and shutdown semantics.
 */
public final class AppExecutors {
    private static final int MAX_WORKERS = 6;
    private static final int QUEUE_CAPACITY = 512;
    private static final AtomicInteger THREAD_SEQ = new AtomicInteger(1);

    private static final ThreadPoolExecutor SHARED_POOL = createSharedPool();

    private AppExecutors() {}

    private static ThreadPoolExecutor createSharedPool() {
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "smsworkbench-exec-" + THREAD_SEQ.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
        var pool = new ThreadPoolExecutor(
            MAX_WORKERS, MAX_WORKERS, 30L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(QUEUE_CAPACITY), factory, new ThreadPoolExecutor.CallerRunsPolicy()
        );
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    public static Scope newScope() {
        return new Scope();
    }

    public static final class Scope {
        private final List<Lane> lanes = new ArrayList<>();

        public Lane serial() {
            return register(new Lane(1));
        }

        public Lane bounded(int maxConcurrency) {
            return register(new Lane(Math.max(1, maxConcurrency)));
        }

        private synchronized Lane register(Lane lane) {
            lanes.add(lane);
            return lane;
        }

        public synchronized void shutdownAll() {
            for (var lane : lanes) lane.shutdown();
        }

        public synchronized void shutdownNowAll() {
            for (var lane : lanes) lane.shutdownNow();
        }
    }

    /** Lifecycle-scoped bounded FIFO execution lane backed by the shared pool. */
    public static final class Lane implements Executor {
        private final int maxConcurrency;
        private final ArrayDeque<Runnable> pending = new ArrayDeque<>();
        private final List<Thread> activeThreads = new ArrayList<>(2);
        private int activeCount;
        private boolean closed;

        public Lane(int maxConcurrency) {
            this.maxConcurrency = Math.max(1, maxConcurrency);
        }

        @Override
        public void execute(Runnable command) {
            if (command == null) return;
            synchronized (pending) {
                if (closed) return;
                pending.addLast(command);
            }
            dispatchNext();
        }

        public void shutdown() {
            synchronized (pending) {
                closed = true;
                pending.clear();
            }
        }

        public void shutdownNow() {
            List<Thread> toInterrupt;
            synchronized (pending) {
                closed = true;
                pending.clear();
                toInterrupt = new ArrayList<>(activeThreads);
            }
            for (var thread : toInterrupt) {
                thread.interrupt();
            }
        }

        private void dispatchNext() {
            while (true) {
                final Runnable next;
                synchronized (pending) {
                    if (closed || activeCount >= maxConcurrency || pending.isEmpty()) return;
                    next = pending.removeFirst();
                    activeCount++;
                }
                SHARED_POOL.execute(() -> runTask(next));
            }
        }

        private void runTask(Runnable task) {
            Thread current = Thread.currentThread();
            synchronized (pending) {
                activeThreads.add(current);
            }
            try {
                task.run();
            } finally {
                synchronized (pending) {
                    activeThreads.remove(current);
                    activeCount = Math.max(0, activeCount - 1);
                }
                // Clear any interruption left by shutdownNow() so the shared pool thread stays healthy.
                Thread.interrupted();
                dispatchNext();
            }
        }
    }
}
