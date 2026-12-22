package io.github.kkami121.review;

import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;

@Component
class PayloadCipher {
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;

    PayloadCipher(Settings settings) {
        key = new SecretKeySpec(HexFormat.of().parseHex(settings.queueKey()), "AES");
    }

    byte[] encrypt(UUID id, byte[] data) {
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        byte[] ciphertext = transform(id, Cipher.ENCRYPT_MODE, nonce, data, 0);
        return ByteBuffer.allocate(nonce.length + ciphertext.length).put(nonce).put(ciphertext).array();
    }

    byte[] decrypt(UUID id, byte[] data) {
        byte[] nonce = new byte[12];
        ByteBuffer.wrap(data).get(nonce);
        return transform(id, Cipher.DECRYPT_MODE, nonce, data, nonce.length);
    }

    private byte[] transform(UUID id, int mode, byte[] nonce, byte[] data, int offset) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(ByteBuffer.allocate(16).putLong(id.getMostSignificantBits())
                    .putLong(id.getLeastSignificantBits()).array());
            return cipher.doFinal(data, offset, data.length - offset);
        } catch (GeneralSecurityException e) {
            throw new ApiError(500, "QUEUE_CIPHER_ERROR");
        }
    }
}
