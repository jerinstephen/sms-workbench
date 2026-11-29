package app.smsworkbench;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.room.*;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;

@Database(entities = {WorkbenchDatabase.Part.class, WorkbenchDatabase.OverrideRow.class, WorkbenchDatabase.ParsedSms.class}, version = 2, exportSchema = false)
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

    @Entity(tableName = "parsed_sms", indices = {@Index("date"), @Index("financial")})
    public static class ParsedSms {
        @PrimaryKey @NonNull public String fingerprint = "";
        public long date;
        public int type;
        public boolean financial;
        public int parserVersion;
        public int rulesVersion;
        public int kind;
        public long amountPaise;
        @NonNull public String method = "";
        public String bank;
        public String cardLast4;
        public boolean creditCard;
        public String category;
        public String merchant;
        public Long balancePaise;
        public boolean balanceDailyReport;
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
        @Query("SELECT owner FROM parts WHERE part = 0 ORDER BY owner") List<String> owners();
        @Insert(onConflict = OnConflictStrategy.REPLACE) void saveParsed(List<ParsedSms> rows);
        @Query("DELETE FROM parsed_sms WHERE fingerprint = :fp") void deleteParsed(String fp);
        @Query("DELETE FROM parsed_sms") void clearParsed();
        @Query("SELECT fingerprint FROM parsed_sms WHERE financial = 1 ORDER BY date DESC") List<String> financialFingerprints();
        @Query("SELECT * FROM parsed_sms WHERE financial = 1 ORDER BY date DESC") List<ParsedSms> financialRows();
        @Query("SELECT COUNT(*) FROM parsed_sms") int parsedCount();
        @Query("SELECT COUNT(*) FROM parsed_sms WHERE parserVersion = :pv AND rulesVersion = :rv") int currentParsedCount(int pv, int rv);
    }

    abstract Parts parts();
    private static WorkbenchDatabase instance;

    private static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `parsed_sms` (`fingerprint` TEXT NOT NULL, `date` INTEGER NOT NULL, `type` INTEGER NOT NULL, `financial` INTEGER NOT NULL, `parserVersion` INTEGER NOT NULL, `rulesVersion` INTEGER NOT NULL, `kind` INTEGER NOT NULL, `amountPaise` INTEGER NOT NULL, `method` TEXT NOT NULL, `bank` TEXT, `cardLast4` TEXT, `creditCard` INTEGER NOT NULL, `category` TEXT, `merchant` TEXT, `balancePaise` INTEGER, `balanceDailyReport` INTEGER NOT NULL, PRIMARY KEY(`fingerprint`))");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_parsed_sms_date` ON `parsed_sms` (`date`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_parsed_sms_financial` ON `parsed_sms` (`financial`)");
        }
    };

    static synchronized WorkbenchDatabase open(Context context) {
        if (instance == null) instance = Room.databaseBuilder(context.getApplicationContext(),
            WorkbenchDatabase.class, "workbench.sqlite").addMigrations(MIGRATION_1_2).build();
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
