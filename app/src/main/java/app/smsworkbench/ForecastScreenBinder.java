package app.smsworkbench;

import android.content.Context;
import android.widget.Toast;
import java.io.*;
import java.math.BigDecimal;
import java.net.URL;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.*;
import javax.net.ssl.HttpsURLConnection;

/** Forecast rendering and model installation; activity retains task scheduling and navigation. */
final class ForecastScreenBinder {
    interface Runner { <T> void run(MainActivity.Task<T> task, Consumer<T> done); }
    private static final DateTimeFormatter MONTH_TITLE = DateTimeFormatter.ofPattern("MMMM yyyy");
    private final MainActivity host;
    private final ZoneId zone;
    private final List<Ledger.Message> messages;
    private final DailyLedger daily;
    private final FinanceAdjustments adjustments;
    private final Runner runner;
    private final BooleanSupplier busy;
    private final Runnable importModel, refresh;
    private final Function<BigDecimal, String> money;

    ForecastScreenBinder(MainActivity host, ZoneId zone, List<Ledger.Message> messages,
            DailyLedger daily, FinanceAdjustments adjustments, Runner runner, BooleanSupplier busy,
            Runnable importModel, Runnable refresh, Function<BigDecimal, String> money) {
        this.host = host; this.zone = zone; this.messages = messages; this.daily = daily;
        this.adjustments = adjustments; this.runner = runner; this.busy = busy;
        this.importModel = importModel; this.refresh = refresh; this.money = money;
    }
    private <T> void run(MainActivity.Task<T> task, Consumer<T> done) { runner.run(task, done); }

    void show() {
        LocalDate today = LocalDate.now(zone);
        var rows = messages;
        var journal = daily;
        var adjusted = adjustments;
        var settings = host.getSharedPreferences("expense_forecast", Context.MODE_PRIVATE);
        String installed = settings.getString("model", "");
        run(() -> ExpenseForecast.from(rows, journal, adjusted, today, zone, installed), estimate -> {
            var panel = new FinancePanel(host, "Upcoming expenses");
            var body = panel.body();
            panel.scroll().addView(body);
            var summary = panel.card(body, panel.theme.hero());
            YearMonth next = YearMonth.from(today).plusMonths(1);
            panel.text(summary, next.format(MONTH_TITLE), 16, panel.theme.onHero(), true);
            if (estimate.sufficient()) {
                panel.text(summary, money.apply(BigDecimal.valueOf(Math.round(estimate.monthly(next)))), 26, panel.theme.onHero(), true);
                String income = journal.get("plan:" + next + ":income");
                String goal = journal.get("plan:" + next + ":goal");
                if (!income.isEmpty() && !goal.isEmpty()) {
                    BigDecimal gap = new BigDecimal(income).subtract(new BigDecimal(goal))
                        .subtract(BigDecimal.valueOf(Math.round(estimate.monthly(next))));
                    panel.text(summary, money.apply(gap.abs()) + (gap.signum() < 0 ? " over your planned limit" : " below your planned limit"),
                        15, panel.theme.onHero(), true);
                }
                var week = panel.card(body, panel.theme.surface());
                panel.text(week, "Next 7 days", 18, panel.theme.ink(), true);
                for (int i = 1; i <= 7; i++) {
                    LocalDate day = today.plusDays(i);
                    panel.text(week, day.format(DateTimeFormatter.ofPattern("EEE, d MMM")) + "   "
                        + money.apply(BigDecimal.valueOf(Math.round(estimate.daily(day)))), 16, panel.theme.ink(), false);
                }
            } else {
                panel.text(summary, "More history needed", 22, panel.theme.onHero(), true);
                panel.text(summary, "Requires 14 completed calendar days with spending on at least 3 days.", 14, panel.theme.onHero(), false);
            }
            var details = panel.card(body, panel.theme.surface());
            panel.text(details, installed.isEmpty() ? "Daily average · on device" : "Seasonal model · on device", 16, panel.theme.ink(), true);
            panel.text(details, estimate.active + " spending days across " + estimate.days
                + " calendar days. Missing days count as zero. Cash, missing SMS and one-off bills can change the estimate.",
                14, panel.theme.muted(), false);
            panel.action(details, installed.isEmpty() ? "Download model" : "Reinstall model", () -> {
                if (busy.getAsBoolean()) return;
                panel.dismiss();
                downloadForecastModel();
            });
            panel.action(details, "Import model file", () -> { panel.dismiss(); importModel.run(); });
            if (!installed.isEmpty()) panel.action(details, "Use daily average", () -> {
                settings.edit().remove("model").apply();
                WidgetUpdater.updateAll(host);
                panel.dismiss();
                refresh.run();
            });
            panel.show();
        });
    }

    private void downloadForecastModel() {
        String server = "";
        Toast.makeText(host, "Installing included model…", Toast.LENGTH_SHORT).show();
        run(() -> {
            if (!server.isEmpty()) {
                var endpoint = new URL(server + "/models/weekday-spending.swbm");
                var connection = (HttpsURLConnection) endpoint.openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(8000);
                ExpenseForecast.Model downloaded = null;
                try {
                    if (connection.getResponseCode() == 200) {
                        try (var input = connection.getInputStream()) {
                            downloaded = ExpenseForecast.Model.read(input);
                        }
                    }
                } catch (IOException unavailable) {
                    // The bundled model also works on first install without connectivity.
                } finally {
                    connection.disconnect();
                }
                if (downloaded != null) {
                    saveForecastModel(downloaded);
                    return "Downloaded model is active";
                }
                if (host.getSharedPreferences("expense_forecast", Context.MODE_PRIVATE).contains("model"))
                    return "Download unavailable. Your installed model is still active.";
            }
            try (var input = host.getResources().openRawResource(R.raw.weekday_spending)) {
                saveForecastModel(ExpenseForecast.Model.read(input));
            }
            return server.isEmpty() ? "Included model is active" : "Download unavailable. Included model is active.";
        }, this::forecastModelReady);
    }

    private void saveForecastModel(ExpenseForecast.Model model) throws IOException {
        String encoded = "SWB-SEASONAL-1 " + model.weekday() + " " + model.recent();
        if (!host.getSharedPreferences("expense_forecast", Context.MODE_PRIVATE).edit().putString("model", encoded).commit())
            throw new IOException("Could not save the model.");
    }

    private void forecastModelReady(String status) {
        WidgetUpdater.updateAll(host);
        Toast.makeText(host, status, Toast.LENGTH_LONG).show();
        refresh.run();
    }

    void installForecastModel(MainActivity.Task<InputStream> source) {
        run(() -> {
            try (var stream = source.run()) {
                saveForecastModel(ExpenseForecast.Model.read(stream));
            }
            return "Imported model is active";
        }, this::forecastModelReady);
    }

}
