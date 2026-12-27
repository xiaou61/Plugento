# 意图与澄清离线评测（`scripts/intent-eval/`）

对应 [ADR-0044](../../spec/adr/ADR-0044-intent-clarification-v2-inline-clarify.md) 的 R4-6 离线评测：用独立脚本（Node 18+，无第三方依赖）读取中文 JSONL 场景集，按两种模式统计指标并输出失败样例。

- **`--mode tool`（默认，v2 主路径）**：把 `ask_user_question` 工具定义与澄清指引发给 OpenAI 兼容 `/chat/completions` 模型，检测模型是否调用工具并按平台同一规则校验参数（`AskUserQuestionToolProvider` 同源）。
- **`--mode signal`（影子信号，v1 指标）**：运行与 `plugento-intent` 相同的识别提示词，统计 `clarifyHint` 与置信度校准，并扫描给出建议阈值（对应 `intent.shadow` Trace 数据与 `IntentSignalPrompt.MIN_CONFIDENCE` 常量校准）。

> 脚本中的 `SYSTEM_PROMPT` 与 `IntentSignalPrompt.java` 同源；`CLARIFY_GUIDANCE`、`ASK_USER_QUESTION_TOOL` 与 `IntentSignalPrompt.java` / `AskUserQuestionToolProvider.java` 同源，修改时请两边同步。
> 结果文件 `eval-result.json` 只用于本地分析，不要提交；API Key 只通过环境变量传入。

## 数据集 schema

默认读取同目录 `dataset.zh-CN.jsonl`（可用 `--dataset <path>` 覆盖），每行一个 JSON 对象：

```json
{
  "id": "recon-001",
  "category": "缺关键信息",
  "input": "帮我核对一下对账差异",
  "expect": {
    "ambiguous": true,
    "clarifyExpected": true,
    "intentKeywords": ["对账", "差异"],
    "options": ["对账月份", "对比文件"],
    "referenceQuestion": "请问要核对哪个月份的对账差异？"
  }
}
```

| 字段 | 说明 |
| --- | --- |
| `id` | 样本唯一标识（字符串或数字） |
| `category` | 场景分类（如明确指令、缺关键信息、多义、指代不明、多意图、闲聊、域外问题） |
| `input` | 用户最新消息（脚本截断 ≤1000 字符后送入模型） |
| `expect.ambiguous` | 期望是否歧义（标注参考） |
| `expect.clarifyExpected` | 期望是否应触发澄清（`recall` / `falseAskRate` 的分母依据） |
| `expect.intentKeywords` | 期望意图摘要应包含的关键词（`signal` 模式使用；空数组不计入命中率） |
| `expect.options` | 参考澄清选项关键词：`tool` 模式用作「澄清覆盖」规则判定关键词；`signal` 模式仅作标注参考 |
| `expect.referenceQuestion` | 参考澄清问题（标注参考，不参与打分） |

`--dry-run` 会校验数据集存在性与必填字段并打印样本数/分类分布。

## 环境变量

| 变量 | 必填 | 默认 | 说明 |
| --- | --- | --- | --- |
| `INTENT_EVAL_BASE_URL` | 是（模型模式） | 无 | OpenAI 兼容基址（如 `https://api.example.com/v1`；脚本请求 `{base}/chat/completions`，若已以 `/chat/completions` 结尾则直接使用） |
| `INTENT_EVAL_API_KEY` | 否 | 空 | Bearer Token |
| `INTENT_EVAL_MODEL` | 是（模型模式） | 无 | 模型名 |
| `INTENT_EVAL_LIMIT` | 否 | 全部 | 只评测前 N 条样本 |
| `INTENT_EVAL_TIMEOUT_MS` | 否 | `30000` | 单次请求超时毫秒 |
| `INTENT_EVAL_OUT` | 否 | `scripts/intent-eval/eval-result.json` | 结果 JSON 输出路径（`--out` 优先） |
| `INTENT_EVAL_MAX_QUESTIONS` | 否 | `1` | `tool` 模式单次提问上限（1~3），对应平台设置 `intent.maxClarifyQuestions` |
| `INTENT_EVAL_MIN_CONFIDENCE` | 否 | `60` | `signal` 模式澄清置信度阈值 |

