package app.smsworkbench;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

final class Vault {
    static final int LIMIT = 32 * 1024 * 1024;
    static final byte[] MAGIC = {'S', 'W', 'B', '1'};
    private static final int SALT_LENGTH = 16;
    private static final int IV_LENGTH = 12;

    static byte[] encrypt(byte[] data, char[] password) throws GeneralSecurityException, IOException {
        if (data.length > LIMIT - 48) throw new IOException("Backup exceeds the size limit.");
        SecureRandom random = new SecureRandom();
        byte[] salt = new byte[SALT_LENGTH];
        byte[] iv = new byte[IV_LENGTH];
        random.nextBytes(salt);
        random.nextBytes(iv);
        byte[] ciphertext = cipher(Cipher.ENCRYPT_MODE, password, salt, iv).doFinal(data);
        return ByteBuffer.allocate(MAGIC.length + salt.length + iv.length + ciphertext.length)
            .put(MAGIC).put(salt).put(iv).put(ciphertext).array();
    }

    static byte[] decrypt(byte[] file, char[] password) throws GeneralSecurityException, IOException {
        if (file.length < 48 || file.length > LIMIT || !Arrays.equals(Arrays.copyOf(file, 4), MAGIC)) {
            throw new IOException("This file is not a supported SMS Workbench backup.");
        }
        ByteBuffer source = ByteBuffer.wrap(file);
        source.position(MAGIC.length);
        byte[] salt = new byte[SALT_LENGTH];
        byte[] iv = new byte[IV_LENGTH];
        source.get(salt).get(iv);
        byte[] payload = new byte[source.remaining()];
        source.get(payload);
        return cipher(Cipher.DECRYPT_MODE, password, salt, iv).doFinal(payload);
    }

    private static Cipher cipher(int mode, char[] password, byte[] salt, byte[] iv) throws GeneralSecurityException {
        PBEKeySpec specification = new PBEKeySpec(password, salt, 600_000, 256);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(specification).getEncoded();
            try {
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
                cipher.updateAAD(MAGIC);
                return cipher;
            } finally {
                Arrays.fill(key, (byte) 0);
            }
        } finally {
            specification.clearPassword();
        }
    }
}
