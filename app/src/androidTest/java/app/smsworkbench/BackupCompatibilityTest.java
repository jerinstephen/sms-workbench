package app.smsworkbench;

import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import static org.junit.Assert.*;

public final class BackupCompatibilityTest {
    @Test public void previousReleaseBackupRestoresIntoRoom() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        byte[] sealed;
        try (var input = instrumentation.getContext().getAssets().open("0.29.36-backup.swb.b64")) {
            sealed = android.util.Base64.decode(input.readAllBytes(), android.util.Base64.DEFAULT);
        }
        var backup = WorkbenchData.decode(Vault.decrypt(sealed, "synthetic-fixture-passphrase".toCharArray()));
        var message = backup.inbox().messages().get(0);
        var store = new WorkbenchStore(instrumentation.getTargetContext());
        var original = store.read();
        try {
            store.restore(backup);
            WorkbenchStore.clearCacheForBenchmark();
            var restored = store.read();
            assertTrue(restored.inbox().messages().stream().anyMatch(m -> m.fingerprint().equals(message.fingerprint())));
            assertEquals("Synthetic Legacy Fixture", restored.daily().note(message));
            int count = restored.inbox().messages().size();
            store.restore(backup);
            assertEquals(count, store.read().inbox().messages().size());
        } finally {
            store.putInbox(original.inbox());
            store.putDaily(ignored -> original.daily());
        }
    }
}
