package app.smsworkbench;
import app.smsworkbench.core.privacy.SensitiveClipboard;

import android.content.*;
import android.net.Uri;
import android.widget.Button;
import android.widget.LinearLayout;
import java.util.function.*;

/** Trip report screen binder and export/copy actions; the activity keeps its lifecycle-owned task executor. */
final class TripReportBinder {
    interface PdfWork { void generate(Trip trip, Trip.Summary summary, Supplier<DailyLedger> catalog, Consumer<Uri> ready); }
    private final TripActivity host;
    private final PdfWork pdf;
    private final Consumer<String> toast;
    private final Consumer<Button> copiedIcon;
    TripReportBinder(TripActivity host, PdfWork pdf, Consumer<String> toast, Consumer<Button> copiedIcon) {
        this.host = host; this.pdf = pdf; this.toast = toast; this.copiedIcon = copiedIcon;
    }

    static void bindScreen(TripActivity host, LinearLayout page, Trip trip, Trip.Summary summary, DailyLedger catalog) {
        var hero = host.card(page);
        host.text(hero, trip.name(), 20, host.ink, true);
        host.text(hero, trip.dateRange() + " · " + trip.travelers().size() + " travelers", 12, host.muted, false);
        host.text(hero, Trip.money(summary.total()), 30, host.ink, true);
        host.text(hero, "Total · Your share " + Trip.money(summary.balances().get(Trip.YOU).share()), 13, host.muted, false);

        var table = host.card(page);
        host.text(table, "Name       Paid       Share       Balance", 12, host.muted, true);
        for (var entry : summary.balances().entrySet()) {
            host.text(table, entry.getKey(), 15, host.ink, true);
            var balance = entry.getValue();
            host.text(table, Trip.money(balance.paid()) + "  ·  " + Trip.money(balance.share()) + "  ·  " + Trip.money(balance.net()),
                13, host.muted, false);
        }
        var unequal = summary.included().stream().filter(item -> trip.shares(item, trip.choice(item)).size() != trip.travelers().size()
            || !trip.choice(item).custom().isEmpty()).collect(java.util.stream.Collectors.toList());
        if (!unequal.isEmpty()) {
            var warning = host.card(page);
            host.text(warning, "Unequal splits", 15, 0xFFE6C866, true);
            for (var item : unequal) {
                host.text(warning, item.display() + " · shared by " + trip.shares(item, trip.choice(item)).size()
                    + " of " + trip.travelers().size(), 13, host.muted, false);
            }
        }
        host.text(page, "Generated from your SMS and manual entries", 12, host.muted, false);
        host.button(page, "Share on WhatsApp", null, false, () -> {
            var send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, trip.report(summary, catalog)).setPackage("com.whatsapp");
            try { host.startActivity(send); } catch (ActivityNotFoundException missing) { host.toast("WhatsApp is not installed."); }
        });
    }

    void shareReport(Trip selected, Trip.Summary summary, Supplier<DailyLedger> catalog) {
        PrivacyDialog.builder(host).setTitle(R.string.ui_title_share_trip_report_0bea2a)
            .setItems(new String[]{"PDF table", "Text message"}, (dialog, option) -> {
                if (option == 1) {
                    var intent = new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, selected.report(summary, catalog.get()));
                    openReportShare(intent);
                } else {
                    toast.accept("Preparing PDF…");
                    pdf.generate(selected, summary, catalog, uri -> {
                        var intent = new Intent(Intent.ACTION_SEND).setType(TripReportFiles.MIME)
                            .putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        intent.setClipData(ClipData.newUri(host.getContentResolver(), "Trip expense report", uri));
                        openReportShare(intent);
                    });
                }
            }).setNegativeButton(R.string.ui_button_cancel_19766e, null).show();
    }

    void openReportShare(Intent intent) {
        try {
            host.startActivity(Intent.createChooser(intent, "Share trip report"));
        } catch (RuntimeException error) {
            toast.accept("Could not open sharing. Try copying the report.");
        }
    }

    void copyReport(Button button, String report) {
        try {
            SensitiveClipboard.copy(host, "Trip expense report", report);
            button.setText(R.string.ui_text_copied_8d525e);
            copiedIcon.accept(button);
            button.postDelayed(() -> button.setText(R.string.ui_text_copy_e21f93), 1800);
            toast.accept("Report copied");
        } catch (RuntimeException error) {
            toast.accept("Could not copy this report.");
        }
    }

}
