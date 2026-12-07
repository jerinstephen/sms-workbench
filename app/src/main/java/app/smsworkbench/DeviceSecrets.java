package app.smsworkbench;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class DeviceSecrets {
    static final String INBOX_KEY = "workbench-inbox-v1";
    static final String TOKEN_KEY = "workbench-model-token-v1";
    private static final byte[] HEADER = {'S', 'W', 'D', '1'};
    private static final int IV_LENGTH = 12;
    private static final ConcurrentHashMap<String, SecretKey> KEY_CACHE = new ConcurrentHashMap<>();

    static boolean encrypted(byte[] value) {
        return value.length >= HEADER.length && Arrays.equals(Arrays.copyOf(value, HEADER.length), HEADER);
    }

    static byte[] encrypt(String alias, byte[] data) throws Exception {
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(alias, true));
        cipher.updateAAD(HEADER);
        byte[] iv = cipher.getIV();
        if (iv.length != IV_LENGTH) throw new GeneralSecurityException("Unexpected encryption parameters.");
        byte[] sealed = cipher.doFinal(data);
        return ByteBuffer.allocate(HEADER.length + iv.length + sealed.length)
            .put(HEADER).put(iv).put(sealed).array();
    }

    static byte[] decrypt(String alias, byte[] value) throws Exception {
        if (!encrypted(value) || value.length < HEADER.length + IV_LENGTH + 16) {
            throw new GeneralSecurityException("Unrecognized encrypted data.");
        }
        try {
            return decryptWithKey(key(alias, false), value);
        } catch (GeneralSecurityException firstError) {
            if (KEY_CACHE.remove(alias) != null) {
                return decryptWithKey(key(alias, false), value);
            }
            throw firstError;
        }
    }

    private static byte[] decryptWithKey(SecretKey secret, byte[] value) throws Exception {
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, secret,
            new GCMParameterSpec(128, value, HEADER.length, IV_LENGTH));
        cipher.updateAAD(HEADER);
        return cipher.doFinal(value, HEADER.length + IV_LENGTH, value.length - HEADER.length - IV_LENGTH);
    }

    private static SecretKey key(String alias, boolean create) throws Exception {
        SecretKey cached = KEY_CACHE.get(alias);
        if (cached != null) return cached;
        return loadOrCreateKey(alias, create);
    }

    private static synchronized SecretKey loadOrCreateKey(String alias, boolean create) throws Exception {
        SecretKey cached = KEY_CACHE.get(alias);
        if (cached != null) return cached;
        var store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        var key = store.getKey(alias, null);
        if (key instanceof SecretKey secret) {
            KEY_CACHE.put(alias, secret);
            return secret;
        }
        if (!create) throw new GeneralSecurityException("Device encryption key is unavailable.");
        var generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build());
        SecretKey generated = generator.generateKey();
        KEY_CACHE.put(alias, generated);
        return generated;
    }
}
