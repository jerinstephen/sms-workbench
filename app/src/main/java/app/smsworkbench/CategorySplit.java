package app.smsworkbench;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;

final class CategorySplit {
    record Part(String category, long paise) {}

    static long paise(BigDecimal amount) {
        return amount.movePointRight(2).longValueExact();
    }

    static BigDecimal rupees(long paise) {
        return BigDecimal.valueOf(paise, 2);
    }

    static long allocated(List<Part> parts) {
        var seen = new HashSet<String>();
        long total = 0;
        for (var part : parts) {
            if (part.category() == null || !Ledger.validOverride(part.category())
                    || Ledger.EXCLUDED.equals(part.category()) || !seen.add(part.category()) || part.paise() <= 0) {
                throw new IllegalArgumentException("Use each category once and enter a positive amount.");
            }
            total = Math.addExact(total, part.paise());
        }
        return total;
    }

    static void validate(List<Part> parts, BigDecimal amount) {
        if (!parts.isEmpty() && (amount == null || parts.size() < 2 || allocated(parts) != paise(amount))) {
            throw new IllegalArgumentException("Split amounts must match the original debit.");
        }
    }
}
