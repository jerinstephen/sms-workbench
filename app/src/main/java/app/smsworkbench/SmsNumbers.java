package app.smsworkbench;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

final class SmsNumbers {
    private static final String DAY = "[0-9]{1,2}[/.-][0-9]{1,2}[/.-][0-9]{2,4}";
    private static final String PHONE = "(?:\\+91[- ]?)?[6-9][0-9]{4}[- ][0-9]{5}";
    private static final String AMOUNT = "[0-9]{1,3}(?:(?:,[0-9]{2})*,[0-9]{3}|(?:,[0-9]{3})+)(?:\\.[0-9]+)?";
    private static final Pattern ITEMS = Pattern.compile(
        "(?:https?://|www\\.|@[a-z0-9-]+\\.)\\S+|(?<![0-9])(" + PHONE + "|" + DAY + "|" + AMOUNT
        + "|\\+?[0-9]+(?:\\.[0-9]+)?)(?![0-9])", Pattern.CASE_INSENSITIVE);

    static List<String> find(String body) {
        var unique = new LinkedHashSet<String>();
        var matches = ITEMS.matcher(body);
        while (matches.find()) {
            String number = matches.group(1);
            if (number != null) unique.add(number);
        }
        return new ArrayList<>(unique);
    }
}
