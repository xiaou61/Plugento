# 意图与澄清离线评测（`scripts/intent-eval/`）

对应 [ADR-0043](../../spec/adr/ADR-0043-intent-signal-and-clarification.md) 的 R4-6 离线评测：用独立脚本（Node 18+，无第三方依赖）读取中文 JSONL 场景集，调用 OpenAI 兼容 `/chat/completions` 模型运行与 `plugento-intent` 相同的识别提示词，统计信号层与澄清判定指标并输出失败样例。

> 脚本中的 `SYSTEM_PROMPT` 与解析规则和 `backend/plugento-intent/src/main/java/io/github/xiaou61/plugento/intent/IntentSignalPrompt.java` 同源（措辞与截断规则保持一致），修改时请两边同步。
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
| `expect.intentKeywords` | 期望意图摘要应包含的关键词（任一命中即算命中；空数组不计入命中率） |
| `expect.options` | 参考澄清选项（标注参考，当前脚本不参与打分） |
| `expect.referenceQuestion` | 参考澄清问题（标注参考，当前脚本不参与打分） |

`--dry-run` 会校验数据集存在性与必填字段并打印样本数/分类分布。

## 环境变量

| 变量 | 必填 | 默认 | 说明 |
| --- | --- | --- | --- |
| `INTENT_EVAL_BASE_URL` | 是（默认模式） | 无 | OpenAI 兼容基址（如 `https://api.example.com/v1`；脚本请求 `{base}/chat/completions`，若已以 `/chat/completions` 结尾则直接使用） |
| `INTENT_EVAL_API_KEY` | 否 | 空 | Bearer Token |
| `INTENT_EVAL_MODEL` | 是（默认模式） | 无 | 模型名 |
| `INTENT_EVAL_LIMIT` | 否 | 全部 | 只评测前 N 条样本 |
| `INTENT_EVAL_TIMEOUT_MS` | 否 | `30000` | 单次请求超时毫秒 |
| `INTENT_EVAL_OUT` | 否 | `scripts/intent-eval/eval-result.json` | 结果 JSON 输出路径（`--out` 优先） |
| `INTENT_EVAL_MIN_CONFIDENCE` | 否 | `60` | 澄清置信度阈值，对应平台设置 `intent.minConfidence` |

## 运行

```bash
# 1) 只校验数据集
node scripts/intent-eval/eval.mjs --dry-run

# 2) 真模型评测
INTENT_EVAL_BASE_URL=https://api.example.com/v1 \
INTENT_EVAL_API_KEY=sk-xxx \
INTENT_EVAL_MODEL=your-model \
node scripts/intent-eval/eval.mjs

# 3) 用已有预测文件复算指标（不调用模型；预测 JSONL 每行 {id, output, latencyMs?, error?}）
node scripts/intent-eval/eval.mjs --predictions path/to/predictions.jsonl --out path/to/result.json
```

未提供 `--predictions` 时脚本顺序调用模型（不并发，避免限流）；单条请求失败/超时会记录为失败样本，不中断其余样本。数据集缺失、非法 JSON 或缺少必填环境变量时以非零退出码明确报错。

## 指标定义

正确性口径：`clarifyHint = signal.ok && (signal.ambiguous || signal.confidence < minConfidence)` 是否与 `expect.clarifyExpected` 一致（`minConfidence` 默认 60）。

