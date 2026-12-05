package app.smsworkbench;

import android.content.ContentValues;
import android.provider.Telephony;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;
import java.util.*;
import java.util.concurrent.*;

/** Explicit opt-in: this test owns an isolated synthetic emulator inbox and clears it. */
public final class SmsSyncIntegrationTest {
    @Test public void largeInboxInterruptionAndConcurrentRetry() throws Exception {
        assumeTrue("Requires isolated synthetic emulator", InstrumentationRegistry.getArguments().getString("syntheticInbox", "false").equals("true"));
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var context = instrumentation.getTargetContext();
        assumeTrue("Never clear a physical device inbox", android.os.Build.MODEL.startsWith("sdk_gphone"));
        try (var shell = instrumentation.getUiAutomation().executeShellCommand(
                "pm grant " + context.getPackageName() + " android.permission.READ_SMS")) {
            try (var input = new java.io.FileInputStream(shell.getFileDescriptor())) { input.readAllBytes(); }
        }
        try (var shell = instrumentation.getUiAutomation().executeShellCommand(
                "appops set " + context.getPackageName() + " WRITE_SMS allow")) {
            try (var input = new java.io.FileInputStream(shell.getFileDescriptor())) { input.readAllBytes(); }
        }
        var resolver = context.getContentResolver();
        boolean reuse = InstrumentationRegistry.getArguments().getString("reuseSyntheticInbox", "false").equals("true");
        if (!reuse) resolver.delete(Telephony.Sms.CONTENT_URI, null, null);
        // Make provider receipt unable to start automatic imports while the fixture is staged.
        context.getPackageManager().setComponentEnabledSetting(new android.content.ComponentName(context, SmsSyncJob.class),
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED, android.content.pm.PackageManager.DONT_KILL_APP);
        try {
            var store = new WorkbenchStore(context);
            store.putInbox(new Archive.State(Collections.emptyList(), Collections.emptySet()));
            var db = WorkbenchDatabase.open(context);
            db.put("sync/provider-id", java.nio.ByteBuffer.allocate(8).putLong(-1L).array());
            var parser = android.util.Xml.newPullParser();
            var expected = new HashSet<String>();
            var batch = new ArrayList<ContentValues>(250);
            int inserted = 0;
            try (var input = instrumentation.getContext().getAssets().open("sms_30k.xml")) {
                parser.setInput(input, "UTF-8");
                for (int event = parser.getEventType(); event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT; event = parser.next()) {
                    if (event != org.xmlpull.v1.XmlPullParser.START_TAG || !parser.getName().equals("sms")) continue;
                    String address = parser.getAttributeValue(null, "address"), body = parser.getAttributeValue(null, "body");
                    long date = Long.parseLong(parser.getAttributeValue(null, "date"));
                    int type = Integer.parseInt(parser.getAttributeValue(null, "type"));
                    expected.add(new Ledger.Message(address, body, date, type, false).fingerprint());
                    var row = new ContentValues();
                    row.put("address", address); row.put("body", body); row.put("date", date); row.put("type", type); row.put("read", 1);
                    if (reuse) { inserted++; continue; } // Full provider fingerprint parity is checked below.
                    batch.add(row);
                    if (batch.size() == 250) { inserted += resolver.bulkInsert(Telephony.Sms.CONTENT_URI, batch.toArray(new ContentValues[0])); batch.clear(); }
                }
            }
            if (!batch.isEmpty()) inserted += resolver.bulkInsert(Telephony.Sms.CONTENT_URI, batch.toArray(new ContentValues[0]));
            assertEquals(30_000, inserted);
            long[] highest = {-1};
            var provider = PhoneInbox.read(resolver, Integer.MAX_VALUE, Collections.emptySet(), -1, highest, null);
            assertEquals(30_000, provider.size());
            var providerFingerprints = new HashSet<String>();
            for (var message : provider) providerFingerprints.add(message.fingerprint());
            assertEquals("Staged provider must exactly match the generated synthetic fixture", expected, providerFingerprints);
            byte[] before = db.get("sync/provider-id");
            try {
                store.syncNewSms(new PhoneInbox.Progress() {
                    public void onProgress(int done, int total, List<Ledger.Message> rows) {}
                    public boolean isPaused() { return false; }
                    public void onStage(String stage) { if (stage.equals("Saving Bank Alerts")) Thread.currentThread().interrupt(); }
                });
                fail("Read/write interruption was not observed");
            } catch (java.io.InterruptedIOException expectedInterruption) { /* The durable checkpoint must stay behind data. */ }
            finally { Thread.interrupted(); }
            assertArrayEquals(before, db.get("sync/provider-id"));
            WorkbenchStore.clearCacheForBenchmark();
            assertEquals(0, new WorkbenchStore(context).read().inbox().messages().size());
            var workers = Executors.newFixedThreadPool(2);
            try {
                var ui = workers.submit(() -> new WorkbenchStore(context).syncNewSms(new PhoneInbox.Progress() {
                    public void onProgress(int done, int total, List<Ledger.Message> rows) {}
                    public boolean isPaused() { return false; }
                }));
                var background = workers.submit(() -> new WorkbenchStore(context).syncNewSms());
                ui.get(180, TimeUnit.SECONDS); background.get(180, TimeUnit.SECONDS);
            } finally { workers.shutdownNow(); }
            WorkbenchStore.clearCacheForBenchmark();
            var actual = new WorkbenchStore(context).read().inbox().messages();
            var fingerprints = new HashSet<String>();
            for (var message : actual) assertTrue("Duplicate transaction", fingerprints.add(message.fingerprint()));
            assertEquals(expected, fingerprints);
            assertEquals(expected.size(), actual.size());
            assertEquals(highest[0], java.nio.ByteBuffer.wrap(db.get("sync/provider-id")).getLong());
            store.syncNewSms();
            assertEquals(actual.size(), store.read().inbox().messages().size());
            assertFalse(context.getSharedPreferences("phone_sms", 0).contains("last_provider_id"));
        } finally {
            context.getPackageManager().setComponentEnabledSetting(new android.content.ComponentName(context, SmsSyncJob.class),
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, android.content.pm.PackageManager.DONT_KILL_APP);
        }
    }
}
