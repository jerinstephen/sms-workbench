package app.smsworkbench;

import android.os.Looper;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Repository encapsulating PayeeRule persistence in Room and lock-free UI snapshot cache access. */
final class PayeeRuleRepository {
    private final PayeeRuleSnapshot cache;

    PayeeRuleRepository(PayeeRuleSnapshot cache) {
        this.cache = cache;
    }

    Map<String, PayeeRule> loadLocked(WorkbenchDatabase db) {
        var map = new LinkedHashMap<String, PayeeRule>();
        for (var r : db.spending().allPayeeRules()) {
            FlowType ft = FlowType.fromStored(r.flowType, null);
            if (ft != null) map.put(r.payeeKey, new PayeeRule(r.payeeKey, ft, r.category, r.createdAt));
        }
        cache.replace(map);
        return map;
    }

    void syncToRoomLocked(WorkbenchDatabase db, DailyLedger daily, Map<String, PayeeRule> existingRoomRules) {
        if (daily == null) return;
        var dailyRules = PayeeRule.fromDaily(daily);
        for (var rule : dailyRules.values()) {
            var old = existingRoomRules.get(rule.payeeKey());
            if (old == null || old.flowType() != rule.flowType() || !Objects.equals(old.category(), rule.category())) {
                upsertRow(db, rule, rule.createdAt());
                existingRoomRules.put(rule.payeeKey(), rule);
            }
        }
        cache.replace(existingRoomRules);
    }

    void replaceAllLocked(WorkbenchDatabase db, List<PayeeRule> rules) {
        db.spending().clearPayeeRules();
        var next = new LinkedHashMap<String, PayeeRule>();
        if (rules != null) {
            for (var r : rules) {
                upsertRow(db, r, r.createdAt());
                next.put(r.payeeKey(), r);
            }
        }
        cache.replace(next);
    }

    static void upsertRow(WorkbenchDatabase db, PayeeRule rule, long createdAt) {
        var row = new WorkbenchDatabase.PayeeRuleRow();
        row.payeeKey = rule.payeeKey();
        row.flowType = rule.flowType().name();
        row.category = rule.category();
        row.createdAt = createdAt;
        db.spending().upsertPayeeRule(row);
    }

    Map<String, PayeeRule> allRules(WorkbenchDatabase db, Object lock) {
        var cachedCopy = cache.peekCopy();
        if (cachedCopy != null) return cachedCopy;
        // Check before acquiring LOCK: import/index writes may hold it for seconds.
        if (Looper.getMainLooper() == Looper.myLooper()) return Collections.emptyMap();
        synchronized (lock) {
            var syncedCopy = cache.peekCopy();
            return syncedCopy != null ? syncedCopy : new LinkedHashMap<>(loadLocked(db));
        }
    }

    Map<String, PayeeRule> rulesForUi(DailyLedger daily) {
        return cache.peekCopyOrDaily(daily);
    }

    void saveRule(WorkbenchDatabase db, Object lock, PayeeRule rule) {
        if (rule == null || rule.payeeKey().isEmpty() || rule.flowType() == FlowType.NOT_ME) return;
        synchronized (lock) {
            upsertRow(db, rule, rule.createdAt());
            if (!cache.isReady()) loadLocked(db);
            else cache.upsert(rule);
        }
    }

    void deleteRule(WorkbenchDatabase db, Object lock, String payeeKey) {
        if (payeeKey == null || payeeKey.isEmpty()) return;
        synchronized (lock) {
            String norm = PayeeRule.normalizeKey(payeeKey);
            db.spending().deletePayeeRule(norm);
            cache.remove(norm);
        }
    }
}
