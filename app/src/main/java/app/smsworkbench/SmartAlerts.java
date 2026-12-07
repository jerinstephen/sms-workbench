package app.smsworkbench;

import android.app.*;
import android.content.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** Evidence-based, opt-in prompts. Every prompt is review-only until the user confirms it. */
final class SmartAlerts {
    private static final long MIN_FOREGROUND_INTERVAL_MS = 6L * 3_600_000L;
    private static final java.util.concurrent.atomic.AtomicBoolean refreshing = new java.util.concurrent.atomic.AtomicBoolean();

    static void refreshIfDue(Context context) {
        var c = context.getApplicationContext();
        var prefs = new NotificationPreferences(c);
        if (!prefs.enabled("Smart") && !prefs.enabled("Trips") && !prefs.enabled("Weekly")) return;
        SmartAlertJob.schedule(c);
        var state = c.getSharedPreferences("smart_alerts_state", Context.MODE_PRIVATE);
        long lastAt = state.getLong("last_eval_at", 0L);
        long lastRev = state.getLong("last_eval_revision", -1L);
        long curRev = WorkbenchStore.revision();
        if (curRev == lastRev || System.currentTimeMillis() - lastAt < MIN_FOREGROUND_INTERVAL_MS) return;
        refresh(c);
    }

    static void refresh(Context context) {
        var c = context.getApplicationContext();
        var prefs = new NotificationPreferences(c);
        if ((!prefs.enabled("Smart") && !prefs.enabled("Trips") && !prefs.enabled("Weekly")) || !refreshing.compareAndSet(false, true)) return;
        SmartAlertJob.schedule(c);
        if (!AppTasks.execute(() -> {
            try {
                var shared = WorkbenchStore.peekCached();
                var data = shared != null ? shared : new WorkbenchStore(c).readFinanceState().data();
                evaluate(c, data);
                c.getSharedPreferences("smart_alerts_state", Context.MODE_PRIVATE).edit()
                    .putLong("last_eval_at", System.currentTimeMillis())
                    .putLong("last_eval_revision", WorkbenchStore.revision())
                    .apply();
            }
            catch (Exception unavailable) { android.util.Log.w("Workbench", "Smart alerts could not be refreshed."); }
            finally { refreshing.set(false); }
        })) refreshing.set(false);
    }
    static void evaluate(Context c, WorkbenchData data) {
        var prefs = new NotificationPreferences(c);
        var zone = ZoneId.systemDefault(); var today = LocalDate.now(zone);
        var messages = data.inbox().messages();
        if (prefs.enabled("Smart")) {
            if("yes".equals(data.daily().get("autopay:alerts"))){var derived=new WorkbenchStore(c).derivedFinancialRows(messages,data.daily(),data.adjustments(),zone);for(var a:MindfulProgrammeModel.withMandates(MindfulProgrammeModel.prepare(derived,data.daily(),today,zone,System.currentTimeMillis()),messages,data.daily(),today).autopays()){long days=java.time.temporal.ChronoUnit.DAYS.between(today,a.next());if(days>=0&&days<=3&&!"cancelled".equals(a.status()))emit(c,"renewal:"+a.key()+":"+a.next(),"Smart","Upcoming Recurring Payment","Review "+a.merchant()+" before "+a.next(),"mindful",a.merchant());}}
            long balanceThreshold = prefs.lowBalancePaise();
            if (balanceThreshold > 0) {
                var balances = BankBalances.history(messages, zone, data.daily());
                var available = PaydayPlan.balanceOf(balances);
                if (!balances.isEmpty() && available.compareTo(java.math.BigDecimal.valueOf(balanceThreshold, 2)) < 0)
                    emit(c, "lowbalance:" + today, "Smart", "Low bank balance · " + NotificationFactory.money(available),
                        "SMS estimate below your " + Trip.money(balanceThreshold) + " threshold · Review safe to spend", "home", "");
            }
            if (prefs.feature("shortfall",true)) {
                var balances=BankBalances.history(messages,zone,data.daily());
                if (!balances.isEmpty()) {
                    var available=PaydayPlan.balanceOf(balances);
                    for (var sms:messages) {
                        var bill=DueReminder.from(sms,data.daily());
                        if (bill==null || bill.closed(data.daily()) || data.daily().on("notified",bill.id())) continue;
                        long days=java.time.temporal.ChronoUnit.DAYS.between(today,bill.at().toLocalDate());
                        if (days<0 || days>7) continue;
                        var gap=DueReminder.shortfall(bill.paise(),available);
                        if (gap.signum()>0) emit(c,"shortfall:"+bill.id(),"Smart",
                            Trip.money(CategorySplit.paise(gap))+" short for a bill due "+bill.at().toLocalDate(),
                            "Estimated available balance based on SMS detected",sms.fingerprint(),DailyLedger.vendor(sms));
                    }
                }
            }
            var store = new WorkbenchStore(c);
            var adjustments = data.adjustments();
            var monthly = store.hasTransactionIndex()
                ? store.spendCategoryTotals(YearMonth.from(today), zone)
                : new HashMap<String, BigDecimal>();
            if (monthly.isEmpty() && !messages.isEmpty()) {
                for (var message : messages) if (YearMonth.from(Instant.ofEpochMilli(message.date).atZone(zone)).equals(YearMonth.from(today)))
                    data.daily().allocations(adjustments, message).forEach((category, amount) -> monthly.merge(category, amount, BigDecimal::add));
            }
            int threshold = prefs.budgetThreshold();
            monthly.forEach((category, spent) -> {
                long budget = data.daily().budget(YearMonth.from(today), category);
                if (budget <= 0 || spent.multiply(BigDecimal.valueOf(100)).compareTo(BigDecimal.valueOf(budget, 2).multiply(BigDecimal.valueOf(threshold))) < 0) return;
                long percent = spent.multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(budget, 2), 0, java.math.RoundingMode.DOWN).longValue();
                emit(c, "budget:" + category + ":" + YearMonth.from(today), "Smart", data.daily().displayName(category) + " is at " + percent + "% of budget", "Monthly total based on SMS detected", "pledge:" + category, "");
            });
            // A debit is unusual only relative to at least five earlier recognized SPEND purchases.
            var spendingLedger = SpendingLedger.build(messages, data.daily(), adjustments, null, null, null, true, zone, System.currentTimeMillis());
            long nowMs = System.currentTimeMillis();
            var recent = spendingLedger.allRows().stream()
                .filter(r -> r.countsAsSpend(nowMs) && r.message().date >= nowMs - 86_400_000L && r.message().date <= nowMs)
                .map(SpendingLedger.ResolvedRow::message)
                .sorted(java.util.Comparator.comparingLong((Ledger.Message m) -> m.date).reversed()).limit(5)
                .collect(java.util.stream.Collectors.toList());
            for (var message : recent) {
                var tx = message.transaction();
                if (tx == null || !data.daily().countsAsSpend(message)) continue;
                var prior = spendingLedger.allRows().stream()
                    .filter(r -> r.countsAsSpend(nowMs) && r.message().date < message.date && r.message().date >= message.date - 30L * 86_400_000L)
                    .map(r -> CategorySplit.rupees(r.effectiveSpendPaise())).sorted().collect(java.util.stream.Collectors.toList());
                if (prior.size() < 5 || tx.amount.compareTo(new BigDecimal("1000")) < 0 || tx.amount.compareTo(prior.get(prior.size()/2).multiply(BigDecimal.valueOf(3))) < 0) continue;
                emit(c, "unusual:" + message.fingerprint(), "Smart", "Unusual debit · −" + NotificationFactory.money(tx.amount),
                    "Based on SMS detected · Tap to review", message.fingerprint(), CategoryReview.merchant(message));
            }
            var derived = store.derivedFinancialRows(messages, data.daily(), adjustments, zone);
            for (var cap : DerivedInsights.merchantCaps(derived, data.daily(), YearMonth.from(today), zone)) {
                if (cap.over()) {
                    emit(c, "mcap:" + cap.merchant() + ":" + YearMonth.from(today), "Smart",
                        cap.merchant() + " passed its " + Trip.money(cap.capPaise()) + " cap",
                        "Spent " + Trip.money(cap.spentPaise()) + " this month", "", cap.merchant());
                }
            }
            String habit = DerivedInsights.habitTimeInsight(derived, today, zone);
            if (!habit.isEmpty() && prefs.level() >= 1) {
                emit(c, "habit:" + YearMonth.from(today), "Smart", "Spending time pattern", habit, "", "");
            }
        }
        if (prefs.enabled("Trips")) for (var trip : data.trips()) {
            if (today.isBefore(trip.from()) || today.isAfter(trip.through())) continue;
            for (var entry : trip.scan(messages, data.daily()).entries()) {
                if (entry.isManual() || trip.choices().containsKey(entry.id()) || !trip.day(entry).equals(today)) continue;
                emit(c, "trip:" + trip.id() + ":" + entry.id(), "Trips", trip.name() + " · " + Trip.money(entry.amount()) + " at " + entry.reportName(), "Review this expense for your trip", "trip:"+trip.id(), CategoryReview.merchant(entry.sms()));
            }
        }
        if (prefs.enabled("Weekly") && today.getDayOfWeek() == DayOfWeek.SUNDAY && LocalTime.now().getHour() >= 9) {
            var store = new WorkbenchStore(c);
            var adjusted = data.adjustments();
            long start = today.minusDays(6).atStartOfDay(zone).toInstant().toEpochMilli();
            long end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
            BigDecimal spend;
            int count;
            if (store.hasTransactionIndex()) {
                spend = CategorySplit.rupees(store.spendTotalBetween(start, end));
                count = store.spendCountBetween(start, end);
            } else {
                spend = BigDecimal.ZERO; count = 0;
                for (var message : messages) if (message.date >= start && message.date < end && data.daily().countsAsSpend(message)) {
                    var amount = adjusted.expense(message);
                    if (amount != null) { spend = spend.add(amount); count++; }
                }
            }
            var financial = ParsedSmsIndex.filterFinancial(messages);
            int streak = MindfulGoals.noSpendStreak(financial, data.daily(), adjusted, today, zone);
            long skipped = WaitListStore.skippedTotalPaise(c);
            String progress = "";
            if (streak > 0) progress += " · " + streak + "d no-spend streak";
            if (skipped > 0) progress += " · Skipped " + Trip.money(skipped);
            progress += " · Review leaks, autopays and named goals in Insights";
            emit(c, "weekly:" + today, "Weekly", "Weekly recap · " + NotificationFactory.money(spend),
                count + " expenses this week based on SMS detected" + progress, "", "");
        }
    }
    private static synchronized void emit(Context c, String id, String type, String title, String detail, String target, String merchant) {
        if (AlertHistory.contains(c,id)) return;
        String merchantKey = merchant.isEmpty() ? "" : UUID.nameUUIDFromBytes(DailyLedger.key(merchant)
            .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        var entry=new AlertHistory.Entry(id,"Weekly".equals(type)?"Smart":type,title,detail,target,System.currentTimeMillis(),false);
        if (deliver(c,entry,merchantKey)) AlertHistory.add(c,id,entry.type(),title,detail,target);
    }
    static synchronized boolean deliver(Context c,AlertHistory.Entry entry,String merchantKey) {
        var prefs = new NotificationPreferences(c);
        String type=entry.type(),id=entry.id(),target=entry.target();
        String kind=id.substring(0,id.indexOf(':'));
        String group="weekly".equals(kind)?"Weekly":type;
        if (!prefs.enabled(group) || !prefs.feature(kind,true) || prefs.quiet() || !FinanceAlerts.appNotificationsEnabled(c)) return false;
        String today=LocalDate.now().toString();
        boolean sameDay=today.equals(prefs.prefs.getString("smart_day",""));
        int count=sameDay?prefs.prefs.getInt("smart_count",0):0;
        var merchants=new HashSet<String>();
        if (sameDay) merchants.addAll(prefs.prefs.getStringSet("smart_merchants",Collections.emptySet()));
        if (!NotificationPolicy.allows(prefs.level(),count,!merchantKey.isEmpty() && merchants.contains(merchantKey))) return false;
        String channel="mindful_"+kind;
        var manager=c.getSystemService(NotificationManager.class);
        String label=switch(kind) { case "budget" -> "Category budgets"; case "unusual" -> "Unusual debits";
            case "lowbalance" -> "Low bank balance"; case "shortfall" -> "Bill and EMI shortfalls"; case "trip" -> "Trip expenses"; default -> "Weekly recap"; };
        manager.createNotificationChannel(new NotificationChannel(channel,label,NotificationManager.IMPORTANCE_DEFAULT));
        if (manager.getNotificationChannel(channel).getImportance()==NotificationManager.IMPORTANCE_NONE) return false;
        Intent open;
        if ("Trips".equals(type)) open = new Intent(c, TripActivity.class).putExtra("trip",target.replace("trip:",""));
        else if ("mindful".equals(target)) open=MindfulProgrammeActivity.intent(c);
        else if ("home".equals(target)) open = new Intent(c, MainActivity.class).putExtra(MainActivity.TAB_EXTRA, "Home");
        else if (target.startsWith("pledge:")) open = new Intent(c, MainActivity.class).setAction(FinanceAlerts.OPEN_SPENDING).setData(android.net.Uri.parse("workbench://notice/pledge/" + android.net.Uri.encode(target.substring(7))));
        else if (!target.isEmpty()) open = new Intent(c, MainActivity.class).setAction(FinanceAlerts.OPEN_SPENDING).setData(android.net.Uri.parse("workbench://notice/details/" + target));
        else open = new Intent(c, AlertsActivity.class);
        var pending = PendingIntent.getActivity(c, id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        var builder = new Notification.Builder(c,channel).setSmallIcon(R.drawable.nav_spending)
            .setContentTitle(entry.title()).setContentText(entry.detail()).setStyle(new Notification.BigTextStyle().bigText(entry.detail()))
            .setContentIntent(pending).setAutoCancel(true).setLocalOnly(true).setColor(new ThemePreferences(c).resolve(c).accent()).setGroup(NotificationFactory.GROUP).setOnlyAlertOnce(true);
        builder.addAction(new Notification.Action.Builder(null,"Trips".equals(type)?"Review trip":"Review",pending).build());
        if(id.startsWith("unusual:") || "Trips".equals(type)) {
            var acknowledge=new Intent(c,AlertActionReceiver.class).setAction("read").setData(android.net.Uri.parse("workbench://read/"+android.net.Uri.encode(id))).putExtra("id",id);
            builder.addAction(new Notification.Action.Builder(null,id.startsWith("unusual:")?"This was me":"Skip",PendingIntent.getBroadcast(c,id.hashCode(),acknowledge,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT)).build());
        }
        var snooze=new Intent(c,AlertActionReceiver.class).setAction("snooze").setData(android.net.Uri.parse("workbench://alert/"+android.net.Uri.encode(id))).putExtra("id",id).putExtra("merchant_key",merchantKey);
        builder.addAction(new Notification.Action.Builder(null,"Snooze 1 hour",PendingIntent.getBroadcast(c,id.hashCode(),snooze,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT)).build());
        NotificationFactory.privacy(c, builder, "Smart alert", false);
        if ("unusual".equals(kind)) {
            var extras = new android.os.Bundle();
            extras.putString("workbench_fingerprint", target);
            extras.putString("workbench_insight", "Unusual debit · Tap to review");
            builder.addExtras(extras);
            if (!FinanceAlerts.postUnusualDebit(c, entry, builder.build())) return false;
        } else if (!FinanceAlerts.post(c,"smart:"+type,id.hashCode(),builder.build())) return false;
        if (!merchantKey.isEmpty()) merchants.add(merchantKey);
        prefs.prefs.edit().putString("smart_day",today).putInt("smart_count",count+1).putStringSet("smart_merchants",merchants).apply();
        return true;
    }
}
