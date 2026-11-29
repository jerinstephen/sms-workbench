package app.smsworkbench;

import android.app.*;
import android.content.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** Evidence-based, opt-in prompts. Every prompt is review-only until the user confirms it. */
final class SmartAlerts {
    private static final java.util.concurrent.atomic.AtomicBoolean refreshing = new java.util.concurrent.atomic.AtomicBoolean();
    static void refresh(Context context) {
        var c = context.getApplicationContext();
        var prefs = new NotificationPreferences(c);
        SmartAlertJob.schedule(c);
        if ((!prefs.enabled("Smart") && !prefs.enabled("Trips") && !prefs.enabled("Weekly")) || !refreshing.compareAndSet(false, true)) return;
        new Thread(() -> {
            try { evaluate(c, new WorkbenchStore(c).read()); }
            catch (Exception unavailable) { android.util.Log.w("Workbench", "Smart alerts could not be refreshed."); }
            finally { refreshing.set(false); }
        }, "workbench-smart-alerts").start();
    }
    static void evaluate(Context c, WorkbenchData data) {
        var prefs = new NotificationPreferences(c);
        var zone = ZoneId.systemDefault(); var today = LocalDate.now(zone);
        var messages = data.inbox().messages();
        if (prefs.enabled("Smart")) {
            var balance = PaydayWidget.autoBalance(messages, zone);
            for (var message : messages) {
                var bill = DueReminder.from(message, data.daily());
                if (bill == null || bill.closed(data.daily()) || bill.paise() <= 0) continue;
                long days = java.time.temporal.ChronoUnit.DAYS.between(today, bill.at().toLocalDate());
                if (days < 0 || days > 7) continue;
                var shortfall = CategorySplit.rupees(bill.paise()).subtract(balance);
                emit(c, "bill:" + bill.id() + ":" + today, "Smart", shortfall.signum() > 0
                    ? NotificationFactory.money(shortfall) + " short for " + bill.label()
                    : bill.label() + " due in " + days + " days", "Based on detected SMS balances · Review bills", message.fingerprint());
            }
            var monthly = new HashMap<String, BigDecimal>();
            var adjustments = data.adjustments();
            for (var message : messages) if (YearMonth.from(Instant.ofEpochMilli(message.date).atZone(zone)).equals(YearMonth.from(today)))
                data.daily().allocations(adjustments, message).forEach((category, amount) -> monthly.merge(category, amount, BigDecimal::add));
            monthly.forEach((category, spent) -> {
                long budget = data.daily().budget(YearMonth.from(today), category);
                if (budget <= 0 || spent.multiply(BigDecimal.valueOf(100)).compareTo(BigDecimal.valueOf(budget, 2).multiply(BigDecimal.valueOf(85))) < 0) return;
                long percent = spent.multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(budget, 2), 0, java.math.RoundingMode.DOWN).longValue();
                emit(c, "budget:" + category + ":" + YearMonth.from(today), "Smart", data.daily().displayName(category) + " is at " + percent + "% of budget", "Review your monthly budget", "");
            });
            // A debit is unusual only relative to at least five earlier recognized purchases.
            var recent = messages.stream().filter(m -> m.date >= System.currentTimeMillis()-86_400_000L && m.date <= System.currentTimeMillis())
                .filter(m -> m.transaction()!=null && m.transaction().kind==FinanceSms.Kind.EXPENSE)
                .sorted(java.util.Comparator.comparingLong((Ledger.Message m) -> m.date).reversed()).limit(5)
                .collect(java.util.stream.Collectors.toList());
            for (var message : recent) {
                var tx = message.transaction();
                if (tx == null || tx.kind != FinanceSms.Kind.EXPENSE || System.currentTimeMillis() - message.date > 86_400_000L || message.date > System.currentTimeMillis()) continue;
                var prior = messages.stream().filter(m -> m.date < message.date && m.date >= message.date - 30L * 86_400_000
                    && m.transaction() != null && m.transaction().kind == FinanceSms.Kind.EXPENSE).map(m -> m.transaction().amount).sorted().collect(java.util.stream.Collectors.toList());
                if (prior.size() < 5 || tx.amount.compareTo(new BigDecimal("1000")) < 0 || tx.amount.compareTo(prior.get(prior.size()/2).multiply(BigDecimal.valueOf(3))) < 0) continue;
                emit(c, "unusual:" + message.fingerprint(), "Smart", "Unusual debit · −" + NotificationFactory.money(tx.amount),
                    "Larger than your recent purchases · Tap to review", message.fingerprint());
            }
        }
        if (prefs.enabled("Trips")) for (var trip : data.trips()) {
            if (today.isBefore(trip.from()) || today.isAfter(trip.through())) continue;
            for (var entry : trip.scan(messages).entries()) {
                if (entry.isManual() || trip.choices().containsKey(entry.id()) || !trip.day(entry).equals(today)) continue;
                emit(c, "trip:" + trip.id() + ":" + entry.id(), "Trips", trip.name() + " · " + Trip.money(entry.amount()) + " at " + entry.display(), "Review this expense for your trip", "trip:"+trip.id());
            }
        }
        if (prefs.enabled("Weekly") && today.getDayOfWeek() == DayOfWeek.SUNDAY && LocalTime.now().getHour() >= 9) {
            BigDecimal spend = BigDecimal.ZERO; int count = 0;
            long start = today.minusDays(6).atStartOfDay(zone).toInstant().toEpochMilli();
            long end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
            for (var message : messages) if (message.date >= start && message.date < end) {
                var amount = data.adjustments().expense(message);
                if (amount != null) { spend = spend.add(amount); count++; }
            }
            emit(c, "weekly:" + today, "Weekly", "Weekly recap · " + NotificationFactory.money(spend), count + " recognized expenses this week · Tap to review", "");
        }
    }
    private static synchronized void emit(Context c, String id, String type, String title, String detail, String target) {
        if (AlertHistory.contains(c, id)) return;
        var prefs = new NotificationPreferences(c);
        if (!prefs.enabled(type)) return;
        var today = LocalDate.now().toString();
        String savedDay = prefs.prefs.getString("smart_day", "");
        int count = today.equals(savedDay) ? prefs.prefs.getInt("smart_count", 0) : 0;
        if ((!"Weekly".equals(type) && count >= 3) || prefs.quiet()) return;
        AlertHistory.add(c, id, "Weekly".equals(type) ? "Smart" : type, title, detail, target);
        if(!"Weekly".equals(type)) prefs.prefs.edit().putString("smart_day", today).putInt("smart_count", count + 1).apply();
        FinanceAlerts.createChannel(c, false);
        if (!FinanceAlerts.canNotify(c, false)) return;
        var entry=new AlertHistory.Entry(id,"Weekly".equals(type)?"Smart":type,title,detail,target,System.currentTimeMillis(),false);
        deliver(c,entry);
    }
    static void deliver(Context c,AlertHistory.Entry entry) {
        FinanceAlerts.createChannel(c,false);
        if(!FinanceAlerts.canNotify(c,false)) return;
        String type=entry.type(),id=entry.id(),target=entry.target();
        Intent open;
        if ("Trips".equals(type)) open = new Intent(c, TripActivity.class).putExtra("trip",target.replace("trip:",""));
        else if (!target.isEmpty()) open = new Intent(c, MainActivity.class).setAction(FinanceAlerts.OPEN_SPENDING).setData(android.net.Uri.parse("workbench://notice/details/" + target));
        else open = new Intent(c, AlertsActivity.class);
        var pending = PendingIntent.getActivity(c, id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        var builder = new Notification.Builder(c, FinanceAlerts.FINANCE_CHANNEL).setSmallIcon(R.drawable.nav_spending)
            .setContentTitle(entry.title()).setContentText(entry.detail()).setStyle(new Notification.BigTextStyle().bigText(entry.detail()))
            .setContentIntent(pending).setAutoCancel(true).setLocalOnly(true).setColor(0xFFE28EB3).setGroup(NotificationFactory.GROUP).setOnlyAlertOnce(true);
        builder.addAction(new Notification.Action.Builder(null,"Trips".equals(type)?"Review trip":"Review",pending).build());
        if(id.startsWith("unusual:") || "Trips".equals(type)) {
            var acknowledge=new Intent(c,AlertActionReceiver.class).setAction("read").setData(android.net.Uri.parse("workbench://read/"+android.net.Uri.encode(id))).putExtra("id",id);
            builder.addAction(new Notification.Action.Builder(null,id.startsWith("unusual:")?"This was me":"Skip",PendingIntent.getBroadcast(c,id.hashCode(),acknowledge,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT)).build());
        }
        var snooze=new Intent(c,AlertActionReceiver.class).setAction("snooze").setData(android.net.Uri.parse("workbench://alert/"+android.net.Uri.encode(id))).putExtra("id",id);
        builder.addAction(new Notification.Action.Builder(null,"Snooze 1 hour",PendingIntent.getBroadcast(c,id.hashCode(),snooze,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT)).build());
        NotificationFactory.privacy(c, builder, "Smart alert", false);
        FinanceAlerts.post(c,"smart:"+type,id.hashCode(),builder.build());
    }
}
