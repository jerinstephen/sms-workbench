package app.smsworkbench.domain.text;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

public final class OtpCode {
    private OtpCode() {}

    public static final long ACTION_LIFETIME_MS = 120_000;
    private static final String MARKER = "(?:otp|one[ -]time (?:password|passcode|code|pin)|verification (?:code|pin)|login code|authentication code|security code|passcode)";
    private static final String TOKEN = "(?<![A-Za-z0-9])(?<![0-9][.,])([A-Za-z0-9]{4,12})(?![A-Za-z0-9]|[.,][0-9])";
    private static final Pattern CODE = Pattern.compile("[0-9]{4,8}|(?=[A-Za-z0-9]*[0-9])(?=[A-Za-z0-9]*[A-Za-z])[A-Za-z0-9]{4,12}");
    private static final Pattern LABEL = Pattern.compile("(?i)\\b" + MARKER + "\\b");
    private static final Pattern BEFORE = Pattern.compile(
        "(?i)\\b" + MARKER + "\\b\\s*(?:(?:for (?:you|your login)|is(?: your)?|code)\\b\\s*){0,3}"
        + "[:=–-]?\\s*[#\\[('‘“\"]?\\s*" + TOKEN);
    private static final Pattern AFTER = Pattern.compile(
        "(?i)" + TOKEN + "\\s+(?:is\\s+)?(?:(?:your|the)\\s+)?" + MARKER + "\\b");
    private static final Pattern DOMAIN_CODE = Pattern.compile(
        "(?i)(?:^|\\s)@[a-z0-9-]+(?:\\.[a-z0-9-]+)+[ \\t]+#" + TOKEN + "(?=\\s*$)");
    private static final List<Pattern> PATTERNS = java.util.Arrays.asList(BEFORE, AFTER, DOMAIN_CODE);

    public static boolean isOtp(String body) {
        return LABEL.matcher(body).find() || DOMAIN_CODE.matcher(body).find();
    }

    public static boolean isCopyable(String code) {
        return code != null && CODE.matcher(code).matches();
    }

    public static boolean isFresh(String code, long received, long now) {
        return received >= 0 && now >= received && now - received < ACTION_LIFETIME_MS && isCopyable(code);
    }

    public static List<String> candidates(String body) {
        var codes = new LinkedHashSet<String>();
        for (Pattern pattern : PATTERNS) {
            var matches = pattern.matcher(body);
            while (matches.find()) {
                String candidate = matches.group(1);
                if (isCopyable(candidate)) codes.add(candidate);
                if (codes.size() == 12) return new ArrayList<>(codes);
            }
        }
        return new ArrayList<>(codes);
    }

    public static String fromSms(String body) {
        List<String> codes = candidates(body);
        return codes.size() == 1 ? codes.get(0) : null;
    }
}
