package app.smsworkbench;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Locale;
import java.util.concurrent.Executors;

public class SpendingWidget extends AppWidgetProvider {
    static final String OPEN = "app.smsworkbench.OPEN_SPENDING_WIDGET";
    private static final String PREFS = "spending_widget";
    private static final String SHOW_AMOUNTS = "show_amounts";
    private static final String SHOW_CARD_AMOUNTS = "show_card_amounts";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final java.util.concurrent.Executor WORKER = Executors.newSingleThreadExecutor();
    private static volatile long refreshId;
    private static Context pendingContext;
    private static final Runnable COALESCED_REFRESH = () -> refreshOnMain(pendingContext, () -> {});

    static boolean showAmounts(Context context, boolean cards) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(cards ? SHOW_CARD_AMOUNTS : SHOW_AMOUNTS, false);
    }

    static void setShowAmounts(Context context, boolean cards, boolean show) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(cards ? SHOW_CARD_AMOUNTS : SHOW_AMOUNTS, show).apply();
        refresh(context);
    }

    static boolean pin(Context context, Class<? extends SpendingWidget> provider) {
        var manager = AppWidgetManager.getInstance(context);
        return manager.isRequestPinAppWidgetSupported()
            && manager.requestPinAppWidget(new ComponentName(context, provider), null, null);
    }

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        refreshFromBroadcast(context);
    }

    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        refreshFromBroadcast(context);
    }

    private void refreshFromBroadcast(Context context) {
        var pending = goAsync();
        refreshOnMain(context.getApplicationContext(), pending == null ? () -> {} : pending::finish);
    }

    static void refresh(Context context) {
        var app = context.getApplicationContext();
        if (Looper.myLooper() == Looper.getMainLooper()) {
            MAIN.removeCallbacks(COALESCED_REFRESH);
            refreshOnMain(app, () -> {});
        } else MAIN.post(() -> {
            pendingContext = app;
            MAIN.removeCallbacks(COALESCED_REFRESH);
            MAIN.postDelayed(COALESCED_REFRESH, 200);
        });
    }

    private record Hosts(AppWidgetManager manager, int[] monthly, int[] daily, int[] card, int[] categories,
                         int[] outlook, int[] payday, int[] upiPayday, int[] cardPayday) {
        static Hosts of(Context context) {
            var manager = AppWidgetManager.getInstance(context);
            return new Hosts(manager,
                manager.getAppWidgetIds(new ComponentName(context, SpendingWidget.class)),
                manager.getAppWidgetIds(new ComponentName(context, DailySpendingWidget.class)),
                manager.getAppWidgetIds(new ComponentName(context, CreditCardWidget.class)),
                manager.getAppWidgetIds(new ComponentName(context, CategoryBudgetWidget.class)),
                manager.getAppWidgetIds(new ComponentName(context, MonthlyOutlookWidget.class)),
                manager.getAppWidgetIds(new ComponentName(context, PaydayWidget.class)),
                manager.getAppWidgetIds(new ComponentName(context, UpiPaydayWidget.class)),
                manager.getAppWidgetIds(new ComponentName(context, CardPaydayWidget.class)));
        }

        boolean anyPayday() {
            return payday.length > 0 || upiPayday.length > 0 || cardPayday.length > 0;
        }
    }

    private record Snapshot(LocalDate day, BigDecimal income, DailyWidgetTotals daily, CardWidgetSummary card,
            WidgetSpendingInsights insights, ExpenseForecast forecast, CardComparison cardForecast,
            MonthlyOutlook outlook, PaydayPlan.SplitOverview paydaySplit,
            int streakDays, boolean challengeActive, long goalPaise, long skippedPaise) {}

    private static void refreshOnMain(Context context, Runnable finished) {
        long request = ++refreshId;
        var hosts = Hosts.of(context);
        int spendingPrivacy = hiddenMessage(context, false);
        int cardPrivacy = hiddenMessage(context, true);
        if (spendingPrivacy != 0 || cardPrivacy != 0) {
            try {
                publish(context, hosts, null, spendingPrivacy, cardPrivacy);
            } catch (RuntimeException error) {
                finished.run();
                throw error;
            }
        }
        boolean readMonthly = spendingPrivacy == 0 && (hosts.monthly().length > 0 || hosts.categories().length > 0);
        boolean readDaily = spendingPrivacy == 0 && hosts.daily().length > 0;
        boolean readCards = cardPrivacy == 0 && hosts.card().length > 0;
        boolean readOutlook = (spendingPrivacy == 0 && (hosts.outlook().length > 0 || hosts.payday().length > 0 || hosts.upiPayday().length > 0))
            || (cardPrivacy == 0 && hosts.cardPayday().length > 0);
        if (hosts.anyPayday()) PaydayMidnightReceiver.scheduleNext(context);
        if (!readMonthly && !readDaily && !readCards && !readOutlook) {
            finished.run();
            return;
        }
        WORKER.execute(() -> {
            if (request != refreshId) {
                finished.run();
                return;
            }
            Snapshot result = readSnapshot(context, readMonthly, readDaily, readCards, readOutlook);
            MAIN.post(() -> {
                try {
                    if (request == refreshId) {
                        publish(context, hosts, result, hiddenMessage(context, false), hiddenMessage(context, true));
                    }
                } finally {
                    finished.run();
                }
            });
        });
    }

    private static Snapshot readSnapshot(Context context, boolean monthly, boolean daily, boolean cards, boolean outlook) {
        try {
            var zone = ZoneId.systemDefault();
            var day = LocalDate.now(zone);
            var data = new WorkbenchStore(context).readFinanceState().data();
            var adjustments = data.adjustments();
            var messages = data.inbox().messages();
            var accounts = cards || outlook ? CardAccounts.index(messages, zone, adjustments) : java.util.Collections.<CardAccounts.Account>emptyList();
            CardWidgetSummary cardTotals = null;
            String model = context.getSharedPreferences("expense_forecast", Context.MODE_PRIVATE).getString("model", "");
            CardComparison cardForecast = null;
            if (cards) {
                var recent = new java.util.HashMap<LocalDate, BigDecimal>();
                var visibleCards = new java.util.TreeSet<String>();
                String suffix = "";
                var postStatement = new PostStatementSpend();
                var history = new java.util.HashMap<LocalDate, Double>();
                var settings = context.getSharedPreferences("card_settings", Context.MODE_PRIVATE);
                var summary = new CardWidgetSummary.Builder();
                for (var card : accounts) {
                    var id = card.id();
                    if (!card.credit() || settings.getBoolean("hidden:" + id, false)) continue;
                    visibleCards.add(id.toString());
                    suffix = id.lastFour();
                    card.daily().forEach((date, amount) -> {
                        if (!date.isAfter(day) && !date.isBefore(day.minusDays(4)))
                            recent.merge(date, amount, BigDecimal::add);
                        if (amount.signum() > 0 && date.isBefore(day) && !date.isBefore(day.minusDays(89)))
                            history.merge(date, amount.doubleValue(), Double::sum);
                    });
                    boolean configured = settings.contains("close:" + id);
                    String limitSetting = settings.getString("limit:" + id, "");
                    postStatement.add(card, day, zone, configured ? settings.getInt("close:" + id, 19) : null, adjustments);
                    summary.add(card, CardBillingSummary.from(card, day, zone, configured,
                        settings.getInt("close:" + id, 19), settings.getInt("due:" + id, 8), limitSetting), day);
                }
                cardTotals = summary.build();
                var selected = ExpenseForecast.selectedModel(model);
                var forward = new ExpenseForecast(history, day, selected);
                cardForecast = new CardComparison(recent, forward, CardForecastHistory.update(context, day, visibleCards, forward),
                    new ExpenseForecast(history, day.minusDays(5), selected), suffix, postStatement);
            }
            BigDecimal income = null;
            if (monthly) {
                var month = YearMonth.from(day);
                var entered = data.daily().get("plan:" + month + ":income");
                if (!entered.isEmpty()) income = new BigDecimal(entered);
                else {
                    var stats = MonthAnalytics.index(messages, zone, adjustments).get(month);
                    if (stats != null) income = stats.total.income;
                }
            }
            PaydayPlan.SplitOverview paydaySplit = null;
            if (outlook) {
                var cardAccounts = accounts;
                var settings = context.getSharedPreferences("card_settings", Context.MODE_PRIVATE);
                CardAccounts.Account primaryCard = null;
                CardBillingSummary primarySummary = null;
                BigDecimal userCardBudget = null;
                for (var account : cardAccounts) {
                    if (!account.credit() || settings.getBoolean("hidden:" + account.id(), false)) continue;
                    primaryCard = account;
                    boolean configured = settings.contains("close:" + account.id());
                    primarySummary = CardBillingSummary.from(account, day, zone, configured,
                        settings.getInt("close:" + account.id(), 19), settings.getInt("due:" + account.id(), 8),
                        settings.getString("limit:" + account.id(), ""));
                    String rawBudget = settings.getString("budget:" + account.id(), "");
                    if (!rawBudget.isEmpty()) {
                        BigDecimal parsed = PaydayPlan.amount(rawBudget);
                        if (parsed.signum() > 0) userCardBudget = parsed;
                    }
                    break;
                }
                paydaySplit = PaydayPlan.split(data.daily(), messages, adjustments, day, zone,
                    BankBalances.history(messages, zone, data.daily()), cardAccounts, primaryCard, primarySummary, userCardBudget);
            }
            var financial = ParsedSmsIndex.filterFinancial(messages);
            int streak = MindfulGoals.noSpendStreak(financial, day, zone);
            boolean challengeActive = MindfulGoalStore.activeChallenge(context) != null;
            long goalPaise = CategorySplit.paise(PaydayPlan.amount(data.daily().get("payday:goal")));
            long skippedPaise = WaitListStore.skippedTotalPaise(context);
            return new Snapshot(day, income,
                daily ? DailyWidgetTotals.from(data, day, zone, adjustments) : null, cardTotals,
                monthly || daily ? WidgetSpendingInsights.from(data, adjustments, day, zone) : null,
                daily ? ExpenseForecast.from(messages, data.daily(), adjustments, day, zone, model) : null,
                cardForecast,
                outlook ? MonthlyOutlook.from(data, day, zone, ExpenseForecast.selectedModel(model)) : null,
                paydaySplit, streak, challengeActive, goalPaise, skippedPaise);
        } catch (Exception unavailable) {
            return new Snapshot(null, null, null, null, null, null, null, null, null, 0, false, 0L, 0L);
        }
    }

    private static int hiddenMessage(Context context, boolean cards) {
        if (GateActivity.pinEnabled(context)) return R.string.widget_pin_hidden;
        if (showAmounts(context, cards)) return 0;
        return cards ? R.string.widget_card_hidden : R.string.widget_amounts_hidden;
    }

    private static void publish(Context context, Hosts hosts, Snapshot result, int spendingPrivacy, int cardPrivacy) {
        LocalDate day = result == null ? null : result.day();
        if (hosts.payday().length > 0 && (result != null || spendingPrivacy != 0)) {
            PaydayWidgetRenderer.publishCombined(context, hosts.manager(), hosts.payday(),
                result == null ? null : result.paydaySplit(), spendingPrivacy);
        }
        if (hosts.upiPayday().length > 0 && (result != null || spendingPrivacy != 0)) {
            PaydayWidgetRenderer.publishUpi(context, hosts.manager(), hosts.upiPayday(),
                result == null ? null : result.paydaySplit(), spendingPrivacy);
        }
        if (hosts.cardPayday().length > 0 && (result != null || cardPrivacy != 0)) {
            PaydayWidgetRenderer.publishCard(context, hosts.manager(), hosts.cardPayday(),
                result == null ? null : result.paydaySplit(), cardPrivacy);
        }
        if (hosts.outlook().length > 0 && (result != null || spendingPrivacy != 0)) {
            MonthlyOutlookWidget.show(context, hosts.manager(), hosts.outlook(), click(context, OPEN), day,
                result == null ? null : result.outlook(), spendingPrivacy,
                result == null ? 0L : result.goalPaise(), result == null ? 0L : result.skippedPaise());
        }
        if (result != null || spendingPrivacy != 0) {
            for (int[] ids : new int[][] {hosts.categories(), hosts.monthly()}) {
                if (ids.length > 0) CategoryBudgetWidget.show(context, hosts.manager(), ids, click(context, OPEN),
                    day, result == null ? null : result.insights(), result == null ? null : result.income(), spendingPrivacy,
                    result == null ? 0L : result.goalPaise(), result == null ? 0L : result.skippedPaise());
            }
        }
        if (hosts.daily().length > 0 && (result != null || spendingPrivacy != 0)) {
            var daily = day == null ? null : result.daily();
            var insights = day == null ? null : result.insights();
            int status = spendingPrivacy != 0 ? spendingPrivacy
                : daily == null || insights == null ? R.string.widget_unavailable : 0;
            FocusWidgetLayouts.daily(context, hosts.manager(), hosts.daily(),
                click(context, DailySpendingWidget.OPEN), daily, insights, day, day == null ? null : result.forecast(), status,
                result != null && result.challengeActive() ? result.streakDays() : -1);
        }
        if (hosts.card().length > 0 && (result != null || cardPrivacy != 0)) {
            var cards = day == null ? null : result.card();
            int status = cardPrivacy != 0 ? cardPrivacy : cards == null ? R.string.widget_unavailable
                : cards.cards() == 0 ? R.string.widget_no_cards : 0;
            FocusWidgetLayouts.cards(context, hosts.manager(), hosts.card(),
                click(context, CreditCardWidget.OPEN), day, cards, day == null ? null : result.cardForecast(), status);
        }
    }

    private static PendingIntent click(Context context, String action) {
        var intent = new Intent(context, MainActivity.class).setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static String money(Context context, BigDecimal amount) {
        if (amount == null) return context.getString(R.string.widget_preview_placeholder);
        var format = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN"));
        format.setMaximumFractionDigits(2);
        if (amount.stripTrailingZeros().scale() > 0) format.setMinimumFractionDigits(2);
        return (amount.signum() < 0 ? "−" : "") + "₹" + format.format(amount.abs());
    }
}
