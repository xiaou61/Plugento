import { memo, useState, type ReactNode } from 'react';
import { Button } from 'antd';
import { CheckOutlined, CopyOutlined } from '@ant-design/icons';
import { refractor } from 'refractor/core';
import bash from 'refractor/bash';
import c from 'refractor/c';
import cpp from 'refractor/cpp';
import csharp from 'refractor/csharp';
import css from 'refractor/css';
import diff from 'refractor/diff';
import docker from 'refractor/docker';
import go from 'refractor/go';
import java from 'refractor/java';
import javascript from 'refractor/javascript';
import jsx from 'refractor/jsx';
import json from 'refractor/json';
import kotlin from 'refractor/kotlin';
import markdown from 'refractor/markdown';
import markup from 'refractor/markup';
import php from 'refractor/php';
import powershell from 'refractor/powershell';
import python from 'refractor/python';
import ruby from 'refractor/ruby';
import rust from 'refractor/rust';
import sql from 'refractor/sql';
import swift from 'refractor/swift';
import tsx from 'refractor/tsx';
import typescript from 'refractor/typescript';
import yaml from 'refractor/yaml';
import XMarkdown, {
  arePropsEqualIgnoringDomNode,
  type ComponentProps,
  type StreamingOption,
  type XMarkdownProps,
} from '@ant-design/x-markdown';

/**
 * @plugento/ui 的 Agent 输出 Markdown 渲染：基于 @ant-design/x-markdown，
 * 统一流式容错、代码高亮/复制、表格横滚、链接与外链图片的安全默认值。
 */

// 流式期按标题分段（只重解析尾段）；半截强调/行内码/链接文字先按已写完显示，避免露出原始标记。
const STREAMING: StreamingOption = {
  hasNextChunk: true,
  incremental: true,
  incompleteMarkdown: 'complete',
};

// 只注册常用语言（按需引入 refractor 语言包，避免把全部 Prism 语言打进产物）。
for (const syntax of [
  bash,
  c,
  cpp,
  csharp,
  css,
  diff,
  docker,
  go,
  java,
  javascript,
  jsx,
  json,
  kotlin,
  markdown,
  markup,
  php,
  powershell,
  python,
  ruby,
  rust,
  sql,
  swift,
  tsx,
  typescript,
  yaml,
]) {
  refractor.register(syntax);
}

// 常见别名 → refractor 已注册语言名
const PRISM_LANGUAGE: Record<string, string> = {
  bash: 'bash',
  sh: 'bash',
  shell: 'bash',
  zsh: 'bash',
  c: 'c',
  cpp: 'cpp',
  'c++': 'cpp',
  csharp: 'csharp',
  cs: 'csharp',
  css: 'css',
  diff: 'diff',
  patch: 'diff',
  docker: 'docker',
  dockerfile: 'docker',
  go: 'go',
  golang: 'go',
  java: 'java',
  javascript: 'javascript',
  js: 'javascript',
  jsx: 'jsx',
  json: 'json',
  kotlin: 'kotlin',
  kt: 'kotlin',
  markdown: 'markdown',
  md: 'markdown',
  php: 'php',
  powershell: 'powershell',
  ps1: 'powershell',
  python: 'python',
  py: 'python',
  ruby: 'ruby',
  rb: 'ruby',
  rust: 'rust',
  rs: 'rust',
  sql: 'sql',
  swift: 'swift',
  typescript: 'typescript',
  ts: 'typescript',
  tsx: 'tsx',
  yaml: 'yaml',
  yml: 'yaml',
  html: 'markup',
  xml: 'markup',
  svg: 'markup',
};

// shortcut: 超过 5 万字符的代码块跳过高亮直接显示纯文本，单块高亮变慢时再挪 worker
const CODE_HIGHLIGHT_LIMIT = 50_000;

type TokenNode = {
  type: string;
  value?: string;
  properties?: { className?: unknown };
  children?: TokenNode[];
};

function highlightTokens(code: string, language: string): TokenNode[] | undefined {
  try {
    if (!refractor.registered(language)) return undefined;
    const tree = refractor.highlight(code, language) as unknown as TokenNode;
    return tree.children;
  } catch {
    return undefined;
  }
}

function renderTokens(nodes: TokenNode[] | undefined): ReactNode {
  if (!nodes) return null;
  return nodes.map((node, index) => {
    if (node.type === 'text') return node.value ?? '';
    if (node.type === 'element') {
      const rawClass = node.properties?.className;
      const className = Array.isArray(rawClass)
        ? rawClass.join(' ')
        : typeof rawClass === 'string'
          ? rawClass
          : undefined;
      return (
        <span key={index} className={className}>
          {renderTokens(node.children)}
        </span>
      );
    }
    return null;
  });
}

function textOf(children: unknown): string {
  if (Array.isArray(children)) return children.map((child) => textOf(child)).join('');
  return children == null ? '' : String(children);
}

