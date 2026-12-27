package io.github.xiaou61.plugento.intent;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Embedding 路由提示（ADR-0044 v2-C 可选第二级，默认关闭）：仅规则未命中时调用，
 * 把用户消息与「含糊/明确」原型语句质心做余弦比较，更像含糊请求时返回提示文本；
 * 只是补充提示，不决定是否提问；向量不可用时返回空串，不阻塞 Run。
 */
public final class IntentEmbeddingRoute {

    public static final String HINT =
            "【澄清快路提示】这条消息与常见含糊请求更接近，请先判断是否需要用 ask_user_question 澄清；能确定的不要问。";
    /** 原型语句：更可能需要澄清的含糊/缺信息请求 vs 明确可执行的请求。 */
    static final List<String> AMBIGUOUS_SEEDS = List.of(
            "帮我处理一下这个", "把那个表格整理一下", "看一下数据有什么问题", "帮我分析一下",
            "弄一下那个文件", "查一下最近的情况", "帮我把这个改成那样");
    static final List<String> CLEAR_SEEDS = List.of(
            "把上月供应商对账差异导出为 Excel", "统计 2026 年 11 月各部门报销总额",
            "读取 report.xlsx 的 Sheet1 并汇总销售额", "对比 left.xlsx 和 right.xlsx 的订单号差异",
            "给张三发一封关于明天会议的提醒邮件", "把图片 logo.png 压缩到 200KB 以下");
    /** 歧义质心需比明确质心高出该余弦差值才给提示（默认阈值，后续用评测校准）。 */
    static final double MIN_MARGIN = 0.08;

    private final IntentEmbeddingProvider embedder;
    /** 原型质心按工作区缓存（LRU 有界）；Embedding 配置变更后最多缓存偏差到进程重启。 */
    private final Map<Long, float[][]> centroids = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, false) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, float[][]> eldest) {
                    return size() > 256;
                }
            });

    public IntentEmbeddingRoute(IntentEmbeddingProvider embedder) {
        this.embedder = embedder;
    }

    public String hint(long workspaceId, String query) {
        String text = query == null ? "" : query.trim();
        if (text.length() < 2) {
            return "";
        }
        float[] queryVector = embedder.embed(workspaceId, text);
        if (queryVector == null || queryVector.length == 0) {
            return "";
        }
        float[][] centroid = centroids.computeIfAbsent(workspaceId, this::seeds);
        if (centroid == null) {
            return "";
        }
        double ambiguous = cosine(queryVector, centroid[0]);
        double clear = cosine(queryVector, centroid[1]);
        return ambiguous - clear >= MIN_MARGIN ? HINT : "";
    }

    private float[][] seeds(long workspaceId) {
        float[] ambiguous = centroid(workspaceId, AMBIGUOUS_SEEDS);
        float[] clear = centroid(workspaceId, CLEAR_SEEDS);
        if (ambiguous == null || clear == null || ambiguous.length != clear.length) {
            return null;
        }
        return new float[][] {ambiguous, clear};
    }

    private float[] centroid(long workspaceId, List<String> seeds) {
        float[] sum = null;
        for (String seed : seeds) {
            float[] vector = embedder.embed(workspaceId, seed);
            if (vector == null || vector.length == 0) {
                return null;
            }
            if (sum == null) {
                sum = new float[vector.length];
            } else if (vector.length != sum.length) {
                return null;
            }
            for (int i = 0; i < vector.length; i++) {
                sum[i] += vector[i];
            }
        }
        if (sum == null) {
            return null;
        }
        for (int i = 0; i < sum.length; i++) {
            sum[i] /= seeds.size();
        }
        return sum;
    }

    static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length || a.length == 0) {
            return 0;
        }
        double dot = 0;
        double normA = 0;
        double normB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        if (normA == 0 || normB == 0) {
            return 0;
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }
}
