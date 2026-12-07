package app.smsworkbench;
import app.smsworkbench.core.logging.SafeLog;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.*;
import android.os.*;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class ExpenseLocation {
    static boolean enabled(Context c) {
        return c.getSharedPreferences("expense_location_settings", 0).getBoolean("enabled", false);
    }
    static void enable(Context c, boolean value) {
        c.getSharedPreferences("expense_location_settings", 0).edit().putBoolean("enabled", value).apply();
    }
    static boolean allowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }
    private static String prefix(String sender, String body) {
        return CategoryReview.fingerprint(new Ledger.Message(InboxRules.senderId(sender), body, 0, 1, false)) + "/";
    }
    static String read(Context c, Ledger.Message message) {
        if (message.type != 1 || message.transaction() == null || message.transaction().kind != FinanceSms.Kind.EXPENSE) return null;
        String manual = manualPin(c, message);
        if (manual != null) return manual;
        if (BuildConfig.FINANCE_ONLY) return null;
        String prefix = prefix(message.sender, message.body);
        var places = c.getSharedPreferences("expense_places", 0);
        String exact = places.getString("sms/" + prefix + message.date, null);
        if (exact != null) {
            try { return decode(exact); } catch (Exception failure) { SafeLog.failure("ExpenseLocation-site-35", failure); }
        }
        String result = null;
        for (var item : c.getSharedPreferences("expense_places", 0).getAll().entrySet()) {
            if (!item.getKey().startsWith(prefix)) continue;
            try {
                if (Math.abs(Long.parseLong(item.getKey().substring(prefix.length())) - message.date) > 60_000) continue;
                if (result != null) return null;
                result = decode((String)item.getValue());
            } catch (Exception failure) { SafeLog.failure("ExpenseLocation-site-44", failure); return null; }
        }
        return result;
    }
    static String manualPin(Context context, Ledger.Message message) {
        String pin = context.getSharedPreferences("expense_places", 0).getString("pin/" + message.fingerprint(), null);
        if (pin == null) return null;
        try { return decode(pin); } catch (Exception failure) { SafeLog.failure("ExpenseLocation-site-51", failure); return null; }
    }

    static void saveManualPin(Context context, Ledger.Message message, String coordinates) throws Exception {
        var places = context.getSharedPreferences("expense_places", 0).edit();
        String key = "pin/" + message.fingerprint();
        if (coordinates.isEmpty()) places.remove(key);
        else {
            String[] parts = coordinates.split(",", -1);
            if (parts.length != 2) throw new IllegalArgumentException();
            double latitude = Double.parseDouble(parts[0].trim()), longitude = Double.parseDouble(parts[1].trim());
            if (!Double.isFinite(latitude) || Math.abs(latitude) > 90 || !Double.isFinite(longitude) || Math.abs(longitude) > 180)
                throw new IllegalArgumentException();
            String point = latitude + ", " + longitude;
            byte[] sealed = DeviceSecrets.encrypt("expense-place-v1", point.getBytes(StandardCharsets.UTF_8));
            places.putString(key, Base64.encodeToString(sealed, Base64.NO_WRAP));
        }
        places.apply();
    }

    private static String decode(String encoded) throws Exception {
        return new String(DeviceSecrets.decrypt("expense-place-v1", Base64.decode(encoded, Base64.DEFAULT)), StandardCharsets.UTF_8);
    }

    static void openMap(android.app.Activity activity, Ledger.Message message) {
        String place = message == null ? null : read(activity, message);
        String point = place == null ? "" : place.split("\\s*\\(", 2)[0].trim();
        String[] coords = point.split(",");
        if (coords.length == 2) {
            try {
                double lat = Double.parseDouble(coords[0].trim()), lon = Double.parseDouble(coords[1].trim());
                if (Math.abs(lat) <= 90 && Math.abs(lon) <= 180) {
                    var url = android.net.Uri.parse("https://www.google.com/maps/search/").buildUpon()
                        .appendQueryParameter("api", "1").appendQueryParameter("query", lat + "," + lon).build();
                    activity.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, url));
                    return;
                }
            } catch (NumberFormatException ignored) { /* Expected malformed optional input; preserve the existing fallback. */
            } catch (android.content.ActivityNotFoundException missing) {
                android.widget.Toast.makeText(activity, "No App Available to Open the Map Link.", android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
        }
        new android.app.AlertDialog.Builder(activity).setTitle("Expense location")
            .setMessage("No coordinates were saved for this SMS. " + status(activity)).setPositiveButton("Close", null).show();
    }

    static String status(Context c) {
        if (!enabled(c)) return "Expense location is off in Workbench Settings.";
        if (!FinanceAlerts.canReceive(c)) return "Allow incoming SMS in Android app permissions.";
        if (!allowed(c)) return "Allow approximate location in Android app permissions.";
        if (Build.VERSION.SDK_INT >= 29 && c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED)
            return "Choose Allow all the time for capture while Workbench is closed.";
        var manager = c.getSystemService(LocationManager.class);
        if (Build.VERSION.SDK_INT >= 28 && !manager.isLocationEnabled()) return "Turn on device Location.";
        return "Capture enabled for new expense SMS.";
    }

    // Called in the bounded receiver lane; location never owns the broadcast PendingResult.
    static void capture(Context c, String sender, String body, long smsTime) {
        long receipt = System.currentTimeMillis();
        var manager = c.getSystemService(LocationManager.class);
        var fix = new java.util.concurrent.atomic.AtomicReference<Location>();
        var ready = new java.util.concurrent.CountDownLatch(1);
        LocationListener listener = new LocationListener() {
            public void onLocationChanged(Location location) { fix.set(location); ready.countDown(); }
            public void onProviderDisabled(String provider) {}
            public void onProviderEnabled(String provider) {}
            public void onStatusChanged(String provider, int status, Bundle extras) {}
        };
        try {
            for (String provider : manager.getProviders(true)) {
                try {
                    Location last = manager.getLastKnownLocation(provider);
                    if (last != null && (fix.get() == null || last.getElapsedRealtimeNanos() > fix.get().getElapsedRealtimeNanos())) fix.set(last);
                } catch (SecurityException | IllegalArgumentException unavailable) { SafeLog.failure("location-last", unavailable); }
            }
            Location newest = fix.get();
            long age = newest == null ? -1 : SystemClock.elapsedRealtimeNanos() - newest.getElapsedRealtimeNanos();
            if (age < 0 || age > 300_000_000_000L) {
                fix.set(null);
                for (String provider : manager.getProviders(true)) {
                    try { manager.requestSingleUpdate(provider, listener, Looper.getMainLooper()); }
                    catch (SecurityException | IllegalArgumentException unavailable) { SafeLog.failure("location-request", unavailable); }
                }
                ready.await(3, java.util.concurrent.TimeUnit.SECONDS);
                newest = fix.get();
            }
            if (newest == null || Thread.currentThread().isInterrupted() || !enabled(c) || !allowed(c)) return;
            age = SystemClock.elapsedRealtimeNanos() - newest.getElapsedRealtimeNanos();
            if (age < 0 || age > 300_000_000_000L) return;
            String value = String.format(Locale.ROOT, "%.4f, %.4f (±%.0f m)", newest.getLatitude(), newest.getLongitude(), newest.getAccuracy());
            value += " · Fix at " + java.text.DateFormat.getTimeInstance().format(new java.util.Date(newest.getTime()));
            byte[] sealed = DeviceSecrets.encrypt("expense-place-v1", value.getBytes(StandardCharsets.UTF_8));
            String encoded = Base64.encodeToString(sealed, Base64.NO_WRAP);
            String key = prefix(sender, body);
            var editor = c.getSharedPreferences("expense_places", 0).edit().putString(key + receipt, encoded);
            if (smsTime > 0) editor.putString("sms/" + key + smsTime, encoded);
            if (!editor.commit()) throw new java.io.IOException("Location persistence unavailable");
        } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        catch (Exception unavailable) { SafeLog.failure("location-capture", unavailable); }
        finally {
            try { manager.removeUpdates(listener); }
            catch (RuntimeException unavailable) { SafeLog.failure("location-cleanup", unavailable); }
        }
    }
}
