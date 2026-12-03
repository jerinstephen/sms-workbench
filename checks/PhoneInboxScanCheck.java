package app.smsworkbench;

import java.io.InterruptedIOException;
import java.time.ZoneOffset;
import java.util.*;

public final class PhoneInboxScanCheck {
    private static final class ListRowSource implements PhoneInboxScanner.RowSource {
        record Row(String address, String body, long date, int type, long id) {}
        private final List<Row> rows;
        private int idx = -1;

        ListRowSource(List<Row> rows) {
            this.rows = rows;
        }

        @Override public int count() { return rows.size(); }
        @Override public boolean next() { idx++; return idx < rows.size(); }
        @Override public String address() { return rows.get(idx).address(); }
        @Override public String body() { return rows.get(idx).body(); }
        @Override public long date() { return rows.get(idx).date(); }
        @Override public int type() { return rows.get(idx).type(); }
        @Override public long id() { return rows.get(idx).id(); }
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void checkZeroAndSmallInitialProgress() throws Exception {
        var events = new ArrayList<String>();
        var stages = new ArrayList<String>();
        var progress = new PhoneInboxScanner.Progress() {
            @Override public void onProgress(int processed, int total, List<Ledger.Message> snapshot) {
                events.add(processed + "/" + total);
            }
            @Override public boolean isPaused() { return false; }
            @Override public void onStage(String stage) { stages.add(stage); }
        };

        long[] highest = {-1};
        var emptyOut = PhoneInboxScanner.scan(new ListRowSource(Collections.emptyList()), Integer.MAX_VALUE, Collections.emptySet(), highest, true, progress);
        require(emptyOut.isEmpty(), "Empty source should yield empty list.");
        require(!stages.isEmpty() && "Reading Your SMS".equals(stages.get(0)), "Missing initial stage: " + stages);
        require(events.equals(List.of("0/0")), "Zero inbox must still report 0/0: " + events);

        events.clear();
        var smallRows = new ArrayList<ListRowSource.Row>();
        for (int i = 0; i < 15; i++) {
            smallRows.add(new ListRowSource.Row("FRIEND", "Hello #" + i, 1_700_000_000_000L + i, 1, 100L + i));
        }
        var smallOut = PhoneInboxScanner.scan(new ListRowSource(smallRows), Integer.MAX_VALUE, Collections.emptySet(), new long[]{-1}, true, progress);
        require(smallOut.isEmpty(), "Personal messages should all be filtered when financeOnly=true.");
        require(events.size() == 2 && "0/15".equals(events.get(0)) && "15/15".equals(events.get(1)),
            "Small non-bank inbox must report 0/15 then 15/15, got: " + events);
    }

    private static void checkNonBankMultiplesStillEmitProgress() throws Exception {
        var events = new ArrayList<int[]>();
        var rows = new ArrayList<ListRowSource.Row>(1000);
        for (int i = 1; i <= 1000; i++) {
            // Ensure 250, 500, 750, 1000 and almost all rows are rejected by BankSmsScope!
            if (i == 12 || i == 333 || i == 777) {
                rows.add(new ListRowSource.Row("AX-HDFCBK-S", "INR 420.00 debited via UPI to SWIGGY on 01-12-26. Avl Bal INR 5000.00", 1_700_000_000_000L + i, 1, i));
            } else if (i % 5 == 0) {
                rows.add(new ListRowSource.Row("AD-HDFCBK-S", "OTP is 123456 for your login. Do not share.", 1_700_000_000_000L + i, 1, i));
            } else {
                rows.add(new ListRowSource.Row("FRIEND" + (i % 10), "Chat message " + i, 1_700_000_000_000L + i, 1, i));
            }
        }
        var progress = new PhoneInboxScanner.Progress() {
            @Override public void onProgress(int processed, int total, List<Ledger.Message> snapshot) {
                events.add(new int[]{processed, total});
            }
            @Override public boolean isPaused() { return false; }
        };
        long[] highest = {-1};
        var kept = PhoneInboxScanner.scan(new ListRowSource(rows), Integer.MAX_VALUE, Collections.emptySet(), highest, true, progress);
        require(kept.size() == 3, "Expected 3 valid bank debits, got " + kept.size());
        require(highest[0] == 1000L, "Expected highest _id=1000, got " + highest[0]);
        require(events.size() == 11, "Expected 11 progress events (0,100..1000), got " + events.size());
        require(events.get(0)[0] == 0 && events.get(0)[1] == 1000, "First event must be 0/1000");
        require(events.get(events.size() - 1)[0] == 1000 && events.get(events.size() - 1)[1] == 1000, "Last event must be 1000/1000");
        for (int k = 1; k < events.size(); k++) {
            require(events.get(k)[0] > events.get(k - 1)[0], "Progress must advance monotonically");
        }
    }

