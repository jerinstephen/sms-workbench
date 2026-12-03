package app.smsworkbench;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/** Pure-Java SMS cursor scanner with guaranteed progress callbacks and pre-regex sender filtering. */
final class PhoneInboxScanner {
    static final int PROGRESS_STEP = 100;

    interface RowSource {
        int count();
        boolean next();
        String address();
        String body();
        long date();
        int type();
        long id();
    }

    interface Progress {
        void onProgress(int processed, int total, List<Ledger.Message> snapshot);
        boolean isPaused();
        default void onStage(String stage) {}
    }

    private PhoneInboxScanner() {}

    static List<Ledger.Message> scan(
            RowSource source,
            int limit,
            Set<String> deleted,
            long[] highest,
            boolean financeOnly,
            Progress progress
    ) throws IOException {
        var messages = new ArrayList<Ledger.Message>();
        int total = Math.max(0, source.count());
        int seen = 0;
        int lastReported = -1;
        long estimatedBytes = 8;
        if (progress != null) {
            progress.onStage("Reading Your SMS");
            progress.onProgress(0, total, Collections.emptyList());
            lastReported = 0;
        }
        while (messages.size() < limit && source.next()) {
            if (Thread.currentThread().isInterrupted()) {
                throw new java.io.InterruptedIOException("SMS sync stopped.");
            }
            while (progress != null && progress.isPaused()) {
                try {
                    Thread.sleep(150);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new java.io.InterruptedIOException("SMS sync stopped.");
                }
            }
            seen++;
            if (highest != null) highest[0] = Math.max(highest[0], source.id());
            // Report progress before any continue-based skip so non-bank streaks never freeze at 0%.
            if (progress != null && (seen % PROGRESS_STEP == 0 || seen == total)) {
                progress.onProgress(seen, total, Collections.emptyList());
                lastReported = seen;
            }
            String body = source.body();
            if (body == null) continue;
            String address = source.address();
            String sender = address == null ? "" : address;
            int msgType = source.type();
            if (financeOnly && !BankSmsScope.mightInclude(msgType, sender, body)) continue;
            var message = new Ledger.Message(sender, body, source.date(), msgType, false);
            if (financeOnly && !BankSmsScope.includes(message)) continue;
            if (!deleted.isEmpty() && deleted.contains(CategoryReview.fingerprint(message))) continue;
            estimatedBytes += 21L + 3L * (sender.length() + body.length());
            if (messages.size() >= Archive.MAX_MESSAGES || estimatedBytes > 2L * Vault.LIMIT) {
                throw new IOException("The phone inbox exceeds this preview’s archive capacity.");
            }
            messages.add(message);
        }
        if (progress != null && seen > lastReported) {
            progress.onProgress(seen, total, Collections.emptyList());
        }
        return messages;
    }
}
