package app.smsworkbench;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

record FinanceAdjustments(Set<String> duplicates, Map<String, Long> refunds, Set<String> repayments, Map<String, Trip.Method> paymentMethods) {
    static final FinanceAdjustments EMPTY = new FinanceAdjustments(Collections.emptySet(), Collections.emptyMap(), Collections.emptySet(), Collections.emptyMap());

    Trip.Method method(Ledger.Message message) {
        if (ManualCash.isManual(message)) return Trip.Method.CASH;
        if (!paymentMethods.isEmpty()) {
            var corrected = paymentMethods.get(CategoryReview.fingerprint(message));
            if (corrected != null) return corrected;
        }
        return Trip.classify(message.body);
    }

    BigDecimal expense(Ledger.Message message) {
        var original = Ledger.expense(message);
        if (original == null || (duplicates.isEmpty() && refunds.isEmpty())) return original;
        String id = CategoryReview.fingerprint(message);
        if (duplicates.contains(id)) return null;
        return original.subtract(CategorySplit.rupees(refunds.getOrDefault(id, 0L))).max(BigDecimal.ZERO);
    }

    Map<String, BigDecimal> allocations(Ledger.Message message) {
        var raw = Ledger.allocations(message);
        if (raw.isEmpty() || (duplicates.isEmpty() && refunds.isEmpty())) return raw;
        var net = expense(message);
        if (net == null || net.signum() == 0) return Collections.emptyMap();
        var original = Ledger.expense(message);
        if (net.compareTo(original) == 0) return raw;
        var personal = Ledger.total(raw);
        long allocated = CategorySplit.paise(personal.multiply(net).divide(original, 2, RoundingMode.HALF_UP));
        var portions = PeopleSplit.apportioned(allocated, raw.values().stream().mapToLong(CategorySplit::paise).toArray());
        var result = new LinkedHashMap<String, BigDecimal>();
        int index = 0;
        for (String name : raw.keySet()) {
            if (portions[index] > 0) result.put(name, CategorySplit.rupees(portions[index]));
            index++;
        }
        return result;
    }
}
