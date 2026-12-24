import { useState } from 'react';
import { Button, CopyOutlined, CheckOutlined } from '@plugento/ui';
import { registerExtension } from '@plugento/plugin-ui';

function CopyChatAction({ content }: Record<string, unknown>) {
  const [copied, setCopied] = useState(false);
  const text = typeof content === 'string' ? content : '';
  async function handleCopy() {
    try {
      await navigator.clipboard.writeText(text);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1600);
    } catch {
      // 剪贴板不可用时保持原状态
    }
  }
  return (
    <Button
      size="small"
      type="link"
      icon={copied ? <CheckOutlined /> : <CopyOutlined />}
      onClick={() => void handleCopy()}
    >
      {copied ? '已复制' : '复制'}
    </Button>
  );
}

/** 内置功能也走扩展点接口注册（rc.3 前端扩展点 2.0）。 */
registerExtension({
  id: 'builtin.chat-message.copy',
  slot: 'message.action',
  order: 10,
  component: CopyChatAction,
});
