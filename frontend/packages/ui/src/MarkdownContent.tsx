import { createContext, memo, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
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
import { CJK_EXTENSION } from './markdownCjkExtension';
import { CITATION_EXTENSION } from './markdownCitationExtension';

/**
 * @plugento/ui 的 Agent 输出 Markdown 渲染：基于 @ant-design/x-markdown，
 * 统一流式容错、代码高亮/复制、公式与 Mermaid 懒加载、表格横滚、链接与外链图片的安全默认值。
 */

type MarkdownConfig = NonNullable<XMarkdownProps['config']>;

// 流式期按标题分段（只重解析尾段）；半截强调/行内码/链接文字先按已写完显示，避免露出原始标记；
// 新文本淡入 + 尾部光标，prefers-reduced-motion 下由 base.css 关闭动画。
const STREAMING: StreamingOption = {
  hasNextChunk: true,
  incremental: true,
  incompleteMarkdown: 'complete',
  enableAnimation: true,
  animationConfig: { fadeDuration: 160, easing: 'ease-out' },
  tail: true,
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

function BlockCode({ code, languageToken, streaming }: { code: string; languageToken: string; streaming: boolean }) {
  const language = PRISM_LANGUAGE[languageToken.toLowerCase()];
  const tokens = language && code && code.length <= CODE_HIGHLIGHT_LIMIT ? highlightTokens(code, language) : undefined;
  const isMermaid = languageToken.toLowerCase() === 'mermaid';
  const [diagram, setDiagram] = useState<{ code: string; svg?: string; failed?: boolean }>();
  const preRef = useRef<HTMLPreElement | null>(null);
  const pinnedRef = useRef(true);

  // Mermaid 只在围栏闭合（streamStatus=done）后懒加载渲染器并出图；失败回退源码
  useEffect(() => {
    if (!isMermaid || streaming || !code) return;
    let alive = true;
    void import('./renderMermaid')
      .then(({ renderMermaid }) => renderMermaid(code))
      .then(
        (svg) => {
          if (alive) setDiagram({ code, svg });
        },
        () => {
          if (alive) setDiagram({ code, failed: true });
        },
      );
    return () => {
      alive = false;
    };
  }, [isMermaid, streaming, code]);

  // 流式期代码块贴底跟随；用户上滚后停止跟随，回到底部后恢复
  useEffect(() => {
    const el = preRef.current;
    if (!el || !streaming || !pinnedRef.current) return;
    el.scrollTop = el.scrollHeight;
  }, [code, streaming]);

  function handlePreScroll() {
    const el = preRef.current;
    if (!el) return;
    pinnedRef.current = el.scrollHeight - el.scrollTop - el.clientHeight <= 24;
  }

  const rendered = !streaming && diagram?.code === code;
  const showDiagram = isMermaid && rendered && Boolean(diagram?.svg);
  const mermaidFailed = isMermaid && rendered && Boolean(diagram?.failed);

  return (
    <div className="plugento-code-block">
      <div className="plugento-code-head">
        <div className="plugento-code-left">
          <span className="plugento-code-lang">{languageToken || 'text'}</span>
          {mermaidFailed && <span className="plugento-code-note">图表渲染失败，显示源码</span>}
        </div>
        <CopyButton text={code} disabled={streaming || !code} />
      </div>
      {showDiagram ? (
        <div className="plugento-mermaid" dangerouslySetInnerHTML={{ __html: diagram?.svg as string }} />
      ) : (
        <pre ref={preRef} onScroll={handlePreScroll} className="plugento-code-plain">
          <code>{tokens ? renderTokens(tokens) : code}</code>
        </pre>
      )}
    </div>
  );
}

const CodeBlock = memo(function CodeBlock(props: ComponentProps) {
  const code = textOf(props.children).replace(/\n$/, '');
  if (!props.block) {
    return <code className="plugento-md-inline-code">{code}</code>;
  }
  // 围栏已闭合 = done；未闭合的流式代码块禁用复制并保持代码视图
  return <BlockCode code={code} languageToken={firstWord(props.lang)} streaming={props.streamStatus === 'loading'} />;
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
      <span className="plugento-md-image-blocked" title={src ? `已隐藏外链图片：${src}` : ''}>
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
  'cite-ref': CiteRef,
};

type CitationContextValue = {
  ranks: ReadonlySet<number>;
  onCitationClick?: (rank: number) => void;
};

const CitationContext = createContext<CitationContextValue | null>(null);

// 行内引用 [n]：只有传入 citationRanks 且命中、并提供了 onCitationClick 时才渲染为可点击按钮
function CiteRef(props: ComponentProps) {
  const ctx = useContext(CitationContext);
  const rawRank = props['data-rank'];
  const rank = Number(rawRank);
  if (!ctx?.onCitationClick || !Number.isInteger(rank) || !ctx.ranks.has(rank)) {
    return <>{typeof rawRank === 'string' || typeof rawRank === 'number' ? `[${rawRank}]` : null}</>;
  }
  return (
    <button
      type="button"
      className="plugento-md-cite"
      aria-label={`查看引用 [${rank}]`}
      title={`查看引用 [${rank}]`}
      onClick={() => ctx.onCitationClick?.(rank)}
    >
      [{rank}]
    </button>
  );
}

function mayHaveMath(text: string): boolean {
  return text.includes('$') || text.includes('\\(') || text.includes('\\[');
}

const BASE_CONFIG: MarkdownConfig = {
  ...CJK_EXTENSION,
  extensions: [...(CJK_EXTENSION.extensions ?? []), ...(CITATION_EXTENSION.extensions ?? [])],
};

export type MarkdownContentProps = {
  content: string;
  /** 流式进行中：增量解析并按已写完显示半截语法；结束后按最终原文渲染。 */
  streaming?: boolean;
  className?: string;
  /** 可点击的行内引用序号（如知识引用 rankNo）；未命中或未传时 `[n]` 保持原文显示。 */
  citationRanks?: readonly number[];
  onCitationClick?: (rank: number) => void;
};

export function MarkdownContent({
  content,
  streaming = false,
  className,
  citationRanks,
  onCitationClick,
}: MarkdownContentProps) {
  const [mathExtensions, setMathExtensions] = useState<MarkdownConfig['extensions']>();
  const wantsMath = mayHaveMath(content);

  // 公式（KaTeX）按需懒加载，未出现数学语法不加载插件与样式
  useEffect(() => {
    if (!wantsMath || mathExtensions) return;
    let alive = true;
    import('@ant-design/x-markdown/plugins/Latex')
      .then(({ default: Latex }) => {
        if (alive) setMathExtensions(Latex());
      })
      .catch(() => {});
    return () => {
      alive = false;
    };
  }, [wantsMath, mathExtensions]);

  const config = useMemo<MarkdownConfig>(() => {
    if (!mathExtensions || mathExtensions.length === 0) return BASE_CONFIG;
    return { ...BASE_CONFIG, extensions: [...(BASE_CONFIG.extensions ?? []), ...mathExtensions] };
  }, [mathExtensions]);

  const citationValue = useMemo<CitationContextValue>(
    () => ({ ranks: new Set(citationRanks ?? []), onCitationClick }),
    [citationRanks, onCitationClick],
  );

  return (
    <CitationContext.Provider value={citationValue}>
      <XMarkdown
        className={className ? `plugento-md ${className}` : 'plugento-md'}
        content={content}
        components={MARKDOWN_COMPONENTS}
        config={config}
        streaming={streaming ? STREAMING : false}
        escapeRawHtml
        disableDefaultStyles
      />
    </CitationContext.Provider>
  );
}
