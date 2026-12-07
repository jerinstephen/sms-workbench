package app.smsworkbench;

import org.junit.Test;

public final class IncrementalIndexRegressionTest {
    @Test
    public void incrementalIndexParityAndDiffSuitePasses() throws Exception {
        IncrementalIndexCheck.main(new String[0]);
    }
}
