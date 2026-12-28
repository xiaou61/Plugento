import mermaid from 'mermaid';

/** Mermaid 渲染器独立模块：由 MarkdownContent 动态 import，未出现 Mermaid 图表时不加载。 */

let seq = 0;
let initialized = false;

function ensureInitialized() {
  if (initialized) return;
  initialized = true;
  mermaid.initialize({
    startOnLoad: false,
    securityLevel: 'strict',
    suppressErrorRendering: true,
    theme: 'base',
    fontFamily: "'Inter', 'PingFang SC', 'Microsoft YaHei', 'Segoe UI', system-ui, sans-serif",
    // Mermaid 需要具体色值做派生（调色/描边），不能用 CSS 变量，保留与 --pl-* 同值的字面量
    themeVariables: {
      background: '#ffffff',
      primaryColor: '#eff4ff',
      primaryBorderColor: '#93c5fd',
      primaryTextColor: '#0f172a',
      lineColor: '#64748b',
      secondaryColor: '#f8fafc',
      tertiaryColor: '#ffffff',
      fontSize: '13px',
    },
  });
}

/** 返回渲染后的 SVG 字符串；语法错误或渲染失败时抛错，由调用方回退显示源码。 */
export async function renderMermaid(code: string): Promise<string> {
  ensureInitialized();
  seq += 1;
  const { svg } = await mermaid.render(`plugento-mermaid-${seq}`, code);
  return svg;
}
