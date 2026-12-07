package app.smsworkbench.domain.text;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

public final class SmsNumbers {
    private SmsNumbers() {}

    private static final String DAY = "[0-9]{1,2}[/.-][0-9]{1,2}[/.-][0-9]{2,4}";
    private static final String PHONE = "(?:\\+91[- ]?)?[6-9][0-9]{4}[- ]?[0-9]{5}";
    private static final String TOLL_FREE = "1[8][06]0[- ]?[0-9]{3,4}[- ]?[0-9]{3,4}";
    private static final String HELPLINE_SHORT = "(?i)(?:call|helpline|contact|dial|sms\\s+\\w+\\s+to)[:\\s-]+([0-9+][0-9 -]{4,14}[0-9])";
    private static final String AMOUNT = "[0-9]{1,3}(?:(?:,[0-9]{2})*,[0-9]{3}|(?:,[0-9]{3})+)(?:\\.[0-9]+)?";
    private static final Pattern ITEMS = Pattern.compile(
        "(?:https?://|www\\.|@[a-z0-9-]+\\.)\\S+|(?<![0-9])(" + PHONE + "|" + DAY + "|" + AMOUNT
        + "|\\+?[0-9]+(?:\\.[0-9]+)?)(?![0-9])", Pattern.CASE_INSENSITIVE);
    private static final Pattern PHONE_ONLY = Pattern.compile(
        "(?<![0-9])(" + TOLL_FREE + "|" + PHONE + ")(?![0-9])");
    private static final Pattern HELPLINE_CALL = Pattern.compile(HELPLINE_SHORT);

    public static List<String> find(String body) {
        var unique = new LinkedHashSet<String>();
        var matches = ITEMS.matcher(body);
        while (matches.find()) {
            String number = matches.group(1);
            if (number != null) unique.add(number);
        }
        return new ArrayList<>(unique);
    }

    /** Extracts only phone/helpline numbers present in the original SMS (excludes dates, amounts, refs). */
    public static List<String> phoneNumbers(String body) {
        if (body == null || body.isEmpty()) return List.of();
        var unique = new LinkedHashSet<String>();
        var m = PHONE_ONLY.matcher(body);
        while (m.find()) {
            unique.add(m.group(1).trim());
        }
        var call = HELPLINE_CALL.matcher(body);
        while (call.find()) {
            String raw = call.group(1).trim();
            String digits = raw.replaceAll("[^0-9]", "");
            if (digits.length() >= 5 && digits.length() <= 13 && !raw.contains("/")) {
                unique.add(raw);
            }
        }
        return new ArrayList<>(unique);
    }
}
