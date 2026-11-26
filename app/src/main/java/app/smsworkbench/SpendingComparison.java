package app.smsworkbench;

import java.math.BigDecimal;
import java.math.RoundingMode;

record SpendingComparison(BigDecimal change, BigDecimal percent) {
    static SpendingComparison from(BigDecimal today, BigDecimal reference) {
        var change = today.subtract(reference);
        var percent = reference.signum() == 0 ? null
            : change.movePointRight(2).divide(reference, 1, RoundingMode.HALF_UP);
        return new SpendingComparison(change, percent);
    }
}
