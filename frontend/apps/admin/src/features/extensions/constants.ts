export const TRUST_LEVEL_META: Record<string, { label: string; color: string; hint: string }> = {
  builtin: { label: '官方内置', color: 'green', hint: '随平台内置提供，受信任' },
  verified: { label: '已验证', color: 'blue', hint: '只读工具可直接执行，写操作仍需确认' },
  community: { label: '社区', color: 'gold', hint: '所有工具调用前都需要人工确认' },
};
