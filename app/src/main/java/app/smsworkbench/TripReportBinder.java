package app.smsworkbench;

import android.app.AlertDialog;
import android.content.*;
import android.net.Uri;
import android.widget.Button;
import java.util.function.*;

/** Trip report export/copy actions; the activity keeps its lifecycle-owned task executor. */
final class TripReportBinder {
    interface PdfWork { void generate(Trip trip, Trip.Summary summary, Supplier<DailyLedger> catalog, Consumer<Uri> ready); }
    private final TripActivity host;
    private final PdfWork pdf;
    private final Consumer<String> toast;
    private final Consumer<Button> copiedIcon;
    TripReportBinder(TripActivity host, PdfWork pdf, Consumer<String> toast, Consumer<Button> copiedIcon) {
        this.host = host; this.pdf = pdf; this.toast = toast; this.copiedIcon = copiedIcon;
    }

    void shareReport(Trip selected, Trip.Summary summary, Supplier<DailyLedger> catalog) {
        new AlertDialog.Builder(host.dialogContext()).setTitle(R.string.ui_title_share_trip_report_0bea2a)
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
