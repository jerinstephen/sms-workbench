package app.smsworkbench;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.room.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;

@Database(entities = {WorkbenchDatabase.Part.class, WorkbenchDatabase.OverrideRow.class}, version = 1, exportSchema = false)
public abstract class WorkbenchDatabase extends RoomDatabase {
    @Entity(tableName = "parts", primaryKeys = {"owner", "part"})
    public static class Part {
        @NonNull public String owner = "";
        public int part;
        @NonNull public byte[] payload = new byte[0];
    }

    @Entity(tableName = "expense_overrides", primaryKeys = {"tripId", "expenseId"})
    public static class OverrideRow {
        @NonNull public String tripId = "";
        @NonNull public String expenseId = "";
        @NonNull public byte[] payload = new byte[0];
    }

    @Dao
    public interface Parts {
        @Query("SELECT owner, payload FROM parts WHERE owner GLOB 'sms:*' ORDER BY owner, part")
        android.database.Cursor smsChunks();
        @Insert void insert(Part value);
        @Insert(onConflict = OnConflictStrategy.REPLACE) void save(OverrideRow row);
        @Query("SELECT * FROM expense_overrides WHERE tripId = :id") List<OverrideRow> overrides(String id);
        @Query("DELETE FROM expense_overrides WHERE tripId = :id AND expenseId = :expense") void clear(String id, String expense);
        @Query("DELETE FROM expense_overrides WHERE tripId = :id") void clearTrip(String id);
        @Query("DELETE FROM parts WHERE owner = :owner") void remove(String owner);
        @Query("SELECT * FROM parts WHERE owner = :owner ORDER BY part") List<Part> read(String owner);
        @Query("SELECT EXISTS(SELECT 1 FROM parts WHERE owner = :owner)") boolean exists(String owner);
    }

    abstract Parts parts();
    private static WorkbenchDatabase instance;

    static synchronized WorkbenchDatabase open(Context context) {
        if (instance == null) instance = Room.databaseBuilder(context.getApplicationContext(),
            WorkbenchDatabase.class, "workbench.sqlite").build();
        return instance;
    }

    // Split payload so large inboxes and receipt images fit Android cursor windows.
    void put(String owner, byte[] clear) {
        parts().remove(owner);
        final int chunk = 128 * 1024;
        for (int offset = 0; offset < clear.length; offset += chunk) {
            var row = new Part();
            row.owner = owner;
            row.part = offset / chunk;
            row.payload = Arrays.copyOfRange(clear, offset, Math.min(clear.length, offset + chunk));
            parts().insert(row);
        }
    }

    static byte[] decodePayload(byte[] raw) throws Exception {
        return DeviceSecrets.encrypted(raw) ? DeviceSecrets.decrypt(DeviceSecrets.INBOX_KEY, raw) : raw;
    }

    byte[] get(String owner) throws Exception {
        var bytes = new ByteArrayOutputStream();
        int next = 0;
        for (var row : parts().read(owner)) {
            if (row.part != next++) throw new IOException("Incomplete database record.");
            bytes.write(row.payload);
        }
        return decodePayload(bytes.toByteArray());
    }
}