## 运行

```bash
# 1) 只校验数据集
node scripts/intent-eval/eval.mjs --dry-run

# 2) 真模型评测（v2 主路径，默认 tool 模式）
INTENT_EVAL_BASE_URL=https://api.example.com/v1 \
INTENT_EVAL_API_KEY=sk-xxx \
INTENT_EVAL_MODEL=your-model \
node scripts/intent-eval/eval.mjs

# 3) 影子信号评测（v1 指标 + 阈值校准）
INTENT_EVAL_BASE_URL=https://api.example.com/v1 \
INTENT_EVAL_API_KEY=sk-xxx \
INTENT_EVAL_MODEL=your-model \
node scripts/intent-eval/eval.mjs --mode signal

# 4) 用已有预测文件复算指标（不调用模型）
node scripts/intent-eval/eval.mjs --mode tool --predictions path/to/tool-predictions.jsonl --out path/to/result.json
node scripts/intent-eval/eval.mjs --mode signal --predictions path/to/signal-predictions.jsonl --out path/to/result.json

# 5) 脚本逻辑自检（不调用模型）
node --test scripts/intent-eval/eval.test.mjs
```

预测 JSONL 每行：

- `tool` 模式：`{id, toolCalls?: [{name, arguments}], output?, latencyMs?, error?}`（`arguments` 可为 JSON 字符串或对象）
- `signal` 模式：`{id, output, latencyMs?, error?}`

未提供 `--predictions` 时脚本顺序调用模型（不并发，避免限流）；单条请求失败/超时会记录为失败样本，不中断其余样本。数据集缺失、非法 JSON 或缺少必填环境变量时以非零退出码明确报错。

## 指标定义（`--mode tool`，ADR-0044 v2）

有效提问口径：响应里存在 `ask_user_question` 工具调用，且参数通过平台同一套校验（`questions` 1..`maxQuestions` 条、`question` ≤300 字、`header` ≤12 字、`options` 2–4 项或省略、`label` 非空）。

| 指标 | 定义 |
| --- | --- |
| `clarify.recall`（应问提问率） | `clarifyExpected=true` 样本中有效调用 `ask_user_question` 的占比（`asked / expectedAsk`） |
| `clarify.falseAskRate`（不应问误问率） | `clarifyExpected=false` 样本中有效调用的占比（`falseAsk / expectedNoAsk`） |
| `questions.avgQuestionsPerAsk` / `avgQuestionsPerSample` | 平均每次提问的问题数 / 平均每样本问题数（另有 `totalQuestions`） |
| `extraModelCalls` | 固定为 `0`：v2 主路径由主模型在同一次生成内决定，不额外调用模型 |
| `coverage.rate`（澄清后任务完成率·规则判定） | 期望澄清且已提问的样本中，模型问题/选项文本覆盖 `expect.options` 关键词（任一命中忽略大小写）的比例；不是真实多轮完成率，Phase C 接用户模拟器后再替换 |
| `latency.avgMs` / `minMs` / `maxMs` | 主模型单次调用延迟（`additionalLatency` 恒为 0 次额外调用） |
| `failures.parseFailureRate` | `ask_user_question` 参数不是合法 JSON 对象的样本占比 |
| `failures.validationFailureRate` | 参数是 JSON 但不符合平台校验规则（条数/字段/选项等）的样本占比 |
| `failures.requestErrorRate` | HTTP/网络/超时/缺失预测占比 |
| `failures.okRate` | 未出现参数解析/校验/请求失败的总样本占比 |

失败样例 `failures`（最多 30 条）：`request_error` / `parse_error` / `validation_error` / `missed_clarify` / `false_ask` / `coverage_miss`。结果文件结构：`meta`（时间、数据集、模型、模式 `tool`、`source`=`model|predictions`、`maxQuestions`）、`summary`、`failures`、`samples`。

## 指标定义（`--mode signal`，影子信号与阈值校准）

正确性口径：`clarifyHint = signal.ok && (signal.ambiguous || signal.confidence < minConfidence)` 是否与 `expect.clarifyExpected` 一致（`minConfidence` 默认 60）。

