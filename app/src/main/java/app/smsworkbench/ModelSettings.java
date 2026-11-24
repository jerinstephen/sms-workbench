package app.smsworkbench;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import java.net.URI;
import java.nio.charset.StandardCharsets;

final class ModelSettings {
    private final SharedPreferences settings;

    ModelSettings(Context context) {
        settings = context.getSharedPreferences("model_settings", Context.MODE_PRIVATE);
    }

    String baseUrl() { return settings.getString("server", ""); }

    boolean configured() { return !baseUrl().isEmpty() && settings.contains("secret"); }

    boolean preferServer() { return configured() && settings.getBoolean("default_server", false); }

    void chooseServer(boolean enabled) {
        settings.edit().putBoolean("default_server", enabled).apply();
    }

    void clear() { settings.edit().clear().apply(); }

    void save(String base, String token) throws Exception {
        byte[] secret = DeviceSecrets.encrypt(DeviceSecrets.TOKEN_KEY, token.getBytes(StandardCharsets.UTF_8));
        if (!settings.edit().putString("server", base)
                .putString("secret", Base64.encodeToString(secret, Base64.NO_WRAP))
                .putBoolean("default_server", true).commit()) {
            throw new java.io.IOException("Could not save model settings.");
        }
    }

    String token() throws Exception {
        byte[] encoded = Base64.decode(settings.getString("secret", ""), Base64.NO_WRAP);
        return new String(DeviceSecrets.decrypt(DeviceSecrets.TOKEN_KEY, encoded), StandardCharsets.UTF_8);
    }

    static String normalizeBase(String value) {
        URI url = URI.create(value);
        if (!"https".equals(url.getScheme()) || url.getHost() == null || url.getUserInfo() != null
                || url.getRawQuery() != null || url.getRawFragment() != null) {
            throw new IllegalArgumentException("Enter an HTTPS server URL without credentials, query or fragment.");
        }
        String base = url.normalize().toString().replaceAll("/+$", "");
        return base.replaceFirst("/(?:categories|report)$", "");
    }
}
