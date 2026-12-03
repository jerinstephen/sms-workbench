package app.smsworkbench;

import android.content.ContentResolver;
import android.provider.Telephony;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Collections;
import java.util.Set;

final class PhoneInbox {
    interface Progress {
        void onProgress(int processed, int total, List<Ledger.Message> snapshot);
        boolean isPaused();
    }

    static List<Ledger.Message> read(ContentResolver resolver) throws IOException {
        return read(resolver, Integer.MAX_VALUE, Collections.emptySet(),-1,null, null);
    }

    static List<Ledger.Message> latest(ContentResolver resolver, int limit, Set<String> deleted) throws IOException {
        return read(resolver, limit, deleted,-1,null, null);
    }

    static List<Ledger.Message> read(ContentResolver resolver, int limit, Set<String> deleted,long afterId,long[] highest) throws IOException {
        return read(resolver, limit, deleted, afterId, highest, null);
    }

    static List<Ledger.Message> read(ContentResolver resolver, int limit, Set<String> deleted, long afterId, long[] highest, Progress progress) throws IOException {
        String[] fields = {
            Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms._ID
        };
        String selection = Telephony.Sms.TYPE + (BuildConfig.FINANCE_ONLY ? " = ?" : " IN (?, ?)");
        String[] types = {
            Integer.toString(Telephony.Sms.MESSAGE_TYPE_INBOX),
            Integer.toString(Telephony.Sms.MESSAGE_TYPE_SENT)
        };
        if (BuildConfig.FINANCE_ONLY) types = new String[]{types[0]};
        if (afterId >= 0) { selection += " AND _id > ?"; types = java.util.Arrays.copyOf(types,types.length+1); types[types.length-1]=Long.toString(afterId); }
        var messages = new ArrayList<Ledger.Message>();
        // Query only after the user grants the app read access.
        try (var cursor = resolver.query(Telephony.Sms.CONTENT_URI, fields, selection, types,
                Telephony.Sms.DATE + " DESC, " + Telephony.Sms._ID + " DESC")) {
            if (cursor == null) throw new IOException("Android did not return an SMS inbox.");
            int total = cursor.getCount();
            int seen = 0;
            long estimatedBytes = 8;
            while (messages.size() < limit && cursor.moveToNext()) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("SMS sync stopped.");
                while (progress != null && progress.isPaused()) {
                    try { Thread.sleep(150); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); break; }
                }
                seen++;
                if (highest != null) highest[0]=Math.max(highest[0],cursor.getLong(4));
                String body = cursor.getString(1);
                if (body == null) continue;
                String address = cursor.getString(0);
                String sender = address == null ? "" : address;
                var message = new Ledger.Message(sender, body, cursor.getLong(2), cursor.getInt(3), false);
                if (BuildConfig.FINANCE_ONLY && !BankSmsScope.includes(message)) continue;
                if (!deleted.isEmpty() && deleted.contains(CategoryReview.fingerprint(message))) continue;
                estimatedBytes += 21L + 3L * (sender.length() + body.length());
                if (messages.size() >= Archive.MAX_MESSAGES || estimatedBytes > 2L * Vault.LIMIT) {
                    throw new IOException("The phone inbox exceeds this preview’s archive capacity.");
                }
                messages.add(message);
                if (progress != null && (seen % 250 == 0 || seen == total)) {
                    progress.onProgress(seen, total, Collections.emptyList());
                }
            }
        } catch (SecurityException error) {
            throw new IOException("Android denied access to the SMS inbox. Check SMS permission in App info.", error);
        }
        return messages;
    }
}
