package app.smsworkbench;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

final class TripCategory {
    static final String OTHER = "Other";
    static final List<String> OPTIONS;
    private static final Pattern PETROL = Pattern.compile("(?i)\\b(?:petrol|diesel|fuel(?:s| station)?|indian[ -]?oil|bharat petroleum|hindustan petroleum|reliance petroleum|hpcl|bpcl|iocl|shell service station)(?![\\p{L}0-9_])");
    private static final Pattern HOTEL = Pattern.compile("(?i)\\b(?:hotels?|resorts?|homestays?|guest house|hostels?|lodging|airbnb|agoda|oyo rooms|booking\\.com)(?![\\p{L}0-9_])");
    private static final Pattern FOOD = Pattern.compile("(?i)\\b(?:restaurants?|cafes?|cafés?|diner|meal|breakfast|lunch|dinner|bakery|kfc|popeyes)(?![\\p{L}0-9_])");
    private static final Pattern TOLLS = Pattern.compile("(?i)\\b(?:fastag|tolls?)(?![\\p{L}0-9_])");
    private static final Pattern PARKING = Pattern.compile("(?i)\\bparking(?![\\p{L}0-9_])");

    static {
        var labels = new ArrayList<>(Arrays.asList("Food", "Petrol", "Hotel", "Transport", "Tolls", "Parking", "Activities"));
        for (String label : Ledger.CATEGORIES) {
            if (!labels.contains(label) && !label.equals("Payments")) labels.add(label);
        }
        OPTIONS = Collections.unmodifiableList(labels);
    }

    private TripCategory() {}

    static String forSms(Ledger.Message message, String merchant) {
        String ledger = Ledger.category(message);
        if (message.categoryOverride != null && !Ledger.EXCLUDED.equals(ledger)) return ledger;
        if (message.toll) return "Tolls";
        String specific = forVendor(merchant);
        if (!specific.equals(OTHER)) return specific;
        return ledger.equals("Payments") || ledger.equals(Ledger.EXCLUDED) ? OTHER : ledger;
    }

    static String forVendor(String vendor) {
        if (PETROL.matcher(vendor).find()) return "Petrol";
        if (TOLLS.matcher(vendor).find()) return "Tolls";
        if (PARKING.matcher(vendor).find()) return "Parking";
        if (FOOD.matcher(vendor).find()) return "Food";
        if (HOTEL.matcher(vendor).find()) return "Hotel";
        return OTHER;
    }
}
