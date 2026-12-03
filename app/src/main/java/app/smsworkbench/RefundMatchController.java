package app.smsworkbench;

import android.app.AlertDialog;
import java.time.*;
import java.util.*;

/** Confirmed refund matching reuses the existing review ledger and spending adjustments. */
final class RefundMatchController {
    static List<Ledger.Message> candidates(WorkbenchData data, Ledger.Message refund) {
        String id = refund.fingerprint();
        for (var trip : data.trips()) if (trip.reconciliation().refunds().containsKey(id)) return Collections.emptyList();
        for (String key : data.daily().confirmedReviews())
            if (key.startsWith("review:Refund:") && key.endsWith(":" + id)) return Collections.emptyList();
        var adjustments = data.adjustments();
        var out = new ArrayList<Ledger.Message>();
        for (var message : data.inbox().messages()) {
            if (message.date > refund.date || message.transaction() == null || message.transaction().kind != FinanceSms.Kind.EXPENSE) continue;
            var amount = adjustments.expense(message);
            if (amount != null && amount.compareTo(refund.transaction().amount) >= 0) out.add(message);
        }
        String merchant = CategoryReview.merchant(refund);
        out.sort(Comparator.comparing((Ledger.Message message) -> !merchant.equalsIgnoreCase(CategoryReview.merchant(message)))
            .thenComparing(Comparator.comparingLong((Ledger.Message message) -> message.date).reversed()));
        return new ArrayList<>(out.subList(0, Math.min(20, out.size())));
    }
    static void show(MainActivity activity, Ledger.Message refund, List<Ledger.Message> candidates) {
        if (candidates.isEmpty()) {
            new AlertDialog.Builder(activity).setTitle("No unmatched purchase found")
                .setMessage("This refund may already be linked, or the original purchase is missing from saved SMS.")
                .setPositiveButton("View refund", (dialog, which) -> activity.showMessage(refund)).show();
            return;
        }
        String[] labels = candidates.stream().map(message -> CategoryReview.merchant(message) + " · "
            + NotificationFactory.money(message.transaction().amount) + " · "
            + Instant.ofEpochMilli(message.date).atZone(ZoneId.systemDefault()).toLocalDate()).toArray(String[]::new);
        new AlertDialog.Builder(activity).setTitle("Match refund to a purchase").setItems(labels, (dialog, which) -> {
            var purchase = candidates.get(which);
            new AlertDialog.Builder(activity).setTitle("Confirm refund match")
                .setMessage(NotificationFactory.money(refund.transaction().amount) + " refunded against " + CategoryReview.merchant(purchase)
                    + ". This reduces detected purchase spending.")
                .setNegativeButton("Cancel", null).setPositiveButton("Match", (confirm, selected) ->
                    activity.saveDaily(journal -> journal.with("review:Refund:" + purchase.fingerprint() + ":" + refund.fingerprint(), "confirmed"), () -> {})).show();
        }).setNegativeButton("Cancel", null).show();
    }
}
