package app.smsworkbench;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Thread-safe copy-on-write snapshot holder for lock-free UI reads of payee rules. */
final class PayeeRuleSnapshot {
    private volatile Map<String, PayeeRule> snapshot;

    boolean isReady() {
        return snapshot != null;
    }

    Map<String, PayeeRule> peekCopy() {
        var current = snapshot;
        return current == null ? null : new LinkedHashMap<>(current);
    }

    Map<String, PayeeRule> peekCopyOrDaily(DailyLedger daily) {
        var current = snapshot;
        return current != null ? new LinkedHashMap<>(current) : PayeeRule.fromDaily(daily);
    }

    void replace(Map<String, PayeeRule> rules) {
        snapshot = rules == null || rules.isEmpty()
            ? Collections.emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(rules));
    }

    void upsert(PayeeRule rule) {
        if (rule == null || rule.payeeKey() == null || rule.payeeKey().isEmpty()) return;
        var current = snapshot;
        if (current == null) return;
        var next = new LinkedHashMap<>(current);
        next.put(rule.payeeKey(), rule);
        snapshot = Collections.unmodifiableMap(next);
    }

    void remove(String normalizedKey) {
        if (normalizedKey == null || normalizedKey.isEmpty()) return;
        var current = snapshot;
        if (current == null) return;
        var next = new LinkedHashMap<>(current);
        next.remove(normalizedKey);
        snapshot = Collections.unmodifiableMap(next);
    }

    void clear() {
        snapshot = null;
    }
}
