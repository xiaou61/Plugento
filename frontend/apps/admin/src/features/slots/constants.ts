export const SLOT_GROUPS: { title: string; hint: string; slots: string[] }[] = [
  {
    title: 'Agent 运行能力',
    hint: '作用于自建（NATIVE）Agent 的运行链路',
    slots: ['HARNESS', 'CONTEXT', 'POLICY', 'TRIGGER'],
  },
  {
    title: '平台基础设施',
    hint: '全平台共用一份实现，与具体 Agent 无关',
    slots: [
      'MODEL_PROVIDER',
      'TOOL_PROVIDER',
      'MCP_HOST',
      'CHANNEL',
      'EXECUTOR',
      'FILE_STORAGE',
      'IDENTITY',
      'EXTENSION_SOURCE',
      'UI',
      'TELEMETRY',
    ],
  },
];