function firstWord(value: unknown): string {
  return typeof value === 'string' ? (value.trim().split(/\s+/)[0] ?? '') : '';
}

function CopyButton({ text, disabled }: { text: string; disabled: boolean }) {
  const [copied, setCopied] = useState(false);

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
    <Button
      size="small"
      type="text"
      className="plugento-code-copy"
      disabled={disabled}
      aria-label={disabled ? '代码生成中，暂不能复制' : copied ? '已复制' : '复制代码'}
      icon={copied ? <CheckOutlined /> : <CopyOutlined />}
      onClick={() => void handleCopy()}
    >
      {disabled ? '生成中' : copied ? '已复制' : '复制'}
    </Button>
  );
}

// XMarkdown 给代码块的 DOM 是 <pre><code data-block>；去掉外层 pre，由 CodeBlock 自己组织容器。
function MarkdownPre({ children }: ComponentProps) {
  return <>{children}</>;
}

const CodeBlock = memo(function CodeBlock(props: ComponentProps) {
  const { block } = props;
  const code = textOf(props.children).replace(/\n$/, '');
  if (!block) {
    return <code className="plugento-md-inline-code">{code}</code>;
  }
  const languageToken = firstWord(props.lang);
  const language = PRISM_LANGUAGE[languageToken.toLowerCase()];
  // 围栏已闭合 = done；未闭合的流式代码块禁用复制
  const streaming = props.streamStatus === 'loading';
  const tokens = language && code && code.length <= CODE_HIGHLIGHT_LIMIT ? highlightTokens(code, language) : undefined;
  return (
    <div className="plugento-code-block">
      <div className="plugento-code-head">
        <span className="plugento-code-lang">{languageToken || 'text'}</span>
        <CopyButton text={code} disabled={streaming || !code} />
      </div>
      <pre className="plugento-code-plain">
        <code>{tokens ? renderTokens(tokens) : code}</code>
      </pre>
    </div>
  );
}, arePropsEqualIgnoringDomNode);

function isSafeHref(href: string): boolean {
  let probe = '';
  for (const ch of href) {
    if (ch.charCodeAt(0) > 0x20) probe += ch;
  }
  if (/^(https?:|mailto:)/i.test(probe)) return true;
  return !/^[a-z][a-z0-9+.-]*:/i.test(probe);
}

function MarkdownLink(props: ComponentProps) {
  const href = typeof props.href === 'string' ? props.href.trim() : '';
  if (!href || !isSafeHref(href)) {
    return <span className="plugento-md-link-blocked">{props.children}</span>;
  }
  const external = /^https?:/i.test(href) || href.startsWith('//');
  const title = typeof props.title === 'string' ? props.title : undefined;
  return (
    <a href={href} title={title} {...(external ? { target: '_blank', rel: 'noopener noreferrer' } : {})}>
      {props.children}
    </a>
  );
}

function isAllowedImageSrc(src: string): boolean {
  if (src.startsWith('blob:')) return true;
  if (/^https?:/i.test(src) || src.startsWith('//')) {
    try {
      return new URL(src, window.location.href).origin === window.location.origin;
    } catch {
      return false;
    }
  }
  // 其它协议（data:、javascript: 等）与任意外链图片一律不自动加载
  return !/^[a-z][a-z0-9+.-]*:/i.test(src);
}

function MarkdownImage(props: ComponentProps) {
  const src = typeof props.src === 'string' ? props.src.trim() : '';
  const alt = typeof props.alt === 'string' ? props.alt : '';
  if (!src || !isAllowedImageSrc(src)) {
    return (
      <span className="plugento-md-image-blocked" title={src ? `已隐藏外链图片：${src}` : undefined}>
        [图片已隐藏{alt ? `：${alt}` : ''}]
      </span>
    );
  }
  return <img src={src} alt={alt} loading="lazy" referrerPolicy="no-referrer" />;
}

function MarkdownTable(props: ComponentProps) {
  return (
    <div className="plugento-md-table-wrap">
      <table>{props.children}</table>
    </div>
  );
}

const MARKDOWN_COMPONENTS: XMarkdownProps['components'] = {
  pre: MarkdownPre,
  code: CodeBlock,
  a: MarkdownLink,
  img: MarkdownImage,
  table: MarkdownTable,
};

export type MarkdownContentProps = {
  content: string;
  /** 流式进行中：增量解析并按已写完显示半截语法；结束后按最终原文渲染。 */
  streaming?: boolean;
  className?: string;
};

export function MarkdownContent({ content, streaming = false, className }: MarkdownContentProps) {
  return (
    <XMarkdown
      className={className ? `plugento-md ${className}` : 'plugento-md'}
      content={content}
      components={MARKDOWN_COMPONENTS}
      streaming={streaming ? STREAMING : false}
      escapeRawHtml
      disableDefaultStyles
    />
  );
}
