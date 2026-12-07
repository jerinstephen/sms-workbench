package app.smsworkbench;
import java.math.*;
import java.time.*;
import java.util.*;

final class CardPurchaseImpact {
    record Impact(BigDecimal cycleAfter, BigDecimal creditAfter, BigDecimal usedAfter) {}
    record Window(String title, LocalDate statement, LocalDate due, long days, boolean longest) {}
    static Impact from(CardDetailModel.Prepared card, BigDecimal price) {
        BigDecimal available = card.liability() == null || card.liability().available() == null ? null : card.liability().available().subtract(price);
        BigDecimal used = card.liability() == null || card.billing().limit() == null ? null
            : card.liability().amount().add(price).multiply(BigDecimal.valueOf(100)).divide(card.billing().limit(), 0, RoundingMode.HALF_UP);
        return new Impact(card.billing().spending().add(price), available, used);
    }
    static List<Window> windows(List<CardDetailModel.Prepared> cards, LocalDate today) {
        var result = new ArrayList<Window>();
        long longest = cards.stream().filter(c -> c.billing().cycle() != null)
            .mapToLong(c -> c.billing().cycle().due().toEpochDay() - today.toEpochDay()).max().orElse(0);
        for (var c : cards) if (c.billing().cycle() != null) {
            var cycle = c.billing().cycle();
            long days = Math.max(0, cycle.due().toEpochDay() - today.toEpochDay());
            result.add(new Window(c.title(), cycle.end(), cycle.due(), days, days == longest));
        }
        return List.copyOf(result);
    }
}
