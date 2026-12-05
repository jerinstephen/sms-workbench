package app.smsworkbench;

import org.junit.Test;

/** Executes every original fixture and assertion with JVM assertions enabled. */
public final class RedesignPhase1RegressionTest {
    @Test public void goldenFixtures() throws Exception {
        boolean assertions = false;
        assert assertions = true;
        org.junit.Assert.assertTrue("Legacy checks require -ea", assertions);
        RedesignPhase1Check.main(new String[0]);
    }
}
