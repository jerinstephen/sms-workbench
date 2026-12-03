package app.smsworkbench;

import android.content.ContentResolver;
import android.provider.Telephony;
import java.io.IOException;
import java.util.List;
import java.util.Collections;
import java.util.Set;

final class PhoneInbox {
    interface Progress extends PhoneInboxScanner.Progress {}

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
        if (afterId >= 0) { selection += " AND _id > ?"; types = java.util.Arrays.copyOf(types, types.length + 1); types[types.length - 1] = Long.toString(afterId); }
        // Query only after the user grants the app read access.
        try (var cursor = resolver.query(Telephony.Sms.CONTENT_URI, fields, selection, types,
                Telephony.Sms.DATE + " DESC, " + Telephony.Sms._ID + " DESC")) {
            if (cursor == null) throw new IOException("Android did not return an SMS inbox.");
            var source = new PhoneInboxScanner.RowSource() {
                @Override public int count() { return cursor.getCount(); }
                @Override public boolean next() { return cursor.moveToNext(); }
                @Override public String address() { return cursor.getString(0); }
                @Override public String body() { return cursor.getString(1); }
                @Override public long date() { return cursor.getLong(2); }
                @Override public int type() { return cursor.getInt(3); }
                @Override public long id() { return cursor.getLong(4); }
            };
            return PhoneInboxScanner.scan(source, limit, deleted, highest, BuildConfig.FINANCE_ONLY, progress);
        } catch (SecurityException error) {
            throw new IOException("Android denied access to the SMS inbox. Check SMS permission in App info.", error);
        }
    }
}