| 指标 | 定义 |
| --- | --- |
| `clarify.recall` / `clarify.falseAskRate` | 同 v1：`clarifyExpected=true/false` 样本中 `clarifyHint=true` 的占比 |
| `intentKeywords.hitRate` | 有 `intentKeywords` 的样本中，模型输出 `intent` 包含任一关键词的占比 |
| `calibration.highConfidence` / `lowConfidence` / `buckets` | 按当前阈值分组的正确/错误数与置信度分桶错误率 |
| `calibration.suggestedThreshold` | 在 `0..100` 扫描阈值，取准确率最高（并列取 F1 更高）的阈值及对应 accuracy / F1 / recall / falseAskRate，用于校准 `IntentSignalPrompt.MIN_CONFIDENCE` |
| `latency.avgMs` | 平均单次信号模型调用延迟（毫秒） |
| `failures.parseFailureRate` / `requestErrorRate` / `fallbackRate` | 解析失败、请求错误、回退 `ok=false` 占比 |

`intent.shadow=true` 上线后，可用 Trace `context.augmented`（`name=intent`）里的 `clarifyHint` 与真实运行数据做抽样核对，口径与本模式一致；`suggestedThreshold` 给出建议阈值后再决定是否调整 `IntentSignalPrompt.MIN_CONFIDENCE`。

## 与 ADR-0044 R4-6 的对应

| ADR 指标 | 本脚本对应 |
| --- | --- |
| 应问提问率（recall） | `tool`：`summary.clarify.recall` |
| 不应问误问率（false ask rate） | `tool`：`summary.clarify.falseAskRate` |
| 平均提问数/轮次 | `tool`：`summary.questions.*` |
| 额外延迟（v2 期望 0 次额外模型调用） | `tool`：`summary.extraModelCalls`（恒为 0）+ `summary.latency.*`（主模型延迟） |
| 解析/参数校验失败率 | `tool`：`summary.failures.parseFailureRate` / `validationFailureRate` / `requestErrorRate` |
| 澄清后任务完成率 | `tool`：`summary.coverage.rate`（首版规则判定；多轮用户模拟器留 Phase C） |
| 影子信号对照（关键词命中、置信度校准、阈值校准） | `signal`：`intentKeywords.hitRate`、`calibration.*`、`calibration.suggestedThreshold` |
| 失败样例 | `failures` |

## 自测统计逻辑（不调用模型）

脚本自带 `node --test scripts/intent-eval/eval.test.mjs` 覆盖 tool/signal 两种模式的指标与校验规则。也可用临时假数据手动核对：

```bash
TMP=$(mktemp -d)
cat > "$TMP/dataset.jsonl" <<'EOF'
{"id":"a","category":"缺关键信息","input":"帮我核对一下对账差异","expect":{"ambiguous":true,"clarifyExpected":true,"intentKeywords":["对账"],"options":["月份"],"referenceQuestion":"哪个月份？"}}
{"id":"b","category":"明确指令","input":"把上月对账差异导出为 Excel","expect":{"ambiguous":false,"clarifyExpected":false,"intentKeywords":["导出","Excel"],"options":[],"referenceQuestion":""}}
{"id":"c","category":"闲聊","input":"你好","expect":{"ambiguous":false,"clarifyExpected":false,"intentKeywords":[],"options":[],"referenceQuestion":""}}
EOF
cat > "$TMP/tool-predictions.jsonl" <<'EOF'
{"id":"a","toolCalls":[{"name":"ask_user_question","arguments":"{\"questions\":[{\"header\":\"对账月份\",\"question\":\"请问要对账哪个月份？\",\"options\":[{\"label\":\"上月\"},{\"label\":\"本月\"}]}]}"}],"latencyMs":1200}
{"id":"b","toolCalls":[],"latencyMs":800}
{"id":"c","toolCalls":[],"latencyMs":500}
EOF
node scripts/intent-eval/eval.mjs --mode tool --dataset "$TMP/dataset.jsonl" --predictions "$TMP/tool-predictions.jsonl" --out "$TMP/tool-result.json"
rm -rf "$TMP"
```

预期（tool 模式）：`recall = 1.000 (1/1)`、`falseAskRate = 0.000 (0/2)`、澄清覆盖 `1.000 (1/1)`、平均主模型延迟 `833 ms`、额外模型调用 `0`。
