---
layout: home
title: Plugento · 插件化企业 Agent 工作台底座
titleTemplate: false
description: Plugento 是面向传统企业的插件化 Agent 工作台底座：微内核 + 14 个可替换槽位，把 Excel、OA、ERP、IM 等企业已有系统接成插件，让业务人员用一句话完成跨系统任务；所有工具调用经策略判定、人工确认、产物登记与审计。
hero:
  name: Plugento
  text: 插件化企业 Agent 工作台底座
  tagline: 把 Excel、OA、ERP、IM 等企业已有系统接成插件，让业务人员用一句话把活干完；所有工具调用受控、可审计、可追踪。
  actions:
    - theme: brand
      text: 看演示副本
      link: https://xiaou61.github.io/Plugento/demo/
    - theme: alt
      text: 快速开始
      link: '#quick-start'
    - theme: alt
      text: GitHub
      link: https://github.com/xiaou61/Plugento
  image:
    src: /images/14-workbench-home.png
    alt: Plugento 工作台
features:
  - title: 微内核 + 14 个可替换槽位
    details: Harness、模型、工具、上下文、策略、存储、渠道、执行器、身份、扩展来源、遥测、UI 等能力都有契约与默认实现，可按需切换。
  - title: 工具调用统一受控
    details: 所有工具经 ToolGateway：策略判定 → 人工确认 → 执行 → 产物登记 → 事件推送；写操作必须用户确认后才执行。
  - title: 插件化接入
    details: zip 插件安装、版本回滚、启停与卸载；Python / TypeScript / Java 多语言 SDK；独立 MCP 网关统一接入远程 MCP Server。
  - title: 知识库与长期记忆
    details: 多格式解析、混合检索与重排、引用溯源、连接器定时同步、KB 级访问控制，以及工作区与个人长期记忆。
  - title: 多渠道与自动触发
    details: 企业微信 / 钉钉 / 飞书机器人渠道、Webhook 触发器、Cron 定时任务与多 Agent 工作流编排。
  - title: 可审计、可追踪、可运维
    details: 写操作与登录事件写入审计并自动脱敏；运行追踪与审计分离，步骤瀑布与 OTLP 接入，监控大盘实时可见。
---

## 什么是 Plugento

**Plugento 是一个插件化企业 Agent 工作台底座**：企业把已有系统（Excel、ERP、OA、财务、工单、IM 等）接成可插拔扩展，业务人员在同一个工作台里用自然语言完成跨系统任务；IT / 实施人员在管理端安装插件、配置模型与密钥、组合 Agent 与技能，并通过审计与运行追踪掌握 AI 的每一步。

> 面向需要把 Agent 落到真实业务里的团队——而不是再做一个聊天框。

## 界面预览

![Plugento 工作台：按 Agent 分组会话、对话主区与产物区](/images/14-workbench-home.png)

![写操作确认卡：人工同意或拒绝后才执行](/images/16-confirm-card.png)

![管理端 Agent 市场：Agent 卡片、三步向导与 Token 配额配置](/images/12-agents-list.png)

## 一个完整场景：月末供应商对账

1. **管理员准备**：添加业务员 → 配置模型（128K 上下文，经模型路由网关）→ 上传对账插件并加密保存密钥 → 用三步向导创建「月末对账专员」Agent。
2. **业务员一句话干活**：上传两份 Excel → 用自然语言下达对账任务 → 工具调用过程实时可见。
3. **人工确认写操作**：写入差异表与报告前弹出确认卡，同意后才执行；产物在右侧直接下载。

完整 37 页演示副本（逐页截图、旁白与 PDF）：[演示副本](https://xiaou61.github.io/Plugento/demo/)

## 架构速览

```text
工作台 / 管理端（React） ── HttpOnly Cookie ──▶ plugento-web（REST / SSE / 鉴权）
                                                 │
                                      plugento-kernel（微内核）
                                      │ 14 槽位 · ToolGateway · Policy · 确认
                  ┌───────────────────┼───────────────────┬──────────────────┐
           plugento-account   plugento-builtin-*   可选业务模块         可选 Go 服务
         （账号 / 会话 / SSO） （Harness / MCP /  knowledge / workflow  gateway（模型路由）
                              模型 / 本地存储）   eval / channel-im     mcp-gateway（MCP）
                  └───────────────────┴───────────────────┴──────────────────┘
                        MySQL 8（业务）+ 可选 Redis（Trace Streams / 多实例）
```

- 后端 16 个 Maven 模块，前端 React 19 + `@plugento/ui` 组件库，可选 Go 网关（模型路由 / MCP 网关）。
- 详细模块边界、槽位契约与运行时链路见 [系统架构总览](https://xiaou61.github.io/Plugento/docs/architecture/overview)。

## 快速开始 {#quick-start}

前置要求：JDK 25、Maven 3.9+、MySQL 8、Node 20+ / pnpm。

```bash
git clone https://github.com/xiaou61/Plugento.git
cd Plugento
cd backend && mvn -B -DskipTests package && cd ..
cd frontend && pnpm install --frozen-lockfile && pnpm -r build && cd ..
# 按 .env.example 配置数据库与 PLUGENTO_SECRET_KEY 后启动
java -jar backend/plugento-app/target/plugento-app-0.0.1-rc.4.jar --spring.profiles.active=dev
```

- 管理端入口 `/admin/`：配置成员、模型、插件、Agent 与定时任务；业务人员在工作台 `/` 选择 Agent 开新会话。
- 完整步骤（环境变量、Go 网关与外部运行底座）见 [README 快速开始](https://github.com/xiaou61/Plugento#快速开始)。

## 文档入口

| 入口 | 内容 |
| --- | --- |
| [技术架构文档](https://xiaou61.github.io/Plugento/docs/) | 直接渲染 `spec/` 真源：产品、架构、数据模型、API、扩展、运维与 ADR 决策记录 |
| [业务使用手册](https://xiaou61.github.io/Plugento/manual/) | 面向业务人员与管理员：工作台、管理端逐页配置、完整场景与常见问题 |
| [演示副本](https://xiaou61.github.io/Plugento/demo/) | 月末供应商对账 37 页可翻页演示与 PDF |
| [插件开发指南](https://github.com/xiaou61/Plugento/blob/master/docs/plugin-development.md) | 多语言 SDK 与 MCP 工具插件开发 |

## 常见问题

<FaqList />

## 开源与许可

Plugento 以 [MIT License](https://github.com/xiaou61/Plugento/blob/master/LICENSE) 开源：
[GitHub 仓库](https://github.com/xiaou61/Plugento) · [Releases](https://github.com/xiaou61/Plugento/releases) · [Issues](https://github.com/xiaou61/Plugento/issues)
