package app.smsworkbench;

import org.junit.Test;

public final class AppExecutorsAndQueueRegressionTest {
    @Test
    public void executorsAndQueueRegressionSuitePasses() throws Exception {
        AppExecutorsAndQueueCheck.main(new String[0]);
    }
}
