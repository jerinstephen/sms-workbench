package app.smsworkbench.domain.journal;

import app.smsworkbench.DailyLedger;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Pure-JVM diff classifier for DailyLedger mutations to scope incremental index and summary updates. */
public final class JournalDiff {
    public record Plan(
            boolean requiresGlobalRebuild,
            boolean flowChanged,
            Set<String> affectedFps,
            Map<String, Long> merchantSince,
            Set<String> payeeRuleKeys
    ) {
        public boolean hasAnyIndexWork() {
            return requiresGlobalRebuild || !affectedFps.isEmpty() || !merchantSince.isEmpty() || !payeeRuleKeys.isEmpty();
        }
    }

    private JournalDiff() {}

    public static Plan analyze(DailyLedger previous, DailyLedger next) {
        DailyLedger prevSafe = previous == null ? DailyLedger.EMPTY : previous;
        DailyLedger nextSafe = next == null ? DailyLedger.EMPTY : next;
        var allKeys = new HashSet<String>(prevSafe.keys());
        allKeys.addAll(nextSafe.keys());

        boolean requiresGlobal = false;
        boolean flowChanged = false;
        var fps = new LinkedHashSet<String>();
        var merchantSince = new LinkedHashMap<String, Long>();
        var payeeRuleKeys = new LinkedHashSet<String>();

        for (String key : allKeys) {
            String prevVal = prevSafe.get(key);
            String nextVal = nextSafe.get(key);
            if (Objects.equals(prevVal, nextVal)) continue;

            if ("self_ids".equals(key) || key.startsWith("teach-rule:")) {
                requiresGlobal = true;
                flowChanged = true;
                continue;
            }
            if (key.startsWith("merchant:") || key.startsWith("merchantdate:")) {
                String vendor = key.startsWith("merchant:")
                    ? key.substring("merchant:".length())
                    : key.substring("merchantdate:".length());
                if (!vendor.isEmpty()) {
                    long prevSince = parseLongSafe(prevSafe.get("merchantdate:" + vendor));
                    long nextSince = parseLongSafe(nextSafe.get("merchantdate:" + vendor));
                    long minSince = Math.min(prevSince, nextSince);
                    merchantSince.merge(vendor, minSince, Math::min);
                }
                continue;
            }
            if (key.startsWith("payeerule:")) {
                String payeeKey = key.substring("payeerule:".length());
                if (!payeeKey.isEmpty()) payeeRuleKeys.add(payeeKey);
                flowChanged = true;
                continue;
            }
            if (key.startsWith("review:")) {
                String[] parts = key.split(":");
                if (parts.length == 4) {
                    if (!parts[2].isEmpty()) fps.add(parts[2]);
                    if (!parts[3].isEmpty()) fps.add(parts[3]);
                } else {
                    requiresGlobal = true;
                }
                flowChanged = true;
                continue;
            }
            if (key.startsWith("flowpair:")) {
                String fp = key.substring("flowpair:".length());
                if (!fp.isEmpty()) fps.add(fp);
                if (!prevVal.isEmpty()) fps.add(prevVal);
                if (!nextVal.isEmpty()) fps.add(nextVal);
                flowChanged = true;
                continue;
            }
            int sep = key.indexOf(':');
            if (sep > 0) {
                String prefix = key.substring(0, sep);
                String fp = key.substring(sep + 1);
                if ("flow".equals(prefix) || "flowsrc".equals(prefix) || "flowdismiss".equals(prefix)
                        || "exclude".equals(prefix)) {
                    if (!fp.isEmpty()) fps.add(fp);
                    flowChanged = true;
                } else if ("category".equals(prefix) || "note".equals(prefix) || "tags".equals(prefix)
                        || "triptag".equals(prefix) || "split".equals(prefix) || "people".equals(prefix)
                        || "method".equals(prefix) || "cardpayacct".equals(prefix)
                        || "card-refund-watch".equals(prefix)) {
                    if (!fp.isEmpty()) fps.add(fp);
                }
            }
        }
        return new Plan(requiresGlobal, flowChanged, fps, merchantSince, payeeRuleKeys);
    }

    private static long parseLongSafe(String raw) {
        if (raw == null || raw.isEmpty()) return 0L;
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }
}
