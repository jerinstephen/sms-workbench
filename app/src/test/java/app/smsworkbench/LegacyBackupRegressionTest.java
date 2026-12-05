package app.smsworkbench;

import org.junit.Test;

public final class LegacyBackupRegressionTest {
    @Test public void previousReleaseBackupRestores() throws Exception {
        boolean assertions = false;
        assert assertions = true;
        org.junit.Assert.assertTrue("Legacy checks require -ea", assertions);
        LegacyBackupCheck.main(new String[0]);
    }
}
