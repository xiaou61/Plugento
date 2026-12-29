import { useMemo, useState, type ReactNode } from 'react';
import { Button } from 'antd';
import { CheckOutlined, CopyOutlined } from '@ant-design/icons';

/**
 * @plugento/ui 的只读 JSON / 文本查看器：合法 JSON 自动缩进并高亮，非法或普通文本原样展示。
 * 头部显示类型标签与复制按钮；样式集中在 base.css 的 .plugento-json-view-*。
 * 不引入 refractor 语法库（避免进各应用首屏 chunk），JSON 词法用一条正则完成。
 */

// shortcut: 超过 10 万字符只做格式化不做高亮，超大 JSON 高亮变慢时再挪 worker
const HIGHLIGHT_LIMIT = 100_000;

// 依次匹配：键（后面紧跟冒号的字符串）、字符串值、数字、布尔、null、冒号、结构标点
const JSON_TOKEN =
  /("(?:\\.|[^"\\])*")(?=\s*:)|("(?:\\.|[^"\\])*")|(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)|\b(true|false)\b|\b(null)\b|(:)|([{}[\],])/g;

function renderJson(text: string): ReactNode[] {
  const out: ReactNode[] = [];
  let last = 0;
  for (const match of text.matchAll(JSON_TOKEN)) {
    const index = match.index ?? 0;
    if (index > last) out.push(text.slice(last, index));
    const [token, className] = match[1]
      ? [match[1], 'property']
      : match[2]
        ? [match[2], 'string']
        : match[3]
          ? [match[3], 'number']
          : match[4]
            ? [match[4], 'boolean']
            : match[5]
              ? [match[5], 'null keyword']
              : match[6]
                ? [match[6], 'operator']
                : [match[7], 'punctuation'];
    out.push(
      <span key={index} className={`token ${className}`}>
        {token}
      </span>,
    );
    last = index + match[0].length;
  }
  if (last < text.length) out.push(text.slice(last));
  return out;
}

function normalizeJson(value: unknown): { text: string; isJson: boolean } {
  if (value == null) return { text: '', isJson: false };
  if (typeof value === 'string') {
    if (!value.trim()) return { text: '', isJson: false };
    try {
      return { text: JSON.stringify(JSON.parse(value), null, 2), isJson: true };
    } catch {
      return { text: value, isJson: false };
    }
  }
  try {
    const text = JSON.stringify(value, null, 2);
    return text ? { text, isJson: true } : { text: String(value), isJson: false };
  } catch {
    return { text: String(value), isJson: false };
  }
}

export function JsonView({
  value,
  maxHeight = 360,
  className,
}: {
  /** 对象直接序列化；字符串先按 JSON 解析，解析失败按普通文本展示 */
  value: unknown;
  maxHeight?: number | string;
  className?: string;
}) {
  const { text, isJson } = useMemo(() => normalizeJson(value), [value]);
  const content = useMemo(() => (isJson && text.length <= HIGHLIGHT_LIMIT ? renderJson(text) : text), [isJson, text]);
  const [copied, setCopied] = useState(false);

  if (!text) return null;

  async function handleCopy() {
    try {
      await navigator.clipboard.writeText(text);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1600);
    } catch {
      // 剪贴板不可用（非安全上下文等）时不改变按钮状态
    }
  }

  return (
    <div className={`plugento-json-view${className ? ` ${className}` : ''}`}>
      <div className="plugento-json-view-head">
        <span className="plugento-json-view-kind">{isJson ? 'JSON' : '文本'}</span>
        <Button
          size="small"
          type="text"
          className="plugento-json-view-copy"
          aria-label={copied ? '已复制' : isJson ? '复制 JSON' : '复制文本'}
          icon={copied ? <CheckOutlined /> : <CopyOutlined />}
          onClick={() => void handleCopy()}
        >
          {copied ? '已复制' : '复制'}
        </Button>
      </div>
      <pre className="plugento-json-view-body" style={{ maxHeight }}>
        <code>{content}</code>
      </pre>
    </div>
  );
}
