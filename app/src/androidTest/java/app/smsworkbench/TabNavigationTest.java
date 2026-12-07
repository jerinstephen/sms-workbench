package app.smsworkbench;

import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;

import java.lang.reflect.Method;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public final class TabNavigationTest {
    private final android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();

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
            await(() -> summaryReady(activity) || archiveReady(activity));

            tapTab(activity, "Activity");
            await(() -> shown(activity, R.id.activity_date_button));
            String oldActivityTotal = viewText(activity, R.id.activity_month_summary);
            assertFalse(oldActivityTotal.isBlank());
            tapTab(activity, "Plan");
            await(() -> shown(activity, R.id.plan_tools_scroll));
            tapTab(activity, "Insights");
            await(() -> shown(activity, R.id.insights_loaded_container));
            String oldInsightsTotal = viewText(activity, R.id.insights_hero_total);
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
                assertEquals(oldActivityTotal, viewText(activity, R.id.activity_month_summary));
                tapTab(activity, "Plan");
                assertTrue("Plan keeps its controls", shown(activity, R.id.plan_tools_scroll));
                tapTab(activity, "Insights");
                assertTrue("Insights keeps its report", shown(activity, R.id.insights_loaded_container));
                assertEquals(oldInsightsTotal, viewText(activity, R.id.insights_hero_total));
                tapTab(activity, "Today");
            }

            releaseRefresh.countDown();
            tapTab(activity, "Activity");
            await(() -> shown(activity, R.id.activity_date_button)
                && !oldActivityTotal.equals(viewText(activity, R.id.activity_month_summary)));
            tapTab(activity, "Insights");
            await(() -> shown(activity, R.id.insights_loaded_container)
                && !oldInsightsTotal.equals(viewText(activity, R.id.insights_hero_total)));
        } finally {
            releaseRefresh.countDown();
            if (opened != null) instrumentation.runOnMainSync(opened::finish);
            store.putInbox(original);
        }
    }

    @Test public void roomAggregatesDirtyDeltaAndActivityMonthParity() throws Exception {
        var context = instrumentation.getTargetContext();
        var store = new WorkbenchStore(context);
        var originalData = store.read();
        var original = originalData.inbox();
        var originalDaily = originalData.daily();
        try {
            ZoneId zone = ZoneId.systemDefault();
            YearMonth nov = YearMonth.of(2026, 11);
            YearMonth dec = YearMonth.of(2026, 12);
            var mNov = new Ledger.Message("HDFCBK", "INR 410.00 debited via UPI to SWIGGY",
                nov.atDay(12).atTime(13, 0).atZone(zone).toInstant().toEpochMilli(), 1, false);
            var mDec = new Ledger.Message("HDFCBK", "INR 925.00 spent on card at AMAZON",
                dec.atDay(8).atTime(18, 30).atZone(zone).toInstant().toEpochMilli(), 1, false);
            store.putInbox(new Archive.State(List.of(mNov, mDec), Collections.emptySet()));
            var data = store.read();
            assertTrue("Transaction index should be fresh after putInbox",
                store.hasFreshTransactionIndex(data.daily(), data.adjustments()));

            var decSummary = store.monthSpendSummary(dec, zone);
            var novSummary = store.monthSpendSummary(nov, zone);
            long nowMs = dec.atDay(20).atTime(12, 0).atZone(zone).toInstant().toEpochMilli();
            var fullLedger = SpendingLedger.build(data.inbox().messages(), data.daily(), data.adjustments(),
                store.allPayeeRules(), null, null, true, zone, nowMs);
            assertEquals(fullLedger.categoryTotals(dec, zone), decSummary.totals());
            assertEquals(fullLedger.categoryTotals(nov, zone), novSummary.totals());

            long revBefore = WorkbenchStore.revision();
            store.putDailyOnly(d -> d.with("category:" + mDec.fingerprint(), "Shopping"));
            var delta = WorkbenchStore.dirtyDeltaSince(revBefore);
            assertFalse("Single-month category edit should not force globalReset", delta.globalReset());
            assertTrue("Delta should mark Dec dirty", delta.months().contains(dec));
            assertFalse("Delta must not mark Nov dirty", delta.months().contains(nov));

            long padStart = dec.atDay(1).minusDays(4).atStartOfDay(zone).toInstant().toEpochMilli();
            long padEnd = dec.plusMonths(1).atDay(1).plusDays(4).atStartOfDay(zone).toInstant().toEpochMilli();
            var rangeMsgs = store.readFinancialMessagesInRange(padStart, padEnd);
            var fullActivity = ActivityScreenBinder.prepare(
                data.inbox().messages(), data.daily(), data.adjustments(), store.allPayeeRules(), zone, nowMs);
            var monthActivity = ActivityScreenBinder.prepareForMonth(
                rangeMsgs, dec, Set.of(nov, dec), data.daily(), data.adjustments(), store.allPayeeRules(), zone, nowMs);
            assertEquals(fullActivity.monthSpent(dec), monthActivity.monthSpent(dec));
            assertEquals(fullActivity.monthPaymentCount(dec), monthActivity.monthPaymentCount(dec));
            assertEquals(fullActivity.monthSignature(dec), monthActivity.monthSignature(dec));
            assertTrue("Known months must keep Nov for picker", monthActivity.knownMonths().contains(nov));

            var cache = new PreparedCache<PreparedCache.Key, String>(3);
            cache.put(new PreparedCache.Key("Insights", dec, false, 1L, zone), "cached");
            PreparedCache.clearAll();
            assertEquals("PreparedCache.clearAll() must wipe cached values on PIN lock", 0, cache.size());
        } finally {
            store.putInbox(original);
            store.putDailyOnly(ignored -> originalDaily);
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

    private boolean summaryReady(MainActivity activity) {
        return (Boolean) field(activity, "summaryReady");
    }

    private void tapTab(MainActivity activity, String tab) {
        instrumentation.runOnMainSync(() -> {
            var navigation = activity.<android.view.ViewGroup>findViewById(R.id.shell_bottom_nav);
            for (int i = 0; i < navigation.getChildCount(); i++) {
                View child = navigation.getChildAt(i);
                if (tab.contentEquals(child.getContentDescription())) {
                    long start = SystemClock.uptimeMillis();
                    assertTrue(child.performClick());
                    android.util.Log.i("TabNavigationTest", tab + " click returned in "
                        + (SystemClock.uptimeMillis() - start) + " ms");
                    return;
                }
            }
            fail("Tab unavailable: " + tab);
        });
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
