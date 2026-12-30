// 14 个可替换槽位（与 spec/extensions/extensions-and-slots.md 口径一致），供槽位浏览器与 3D 场景的悬停提示共用
export interface SlotInfo {
  zh: string
  desc: string
  defaultImpl: string
  alt: string[]
}

export const SLOTS: Record<string, SlotInfo> = {
  HARNESS: {
    zh: '执行引擎',
    desc: '决定 Agent 怎么跑：内置引擎负责工具循环、上下文预算与事件流；也可以切到外部底座，让 Claude Code、Codex、Pi 在沙箱里执行。',
    defaultImpl: 'NATIVE 内置 Harness 引擎',
    alt: ['外部 Claude Code', 'Codex', 'Pi（ACP + Docker）'],
  },
  MODEL_PROVIDER: {
    zh: '模型接入',
    desc: '接任意 OpenAI 兼容接口；需要多模型池、别名路由与失败回退时，可交给独立的模型路由网关。',
    defaultImpl: 'OpenAI 兼容模型',
    alt: ['模型路由网关', '多 Provider / Key 池', '自定义实现'],
  },
  TOOL_PROVIDER: {
    zh: '工具提供',
    desc: '内置工具、zip 插件工具与 MCP 工具统一进入 ToolGateway，模型只看得到被授权的工具。',
    defaultImpl: '内置工具 + 插件 + MCP',
    alt: ['Java 扩展 SDK', '插件市场（规划中）'],
  },
  MCP_HOST: {
    zh: 'MCP 宿主',
    desc: '连接 stdio 与 Streamable HTTP / SSE 的 MCP Server；多实例治理、凭据与限流可交给独立的 MCP 网关。',
    defaultImpl: '内置 MCP Host',
    alt: ['MCP 网关', 'OpenAPI 源', 'OAuth / OBO 令牌换取'],
  },
  CONTEXT: {
    zh: '上下文',
    desc: '统一按模型窗口裁剪历史，并按预算注入知识库与长期记忆，长会话与多轮工具调用不撑爆上下文。',
    defaultImpl: '统一上下文预算',
    alt: ['渐进披露（工具 / 文档按需展开）', '会话压缩与分叉'],
  },
  CHANNEL: {
    zh: '渠道',
    desc: '工作台 Web 为主入口；也可以在聊天窗口里直接使唤同一个 Agent。',
    defaultImpl: 'Web 工作台',
    alt: ['企业微信', '钉钉', '飞书（可选模块）'],
  },
  TRIGGER: {
    zh: '触发',
    desc: '除了人说话，还能被事件唤起：定时任务、Webhook、工作流，或来自 IM 的消息。',
    defaultImpl: 'Webhook / Cron 定时任务',
    alt: ['工作流编排', 'IM 消息触发'],
  },
  EXECUTOR: {
    zh: '执行器',
    desc: 'Run 与工具调用在哪里执行。默认使用平台线程池，也可以换成独立或隔离的执行器。',
    defaultImpl: '平台线程池',
    alt: ['独立线程池', '自定义 Executor'],
  },
  POLICY: {
    zh: '策略',
    desc: '每个工具调用先过策略：放行、拒绝，还是转人工确认。community 插件连只读工具也要确认。',
    defaultImpl: '严格确认策略',
    alt: ['自定义 PolicyProvider', '组织级策略模板'],
  },
  IDENTITY: {
    zh: '身份',
    desc: '谁来用、是什么角色：本地账号与会话 Cookie，或接入企业已有身份体系。',
    defaultImpl: '本地账号 + 服务端会话',
    alt: ['通用 OIDC', '企业微信网页授权', 'SCIM 入站同步'],
  },
  FILE_STORAGE: {
    zh: '文件存储',
    desc: '上传附件与运行产物的存取方式。默认本地存储，可替换为对象存储或自研实现。',
    defaultImpl: '本地存储',
    alt: ['自定义存储实现'],
  },
  EXTENSION_SOURCE: {
    zh: '扩展来源',
    desc: '插件从哪来：zip 安装带版本归档与回滚，也能从 MCP 网关一键生成接入包。',
    defaultImpl: 'zip 插件安装 / 版本归档',
    alt: ['MCP 网关接入包', '插件草稿生成'],
  },
  TELEMETRY: {
    zh: '遥测',
    desc: '运行追踪与审计分离：错误与摘要永远保留，其余可采样；支持 OTLP，也能换成外部可观测后端。',
    defaultImpl: '运行追踪（Trace）+ OTLP',
    alt: ['监控大盘', '外部 OTLP 后端'],
  },
  UI: {
    zh: '界面',
    desc: '工作台与管理端；插件可以通过受控的界面扩展点，把按钮和面板加进工作台。',
    defaultImpl: '工作台 + 管理端',
    alt: ['插件 UI 扩展点', '@plugento/plugin-ui'],
  },
}
