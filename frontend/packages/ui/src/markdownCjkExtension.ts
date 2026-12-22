import markedCjkFriendly from 'marked-cjk-friendly';
import type { XMarkdownProps } from '@ant-design/x-markdown';

/**
 * CJK 友好的强调规则（移植自 ant-design/x#2102，等 XMarkdown 发版后可改为内置 cjkFriendly）。
 * CommonMark 的定界符规则让 `**中文（括注）。**后文` 这类中文标点旁加粗不生效，流式输出还会「先粗后不粗」闪烁。
 * marked-cjk-friendly 把 CJK 字符当作标点参与判断；这里只在「内建 tokenizer 与扩展结果不同 且 定界符紧邻 CJK」时
 * 采用扩展结果，纯英文与不涉及 CJK 的内容保持 marked 原始行为，扩展出错时回退内建实现。
 */

type MarkdownConfig = NonNullable<XMarkdownProps['config']>;
type Tokenize = (this: { lexer: object }, src: string, maskedSrc: string, prevChar?: string) => unknown;

// marked-cjk-friendly 的 CJK 字符集（包本身未导出；含组合用变音符区间）
const CJK =
  // eslint-disable-next-line no-misleading-character-class
  /[\u1100-\u11ff\u20a9\u2329-\u232a\u2630-\u2637\u268a-\u268f\u2e80-\u2e99\u2e9b-\u2ef3\u2f00-\u2fd5\u2ff0-\u303e\u3041-\u3096\u3099-\u30ff\u3105-\u312f\u3131-\u318e\u3190-\u31e5\u31ef-\u321e\u3220-\u3247\u3250-\ua48c\ua490-\ua4c6\ua960-\ua97c\uac00-\ud7a3\ud7b0-\ud7c6\ud7cb-\ud7fb\uf900-\ufaff\ufe10-\ufe19\ufe30-\ufe52\ufe54-\ufe66\ufe68-\ufe6b\uff01-\uffbe\uffc2-\uffc7\uffca-\uffcf\uffd2-\uffd7\uffda-\uffdc\uffe0-\uffe6\uffe8-\uffee\u{16fe0}-\u{16fe4}\u{16ff0}-\u{16ff6}\u{17000}-\u{18cda}\u{18cff}-\u{18d20}\u{18d80}-\u{18df2}\u{18e00}-\u{19191}\u{191a0}-\u{191d2}\u{1aff0}-\u{1aff3}\u{1aff5}-\u{1affb}\u{1affd}-\u{1affe}\u{1b000}-\u{1b128}\u{1b132}\u{1b150}-\u{1b152}\u{1b155}\u{1b164}-\u{1b168}\u{1b170}-\u{1b2fb}\u{1d300}-\u{1d356}\u{1d360}-\u{1d376}\u{1f1ae}\u{1f200}-\u{1f202}\u{1f210}-\u{1f219}\u{1f21b}-\u{1f22e}\u{1f230}-\u{1f231}\u{1f237}\u{1f23b}\u{1f240}-\u{1f248}\u{1f260}-\u{1f265}\u{1f7da}\u{20000}-\u{3fffd}]/u;

const isVariationSelector = (text: string, i: number) => {
  const code = text.charCodeAt(i);
  return code >= 0xfe00 && code <= 0xfe0f;
};
const isHigh = (code: number) => code >= 0xd800 && code <= 0xdbff;
const isLow = (code: number) => code >= 0xdc00 && code <= 0xdfff;

/** 结束于 `end` 的码点，跳过 variation selector。 */
const codePointBefore = (text: string, end: number) => {
  let i = end - 1;
  if (isVariationSelector(text, i)) i -= 1;
  else if (text.charCodeAt(i - 1) === 0xdb40 && text.charCodeAt(i) >= 0xdd00 && text.charCodeAt(i) <= 0xddef) i -= 2;
  if (i < 0) return undefined;
  if (isLow(text.charCodeAt(i)) && isHigh(text.charCodeAt(i - 1))) return text.codePointAt(i - 1);
  return text.charCodeAt(i);
};

const isCjk = (codePoint?: number) => codePoint !== undefined && CJK.test(String.fromCodePoint(codePoint));

/** 定界符串是否紧邻 CJK 字符。 */
const touchesCjk = (raw: string, src: string, maskedSrc: string, prevChar: string) => {
  const open = /^[*_~]+/.exec(raw)?.[0].length ?? 0;
  const close = /[*_~]+$/.exec(raw)?.[0].length ?? 0;
  // marked 传入的 prevChar 只有一个 UTF-16 单元；从 maskedSrc 恢复完整码点
  const start = maskedSrc.length - src.length;
  return [
    start > 0 ? codePointBefore(maskedSrc, start) : prevChar.codePointAt(0),
    raw.codePointAt(open),
    codePointBefore(raw, raw.length - close),
    src.codePointAt(raw.length),
  ].some(isCjk);
};

function buildCjkExtension(): MarkdownConfig {
  let tokenizer: Record<string, Tokenize> | undefined;
  try {
    tokenizer = markedCjkFriendly().tokenizer as Record<string, Tokenize> | undefined;
  } catch {
    return {};
  }
  if (!tokenizer) return {};
  const safeTokenizer: Record<string, Tokenize> = {};
  for (const name of Object.keys(tokenizer)) {
    const tokenize = tokenizer[name];
    safeTokenizer[name] = function (this: { lexer: object }, src: string, maskedSrc: string, prevChar = '') {
      try {
        const builtin = (Object.getPrototypeOf(this) as Record<string, Tokenize | undefined>)[name];
        const lexer = this.lexer;
        let mine: { type?: unknown; raw?: unknown } | undefined;
        let base: { type?: unknown; raw?: unknown } | undefined;
        // 子解析打桩，只比较定界符判定
        this.lexer = Object.create(lexer, { inlineTokens: { value: () => [] } });
        try {
          mine = tokenize.call(this, src, maskedSrc, prevChar) as typeof mine;
          base = builtin?.call(this, src, maskedSrc, prevChar) as typeof base;
        } finally {
          this.lexer = lexer;
        }
        if (!mine || typeof mine.raw !== 'string') return false;
        if (base && base.type === mine.type && base.raw === mine.raw) return false;
        if (!touchesCjk(mine.raw, src, maskedSrc, prevChar)) return false;
        return tokenize.call(this, src, maskedSrc, prevChar);
      } catch {
        return false;
      }
    };
  }
  return { tokenizer: safeTokenizer } as unknown as MarkdownConfig;
}

export const CJK_EXTENSION: MarkdownConfig = buildCjkExtension();
