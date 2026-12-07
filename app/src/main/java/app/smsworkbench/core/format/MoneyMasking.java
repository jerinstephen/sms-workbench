package app.smsworkbench.core.format;

import java.util.regex.*;

/** Text-only privacy transformation; financial values and calculations remain untouched. */
public final class MoneyMasking {
    private MoneyMasking() {}

    private static final Pattern MONEY = Pattern.compile("(?i)(\\b(?:INR|USD|EUR|GBP|AED|CAD|AUD)|\\bRs\\.?|[\\u20b9$\\u00a3\\u20ac])\\s*[+-]?\\s*[0-9][0-9,]*(?:\\.[0-9]{1,2})?[kmbcl]?");

    public static String hide(String value) {
        if (value == null) return null;
        var matcher = MONEY.matcher(value);
        var output = new StringBuffer();
        while (matcher.find()) matcher.appendReplacement(output, Matcher.quoteReplacement(matcher.group(1) + " \u2022\u2022\u2022\u2022"));
        matcher.appendTail(output);
        return output.toString();
    }
}
