// 官网 FAQ：页面渲染（FaqList.vue）与 FAQPage JSON-LD（config.mts）共用同一份数据
export interface Faq {
  q: string
  a: string
}

export const faqs: Faq[] = [
  {
    q: 'Plugento 是什么？',
    a: 'Plugento 是一个插件化企业 Agent 工作台底座：微内核 + 14 个可替换槽位，把企业已有系统（Excel、OA、ERP、财务、IM 等）接成插件，业务人员用自然语言完成跨系统任务，IT 管理员在管理端配置模型、插件、Agent 与治理规则。',
  },
  {
    q: 'Plugento 和通用对话机器人 / Agent 平台有什么区别？',
    a: 'Plugento 面向把 Agent 落到真实业务里的团队：所有工具调用统一经 ToolGateway（策略判定 → 人工确认 → 执行 → 产物登记 → 事件推送），写操作必须用户确认后才执行；插件可安装、升级、回滚与卸载；能力沉淀为 14 个可替换槽位，模型、工具协议、渠道与执行底座都能按需替换，不被单一厂商锁定。',
  },
  {
    q: '支持哪些模型？可以私有化部署吗？',
    a: '支持任意 OpenAI 兼容模型接口，并可选独立模型路由网关（多 Provider、多 Key 池、模型别名与回退）。Plugento 可以完全私有化部署：后端 Java 25 + MySQL 8（Redis 可选），前端为静态资源，不依赖外部云服务。',
  },
  {
    q: '工具调用安全吗？会不会未经确认就改数据？',
    a: '不会。所有工具调用先经策略判定，写操作以及 community 信任等级插件的工具必须经过用户确认后才执行；配置密钥使用 AES-256-GCM 加密保存、接口只回显是否已配置；所有写操作与登录事件写入审计日志并自动脱敏，运行追踪可独立采样与保留。',
  },
  {
    q: '能接入企业现有系统和渠道吗？',
    a: '可以。通过 MCP 网关统一接入远程或网关托管的 MCP Server（含 OpenAPI 源与 OAuth / OBO 令牌换取），通过 zip 插件与 Python / TypeScript / Java 多语言 SDK 扩展工具；支持通用 OIDC 与企业微信单点登录，企业微信、钉钉、飞书机器人渠道，以及 Webhook 触发器与 Cron 定时任务。',
  },
  {
    q: '开源协议是什么？',
    a: 'Plugento 以 MIT License 开源，源码托管在 GitHub：https://github.com/xiaou61/Plugento 。当前版本 0.0.1-rc.4。',
  },
]
