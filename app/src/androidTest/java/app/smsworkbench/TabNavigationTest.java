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
        var originalData = store.read();
        var original = originalData.inbox();
        var originalDaily = originalData.daily();
        boolean originalHideAmounts = WidgetPrivacy.hideAmountsSetting(context);
        var workersBlocked = new CountDownLatch(2);
        var releaseRefresh = new CountDownLatch(1);
        MainActivity opened = null;
        try {
            WidgetPrivacy.setHideAmounts(context, false);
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
            store.putDailyOnly(ignored -> originalDaily);
            WidgetPrivacy.setHideAmounts(context, originalHideAmounts);
        }
    }

    @Test public void accountsOpensFastShowsCorrectNumbersAndTogglesInPlace30k() throws Exception {
        assumeTrue("Requires a dedicated synthetic emulator",
            "true".equals(InstrumentationRegistry.getArguments().getString("tabNavigationInbox"))
                && Build.MODEL.startsWith("sdk_gphone"));
        var context = instrumentation.getTargetContext();
        var store = new WorkbenchStore(context);
        var originalData = store.read();
        var original = originalData.inbox();
        var originalDaily = originalData.daily();
        boolean originalHideAmounts = WidgetPrivacy.hideAmountsSetting(context);
        MainActivity openedSummary = null;
        MainActivity openedCold = null;
        try {
            WidgetPrivacy.setHideAmounts(context, false);
            long now = System.currentTimeMillis();
            var zone = ZoneId.systemDefault();
            var base = new java.util.ArrayList<>(SyntheticInboxGenerator.generate(30_000, now));
            base.add(new Ledger.Message("HDFCBK",
                "A/c XX1234 debited for INR 500.00 on 02-Dec-26. Avl Bal INR 45,500.00",
                now - 5L * 86_400_000L, 1, false));
            base.add(new Ledger.Message("HDFCBK",
                "Your HDFC Credit Card XX9876 statement has been generated. Total Amount Due INR 12,400.00 Avl Limit INR 87,600.00",
                now - 4L * 86_400_000L, 1, false));
            base.add(new Ledger.Message("HDFCBK",
                "INR 1,250.00 spent on HDFC Credit Card XX9876 at AMAZON on 05-Dec-26. Avl Lmt INR 86,350.00",
                now - 3L * 86_400_000L, 1, false));
            base.add(new Ledger.Message("HDFCBK",
                "Payment of INR 2,400.00 received towards your HDFC Credit Card XX9876 on 08-Dec-26. Avl Limit INR 90,000.00",
                now - 2L * 86_400_000L - 3_600_000L, 1, false));
            base.add(new Ledger.Message("HDFCBK",
                "A/c XX1234 debited for INR 2,000.00 to BIGBASKET on 10-Dec-26. Avl Bal INR 43,500.00",
                now - 2L * 86_400_000L, 1, false));
            base.add(new Ledger.Message("ICICIB",
                "ICICI Bank A/c XX5678 debited for INR 900.00 on 11-Dec-26. Avl Bal INR 21,000.00",
                now - 86_400_000L, 1, false));

            store.putInbox(new Archive.State(base, Collections.emptySet()));
            var fullData = store.read();
            new HomeSummaryController().refresh(store, zone);
            WorkbenchStore.clearCacheForBenchmark();

            var prefReader = new AccountsModel.CardPrefReader() {
                @Override public boolean hidden(CardAccounts.Id id) { return false; }
                @Override public boolean configured(CardAccounts.Id id) { return false; }
                @Override public int closeDay(CardAccounts.Id id) { return 19; }
                @Override public int dueDay(CardAccounts.Id id) { return 8; }
                @Override public String limit(CardAccounts.Id id) { return ""; }
                @Override public String budget(CardAccounts.Id id) { return ""; }
            };
            var refPrepared = AccountsModel.prepareAccounts(
                BankBalances.history(fullData.inbox().messages(), zone, fullData.daily()),
                CardAccounts.index(fullData.inbox().messages(), zone, fullData.adjustments()),
                ParsedSmsIndex.filterFinancial(fullData.inbox().messages()),
                fullData.daily(), fullData.adjustments(), prefReader, a -> null, true, zone, LocalDate.now(zone), now);
            String expectedHdfcBal = refPrepared.bankCards().stream()
                .filter(b -> b.title().contains("1234")).findFirst().orElseThrow().estimateAmountText();
            assertEquals("₹43,500", expectedHdfcBal);

            // 1. Warm saved summary + Room account_label index -> open Accounts immediately without archiveReady!
            openedSummary = (MainActivity) instrumentation.startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            MainActivity activity = openedSummary;
            await(() -> summaryReady(activity) || archiveReady(activity));

            Method navigate = MainActivity.class.getDeclaredMethod("navigate", String.class);
            navigate.setAccessible(true);
            final long[] navClickMs = new long[1];
            long startWarm = SystemClock.uptimeMillis();
            instrumentation.runOnMainSync(() -> {
                long t0 = SystemClock.uptimeMillis();
                try { navigate.invoke(activity, "Accounts"); }
                catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                navClickMs[0] = SystemClock.uptimeMillis() - t0;
            });
            awaitFast(() -> findText(activity, expectedHdfcBal) != null
                && findText(activity, "Balance & Transaction History") != null);
            long warmReadyMs = SystemClock.uptimeMillis() - startWarm;
            android.util.Log.i("Accounts30kTest", "warm_summary_open_ms=" + warmReadyMs
                + " click_ui_ms=" + navClickMs[0] + " archive_ready=" + archiveReady(activity));
            assertFalse("Warm indexed Accounts must not load full archive", archiveReady(activity));
            assertTrue("Warm summary Accounts must render within 150 ms (was " + warmReadyMs + " ms)", warmReadyMs <= 150);

            // 2. Verify golden figures & in-place toggles with zero UI rebuilds and zero recomputation
            var contentView = (android.view.ViewGroup) field(activity, "content");
            final View[] bankCardIdentity = new View[1];
            instrumentation.runOnMainSync(() -> {
                assertNotNull("HDFC Bank balance must match golden", findText(activity, expectedHdfcBal));
                assertNotNull("ICICI Bank balance must match golden", findText(activity, "₹21,000"));
                assertNotNull("HDFC Credit Card must be shown", findText(activity, "HDFC Bank · •••• 9876"));
                assertNotNull("Credit Card label must use Init Caps", findText(activity, "Credit Card"));
                assertNotNull("Card Activity toggle must be enabled", findText(activity, "Card Activity"));
                View detailBtn = findText(activity, "Card Detail");
                View cycleBtn = findText(activity, "Billing Cycle");
                assertNotNull("Card Detail action must be shown", detailBtn);
                assertNotNull("Billing Cycle action must be shown", cycleBtn);
                assertNotNull("Hide Card action must be shown", findText(activity, "Hide Card"));
                var header = (android.view.ViewGroup) field(activity, "shellHeader");
                View backBtn = header.getChildAt(0);
                View titleCol = header.getChildAt(1);
                assertTrue("Header Back button must have spacing before title",
                    titleCol.getLeft() - backBtn.getRight() >= 8);
                assertTrue(contentView.getChildCount() >= 2);
                bankCardIdentity[0] = contentView.getChildAt(1);
            });

            final long[] expandUiMs = new long[1];
            instrumentation.runOnMainSync(() -> {
                long t0 = SystemClock.uptimeMillis();
                View histBtn = findText(activity, "Balance & Transaction History");
                assertNotNull(histBtn);
                histBtn.performClick();
                expandUiMs[0] = SystemClock.uptimeMillis() - t0;
                assertSame("Expand must update in place without rebuilding content",
                    bankCardIdentity[0], contentView.getChildAt(1));
                assertNotNull("Hide History label must appear", findText(activity, "Hide History"));
                assertNotNull("Indexed recent transactions must populate", findText(activity, "Recent Matched Transactions"));
            });
            assertTrue("Expand UI click must stay <= 16 ms (was " + expandUiMs[0] + " ms)", expandUiMs[0] <= 16);
            assertNotNull("BIGBASKET matched tx must appear", findTextStarting(activity, "Bigbasket") != null
                ? findTextStarting(activity, "Bigbasket") : findTextStarting(activity, "BIGBASKET"));

            final long[] hideUiMs = new long[1];
            instrumentation.runOnMainSync(() -> {
                long t0 = SystemClock.uptimeMillis();
                View toggleBtn = findText(activity, "Hide Balances");
                assertNotNull(toggleBtn);
                toggleBtn.performClick();
                hideUiMs[0] = SystemClock.uptimeMillis() - t0;
                assertSame("Hide Balances must update in place", bankCardIdentity[0], contentView.getChildAt(1));
                assertNotNull("Masked balance must appear", findText(activity, "₹ ••••••"));
                assertNull("Actual HDFC balance must be masked", findText(activity, expectedHdfcBal));
                View showBtn = findText(activity, "Show Balances");
                assertNotNull(showBtn);
                showBtn.performClick();
                assertNotNull("Restored balance must appear in place", findText(activity, expectedHdfcBal));
            });
            assertTrue("Hide/Show UI toggle must stay <= 16 ms (was " + hideUiMs[0] + " ms)", hideUiMs[0] <= 16);

            long epochBefore = ((Number) field(activity, "accountsEpoch")).longValue();
            tapTab(activity, "Today");
            final long[] warmReopenUiMs = new long[1];
            long tReopen = SystemClock.uptimeMillis();
            instrumentation.runOnMainSync(() -> {
                long t0 = SystemClock.uptimeMillis();
                try { navigate.invoke(activity, "Accounts"); }
                catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                warmReopenUiMs[0] = SystemClock.uptimeMillis() - t0;
            });
            awaitFast(() -> findText(activity, expectedHdfcBal) != null);
            long reopenReadyMs = SystemClock.uptimeMillis() - tReopen;
            long epochAfter = ((Number) field(activity, "accountsEpoch")).longValue();
            assertEquals("Zero recomputation expected when nothing changed", epochBefore, epochAfter);
            android.util.Log.i("Accounts30kTest", "expand_ui_ms=" + expandUiMs[0]
                + " toggle_hide_ui_ms=" + hideUiMs[0]
                + " warm_reopen_ms=" + reopenReadyMs + " reopen_ui_ms=" + warmReopenUiMs[0]);
            instrumentation.runOnMainSync(openedSummary::finish);
            openedSummary = null;

            // 3. No saved summary -> first visit uses fast BalanceCardProjection instead of full InboxData
            WorkbenchDatabase.open(context).parts().clearHomeSummary();
            WorkbenchStore.clearCacheForBenchmark();
            openedCold = (MainActivity) instrumentation.startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            MainActivity coldActivity = openedCold;
            awaitFast(() -> field(coldActivity, "content") != null);
            long startCold = SystemClock.uptimeMillis();
            instrumentation.runOnMainSync(() -> {
                try { navigate.invoke(coldActivity, "Accounts"); }
                catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            });
            awaitFast(() -> findText(coldActivity, expectedHdfcBal) != null);
            long coldNoSummaryMs = SystemClock.uptimeMillis() - startCold;
            android.util.Log.i("Accounts30kTest", "cold_no_summary_open_ms=" + coldNoSummaryMs);
            assertTrue("Cold no-summary Accounts must open within 300 ms (was " + coldNoSummaryMs + " ms)", coldNoSummaryMs <= 300);
            instrumentation.runOnMainSync(() -> {
                assertNotNull("Cold Accounts must match golden HDFC balance", findText(coldActivity, expectedHdfcBal));
                assertNotNull("Cold Accounts must match golden ICICI balance", findText(coldActivity, "₹21,000"));
                assertNotNull("Cold Accounts must show HDFC Credit Card", findText(coldActivity, "HDFC Bank · •••• 9876"));
            });
            instrumentation.runOnMainSync(coldActivity::finish);
            openedCold = null;

            // 4. Summary ready while archive & index unavailable -> Updating pill shown & history disabled until ready
            new HomeSummaryController().refresh(store, zone);
            WorkbenchDatabase.open(context).parts().clearTransactions();
            WorkbenchStore.clearCacheForBenchmark();
            openedCold = (MainActivity) instrumentation.startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            MainActivity updatingActivity = openedCold;
            awaitFast(() -> summaryReady(updatingActivity));
            instrumentation.runOnMainSync(() -> {
                try { navigate.invoke(updatingActivity, "Accounts"); }
                catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            });
            awaitFast(() -> findText(updatingActivity, expectedHdfcBal) != null);
            instrumentation.runOnMainSync(() -> {
                if (!archiveReady(updatingActivity)) {
                    assertNotNull("Updating pill must show when archive & index are still syncing", findText(updatingActivity, "Updating"));
                    assertNotNull("Pending history note must show when details not ready",
                        findText(updatingActivity, "History & Transactions Available After Archive Sync"));
                }
            });
        } finally {
            if (openedSummary != null) instrumentation.runOnMainSync(openedSummary::finish);
            if (openedCold != null) instrumentation.runOnMainSync(openedCold::finish);
            store.putInbox(original);
            store.putDailyOnly(ignored -> originalDaily);
            WidgetPrivacy.setHideAmounts(context, originalHideAmounts);
        }
    }

    @Test public void accountsHideBalancesAlsoHidesCycleAllowance() throws Exception {
        var context = instrumentation.getTargetContext();
        var store = new WorkbenchStore(context);
        var original = store.read();
        var prefs = context.getSharedPreferences("card_settings", android.content.Context.MODE_PRIVATE);
        var card = new CardAccounts.Id("HDFC Bank", "7831");
        String closingDay = "close:" + card;
        String limit = "limit:" + card;
        int originalClosingDay = prefs.getInt(closingDay, -1);
        String originalLimit = prefs.getString(limit, null);
        MainActivity opened = null;
        try {
            prefs.edit().putInt(closingDay, 19).putString(limit, "50000").apply();
            var statement = new Ledger.Message("HDFCBK",
                "Your HDFC Credit Card XX7831 statement has been generated. Total Amount Due INR 12,400.00",
                System.currentTimeMillis(), 1, false);
            store.putInbox(new Archive.State(List.of(statement), Collections.emptySet()));
            new HomeSummaryController().refresh(store, ZoneId.systemDefault());
            opened = (MainActivity) instrumentation.startActivitySync(new Intent(context, MainActivity.class)
                .putExtra(MainActivity.TAB_EXTRA, "Accounts").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            MainActivity activity = opened;
            await(() -> findText(activity, "Daily Cycle Allowance") != null);

            instrumentation.runOnMainSync(() -> {
                View allowance = findText(activity, "Daily Cycle Allowance");
                View hide = findText(activity, "Hide Balances");
                assertNotNull(hide);
                hide.performClick();
                assertFalse("The daily allowance and credit limit must be hidden", allowance.isShown());
                View show = findText(activity, "Show Balances");
                assertNotNull(show);
                show.performClick();
                assertSame("The same allowance row must be shown again", allowance,
                    findText(activity, "Daily Cycle Allowance"));
            });
        } finally {
            if (opened != null) instrumentation.runOnMainSync(opened::finish);
            store.putInbox(original.inbox());
            store.putDailyOnly(ignored -> original.daily());
            var restore = prefs.edit();
            if (originalClosingDay == -1) restore.remove(closingDay);
            else restore.putInt(closingDay, originalClosingDay);
            restore.putString(limit, originalLimit).apply();
        }
    }

    private View findText(MainActivity activity, String exact) {
        final View[] found = new View[1];
        Runnable scan = () -> found[0] = findTextInTree(activity.getWindow().getDecorView(), exact, false);
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) scan.run();
        else instrumentation.runOnMainSync(scan);
        return found[0];
    }

    private View findTextStarting(MainActivity activity, String prefix) {
        final View[] found = new View[1];
        Runnable scan = () -> found[0] = findTextInTree(activity.getWindow().getDecorView(), prefix, true);
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) scan.run();
        else instrumentation.runOnMainSync(scan);
        return found[0];
    }

    private static View findTextInTree(View view, String query, boolean prefix) {
        if (view instanceof TextView tv && tv.isShown()) {
            String txt = tv.getText().toString();
            if (prefix ? txt.toLowerCase(java.util.Locale.ENGLISH).startsWith(query.toLowerCase(java.util.Locale.ENGLISH))
                       : txt.equals(query)) {
                return view;
            }
        }
        if (view instanceof android.view.ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View hit = findTextInTree(group.getChildAt(i), query, prefix);
                if (hit != null) return hit;
            }
        }
        return null;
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
            assertEquals(BigSpends.top(fullLedger, nov, zone, nowMs), store.largestPayments(nov, zone, nowMs));
            assertEquals(BigSpends.top(fullLedger, dec, zone, nowMs), store.largestPayments(dec, zone, nowMs));

            long start = dec.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
            long end = dec.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
            for (var category : decSummary.totals().entrySet()) {
                var expenses = store.categoryExpenses(category.getKey(), start, end, nowMs, zone);
                assertEquals(category.getValue(), CategorySplit.rupees(
                    expenses.stream().mapToLong(WorkbenchStore.CategoryExpense::paise).sum()));
            }
            long revBefore = WorkbenchStore.revision();
            store.putDailyOnly(d -> d.with("category:" + mDec.fingerprint(), "Shopping"));
            var nextJournal = store.read().daily();
            var balances = BankBalances.history(data.inbox().messages(), zone, data.daily());
            var cards = CardAccounts.index(data.inbox().messages(), zone, data.adjustments(), data.daily());
            var projection = JournalMutationCoordinator.projectDailyUpdate(store, false, zone, data.daily(),
                nextJournal, data.adjustments(), data.inbox().messages(), fullLedger,
                Map.of(nov, novSummary.totals(), dec, decSummary.totals()),
                MonthAnalytics.index(data.inbox().messages(), zone, data.adjustments(), data.daily()), balances, cards);
            assertSame(balances, projection.balances());
            assertSame(cards, projection.cards());
            assertEquals(PaydayPlan.today(nextJournal, data.inbox().messages(), data.adjustments(),
                LocalDate.now(zone), zone, balances), projection.plan());
            assertEquals(store.spendCategoryTotals(dec, zone), projection.totals().get(dec));
            assertEquals(novSummary.totals(), projection.totals().get(nov));
            var moved = store.categoryExpenses("Shopping", start, end, nowMs, zone);
            assertEquals(1, moved.size());
            assertEquals(mDec.fingerprint(), moved.get(0).message().fingerprint());
            assertEquals(92500L, moved.get(0).paise());
            var delta = WorkbenchStore.dirtyDeltaSince(revBefore);
            assertFalse("Single-month category edit should not force globalReset", delta.globalReset());
            assertTrue("Delta should mark Dec dirty", delta.months().contains(dec));
            assertFalse("Delta must not mark Nov dirty", delta.months().contains(nov));

            long padStart = dec.atDay(1).minusDays(4).atStartOfDay(zone).toInstant().toEpochMilli();
            long padEnd = dec.plusMonths(1).atDay(1).plusDays(4).atStartOfDay(zone).toInstant().toEpochMilli();
            var rangeMsgs = store.readFinancialMessagesInRange(padStart, padEnd);
            var fullActivity = ActivityScreenBinder.prepare(
                data.inbox().messages(), data.daily(), data.adjustments(), store.allPayeeRules(), zone, nowMs);
            var emptyLedger = SpendingLedger.build(java.util.Collections.emptyList(), data.daily(),
                data.adjustments(), store.allPayeeRules(), null, null, true, zone, nowMs);
            var recovered = ActivityScreenBinder.prepare(data.inbox().messages(), data.daily(),
                data.adjustments(), store.allPayeeRules(), emptyLedger, zone, nowMs);
            assertTrue("December fixture must actually show payments", fullActivity.monthPaymentCount(dec) > 0);
            assertEquals(fullActivity.monthSignature(dec), recovered.monthSignature(dec));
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
        awaitStep(condition, 50);
    }

    private void awaitFast(BooleanSupplier condition) {
        awaitStep(condition, 5);
    }

    private void awaitStep(BooleanSupplier condition, long stepMs) {
        long deadline = SystemClock.uptimeMillis() + 120_000;
        var met = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync(() -> met.set(condition.getAsBoolean()));
            if (met.get()) return;
            SystemClock.sleep(stepMs);
        }
        fail("Tab data did not become ready");
    }
}
