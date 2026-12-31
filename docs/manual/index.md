---
layout: home
hero:
  name: Plugento
  text: 业务使用手册
  tagline: 把企业已有系统接成插件，让业务人员用一句话把活干完。本手册面向业务人员与管理员，按「对话、确认、下载产物」和「配置成员、模型、插件与 Agent」两条主线组织。
  actions:
    - theme: brand
      text: 我是业务人员
      link: /guide/workbench
    - theme: alt
      text: 我是管理员
      link: /guide/getting-started
features:
  - title: 对业务人员
    details: 选一个 Agent，上传文件，用自然语言下达任务；回答支持 Markdown、公式与图表、知识引用，可重新生成并评价；工具执行过程看得见，写操作先确认，结果文件直接下载。rc.3 起可把会话分享给同事按角色协作（Chat mode、站内通知、消息编辑与撤回、免登录只读分享链接），并支持交互式 HTML 产物。
  - title: 对管理员
    details: 管理成员与企业接入、模型、插件与运行隔离、Agent 与技能、Agent 多窗口 Token 配额与单用户提额、槽位策略、知识库与长期记忆，并通过运行记录、反馈统计、用量与操作日志掌握全貌。rc.3 新增系统设置（渐进披露、代码执行开关）、知识库查询改写/重排、文档源同步与召回评测、MCP 网关 OpenAPI 源、通用 ACL 与跨工作区协作。rc.4 新增意图与澄清（澄清问题卡片、企业微信编号问答，由管理员开启）、多 Agent 工作流编排与条件分支（智能体 → 工作流编排）、提示词模板库、会话分支协作与所有者转移、知识库 v2（证据判断/多跳检索、企业连接器、访问令牌与 MCP 端点）、钉钉/飞书渠道、组织治理与 SCIM、Agent 评测中心、监控大盘、OpenSandbox 可选沙箱后端、动效头像与主题定制。rc.5 新增工作流 2.0（画布编排、并行子步骤、子流程、超时重试、版本与运行回放）、开放平台（OAuth2 应用、应用级 API Key、网页嵌入）、群聊与推送、权限治理、知识库 Wiki 与 PostgreSQL 16 方言。0.0.2-rc.1 新增运行异常巡检、安全护栏与 DLP、成本与配额治理、性能与 SLO 面板、评测中心 2.0、Agent 版本化与发布门禁、后台任务中心、容量与背压，以及响应缓存与只读工具并行等执行链路加速。
  - title: 一个完整例子
    details: 从管理员搭好「月末对账专员」，到业务员上传两份表格、两次确认、下载差异表与报告，全程走一遍。
  - title: 关键原则
    details: 密钥只写不回显，敏感字段自动脱敏，所有写操作入审计；模型看不到未授权的插件工具。
---

## 从哪里开始

| 我是谁 | 我通常要做什么 | 入口 |
| --- | --- | --- |
| 业务人员（MEMBER） | 选 Agent 开新会话、上传附件、对话、确认写操作、下载产物，分享会话与同事协作 | [工作台使用指南](/guide/workbench) / [团队协作会话](/guide/team-collaboration) |
| 管理员（ADMIN） | 配成员、模型、插件、Agent、槽位与定时任务，管理系统设置，查看运行与审计 | [开始使用](/guide/getting-started) / [访问控制与跨工作区协作](/guide/admin/access-control) |
| 治理与运维 | 看性能与 SLO、成本和预算、安全护栏、后台任务与容量背压 | [性能与 SLO 面板](/guide/admin/performance) / [成本与配额治理](/guide/admin/cost) / [安全护栏与 DLP](/guide/admin/guardrails) / [后台任务中心](/guide/admin/job-center) / [工作区容量与背压](/guide/admin/capacity) |
| 首次落地实施 | 照着完整业务场景把系统流程走通一遍 | [场景示例：月末供应商对账](/guide/scenario-reconciliation) |
| 插件开发者 / 运维 | 开发插件、部署与环境变量、架构与接口契约 | [技术架构文档](https://xiaou61.github.io/Plugento/docs/) |

> 手册中的界面截图来自真实环境演示，账号、地址等敏感信息均已打码。
