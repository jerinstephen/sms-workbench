package app.smsworkbench;
import android.content.Context;
final class CardJournal {
    static void syncPreferences(Context c, DailyLedger d) {
        var p = c.getSharedPreferences("card_settings", Context.MODE_PRIVATE);
        var edit = p.edit();
        boolean changed = false;
        for (String key : d.keys()) if (key.startsWith("card-config:")) {
            String[] n = d.get(key).split("\\|", -1);
            if (n.length != 4) continue;
            try {
                int close = Integer.parseInt(n[0]), due = Integer.parseInt(n[1]);
                if (close < 1 || close > 31 || due < 1 || due > 31) continue;
                String id = key.substring("card-config:".length());
                if (p.getInt("close:" + id, 0) == close && p.getInt("due:" + id, 0) == due
                    && p.getString("limit:" + id, "").equals(n[2]) && p.getString("budget:" + id, "").equals(n[3])) continue;
                edit.putInt("close:" + id, close).putInt("due:" + id, due).putString("limit:" + id, n[2]).putString("budget:" + id, n[3]);
                changed = true;
            } catch (NumberFormatException invalid) { /* Ignore malformed optional backup settings. */ }
        }
        if (changed) edit.commit();
    }
}
