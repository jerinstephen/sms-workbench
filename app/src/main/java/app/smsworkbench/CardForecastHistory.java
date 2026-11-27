package app.smsworkbench;

import android.content.Context;
import android.util.Base64;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.SortedSet;

final class CardForecastHistory {
    // Keep the last published five-day total for each forecast origin, scoped to the same visible cards.
    static BigDecimal update(Context context, LocalDate today, SortedSet<String> cards, ExpenseForecast forecast) {
        if (cards.isEmpty()) return null;
        var prefs = context.getSharedPreferences("card_forecast_history", Context.MODE_PRIVATE);
        try {
            var hash = MessageDigest.getInstance("SHA-256").digest(String.join("\n", cards).getBytes(StandardCharsets.UTF_8));
            String scope = ":" + Base64.encodeToString(hash, Base64.NO_WRAP);
            String previous = prefs.getString(today.minusDays(5) + scope, "");
            var edit = prefs.edit();
            for (String key : prefs.getAll().keySet()) {
                if (key.compareTo(today.minusDays(6).toString()) < 0) edit.remove(key);
            }
            if (forecast.sufficient()) {
                double total = 0;
                for (int i = 1; i <= 5; i++) total += forecast.daily(today.plusDays(i));
                byte[] plain = BigDecimal.valueOf(total).setScale(0, RoundingMode.HALF_UP).toPlainString().getBytes(StandardCharsets.US_ASCII);
                byte[] sealed = DeviceSecrets.encrypt(DeviceSecrets.INBOX_KEY, plain);
                edit.putString(today + scope, Base64.encodeToString(sealed, Base64.NO_WRAP));
            }
            edit.apply();
            if (!previous.isEmpty()) {
                var plain = DeviceSecrets.decrypt(DeviceSecrets.INBOX_KEY, Base64.decode(previous, Base64.NO_WRAP));
                return new BigDecimal(new String(plain, StandardCharsets.US_ASCII));
            }
        } catch (Exception unavailable) {
            // History is optional; the live forecast and labelled reconstruction still work.
        }
        return null;
    }
}
