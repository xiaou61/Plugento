package io.github.xiaou61.plugento.kernel.identity;

import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

/** ES256（ECDSA P-256 + SHA-256）与 JOSE / RFC 9421 格式之间的编解码小工具（纯 JDK）。 */
public final class EcJose {

    static final int COORDINATE_BYTES = 32;
    static final int SIGNATURE_BYTES = 64;

    private EcJose() {}

    public static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException("生成 ES256 密钥对失败", e);
        }
    }

    public static PrivateKey privateKeyFromPkcs8(byte[] pkcs8) {
        try {
            return KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
        } catch (Exception e) {
            throw new IllegalStateException("解析 ES256 私钥失败", e);
        }
    }

    static byte[] coordinate(ECPoint point, boolean x) {
        byte[] raw = (x ? point.getAffineX() : point.getAffineY()).toByteArray();
        byte[] out = new byte[COORDINATE_BYTES];
        if (raw.length == COORDINATE_BYTES) {
            return raw;
        }
        if (raw.length > COORDINATE_BYTES) {
            // BigInteger.toByteArray 可能带前导 0 符号字节
            System.arraycopy(raw, raw.length - COORDINATE_BYTES, out, 0, COORDINATE_BYTES);
            return out;
        }
        System.arraycopy(raw, 0, out, COORDINATE_BYTES - raw.length, raw.length);
        return out;
    }

    static ECPublicKey publicKeyFromCoordinates(byte[] x, byte[] y) {
        if (x == null || y == null || x.length != COORDINATE_BYTES || y.length != COORDINATE_BYTES) {
            throw new IllegalArgumentException("ES256 公钥坐标长度无效");
        }
        try {
            AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
            parameters.init(new ECGenParameterSpec("secp256r1"));
            ECParameterSpec spec = parameters.getParameterSpec(ECParameterSpec.class);
            ECPoint point = new ECPoint(new BigInteger(1, x), new BigInteger(1, y));
            return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, spec));
        } catch (Exception e) {
            throw new IllegalArgumentException("解析 ES256 公钥失败", e);
        }
    }

    static String base64Url(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    static byte[] base64UrlDecode(String value) {
        return Base64.getUrlDecoder().decode(value);
    }

    /** 签名并返回 IEEE P1363 格式（R||S，各 32 字节），用于 JWS 与 RFC 9421。 */
    static byte[] signP1363(PrivateKey privateKey, byte[] data) {
        try {
            Signature signature = Signature.getInstance("SHA256withECDSA");
            signature.initSign(privateKey);
            signature.update(data);
            return derToP1363(signature.sign());
        } catch (Exception e) {
            throw new IllegalStateException("ES256 签名失败", e);
        }
    }

    static boolean verifyP1363(PublicKey publicKey, byte[] data, byte[] p1363) {
        if (p1363 == null || p1363.length != SIGNATURE_BYTES) {
            return false;
        }
        try {
            Signature signature = Signature.getInstance("SHA256withECDSA");
            signature.initVerify(publicKey);
            signature.update(data);
            return signature.verify(p1363ToDer(p1363));
        } catch (Exception e) {
            return false;
        }
    }

    static byte[] derToP1363(byte[] der) {
        int offset = 2;
        if (der[1] < 0) {
            offset = 2 + (der[1] & 0x7f);
        }
        int rLength = der[offset + 1] & 0xff;
        byte[] r = Arrays.copyOfRange(der, offset + 2, offset + 2 + rLength);
        int sOffset = offset + 2 + rLength;
        int sLength = der[sOffset + 1] & 0xff;
        byte[] s = Arrays.copyOfRange(der, sOffset + 2, sOffset + 2 + sLength);
        byte[] out = new byte[SIGNATURE_BYTES];
        copyUnsigned(r, out, 0);
        copyUnsigned(s, out, COORDINATE_BYTES);
        return out;
    }

    static byte[] p1363ToDer(byte[] p1363) {
        byte[] r = Arrays.copyOfRange(p1363, 0, COORDINATE_BYTES);
        byte[] s = Arrays.copyOfRange(p1363, COORDINATE_BYTES, SIGNATURE_BYTES);
        byte[] rDer = asn1Integer(r);
        byte[] sDer = asn1Integer(s);
        byte[] out = new byte[2 + rDer.length + sDer.length];
        out[0] = 0x30;
        out[1] = (byte) (rDer.length + sDer.length);
        System.arraycopy(rDer, 0, out, 2, rDer.length);
        System.arraycopy(sDer, 0, out, 2 + rDer.length, sDer.length);
        return out;
    }

    private static void copyUnsigned(byte[] value, byte[] out, int offset) {
        int start = 0;
        while (start < value.length - 1 && value[start] == 0) {
            start++;
        }
        int length = value.length - start;
        if (length > COORDINATE_BYTES) {
            start += length - COORDINATE_BYTES;
            length = COORDINATE_BYTES;
        }
        System.arraycopy(value, start, out, offset + COORDINATE_BYTES - length, length);
    }

    private static byte[] asn1Integer(byte[] unsigned) {
        int start = 0;
        while (start < unsigned.length - 1 && unsigned[start] == 0) {
            start++;
        }
        int length = unsigned.length - start;
        boolean pad = (unsigned[start] & 0x80) != 0;
        byte[] out = new byte[2 + (pad ? 1 : 0) + length];
        out[0] = 0x02;
        out[1] = (byte) ((pad ? 1 : 0) + length);
        if (pad) {
            out[2] = 0;
        }
        System.arraycopy(unsigned, start, out, 2 + (pad ? 1 : 0), length);
        return out;
    }
}
