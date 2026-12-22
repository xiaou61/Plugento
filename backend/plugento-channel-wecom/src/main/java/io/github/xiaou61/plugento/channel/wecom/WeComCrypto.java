package io.github.xiaou61.plugento.channel.wecom;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** 企业微信回调签名与 AES-256-CBC（PKCS#7，块大小 32）加解密。 */
public final class WeComCrypto {

    private static final int BLOCK_SIZE = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] token;
    private final byte[] aesKey;
    private final String receiveId;

    public WeComCrypto(String token, String encodingAesKey, String receiveId) {
        this.token = token.getBytes(StandardCharsets.UTF_8);
        this.aesKey = decodeAesKey(encodingAesKey);
        this.receiveId = receiveId;
    }

    private static byte[] decodeAesKey(String encodingAesKey) {
        if (encodingAesKey == null || encodingAesKey.length() != 43) {
            throw new IllegalArgumentException("EncodingAESKey 必须为 43 位");
        }
        byte[] key = Base64.getDecoder().decode(encodingAesKey + "=");
        if (key.length != 32) {
            throw new IllegalArgumentException("EncodingAESKey 解码后必须为 32 字节");
        }
        return key;
    }

    public String signature(String timestamp, String nonce, String encrypt) {
        String[] parts = {new String(token, StandardCharsets.UTF_8), timestamp, nonce, encrypt};
        Arrays.sort(parts);
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            for (String part : parts) {
                sha1.update(part.getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(sha1.digest());
        } catch (Exception e) {
            throw new IllegalStateException("无法计算企业微信签名", e);
        }
    }

    public boolean verify(String timestamp, String nonce, String encrypt, String msgSignature) {
        if (msgSignature == null || timestamp == null || nonce == null || encrypt == null) {
            return false;
        }
        return MessageDigest.isEqual(signature(timestamp, nonce, encrypt).getBytes(StandardCharsets.UTF_8),
                msgSignature.toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    public String decrypt(String encrypted) {
        try {
            byte[] cipherBytes = Base64.getDecoder().decode(encrypted);
            Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aesKey, "AES"),
                    new IvParameterSpec(Arrays.copyOfRange(aesKey, 0, 16)));
            byte[] decrypted = cipher.doFinal(cipherBytes);
            byte[] plain = unpad(decrypted);
            if (plain.length < 20) {
                throw new IllegalArgumentException("企业微信密文长度不足");
            }
            int msgLen = ((plain[16] & 0xFF) << 24) | ((plain[17] & 0xFF) << 16)
                    | ((plain[18] & 0xFF) << 8) | (plain[19] & 0xFF);
            if (msgLen < 0 || 20 + msgLen > plain.length) {
                throw new IllegalArgumentException("企业微信密文长度不合法");
            }
            String message = new String(plain, 20, msgLen, StandardCharsets.UTF_8);
            String fromReceiveId = new String(plain, 20 + msgLen, plain.length - 20 - msgLen, StandardCharsets.UTF_8);
            if (receiveId != null && !receiveId.isEmpty() && !receiveId.equals(fromReceiveId)) {
                throw new IllegalArgumentException("企业微信回调 receiveid 与 CorpID 不匹配");
            }
            return message;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("企业微信密文解密失败", e);
        }
    }

    public String encrypt(String plaintext) {
        try {
            byte[] random = new byte[16];
            RANDOM.nextBytes(random);
            byte[] msg = plaintext.getBytes(StandardCharsets.UTF_8);
            byte[] receive = receiveId == null ? new byte[0] : receiveId.getBytes(StandardCharsets.UTF_8);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(random);
            out.write((msg.length >>> 24) & 0xFF);
            out.write((msg.length >>> 16) & 0xFF);
            out.write((msg.length >>> 8) & 0xFF);
            out.write(msg.length & 0xFF);
            out.write(msg);
            out.write(receive);
            byte[] padded = pad(out.toByteArray());
            Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(aesKey, "AES"),
                    new IvParameterSpec(Arrays.copyOfRange(aesKey, 0, 16)));
            return Base64.getEncoder().encodeToString(cipher.doFinal(padded));
        } catch (Exception e) {
            throw new IllegalStateException("企业微信密文加密失败", e);
        }
    }

    private static byte[] pad(byte[] data) {
        int pad = BLOCK_SIZE - (data.length % BLOCK_SIZE);
        if (pad == 0) {
            pad = BLOCK_SIZE;
        }
        byte[] out = Arrays.copyOf(data, data.length + pad);
        Arrays.fill(out, data.length, out.length, (byte) pad);
        return out;
    }

    private static byte[] unpad(byte[] data) {
        if (data.length == 0) {
            throw new IllegalArgumentException("企业微信密文为空");
        }
        int pad = data[data.length - 1] & 0xFF;
        if (pad < 1 || pad > BLOCK_SIZE || pad > data.length) {
            throw new IllegalArgumentException("企业微信密文填充不合法");
        }
        for (int i = data.length - pad; i < data.length; i++) {
            if ((data[i] & 0xFF) != pad) {
                throw new IllegalArgumentException("企业微信密文填充不合法");
            }
        }
        return Arrays.copyOfRange(data, 0, data.length - pad);
    }
}
