package app.smsworkbench;

import android.content.Context;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.telephony.PhoneNumberUtils;
import android.telephony.TelephonyManager;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class ContactNames {
    private static final String[] COLUMNS = {Phone.NUMBER, Phone.NORMALIZED_NUMBER, Phone.DISPLAY_NAME};
    private final Map<String, String> names;
    private final String country;
    private final Map<String, String> lookups = new HashMap<>();

    ContactNames(Map<String, String> names, String country) {
        this.names = names;
        this.country = country;
    }

    static String region(Context context) {
        var telephony = context.getSystemService(TelephonyManager.class);
        String region = telephony == null ? "" : telephony.getNetworkCountryIso();
        if (region == null || region.isEmpty()) region = Locale.getDefault().getCountry();
        return region.toUpperCase(Locale.ROOT);
    }

    static ContactNames read(Context context) {
        String country = region(context);
        Map<String, String> names = new HashMap<>();
        Set<String> ambiguous = new HashSet<>();
        try (var cursor = context.getContentResolver().query(Phone.CONTENT_URI, COLUMNS, null, null, null)) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String name = cursor.getString(2);
                    if (name == null || name.isEmpty()) continue;
                    String normalized = cursor.getString(1);
                    if (normalized != null) add(names, ambiguous, key(normalized, country), name);
                    add(names, ambiguous, key(cursor.getString(0), country), name);
                }
            }
        }
        ambiguous.forEach(names::remove);
        return new ContactNames(names, country);
    }

    String find(String address) {
        if (address == null) return null;
        synchronized (lookups) {
            if (!lookups.containsKey(address)) lookups.put(address, names.get(key(address, country)));
            return lookups.get(address);
        }
    }

    boolean sameAs(ContactNames previous) {
        return previous != null && country.equals(previous.country) && names.equals(previous.names);
    }

    private static void add(Map<String, String> names, Set<String> ambiguous, String key, String name) {
        if (key == null) return;
        String previous = names.putIfAbsent(key, name);
        if (previous != null && !previous.equals(name)) ambiguous.add(key);
    }

    static String key(String address, String country) {
        if (address == null || address.isEmpty()) return null;
        for (int index = 0; index < address.length(); index++) {
            char character = address.charAt(index);
            if (!Character.isDigit(character) && "+-.() ".indexOf(character) < 0) return null;
        }
        String normalized = PhoneNumberUtils.normalizeNumber(address);
        if (normalized.length() < 3) return null;
        String international = country.isEmpty() ? null : PhoneNumberUtils.formatNumberToE164(normalized, country);
        return international == null ? normalized : international;
    }
}
