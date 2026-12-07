package app.smsworkbench;

import app.smsworkbench.core.executors.AppExecutors;
import app.smsworkbench.core.executors.TaskQueueRunner;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Regression tests for Phase 1 AppExecutors bounded lanes and TaskQueueRunner. */
public final class AppExecutorsAndQueueCheck {
    public static void main(String[] args) throws Exception {
        testSerialLaneOrderAndShutdown();
        testBoundedLaneConcurrencyCap();
        testShutdownNowInterruptsWithoutPoisoningPool();
        testTaskQueueRunnerSequentialAndFailureRecovery();
        System.out.println("AppExecutorsAndQueueCheck: ALL PASSED");
    }

    private static void testSerialLaneOrderAndShutdown() throws Exception {
        var scope = AppExecutors.newScope();
        var lane = scope.serial();
        var order = Collections.synchronizedList(new ArrayList<Integer>());
        var done = new CountDownLatch(10);
        for (int i = 0; i < 10; i++) {
            final int id = i;
            lane.execute(() -> {
                order.add(id);
                done.countDown();
            });
        }
        assert done.await(5, TimeUnit.SECONDS) : "Serial lane tasks must complete";
        assert order.size() == 10 : "All serial tasks must run";
        for (int i = 0; i < 10; i++) {
            assert order.get(i) == i : "Serial lane must preserve FIFO order at " + i;
        }
        scope.shutdownAll();
        lane.execute(() -> { throw new AssertionError("Closed lane must ignore new tasks"); });
    }

    private static void testBoundedLaneConcurrencyCap() throws Exception {
        var scope = AppExecutors.newScope();
        var lane = scope.bounded(2);
        var active = new AtomicInteger();
        var peak = new AtomicInteger();
        var done = new CountDownLatch(8);
        for (int i = 0; i < 8; i++) {
            lane.execute(() -> {
                int now = active.incrementAndGet();
                peak.accumulateAndGet(now, Math::max);
                try { Thread.sleep(15); } catch (InterruptedException ignored) {}
                active.decrementAndGet();
                done.countDown();
            });
        }
        assert done.await(5, TimeUnit.SECONDS) : "Bounded lane tasks must finish";
        assert peak.get() <= 2 : "Bounded(2) lane must never exceed concurrency 2 (peak=" + peak.get() + ")";
        scope.shutdownAll();
    }

    private static void testShutdownNowInterruptsWithoutPoisoningPool() throws Exception {
        var scope = AppExecutors.newScope();
        var lane = scope.serial();
        var started = new CountDownLatch(1);
        var interrupted = new AtomicBoolean();
        var finished = new CountDownLatch(1);
        lane.execute(() -> {
            started.countDown();
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException expected) {
                interrupted.set(true);
            } finally {
                finished.countDown();
            }
        });
        assert started.await(2, TimeUnit.SECONDS) : "Task must start before shutdownNow";
        scope.shutdownNowAll();
        assert finished.await(2, TimeUnit.SECONDS) : "Active task must exit promptly on shutdownNow";
        assert interrupted.get() : "shutdownNow must interrupt the running task";

        // Subsequent tasks on a fresh scope sharing the underlying pool must see clean interrupt state.
        var fresh = AppExecutors.newScope().serial();
        var cleanDone = new CountDownLatch(6);
        var anyInterrupted = new AtomicBoolean();
        for (int i = 0; i < 6; i++) {
            fresh.execute(() -> {
                if (Thread.currentThread().isInterrupted()) anyInterrupted.set(true);
                cleanDone.countDown();
            });
        }
        assert cleanDone.await(5, TimeUnit.SECONDS);
        assert !anyInterrupted.get() : "Shared pool thread must clear interrupt status after task completion";
    }

    private static void testTaskQueueRunnerSequentialAndFailureRecovery() throws Exception {
        var scope = AppExecutors.newScope();
        var lane = scope.serial();
        var events = Collections.synchronizedList(new ArrayList<String>());
        var doneAll = new CountDownLatch(1);
        var destroyed = new AtomicBoolean(false);
        var holder = new TaskQueueRunner[1];
        holder[0] = new TaskQueueRunner(new TaskQueueRunner.Host() {
            @Override public boolean isDestroyed() { return destroyed.get(); }
            @Override public void executeBackground(Runnable action) { lane.execute(action); }
            @Override public void runOnUi(Runnable action) { action.run(); }
            @Override public void onBusyChanged(boolean busy, String busyLabel) {
                events.add("busy=" + busy + ":" + busyLabel);
            }
            @Override public void onTaskFailed(boolean userInitiated, Exception error) {
                events.add("failed=" + userInitiated + ":" + error.getMessage());
            }
        });

        var firstStarted = new CountDownLatch(1);
        var allowFirstToThrow = new CountDownLatch(1);
        holder[0].enqueue("First", true, () -> {
            firstStarted.countDown();
            allowFirstToThrow.await();
            throw new IllegalStateException("boom");
        }, v -> events.add("unexpected"));

        assert firstStarted.await(2, TimeUnit.SECONDS);
        holder[0].enqueue("Second", true, () -> "ok", res -> {
            events.add("done=" + res);
            doneAll.countDown();
        });
        assert holder[0].hasPendingUserTask() : "Queued second user task must be visible while first runs";
        allowFirstToThrow.countDown();

        assert doneAll.await(5, TimeUnit.SECONDS) : "Second queued task must recover and complete after first failure";
        assert events.contains("failed=true:boom") : "User error must surface via onTaskFailed: " + events;
        assert events.contains("done=ok") : "Second task result must arrive: " + events;
        scope.shutdownAll();
    }
}
