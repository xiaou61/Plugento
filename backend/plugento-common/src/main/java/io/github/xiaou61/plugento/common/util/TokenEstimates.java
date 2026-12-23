package io.github.xiaou61.plugento.common.util;

/** 保守的 token 估算：CJK 按 1 字≈1 token，ASCII 按 4 字符≈1 token（与历史裁剪口径一致）。 */
public final class TokenEstimates {

    private TokenEstimates() {}

    public static int estimate(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int cjk = 0;
        int ascii = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) < 128) {
                ascii++;
            } else {
                cjk++;
            }
        }
        return cjk + (ascii + 3) / 4;
    }

    /** 截断到不超过 maxTokens（含末尾省略号），保留文本开头。 */
    public static String truncateToTokens(String text, int maxTokens) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        if (maxTokens <= 0) {
            return "";
        }
        if (estimate(text) <= maxTokens) {
            return text;
        }
        if (maxTokens == 1) {
            return "…";
        }
        int target = Math.max(1, maxTokens - 1);
        int lo = 0;
        int hi = text.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (estimate(text.substring(0, mid)) <= target) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        if (lo > 0 && Character.isHighSurrogate(text.charAt(lo - 1))) {
            lo--;
        }
        return text.substring(0, lo) + "…";
    }
}
