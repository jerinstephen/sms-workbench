package app.smsworkbench.domain.text;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class SmsLinks {
    private static final Pattern URL = Pattern.compile(
        "(?i)(?<![\\p{L}\\p{N}@._:/%+=-])(?:https?://|www\\.)[^\\s<>\\p{Cntrl}\"“”]+");

    private SmsLinks() {}

    public static List<URI> find(String body) {
        var links = new LinkedHashSet<URI>();
        var matcher = URL.matcher(body);
        while (matcher.find() && links.size() < 30) {
            String text = matcher.group();
            while (!text.isEmpty()) {
                char last = text.charAt(text.length() - 1);
                if (".,!?;:'’".indexOf(last) >= 0
                        || last == ')' && text.chars().filter(c -> c == ')').count() > text.chars().filter(c -> c == '(').count()
                        || last == ']' && text.chars().filter(c -> c == ']').count() > text.chars().filter(c -> c == '[').count())
                    text = text.substring(0, text.length() - 1);
                else break;
            }
            if (text.isEmpty() || text.length() > 4096) continue;
            try {
                var uri = URI.create(text.toLowerCase(Locale.ROOT).startsWith("www.") ? "https://" + text : text);
                if (uri.getHost() != null && uri.getRawUserInfo() == null) links.add(uri);
            } catch (IllegalArgumentException ignored) { /* Expected malformed optional input; preserve the existing fallback. */
                // Malformed addresses are left as selectable message text.
            }
        }
        return new ArrayList<>(links);
    }
}
