# 性能与 SLO 面板

「运行治理 → 性能与 SLO 面板」按时间窗口统计 Run、模型与 Agent 的延迟、首 Token 时间（TTFT）、缓存命中与耗时分解，并按 SLO 阈值给出判定。页面仅在部署开启运行监控与可观测能力（`observability`）时显示。

## 页面内容

- **窗口与刷新**：可选最近 15 分钟 / 1 小时 / 6 小时 / 24 小时；支持手动刷新，页面可见时每 5 秒自动轮询。
- **汇总卡（5 张）**：
  - Run 样本数与成功率 / 失败率；
  - Run 耗时 P50 / P95 / P99；
  - TTFT P95 / P50；
  - 单次 Prompt / Cached / Completion 平均 Token 与前缀缓存命中率；
  - LLM 调用与工具调用的耗时分解。
- **SLO 判定**：4 项阈值分别检查 Run 端到端 P95、Run 失败率、TTFT P95、最差模型 P95；超阈值项以红色标签标出。阈值由部署配置 `plugento.observability.slo.*`（环境变量 `PLUGENTO_SLO_*`）设置，运维可通过 `scripts/loadtest/check-slo.mjs` 读取压测结果作为发版门禁。
- **按模型表**：请求数、P50 / P95 / P99、平均 TTFT、Prompt / Cached 均值与缓存命中率（`cacheHitRatePercent`）。
- **按 Agent 表**：Run 数、成功率、P50 / P95 / P99、平均 TTFT、Prompt / Cached 均值。
- **用量统计**：用量明细新增 TTFT (ms) 列，可按单次调用查看首 Token 延迟。

## 指标口径

- 样本取自指定窗口内的 Run 与用量记录，单次统计最多采样 2000 条；数据来自持久化记录，服务重启不清零。
- TTFT 从模型请求发起到收到第一个内容 chunk 计算，流式与非流式调用都计入；失败调用单独体现在失败率中。
- 缓存命中率来自模型返回的缓存 Token（Prompt Caching），与网关响应缓存、知识检索缓存是不同层面的缓存，互不影响。
- 只读工具并行的执行加速会体现在 Run 耗时与 LLM / 工具耗时分解中，不影响正确性与确认策略，详见 [模型路由网关](/guide/admin/model-gateway) 与 [知识库](/guide/admin/knowledge)。
