package io.github.xiaou61.plugento.channel.im;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** 飞书事件回调加解密与签名校验（AES-256-CBC，key=SHA256(encryptKey)，密文前 16 字节为 IV）。 */
final class FeishuCrypto {

    private static final SecureRandom RANDOM = new SecureRandom();

    private FeishuCrypto() {}

    static String signature(String timestamp, String nonce, String encryptKey, String body) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] out = digest.digest((timestamp + nonce + encryptKey + body).getBytes(StandardCharsets.UTF_8));
            return hex(out);
        } catch (Exception e) {
            throw new IllegalStateException("计算飞书签名失败", e);
        }
    }

    static boolean verify(String timestamp, String nonce, String encryptKey, String body, String signature) {
        if (encryptKey == null || encryptKey.isBlank()) {
            return true;
        }
        if (signature == null || signature.isBlank()) {
            return false;
        }
        return signature(timestamp == null ? "" : timestamp, nonce == null ? "" : nonce, encryptKey,
                body == null ? "" : body).equalsIgnoreCase(signature.trim());
    }

    static String decrypt(String encryptKey, String encrypted) {
        try {
            byte[] key = MessageDigest.getInstance("SHA-256").digest(encryptKey.getBytes(StandardCharsets.UTF_8));
            byte[] raw = Base64.getDecoder().decode(encrypted);
            if (raw.length <= 16) {
                throw new IllegalArgumentException("飞书加密报文长度不合法");
            }
            byte[] iv = new byte[16];
            System.arraycopy(raw, 0, iv, 0, 16);
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            byte[] plain = cipher.doFinal(raw, 16, raw.length - 16);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("飞书回调报文解密失败");
        }
    }

    static String encrypt(String encryptKey, String plain) {
        try {
            byte[] key = MessageDigest.getInstance("SHA-256").digest(encryptKey.getBytes(StandardCharsets.UTF_8));
            byte[] iv = new byte[16];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[16 + encrypted.length];
            System.arraycopy(iv, 0, out, 0, 16);
            System.arraycopy(encrypted, 0, out, 16, encrypted.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("飞书回调报文加密失败", e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(String.format("%02x", b));
        }
        return out.toString();
    }
}