    private static void checkPreFilterEquivalence() throws Exception {
        long now = 1_700_000_000_000L;
        var sampleRows = List.of(
            new ListRowSource.Row("AX-HDFCBK-S", "INR 550.00 debited via UPI to ZOMATO on 02-12-26. Avl Bal INR 9000.00", now, 1, 1),
            new ListRowSource.Row("VM-ICICIB-T", "Your Credit Card XX1234 spent Rs. 1,299.00 at AMAZON. Avl Limit Rs 80,000", now + 1, 1, 2),
            new ListRowSource.Row("JD-KOTAKB-S", "Sent Rs.200.00 from Kotak Bank AC X4321 to tea@okaxis on 02-12-26", now + 2, 1, 3),
            new ListRowSource.Row("VK-SBIINB-S", "Your a/c X9988 is credited for Rs. 5000.00. Avl Bal Rs 25000.00", now + 3, 1, 4),
            new ListRowSource.Row("AX-AXISBK-S", "Avl Bal in Axis Bank A/c XX5678 is INR 14200.50", now + 4, 1, 5),
            new ListRowSource.Row("AX-HDFCBK-S", "543210 is your OTP for transaction of INR 500 at FlipKart.", now + 5, 1, 6),
            new ListRowSource.Row("AX-HDFCBK-S", "Exclusive offer! Pre-approved loan up to Rs 5,00,000. Apply now!", now + 6, 1, 7),
            new ListRowSource.Row("HDFC-BK", "INR 100 debited from invalid hyphenated header", now + 7, 1, 8),
            new ListRowSource.Row("UNKNOWN", "INR 100 debited", now + 8, 1, 9),
            new ListRowSource.Row("AX-HDFCBK-S", "", now + 9, 1, 10),
            new ListRowSource.Row("AX-HDFCBK-S", null, now + 10, 1, 11),
            new ListRowSource.Row("AX-HDFCBK-S", "Sent item INR 100 debited", now + 11, 2, 12),
            new ListRowSource.Row("AX-ICICIB-S", "Credit Card XX9084 statement has been generated. Total Amount Due Rs 12,340.00", now + 12, 1, 13)
        );
        var fast = PhoneInboxScanner.scan(new ListRowSource(sampleRows), Integer.MAX_VALUE, Collections.emptySet(), new long[]{-1}, true, null);
        var legacy = new ArrayList<Ledger.Message>();
        for (var r : sampleRows) {
            if (r.body() == null) continue;
            var msg = new Ledger.Message(r.address(), r.body(), r.date(), r.type(), false);
            if (BankSmsScope.includes(msg)) legacy.add(msg);
        }
        require(fast.size() == legacy.size(), "Pre-filter size mismatch: fast=" + fast.size() + " legacy=" + legacy.size());
        for (int i = 0; i < fast.size(); i++) {
            require(fast.get(i).fingerprint().equals(legacy.get(i).fingerprint()), "Mismatch at index " + i);
            require(Objects.equals(BankBalances.bankForSender(sampleRows.get(i).address()),
                BankBalances.bankFor(new Ledger.Message(sampleRows.get(i).address(), "", now, 1, false))), "bankForSender parity mismatch");
        }
        require(BankBalances.bankForSender(null) == null && BankBalances.bankForSender("") == null, "Null/empty sender check");
        require(BankBalances.bankForSender("HDFC-BK") == null, "Invalid header must still be rejected");
        require("HDFC Bank".equals(BankBalances.bankForSender("ax-hdfcbk-s")), "Normalized sender header failed");
    }

