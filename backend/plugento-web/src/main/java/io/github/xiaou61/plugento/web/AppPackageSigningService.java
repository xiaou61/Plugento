package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.common.util.Utils;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 应用包签名（ADR-0085）：HMAC-SHA256 对规范化 JSON（键排序、忽略 signature/signatureAlg）计算签名。
 * 签名密钥来自可选环境变量 PLUGENTO_APP_PACKAGE_SIGNING_KEY（未配置时导出不签名、导入不校验）。
 */
@Service
public class AppPackageSigningService {

    public static final String ALGORITHM = "HMAC-SHA256";

    private final OpenPlatformProperties properties;

    public AppPackageSigningService(OpenPlatformProperties properties) {
        this.properties = properties;
    }

    public boolean configured() {
        return properties.signingConfigured();
    }

    /** 对对象（应用包记录）计算 HMAC-SHA256 十六进制签名。 */
    public String sign(Object value) {
        if (!configured()) {
            throw new IllegalStateException("未配置 PLUGENTO_APP_PACKAGE_SIGNING_KEY");
        }
        return Utils.hmacSha256Hex(properties.appPackageSigningKey(), canonicalJson(value));
    }

    /** 校验签名：算法必须为 HMAC-SHA256，签名使用常量时间比较。 */
    public boolean verify(Object value, String algorithm, String signature) {
        if (!configured() || signature == null || signature.isBlank()) {
            return false;
        }
        if (algorithm == null || !ALGORITHM.equalsIgnoreCase(algorithm.trim())) {
            return false;
        }
        String expected = sign(value);
        byte[] a = expected.getBytes(StandardCharsets.UTF_8);
        byte[] b = signature.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b);
    }

    /**
     * 规范化 JSON：先按平台 JSON 序列化再解析为 Map/List（与导入端字段口径一致），
     * 递归按 UTF-16 键序排序对象键、数组保持顺序、输出无空白紧凑字符串；顶层忽略 signature/signatureAlg。
     */
    public String canonicalJson(Object value) {
        Object parsed;
        try {
            parsed = Utils.jsonMapper().readValue(Utils.stringify(value), Object.class);
        } catch (Exception e) {
            throw new IllegalStateException("应用包规范化失败", e);
        }
        if (parsed instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                if ("signature".equals(key) || "signatureAlg".equals(key)) {
                    continue;
                }
                copy.put(key, entry.getValue());
            }
            return writeCanonical(copy);
        }
        return writeCanonical(parsed);
    }

    private static String writeCanonical(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Map<?, ?> map) {
            List<String> keys = new ArrayList<>();
            for (Object key : map.keySet()) {
                keys.add(String.valueOf(key));
            }
            keys.sort(String::compareTo);
            StringBuilder builder = new StringBuilder("{");
            boolean first = true;
            for (String key : keys) {
                if (!first) {
                    builder.append(',');
                }
                first = false;
                builder.append(Utils.stringify(key)).append(':').append(writeCanonical(map.get(key)));
            }
            return builder.append('}').toString();
        }
        if (value instanceof List<?> list) {
            StringBuilder builder = new StringBuilder("[");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    builder.append(',');
                }
                builder.append(writeCanonical(list.get(i)));
            }
            return builder.append(']').toString();
        }
        return Utils.stringify(value);
    }
}
