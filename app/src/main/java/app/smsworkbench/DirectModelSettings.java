package app.smsworkbench;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class DirectModelSettings {
    private static final String PREF_ENABLED = "enabled";
    private static final String PREF_CONSENT = "consent";
    private static final String PREF_MODEL = "model";
    private static final String PREF_SECRET = "secret";

    private final SharedPreferences settings;

    DirectModelSettings(Context context) {
        settings = context.getSharedPreferences("direct_model_settings", Context.MODE_PRIVATE);
    }

    boolean enabled() { return settings.getBoolean(PREF_ENABLED, false); }

    void setEnabled(boolean enabled) {
        settings.edit().putBoolean(PREF_ENABLED, enabled).apply();
    }

    boolean consentAccepted() { return settings.getBoolean(PREF_CONSENT, false); }

    void acceptConsent() {
        settings.edit().putBoolean(PREF_CONSENT, true).apply();
    }

    String model() { return settings.getString(PREF_MODEL, ""); }

    boolean configured() {
        return !model().trim().isEmpty() && settings.contains(PREF_SECRET);
    }

    boolean active() {
        return enabled() && consentAccepted() && configured();
    }

    void save(String apiKey, String model) throws Exception {
        String cleanKey = apiKey == null ? "" : apiKey.trim();
        String cleanModel = model == null ? "" : model.trim();
        if (cleanKey.isEmpty()) throw new IllegalArgumentException("Enter your OpenAI API key.");
        if (cleanModel.isEmpty()) throw new IllegalArgumentException("Enter an OpenAI model name.");
        byte[] secret = DeviceSecrets.encrypt(DeviceSecrets.TOKEN_KEY, cleanKey.getBytes(StandardCharsets.UTF_8));
        if (!settings.edit()
                .putString(PREF_MODEL, cleanModel)
                .putString(PREF_SECRET, Base64.encodeToString(secret, Base64.NO_WRAP))
                .commit()) {
            throw new IOException("Could not save AI vendor categorization settings.");
        }
    }

    void saveModelOnly(String model) throws IOException {
        String cleanModel = model == null ? "" : model.trim();
        if (cleanModel.isEmpty()) throw new IllegalArgumentException("Enter an OpenAI model name.");
        if (!settings.contains(PREF_SECRET)) throw new IllegalArgumentException("Enter your OpenAI API key.");
        if (!settings.edit().putString(PREF_MODEL, cleanModel).commit()) {
            throw new IOException("Could not save model name.");
        }
    }

    String apiKey() throws Exception {
        byte[] encoded = Base64.decode(settings.getString(PREF_SECRET, ""), Base64.NO_WRAP);
        return new String(DeviceSecrets.decrypt(DeviceSecrets.TOKEN_KEY, encoded), StandardCharsets.UTF_8);
    }

    void clear() {
        settings.edit().clear().apply();
    }
}
