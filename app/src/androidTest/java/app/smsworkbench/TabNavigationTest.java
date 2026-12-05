package app.smsworkbench;

import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;

import java.lang.reflect.Method;
import java.time.ZoneId;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public final class TabNavigationTest {
    private final android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();

    private volatile String navigatingTab;
    private long taskStarted;
    private String taskTab;

    private void observeNavigationTasks() {
        instrumentation.runOnMainSync(() -> android.os.Looper.getMainLooper().setMessageLogging(line -> {
            if (line.startsWith(">>>>>")) {
                taskStarted = SystemClock.uptimeMillis();
                taskTab = navigatingTab;
            } else if (line.startsWith("<<<<<") && taskTab != null) {
                android.util.Log.i("TabNavigationTest", taskTab + " UI task in "
                    + (SystemClock.uptimeMillis() - taskStarted) + " ms");
                taskTab = null;
            }
        }));
    }

    @Test public void cachedTabsStayVisibleDuringRefreshOfThirtyThousandMessages() throws Exception {
        assumeTrue("Requires a dedicated synthetic emulator",
            "true".equals(InstrumentationRegistry.getArguments().getString("tabNavigationInbox"))
                && Build.MODEL.startsWith("sdk_gphone"));
        var context = instrumentation.getTargetContext();
        var store = new WorkbenchStore(context);
        var original = store.read().inbox();
        var workersBlocked = new CountDownLatch(2);
        var releaseRefresh = new CountDownLatch(1);
        MainActivity opened = null;
        try {
            var messages = SyntheticInboxGenerator.generate(30_000, System.currentTimeMillis());
            store.putInbox(new Archive.State(messages, Collections.emptySet()));
            assertEquals(30_000, store.read().inbox().messages().size());
            opened = (MainActivity) instrumentation.startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            MainActivity activity = opened;
            observeNavigationTasks();
            await(() -> archiveReady(activity));

            tapTab(activity, "Activity");
            await(() -> shown(activity, R.id.activity_date_button));
            View activityDateTool = activity.findViewById(R.id.activity_date_button);
            String oldActivityTotal = viewText(activity, R.id.activity_month_summary);
            assertFalse(oldActivityTotal.isBlank());
            tapTab(activity, "Plan");
            await(() -> shown(activity, R.id.plan_tools_scroll));
            tapTab(activity, "Insights");
            await(() -> shown(activity, R.id.insights_loaded_container));
            String oldInsightsTotal = viewText(activity, R.id.insights_hero_total);
            tapTab(activity, "Today");

            Object shell = field(activity, "root");
            Object scroll = field(activity, "currentScroll");
            tapTab(activity, "Activity");
            instrumentation.runOnMainSync(() -> ((android.widget.ScrollView) scroll).scrollTo(0, 240));
            instrumentation.waitForIdleSync();
            int activityScroll = ((android.widget.ScrollView) scroll).getScrollY();
            assertTrue("Activity has scrollable content", activityScroll > 0);
            tapTab(activity, "Plan");
            instrumentation.waitForIdleSync();
            tapTab(activity, "Activity");
            instrumentation.waitForIdleSync();
            assertEquals("Returning restores Activity scroll", activityScroll,
                ((android.widget.ScrollView) scroll).getScrollY());
            tapTab(activity, "Today");

            ExecutorService workers = (ExecutorService) field(activity, "tabWorker");
            Runnable holdWorker = () -> {
                workersBlocked.countDown();
                try { releaseRefresh.await(); }
                catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); }
            };
            workers.execute(holdWorker);
            workers.execute(holdWorker);
            assertTrue("Both refresh workers were held", workersBlocked.await(30, TimeUnit.SECONDS));

            var saved = store.addManualCashExpense(12345, "Food", "Synthetic navigation expense", ZoneId.systemDefault());
            var inboxType = Class.forName(MainActivity.class.getName() + "$InboxData");
            var constructor = inboxType.getDeclaredConstructor(MainActivity.class, WorkbenchData.class);
            constructor.setAccessible(true);
            Object inbox = constructor.newInstance(activity, saved);
            Method setInbox = MainActivity.class.getDeclaredMethod("setInbox", inboxType);
            setInbox.setAccessible(true);
            instrumentation.runOnMainSync(() -> {
                try { setInbox.invoke(activity, inbox); }
                catch (ReflectiveOperationException error) { throw new AssertionError(error); }
            });

            for (int round = 0; round < 2; round++) {
                tapTab(activity, "Activity");
                assertTrue("Activity keeps its date tools", shown(activity, R.id.activity_date_button));
                assertSame("Warm navigation reuses the prepared Activity view", activityDateTool,
                    activity.findViewById(R.id.activity_date_button));
                assertEquals(oldActivityTotal, viewText(activity, R.id.activity_month_summary));
                tapTab(activity, "Plan");
                assertTrue("Plan keeps its controls", shown(activity, R.id.plan_tools_scroll));
                tapTab(activity, "Insights");
                assertTrue("Insights keeps its report", shown(activity, R.id.insights_loaded_container));
                assertEquals(oldInsightsTotal, viewText(activity, R.id.insights_hero_total));
                tapTab(activity, "Today");
                assertSame("Tabs share one shell", shell, field(activity, "root"));
                assertSame("Tabs share one scroll host", scroll, field(activity, "currentScroll"));
            }

            releaseRefresh.countDown();
            tapTab(activity, "Activity");
            await(() -> shown(activity, R.id.activity_date_button)
                && !oldActivityTotal.equals(viewText(activity, R.id.activity_month_summary)));
            tapTab(activity, "Insights");
            await(() -> shown(activity, R.id.insights_loaded_container)
                && !oldInsightsTotal.equals(viewText(activity, R.id.insights_hero_total)));
        } finally {
            navigatingTab = null;
            instrumentation.runOnMainSync(() -> android.os.Looper.getMainLooper().setMessageLogging(null));
            releaseRefresh.countDown();
            if (opened != null) instrumentation.runOnMainSync(opened::finish);
            store.putInbox(original);
        }
    }

    private Object field(MainActivity activity, String name) {
        try {
            var field = MainActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(activity);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private boolean archiveReady(MainActivity activity) {
        return (Boolean) field(activity, "archiveReady");
    }

    private void tapTab(MainActivity activity, String tab) throws InterruptedException {
        var firstDraw = new CountDownLatch(1);
        instrumentation.runOnMainSync(() -> {
            var navigation = activity.<android.view.ViewGroup>findViewById(R.id.shell_bottom_nav);
            for (int i = 0; i < navigation.getChildCount(); i++) {
                View child = navigation.getChildAt(i);
                if (tab.contentEquals(child.getContentDescription())) {
                    long start = SystemClock.uptimeMillis();
                    navigatingTab = tab;
                    var decor = activity.getWindow().getDecorView();
                    var observer = decor.getViewTreeObserver();
                    observer.addOnDrawListener(new android.view.ViewTreeObserver.OnDrawListener() {
                        private boolean drawn;
                        @Override public void onDraw() {
                            if (drawn) return;
                            drawn = true;
                            if (tab.equals(navigatingTab)) navigatingTab = null;
                            firstDraw.countDown();
                            android.util.Log.i("TabNavigationTest", tab + " first draw in "
                                + (SystemClock.uptimeMillis() - start) + " ms");
                            decor.post(() -> {
                                if (observer.isAlive()) observer.removeOnDrawListener(this);
                            });
                        }
                    });
                    assertTrue(child.performClick());
                    android.util.Log.i("TabNavigationTest", tab + " click returned in "
                        + (SystemClock.uptimeMillis() - start) + " ms");
                    return;
                }
            }
            fail("Tab unavailable: " + tab);
        });
        assertTrue("Tab did not draw: " + tab, firstDraw.await(10, TimeUnit.SECONDS));
    }

    private boolean shown(MainActivity activity, int id) {
        View view = activity.findViewById(id);
        return view != null && view.isShown();
    }

    private String viewText(MainActivity activity, int id) {
        TextView view = activity.findViewById(id);
        return view == null ? "" : view.getText().toString();
    }

    private void await(BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 120_000;
        var met = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync(() -> met.set(condition.getAsBoolean()));
            if (met.get()) return;
            SystemClock.sleep(50);
        }
        fail("Tab data did not become ready");
    }
}
