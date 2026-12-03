package app.smsworkbench;

import android.content.Context;
import java.math.BigDecimal;
import java.time.*;

/** Holds only the month, fingerprint, category and amount of debits awaiting inbox import. */
final class LiveDebitTotals {
    private static final String FILE="pending_debit_totals";
    private static Awareness.MonthIndex index;

    static synchronized void clear(Context c) {
        index=null;
        c.getSharedPreferences(FILE,0).edit().clear().apply();
    }

    static synchronized String line(Context c,WorkbenchData data,Ledger.Message sms,ZoneId zone) {
        var month=YearMonth.from(Instant.ofEpochMilli(sms.date).atZone(zone));
        if (index==null || index.source!=data || !index.month.equals(month) || !index.zone.equals(zone))
            index=new Awareness.MonthIndex(data,month,zone);
        var totals=index.forDebit(sms);
        var prefs=c.getSharedPreferences(FILE,0);
        var editor=prefs.edit();
        String id=sms.fingerprint();
        var currentMonth=YearMonth.now(zone);
        for (var entry:prefs.getAll().entrySet()) {
            String[] fields=((String)entry.getValue()).split("\\n",3);
            if (fields.length!=3 || !fields[0].equals(currentMonth.toString()) || data.inbox().deleted().contains(entry.getKey())
                || index.rows.containsKey(entry.getKey())) {
                editor.remove(entry.getKey());
                continue;
            }
            if (fields[0].equals(month.toString()) && !entry.getKey().equals(id))
                totals.computeIfPresent(fields[2],(key,amount)->amount.add(new BigDecimal(fields[1])));
        }
        if (month.equals(currentMonth) && !index.rows.containsKey(id) && !data.inbox().deleted().contains(id)) {
            FlowType flow = data.daily().flowType(sms, PayeeRule.fromDaily(data.daily()));
            if (flow == FlowType.SPEND) {
                var parts = data.daily().allocations(index.adjustments, sms);
                if (parts.size() == 1) parts.forEach((k, v) -> editor.putString(id, month + "\n" + v.toPlainString() + "\n" + k));
            }
        }
        editor.apply();
        return Awareness.format(data.daily(),month,totals);
    }
}
