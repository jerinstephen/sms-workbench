package app.smsworkbench;

import android.graphics.*;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.time.format.DateTimeFormatter;

final class TripPdf {
    private static final int WIDTH = 595;
    private static final int HEIGHT = 842;
    private static final int MARGIN = 34;
    private static final int INNER = WIDTH - MARGIN * 2;
    private static final int INK = 0xFF172B25;
    private static final int MUTED = 0xFF536960;
    private static final int TINT = 0xFFE9F4EE;
    private static final int RULE = 0xFFD6E4DD;

    private TripPdf() {}

    static void write(File file, Trip trip, Trip.Summary summary, DailyLedger catalog) throws IOException {
        var document = new PdfDocument();
        try (var output = new FileOutputStream(file)) {
            var layout = new ReportLayout(document);
            try {
                layout.line("TRIP EXPENSE REPORT", 10, MUTED, true);
                layout.line(trip.name(), 24, INK, true);
                layout.line(trip.dateRange() + " · " + trip.zone(), 11, MUTED, false);
                layout.line("Purchases " + Trip.money(summary.purchases()) + "   ·   Refunds " + Trip.money(summary.refunded())
                    + "   ·   Net " + Trip.money(summary.total()), 12, INK, true);
                layout.line(summary.included().size() + " expenses · Settlement in INR", 10, MUTED, false);
                layout.line("SMS-detected expenses and manual entries · Unrecorded payments may be missing.", 10, MUTED, false);

                layout.table("Expenses", new int[]{109, 151, 83, 76, 108}, "Date and time", "Expense", "Category", "Method", "Net amount");
                for (var item : summary.included()) {
                    String name = item.reportName() + (item.isManual() ? " · Manual" : "");
                    var exchange = trip.extras().exchanges().get(item.id());
                    if (exchange != null) name += "\n" + exchange.label();
                    long net = trip.netAmount(item);
                    String amount = Trip.money(net);
                    if (net != item.amount()) amount += "\nRefund " + Trip.money(item.amount() - net);
                    var shares = trip.reportShares(item);
                    layout.row(trip.timestamp(item), name, catalog.displayName(trip.category(item)), trip.method(item).label, amount);
                    if (!shares.isEmpty()) {
                        layout.line("Split · " + item.reportName(), 10, INK, true);
                        for (String share : shares) layout.line(share, 10, MUTED, false);
                    }
                }
                if (summary.included().isEmpty()) layout.row("", "No included expenses", "", "", "");

                if (!summary.byCategory().isEmpty()) {
                    layout.table("Net spending by category", new int[]{327, 200}, "Category", "Net total");
                    summary.byCategory().forEach((category, total) -> layout.row(catalog.displayName(category), Trip.money(total)));
                }

                layout.table("Payment totals", new int[]{327, 200}, "Method", "Net total");
                summary.byMethod().forEach((method, total) -> layout.row(method.label, Trip.money(total)));

                layout.table("Balances", new int[]{135, 96, 96, 96, 104}, "Traveler", "Paid", "Share", "Settled", "Outstanding");
                summary.balances().forEach((traveler, balance) -> layout.row(trip.reportTraveler(traveler),
                    Trip.money(balance.paid()), Trip.money(balance.share()), Trip.money(balance.settled()),
                    Trip.money(balance.net()) + (balance.overpaid() ? "\nOverpaid" : "")));

                if (!trip.reconciliation().payments().isEmpty()) {
                    layout.table("Recorded repayments", new int[]{145, 145, 117, 120}, "From", "To", "Date and time", "Amount");
                    var date = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm");
                    trip.reconciliation().payments().values().forEach(payment -> layout.row(
                        trip.reportTraveler(payment.from()), trip.reportTraveler(payment.to()),
                        date.format(payment.time().atZone(trip.zone())), Trip.money(payment.paise())));
                }
                layout.table("Who pays whom", new int[]{195, 195, 137}, "From", "To", "Amount");
                if (summary.transfers().isEmpty()) layout.row("No transfers needed", "", "");
                for (var transfer : summary.transfers()) {
                    layout.row(trip.reportTraveler(transfer.from()), trip.reportTraveler(transfer.to()), Trip.money(transfer.amount()));
                }
            } finally {
                layout.finish();
            }
            document.writeTo(output);
        } finally {
            document.close();
        }
    }

    private static final class ReportLayout {
        private final PdfDocument document;
        private final Paint rule = new Paint(Paint.ANTI_ALIAS_FLAG);
        private PdfDocument.Page page;
        private int number, y;
        private String[] headings;
        private int[] widths;

        ReportLayout(PdfDocument document) {
            this.document = document;
            nextPage();
        }

        void line(String text, int size, int color, boolean bold) {
            var block = block(text, INNER, size, color, bold, false);
            if (y + block.getHeight() + 5 > HEIGHT - MARGIN) nextPage();
            draw(block, MARGIN, y);
            y += block.getHeight() + 5;
        }

        void table(String title, int[] widths, String... headings) {
            this.headings = null;
            y += 12;
            if (y + 66 > HEIGHT - MARGIN) nextPage();
            line(title, 14, INK, true);
            this.widths = widths;
            this.headings = headings;
            cells(true, headings);
        }

        void row(String... values) { cells(false, values); }

        private void cells(boolean header, String... values) {
            var columns = new StaticLayout[values.length];
            int height = 0;
            for (int i = 0; i < values.length; i++) {
                columns[i] = block(values[i], widths[i] - 14, 10, INK, header, i == values.length - 1);
                height = Math.max(height, columns[i].getHeight());
            }
            height += 12;
            if (y + height > HEIGHT - MARGIN) {
                nextPage();
                if (!header && headings != null) cells(true, headings);
            }
            if (header) {
                rule.setColor(TINT);
                page.getCanvas().drawRect(MARGIN, y, WIDTH - MARGIN, y + height, rule);
            }
            int left = MARGIN + 7;
            for (int i = 0; i < columns.length; i++) {
                draw(columns[i], left, y + 6);
                left += widths[i];
            }
            y += height;
            rule.setColor(RULE);
            page.getCanvas().drawLine(MARGIN, y, WIDTH - MARGIN, y, rule);
        }

        private void nextPage() {
            finish();
            page = document.startPage(new PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, ++number).create());
            page.getCanvas().drawColor(Color.WHITE);
            y = MARGIN;
        }

        void finish() {
            if (page == null) return;
            draw(block("SMS Workbench  ·  " + number, INNER, 9, MUTED, false, true), MARGIN, HEIGHT - 24);
            document.finishPage(page);
            page = null;
        }

        private void draw(StaticLayout text, int x, int y) {
            Canvas canvas = page.getCanvas();
            canvas.save();
            canvas.translate(x, y);
            text.draw(canvas);
            canvas.restore();
        }

        private static StaticLayout block(String value, int width, int size, int color, boolean bold, boolean right) {
            var paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(color);
            paint.setTextSize(size);
            paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            return StaticLayout.Builder.obtain(value, 0, value.length(), paint, width)
                .setAlignment(right ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false).build();
        }
    }
}