    private static void checkTenThousandMixedScanAndRuleCacheParity() throws Exception {
        var rows = new ArrayList<ListRowSource.Row>(10_000);
        long base = 1_700_000_000_000L;
        for (int i = 0; i < 10_000; i++) {
            if (i % 20 == 0) {
                rows.add(new ListRowSource.Row("AX-HDFCBK-S",
                    "INR " + (100 + (i % 500)) + " debited via UPI to SWIGGY on 01-12-26. Avl Bal INR 10000.00 Ref 1234567890" + i,
                    base - i * 60_000L, 1, i + 1L));
            } else {
                rows.add(new ListRowSource.Row("INFO" + (i % 40),
                    "Regular non-bank notification #" + i + " visit https://example.com/item/" + i,
                    base - i * 60_000L, 1, i + 1L));
            }
        }
        var ticks = new ArrayList<Integer>();
        long t0 = System.nanoTime();
        var kept = PhoneInboxScanner.scan(new ListRowSource(rows), Integer.MAX_VALUE, Collections.emptySet(), new long[]{-1}, true,
            new PhoneInboxScanner.Progress() {
                @Override public void onProgress(int processed, int total, List<Ledger.Message> snapshot) {
                    ticks.add(processed);
                }
                @Override public boolean isPaused() { return false; }
            });
        long elapsedMs = Math.round((System.nanoTime() - t0) / 1e6);
        require(kept.size() == 500, "Expected 500 bank rows in 10k scan, got " + kept.size());
        require(ticks.size() == 101 && ticks.get(0) == 0 && ticks.get(100) == 10_000,
            "10k scan should emit 101 progress updates (0..10000), got " + ticks.size());
        require(elapsedMs < 15_000, "10k mixed scan took too long: " + elapsedMs + "ms");

        // Verify AutoCategorizer + SpendingLedger + ParsedSmsIndex parity
        DailyLedger daily = DailyLedger.EMPTY
            .with("payeerule:swiggy", "SPEND|Food|1700000000000");
        var ruleMap = PayeeRule.fromDaily(daily);
        var dict = AutoCategorizer.loadDictionary(null);
        var sample = kept.get(0);
        var r1 = AutoCategorizer.classify(sample, daily, dict, true);
        var r2 = AutoCategorizer.classify(sample, daily, ruleMap, dict, true);
        require(Objects.equals(r1, r2), "Precomputed payeeRules classify result mismatch: " + r1 + " vs " + r2);
        var ledger = SpendingLedger.build(kept, daily, FinanceAdjustments.EMPTY, ruleMap, Collections.emptyMap(), dict, true, ZoneOffset.UTC, base);
        var parsedWithResolved = ParsedSmsIndex.parse(sample, daily, FinanceAdjustments.EMPTY, ZoneOffset.UTC,
            ParsedSmsIndex.PARSER_VERSION, ParsedSmsIndex.rulesVersion(daily, FinanceAdjustments.EMPTY, true),
            dict, true, ledger.rowFor(sample.fingerprint()));
        require("Food".equals(parsedWithResolved.category()), "Expected resolved category Food, got " + parsedWithResolved.category());
    }

    private static void checkPauseAndInterrupt() throws Exception {
        var rows = new ArrayList<ListRowSource.Row>();
        for (int i = 0; i < 5; i++) {
            rows.add(new ListRowSource.Row("AX-HDFCBK-S", "INR 100 debited to SWIGGY", 1_700_000_000_000L + i, 1, i + 1L));
        }
        final boolean[] paused = {true};
        final boolean[] sawInitial = {false};
        var progress = new PhoneInboxScanner.Progress() {
            @Override public void onProgress(int processed, int total, List<Ledger.Message> snapshot) {
                if (processed == 0 && total == 5) sawInitial[0] = true;
            }
            @Override public boolean isPaused() { return paused[0]; }
        };
        var worker = new Thread(() -> {
            try {
                PhoneInboxScanner.scan(new ListRowSource(rows), Integer.MAX_VALUE, Collections.emptySet(), new long[]{-1}, true, progress);
                throw new AssertionError("Expected InterruptedIOException while paused.");
            } catch (InterruptedIOException expected) {
                // Expected when interrupted while paused.
            } catch (Exception other) {
                throw new RuntimeException(other);
            }
        });
        worker.start();
        Thread.sleep(100);
        require(sawInitial[0], "Initial (0, 5) progress must emit even before entering pause.");
        worker.interrupt();
        worker.join(2_000);
        require(!worker.isAlive(), "Interrupted paused scan did not exit cleanly.");
    }

    public static void main(String[] args) throws Exception {
        checkZeroAndSmallInitialProgress();
        checkNonBankMultiplesStillEmitProgress();
        checkPreFilterEquivalence();
        checkTenThousandMixedScanAndRuleCacheParity();
        checkPauseAndInterrupt();
        System.out.println("PhoneInboxScanCheck: ALL PASSED");
    }
}