| 指标 | 定义 |
| --- | --- |
| `clarify.recall`（应问提问率） | `clarifyExpected=true` 样本中 `clarifyHint=true` 的占比（`asked / expectedAsk`） |
| `clarify.falseAskRate`（不应问误问率） | `clarifyExpected=false` 样本中 `clarifyHint=true` 的占比（`falseAsk / expectedNoAsk`） |
| `intentKeywords.hitRate`（意图摘要关键词命中率） | 有 `intentKeywords` 的样本中，模型输出 `intent` 包含任一关键词（忽略大小写子串匹配）的占比 |
| `calibration.highConfidence` / `lowConfidence` | 按 `confidence >= minConfidence` 分组：样本数、判定正确数、错误数、准确率 |
| `calibration.buckets` | 按置信度分桶（`0-39` / `40-59` / `60-79` / `80-100`）：总数、正确、错误、错误率（仅解析成功样本） |
| `latency.avgMs` | 平均单次模型调用延迟（毫秒），同时给出最小/最大与调用次数 |
| `failures.parseFailureRate` | 模型输出无法解析为 JSON 对象的占比（`ok=false` 且非请求错误） |
| `failures.requestErrorRate` | HTTP/网络/超时/缺失预测等请求错误占比 |
| `failures.fallbackRate` | 解析失败 + 请求错误占总样本比例（即回退 `ok=false` 的比例） |

结果文件结构：`meta`（时间、数据集路径、模型、阈值、模式）、`summary`（上表指标）、`failures`（最多 30 条失败样例：`parse_error` / `request_error` / `missed_clarify` / `false_ask` / `keyword_miss`）、`samples`（逐条预测摘要，便于复核）。

## 与 ADR-0043 R4-6 的对应

| ADR R4-6 指标 | 本脚本对应 |
| --- | --- |
| 应问提问率（recall） | `summary.clarify.recall` |
| 不应问误问率（false ask rate） | `summary.clarify.falseAskRate` |
| 意图摘要命中率 | `summary.intentKeywords.hitRate` |
| 置信度校准 | `summary.calibration.highConfidence` / `lowConfidence` / `buckets` |
| 额外延迟与回退率 | `summary.latency.avgMs`、`summary.failures.fallbackRate` / `parseFailureRate` / `requestErrorRate` |
| 失败样例 | `failures` |
| 平均提问数/轮次、澄清后任务完成率 | 需要多轮 Run 或 LLM Judge，留待后续评测/Phase C；当前脚本只评测信号层与是否触发澄清 |

影子模式上线后，可用 Trace `context.augmented`（`name=intent`）里的 `clarifyHint` 与真实运行数据做抽样核对，口径与本脚本一致。

## 自测统计逻辑（不调用模型）

用临时假数据验证 `--predictions` 路径与指标计算，完成后删除临时文件：

```bash
TMP=$(mktemp -d)
cat > "$TMP/dataset.jsonl" <<'EOF'
{"id":"a","category":"缺关键信息","input":"帮我核对一下对账差异","expect":{"ambiguous":true,"clarifyExpected":true,"intentKeywords":["对账"],"options":[],"referenceQuestion":"哪个月份？"}}
{"id":"b","category":"明确指令","input":"把上月对账差异导出为 Excel","expect":{"ambiguous":false,"clarifyExpected":false,"intentKeywords":["导出","Excel"],"options":[],"referenceQuestion":""}}
{"id":"c","category":"闲聊","input":"你好","expect":{"ambiguous":false,"clarifyExpected":false,"intentKeywords":[],"options":[],"referenceQuestion":""}}
EOF
cat > "$TMP/predictions.jsonl" <<'EOF'
{"id":"a","output":"{\"intent\":\"核对对账差异\",\"confidence\":40,\"ambiguous\":true,\"missing\":[\"对账月份\"],\"clarifyQuestion\":\"哪个月份？\"}","latencyMs":1200}
{"id":"b","output":"{\"intent\":\"导出上月对账差异\",\"confidence\":85,\"ambiguous\":false,\"missing\":[],\"clarifyQuestion\":\"\"}","latencyMs":800}
{"id":"c","output":"不是 JSON","latencyMs":500}
EOF
node scripts/intent-eval/eval.mjs --dataset "$TMP/dataset.jsonl" --predictions "$TMP/predictions.jsonl" --out "$TMP/result.json"
rm -rf "$TMP"
```

预期：`recall = 1.000 (1/1)`、`falseAskRate = 0.000 (0/2)`、关键词命中率 `1.000 (2/2)`、高置信正确 1 条、低置信正确 1 条、解析失败率 `0.333 (1/3)`、平均延迟 `833 ms`。
