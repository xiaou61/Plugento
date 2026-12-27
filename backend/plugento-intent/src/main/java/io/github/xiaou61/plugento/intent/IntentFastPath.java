package io.github.xiaou61.plugento.intent;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 规则快路（ADR-0044 v2-C）：零成本特征规则，只产出追加到澄清指引后的提示文本，
 * 不决定是否提问、不直接决定问题内容；不调模型、不读外部状态。
 */
public final class IntentFastPath {

    public static final String RULE_HINT =
            "【澄清快路提示】这条消息较短、含指代或缺少对象/时间等关键信息，请先判断是否需要用 ask_user_question 澄清；能确定的不要问。";

    private static final int SHORT_QUERY_CHARS = 6;
    private static final int VAGUE_ACTION_MAX_CHARS = 16;
    private static final Pattern DEMONSTRATIVE = Pattern.compile("这个|那个|这份|那份|这些|那些|这里|那里|上面|刚才|它");
    private static final Pattern VAGUE_ACTION = Pattern.compile("处理|整理|弄|搞|看看|看一下|查一下|分析一下|优化|改一下|调整");
    private static final Pattern ANCHOR = Pattern.compile(
            "\\d|上月|本月|上个月|这个月|今天|昨天|本周|上周|本季度|季度|年度|\\.[a-zA-Z0-9]{2,5}|@");

    private IntentFastPath() {}

    /** 返回命中的规则名（short / demonstrative / vague-action）；空列表表示未命中。 */
    public static List<String> match(String query) {
        String text = query == null ? "" : query.trim();
        if (text.isEmpty()) {
            return List.of();
        }
        List<String> rules = new ArrayList<>();
        if (text.length() <= SHORT_QUERY_CHARS) {
            rules.add("short");
        }
        if (DEMONSTRATIVE.matcher(text).find()) {
            rules.add("demonstrative");
        }
        if (text.length() <= VAGUE_ACTION_MAX_CHARS
                && VAGUE_ACTION.matcher(text).find()
                && !ANCHOR.matcher(text).find()) {
            rules.add("vague-action");
        }
        return List.copyOf(rules);
    }

    /** 命中规则时返回提示文本，未命中返回空串。 */
    public static String hint(String query) {
        return match(query).isEmpty() ? "" : RULE_HINT;
    }
}
