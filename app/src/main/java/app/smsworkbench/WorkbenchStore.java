package app.smsworkbench;

import android.content.Context;
import android.util.AtomicFile;
import java.io.*;
import java.util.*;

final class WorkbenchStore {
    private static final Object LOCK = new Object();
    private final AtomicFile inbox;
    private final AtomicFile legacyTrips;

    WorkbenchStore(Context context) {
        inbox = new AtomicFile(new File(context.getFilesDir(), "inbox.bin"));
        legacyTrips = new AtomicFile(new File(context.getFilesDir(), "trips.bin"));
    }

    WorkbenchData read() throws Exception {
        synchronized (LOCK) { return readLocked(); }
    }

    private WorkbenchData readLocked() throws Exception {
        byte[] payload = readOptional(inbox);
        if (payload != null && DeviceSecrets.encrypted(payload)) payload = DeviceSecrets.decrypt(DeviceSecrets.INBOX_KEY, payload);
        var old = payload == null ? new WorkbenchData(new Archive.State(Collections.emptyList(), Collections.emptySet()),
            Collections.emptyList()) : WorkbenchData.decode(payload);
        if (payload != null && WorkbenchData.combined(payload)) return old;
        byte[] tripBytes = readOptional(legacyTrips);
        var trips = tripBytes == null ? Collections.<Trip>emptyList() : TripBook.decode(DeviceSecrets.decrypt("workbench-trips-v1", tripBytes));
        return new WorkbenchData(old.inbox(), trips);
    }

    private static byte[] readOptional(AtomicFile file) throws IOException {
        try (var input = file.openRead()) { return Archive.readBounded(input); }
        catch (FileNotFoundException missing) {
            if (file.getBaseFile().exists()) throw missing;
            return null;
        }
    }

    WorkbenchData putInbox(Archive.State state) throws Exception {
        synchronized (LOCK) {
            var previous = readLocked();
            return write(new WorkbenchData(state, previous.trips(), previous.daily()));
        }
    }

    WorkbenchData putTrips(List<Trip> trips, List<Ledger.Message> discovered) throws Exception {
        synchronized (LOCK) {
            var previous = readLocked();
            var merged = Archive.merge(previous.inbox(), new Archive.State(discovered, Collections.emptySet()));
            return write(new WorkbenchData(merged, trips, previous.daily()));
        }
    }

    WorkbenchData putDaily(java.util.function.UnaryOperator<DailyLedger> update) throws Exception {
        synchronized (LOCK) {
            var previous = readLocked();
            return write(new WorkbenchData(previous.inbox(), previous.trips(), update.apply(previous.daily())));
        }
    }

    WorkbenchData restore(WorkbenchData imported) throws Exception {
        synchronized (LOCK) { return write(readLocked().merge(imported)); }
    }

    private WorkbenchData write(WorkbenchData data) throws Exception {
        byte[] bytes = DeviceSecrets.encrypt(DeviceSecrets.INBOX_KEY, data.encode());
        var output = inbox.startWrite();
        try {
            output.write(bytes);
            inbox.finishWrite(output);
        } catch (IOException error) {
            inbox.failWrite(output);
            throw error;
        }
        return data;
    }
}
