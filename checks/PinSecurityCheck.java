package app.smsworkbench;

import app.smsworkbench.core.security.PinHash;
import app.smsworkbench.core.security.PinThrottle;
import java.util.Base64;

public final class PinSecurityCheck {
    public static void main(String[] args) throws Exception {
        var state = new PinThrottle.State(0, 1, 0, 0);
        long elapsed = 1_000;
        for (int failure = 1; failure <= 8; failure++) {
            state = PinThrottle.failure(state, 1, elapsed);
            long expected = new long[]{0, 0, 30_000, 60_000, 300_000, 900_000, 3_600_000, 3_600_000}[failure - 1];
            assert PinThrottle.remaining(state, elapsed) == expected;
            // Reconstructed persisted fields, as after a force-stop, retain exactly the same deadline.
            var restored = new PinThrottle.State(state.failures(), state.boot(), state.deadline(), state.delay());
            assert PinThrottle.resume(restored, 1, elapsed + 1).equals(state);
            var rebooted = PinThrottle.resume(restored, 2, 100);
            assert PinThrottle.remaining(rebooted, 100) == expected;
            assert PinThrottle.remaining(rebooted, 100 + expected) == 0;
            elapsed += expected;
        }
        // Fixed legacy salt/hash fixture generated independently using Python hashlib.pbkdf2_hmac.
        byte[] verifier = Base64.getDecoder().decode("AAECAwQFBgcICQoLDA0ODw==");
        byte[] hash = PinHash.hash("123456", verifier);
        assert java.util.HexFormat.of().formatHex(hash).equals("d9d8d56752051df3ad0e8bc09aee8553d8b394273a6679183b1baedd6be0e00e");
        byte[] legacy = java.nio.ByteBuffer.allocate(48).put(verifier).put(hash).array();
        assert PinHash.matches("123456", legacy);
        assert !PinHash.matches("123457", legacy);
        byte[] longer = java.nio.ByteBuffer.allocate(48).put(verifier).put(PinHash.hash("123456789012", verifier)).array();
        assert PinHash.matches("123456789012", longer);
        try { PinHash.matches("123456", new byte[0]); throw new AssertionError("Corrupt verifier accepted"); }
        catch (java.security.GeneralSecurityException expected) { /* Corruption is an error, not a wrong PIN. */ }
        System.out.println("PinSecurityCheck: ALL PASSED");
    }
}
