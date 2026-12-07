package app.smsworkbench.core.security;

import java.security.*;
import java.util.Arrays;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

public final class PinHash {
    private PinHash() {}

    public static byte[] hash(String pin, byte[] salt) throws GeneralSecurityException {
        var spec = new PBEKeySpec(pin.toCharArray(), salt, 150_000, 256);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); }
    }

    public static boolean matches(String pin, byte[] verifier) throws GeneralSecurityException {
        if (verifier.length != 48) throw new GeneralSecurityException("Invalid verifier format");
        return MessageDigest.isEqual(Arrays.copyOfRange(verifier, 16, 48), hash(pin, Arrays.copyOf(verifier, 16)));
    }
}
