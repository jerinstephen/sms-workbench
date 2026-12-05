package app.smsworkbench;

import org.junit.Test;

/** Executes every original fixture and assertion with JVM assertions enabled. */
public final class CommitmentsWidgetRegressionTest {
    @Test public void goldenFixtures() throws Exception {
        boolean assertions = false;
        assert assertions = true;
        org.junit.Assert.assertTrue("Legacy checks require -ea", assertions);
        CommitmentsWidgetCheck.main(new String[0]);
    }
}
