package io.github.xiaou61.plugento.intent;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class IntentFastPathTest {

    @Test
    @DisplayName("规则命中：过短、含指代、含糊动作且无具体锚点")
    void matchesVagueQueries() {
        assertThat(IntentFastPath.match("查一下")).contains("short", "vague-action");
        assertThat(IntentFastPath.match("把这个发给财务")).contains("demonstrative");
        assertThat(IntentFastPath.match("帮我处理一下这个")).contains("demonstrative", "vague-action");
        assertThat(IntentFastPath.match("把那个整理一下")).contains("demonstrative", "vague-action");
        assertThat(IntentFastPath.hint("帮我处理一下这个")).isEqualTo(IntentFastPath.RULE_HINT);
    }

    @Test
    @DisplayName("规则未命中：明确可执行的请求不追加提示")
    void clearQueriesDoNotMatch() {
        assertThat(IntentFastPath.match("把上月供应商对账差异导出为 Excel")).isEmpty();
        assertThat(IntentFastPath.match("帮我核对一下上个月的对账差异")).isEmpty();
        assertThat(IntentFastPath.match("读取 report.xlsx 的 Sheet1 并汇总销售额")).isEmpty();
        assertThat(IntentFastPath.match("")).isEmpty();
        assertThat(IntentFastPath.match(null)).isEmpty();
        assertThat(IntentFastPath.hint("把上月供应商对账差异导出为 Excel")).isEmpty();
    }

    @Test
    @DisplayName("含糊动作含具体锚点（数字/时间/文件扩展名）不算命中")
    void vagueActionWithAnchorDoesNotHit() {
        assertThat(IntentFastPath.match("处理 report.xlsx")).doesNotContain("vague-action");
        assertThat(IntentFastPath.match("整理上月的报销单")).isEmpty();
    }
}
