package app.smsworkbench;
import app.smsworkbench.core.logging.SafeLog;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * Shared thread-safe cache & Room persistence for Balance After Commitments snapshots.
 * Coalesces concurrent background refreshes, retains last valid timestamp on error, and avoids
 * scanning the full SMS archive for simple commitment edits.
 */
final class CommitmentsRepository {
    static final String PART_SNAPSHOT = "commitments/snapshot";
    private static final int CALCULATION_VERSION = 3;
    private static final Object COMPUTE_LOCK = new Object();

    private static volatile CommitmentsSnapshotCodec.PersistedEnvelope memoryCache;
    private static volatile boolean lastRefreshFailed;

    private CommitmentsRepository() {}

    static boolean lastRefreshFailed() {
        return lastRefreshFailed;
    }

    static void invalidateMemory() {
        memoryCache = null;
    }

    static void clearPersisted(Context context) {
        memoryCache = null;
        lastRefreshFailed = false;
        if (context == null) return;
        try {
            WorkbenchDatabase.open(context).parts().remove(PART_SNAPSHOT);
        } catch (Exception failure) { SafeLog.failure("CommitmentsRepository-site-39", failure);}
    }

    /** Fast non-destructive lookup retaining the last valid snapshot & timestamp even after failures. */
    static CommitmentModels.CommitmentsSnapshot peekBest(Context context) {
        var mem = memoryCache;
        if (mem != null) return mem.snapshot();
        if (context == null) return null;
        try {
            var db = WorkbenchDatabase.open(context);
            if (!db.parts().exists(PART_SNAPSHOT)) return null;
            byte[] raw = db.get(PART_SNAPSHOT);
            var decoded = CommitmentsSnapshotCodec.decode(raw);
            memoryCache = decoded;
            return decoded.snapshot();
        } catch (Exception failure) { SafeLog.failure("CommitmentsRepository-site-54", failure);
            return null;
        }
    }

    /** Returns fresh cached snapshot or computes & persists one on a worker thread. */
    static CommitmentModels.CommitmentsSnapshot getOrCompute(
            Context context,
            WorkbenchStore store,
            boolean forceRecompute,
            ZoneId zone
    ) {
        Context app = context.getApplicationContext();
        ZoneId z = zone == null ? ZoneId.systemDefault() : zone;
        LocalDate today = LocalDate.now(z);
        Set<String> hiddenCards = hiddenCardKeys(app);
        String cacheKey = snapshotCacheKey(today, z, hiddenCards);
        long rev = WorkbenchStore.revision();

        var existing = memoryCache;
        if (!forceRecompute && existing != null
                && existing.dataRevision() == rev
                && existing.cacheKey().equals(cacheKey)) {
            return existing.snapshot();
        }

        synchronized (COMPUTE_LOCK) {
            try {
                WorkbenchStore activeStore = store != null ? store : new WorkbenchStore(app);
                long currentRev = WorkbenchStore.revision();
                long currentInboxRev = WorkbenchStore.inboxRevision();
                var recheck = memoryCache;
                if (!forceRecompute && recheck != null
                        && recheck.dataRevision() == currentRev
                        && recheck.cacheKey().equals(cacheKey)) {
                    return recheck.snapshot();
                }

                if (!forceRecompute && recheck == null) {
                    CommitmentModels.CommitmentsSnapshot persisted = peekBest(app);
                    var loadedEnv = memoryCache;
                    if (persisted != null && loadedEnv != null
                            && loadedEnv.dataRevision() == currentRev
                            && loadedEnv.cacheKey().equals(cacheKey)) {
                        lastRefreshFailed = false;
                        return persisted;
                    }
                }

                var state = activeStore.readFinanceState();
                var data = state == null ? null : state.data();
                List<Ledger.Message> messages = data != null && data.inbox() != null
                    ? data.inbox().messages() : Collections.emptyList();
                DailyLedger daily = data != null && data.daily() != null ? data.daily() : DailyLedger.EMPTY;
                FinanceAdjustments adjustments = data != null && data.adjustments() != null
                    ? data.adjustments() : FinanceAdjustments.EMPTY;
                Map<String, PayeeRule> rules = activeStore.allPayeeRules();
                List<BankBalances.History> histories = BankBalances.history(messages, z, daily);

                var snapshot = CommitmentEngine.compute(
                    messages, daily, adjustments, rules, histories,
                    hiddenCards,
                    today, z, System.currentTimeMillis()
                );
                persistEnvelope(app, currentRev, currentInboxRev, cacheKey, snapshot);
                lastRefreshFailed = false;
                return snapshot;
            } catch (Exception failed) {
                lastRefreshFailed = true;
                CommitmentModels.CommitmentsSnapshot previous = peekBest(app);
                return previous;
            }
        }
    }

    /** Recomputes snapshot immediately from already-loaded inbox memory after commitment edits (no Room rebuild). */
    static CommitmentModels.CommitmentsSnapshot recomputeIncremental(
            Context context,
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> rules,
            List<BankBalances.History> histories,
            ZoneId zone
    ) {
        Context app = context.getApplicationContext();
        ZoneId z = zone == null ? ZoneId.systemDefault() : zone;
        LocalDate today = LocalDate.now(z);
        Set<String> hiddenCards = hiddenCardKeys(app);
        String cacheKey = snapshotCacheKey(today, z, hiddenCards);
        long currentRev = WorkbenchStore.revision();
        long currentInboxRev = WorkbenchStore.inboxRevision();
        synchronized (COMPUTE_LOCK) {
            try {
                var snapshot = CommitmentEngine.compute(
                    messages, daily, adjustments, rules, histories,
                    hiddenCards,
                    today, z, System.currentTimeMillis()
                );
                persistEnvelope(app, currentRev, currentInboxRev, cacheKey, snapshot);
                lastRefreshFailed = false;
                return snapshot;
            } catch (Exception failed) {
                lastRefreshFailed = true;
                return peekBest(app);
            }
        }
    }

    private static void persistEnvelope(
            Context app,
            long dataRevision,
            long inboxRevision,
            String cacheKey,
            CommitmentModels.CommitmentsSnapshot snapshot
    ) {
        var env = new CommitmentsSnapshotCodec.PersistedEnvelope(dataRevision, inboxRevision, cacheKey, snapshot);
        memoryCache = env;
        try {
            byte[] encoded = CommitmentsSnapshotCodec.encode(env);
            WorkbenchDatabase.open(app).put(PART_SNAPSHOT, encoded);
        } catch (Exception failure) { SafeLog.failure("CommitmentsRepository-site-174", failure);
            // Non-fatal; in-memory snapshot remains valid.
        }
    }

    private static Set<String> hiddenCardKeys(Context context) {
        SharedPreferences prefs = context.getApplicationContext().getSharedPreferences("card_settings", Context.MODE_PRIVATE);
        var hidden = new TreeSet<String>();
        for (var entry : prefs.getAll().entrySet()) {
            if (entry.getKey().startsWith("hidden:") && Boolean.TRUE.equals(entry.getValue())) {
                hidden.add(entry.getKey().substring("hidden:".length()));
            }
        }
        return hidden;
    }

    private static String snapshotCacheKey(LocalDate today, ZoneId zone, Set<String> hiddenCards) {
        return CALCULATION_VERSION + "|" + today + "|" + zone.getId() + "|" + hiddenCards;
    }
}
