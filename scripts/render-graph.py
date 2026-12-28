#!/usr/bin/env python3
"""把 spec/architecture/semantic-graph.yaml 渲染成离线单页 HTML。

    python scripts/render-graph.py [--out PATH]

输出是自包含单文件（内联 CSS / JS / 数据，无外部请求），默认写到
spec/architecture/semantic-graph.html，双击即可离线打开。
需要 pyyaml（pip install pyyaml）。
"""
import argparse
import json
from datetime import date
from pathlib import Path

try:
    import yaml
except ImportError:
    raise SystemExit("需要 pyyaml：pip install pyyaml")

ROOT = Path(__file__).resolve().parent.parent
GRAPH = ROOT / "spec" / "architecture" / "semantic-graph.yaml"
DEFAULT_OUT = ROOT / "spec" / "architecture" / "semantic-graph.html"

TEMPLATE = r"""<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Plugento 语义图（离线视图）</title>
<style>
:root{
  --bg:#f4f6f9; --card:#fff; --ink:#0f172a; --ink-soft:#475569; --muted:#64748b;
  --border:#e2e8f0; --accent:#2563eb; --accent-soft:#eff6ff;
  --must:#dc2626; --should:#2563eb; --cond:#d97706; --inv:#7c3aed; --evi:#64748b;
}
*{box-sizing:border-box}
html,body{margin:0;padding:0}
body{background:var(--bg);color:var(--ink);font:14px/1.6 system-ui,-apple-system,"Segoe UI","Microsoft YaHei",sans-serif;min-height:100vh;display:flex;flex-direction:column}
header{position:sticky;top:0;z-index:10;background:rgba(255,255,255,.95);backdrop-filter:blur(6px);border-bottom:1px solid var(--border);padding:10px 20px;display:flex;flex-wrap:wrap;gap:8px 16px;align-items:center}
.brand h1{margin:0;font-size:16px;font-weight:700;letter-spacing:.2px}
.brand .sub{font-size:12px;color:var(--muted)}
.search{flex:0 1 280px;min-width:180px}
.search input{width:100%;padding:7px 11px;border:1px solid var(--border);border-radius:9px;font:inherit;font-size:13px;background:#fff;color:var(--ink);outline:none}
.search input:focus{border-color:var(--accent);box-shadow:0 0 0 3px rgba(37,99,235,.12)}
.legend{display:flex;gap:6px;flex-wrap:wrap;margin-left:auto}
.chip{display:inline-flex;align-items:center;gap:5px;padding:3px 9px;border:1px solid var(--border);border-radius:999px;background:#fff;color:var(--ink-soft);font-size:12px;cursor:pointer;line-height:1.5}
.chip i{width:9px;height:9px;border-radius:50%;background:var(--c,#64748b);display:inline-block}
.chip .gloss{color:var(--muted)}
.chip .count{color:var(--muted);font-variant-numeric:tabular-nums}
.chip.off{opacity:.4;text-decoration:line-through}
.chip.small{cursor:default;padding:1px 8px;font-size:11px;background:color-mix(in srgb,var(--c,#64748b) 9%,#fff);border-color:color-mix(in srgb,var(--c,#64748b) 35%,#fff);color:var(--c,#64748b);font-weight:600}
main{flex:1;display:grid;grid-template-columns:minmax(0,1fr) 400px;gap:14px;padding:14px 20px 18px;max-width:1780px;width:100%;margin:0 auto}
@media(max-width:1080px){main{grid-template-columns:1fr}.panel{position:static !important;max-height:none !important}}
.stage{background:var(--card);border:1px solid var(--border);border-radius:14px;padding:6px;min-height:620px;overflow:hidden}
svg{width:100%;height:auto;display:block;user-select:none}
.node{cursor:pointer}
.node rect{fill:#fff;stroke:#cbd5e1;stroke-width:1.2;transition:opacity .15s,stroke .15s,fill .15s}
.node.shared rect{fill:#eff6ff;stroke:#93c5fd}
.node.sel rect{stroke:#2563eb;stroke-width:2.2;fill:#dbeafe}
.node:hover rect{stroke:#2563eb}
.node:focus{outline:none}
.node:focus rect{stroke:#2563eb;stroke-width:2.2}
.node.dim{opacity:.15}
.node.dim:hover{opacity:.85}
.node text{fill:#0f172a;font-size:13px;font-weight:600;pointer-events:none}
.node text.sub{fill:#475569;font-size:11px;font-weight:400}
.edge{cursor:pointer}
.edge .edge-line{fill:none;stroke-width:1.5;transition:opacity .15s,stroke-width .15s}
.edge .edge-hit{fill:none;stroke:transparent;stroke-width:14}
.edge:focus{outline:none}
.edge:focus .edge-line{stroke-width:2.8}
.edge.sel .edge-line{stroke-width:2.8}
.edge.dim{opacity:.1}
.edge.dim:hover{opacity:.7}
.edge.hidden{display:none}
.edge.rank-must-inspect .edge-line{stroke:var(--must)}
.edge.rank-should-inspect .edge-line{stroke:var(--should)}
.edge.rank-conditional .edge-line{stroke:var(--cond);stroke-dasharray:6 4}
.edge.rank-invariant-only .edge-line{stroke:var(--inv);stroke-dasharray:2 4}
.edge.rank-evidence-only .edge-line{stroke:var(--evi);stroke-dasharray:2 4}
.panel{background:var(--card);border:1px solid var(--border);border-radius:14px;padding:16px 18px;overflow:auto;max-height:calc(100vh - 96px);position:sticky;top:78px}
.panel h2{font-size:17px;margin:4px 0 4px;line-height:1.4}
.panel h3{font-size:11px;letter-spacing:.08em;color:var(--muted);margin:16px 0 6px;font-weight:700}
.panel .lead{margin:6px 0;color:var(--ink-soft);font-size:13px}
.panel .hint{color:var(--muted);font-size:12px;margin:6px 0 0}
.kicker{font-size:12px;color:var(--muted);font-family:ui-monospace,Consolas,monospace}
.back-btn{border:0;background:none;color:var(--accent);font:inherit;font-size:13px;cursor:pointer;padding:0;margin-bottom:8px}
.back-btn:hover{text-decoration:underline}
.stats{display:flex;gap:8px;margin:10px 0 4px}
.stat{flex:1;border:1px solid var(--border);border-radius:10px;padding:8px 6px;text-align:center;background:#fafbfc}
.stat b{display:block;font-size:18px;line-height:1.3}
.stat span{font-size:11px;color:var(--muted)}
.node-list{list-style:none;margin:0;padding:0}
.node-list li{margin:2px 0}
.link-btn{display:inline-flex;align-items:center;gap:7px;border:0;background:none;padding:4px 6px;border-radius:7px;font:inherit;font-size:13px;color:var(--ink);cursor:pointer;text-align:left;width:100%}
.link-btn:hover{background:var(--accent-soft);color:var(--accent)}
.dot{width:8px;height:8px;border-radius:50%;flex:none}
.dot.shared{background:#3b82f6}
.dot.domain{background:#94a3b8}
.bullets{margin:0;padding-left:18px}
.bullets li{margin:3px 0;font-size:13px}
.seeds{list-style:none;margin:0;padding:0}
.seeds li{border:1px solid var(--border);border-radius:9px;padding:6px 9px;margin:5px 0;background:#fafbfc}
.seeds code{font:600 12px ui-monospace,Consolas,monospace;color:var(--accent);display:block}
.seeds .path{font:11px/1.5 ui-monospace,Consolas,monospace;color:var(--muted);word-break:break-all}
.reaches{margin:0;padding-left:18px}
.reaches li{margin:2px 0;font-size:13px;color:var(--ink-soft)}
.edge-row{display:flex;flex-direction:column;align-items:flex-start;gap:3px;width:100%;border:1px solid var(--border);border-radius:9px;padding:6px 9px;margin:5px 0;background:#fff;font:inherit;font-size:12px;cursor:pointer;text-align:left}
.edge-row:hover{border-color:var(--accent);background:var(--accent-soft)}
.edge-row .edge-text{font-size:12.5px;color:var(--ink)}
.edge-row .why{color:var(--muted);font-size:12px;line-height:1.5}
.edge-ends{display:flex;flex-wrap:wrap;align-items:center;gap:4px;margin:4px 0 8px}
.edge-ends .link-btn{width:auto;padding:2px 4px;font-weight:600}
.edge-ends .arrow{color:var(--muted)}
.meta{margin-top:14px;padding-top:10px;border-top:1px dashed var(--border);font-size:12px;color:var(--muted)}
.refs{list-style:none;margin:0;padding:0;font:12px/1.7 ui-monospace,Consolas,monospace;color:var(--ink-soft)}
footer{text-align:center;font-size:12px;color:var(--muted);padding:0 20px 16px}
</style>
</head>
<body>
<header>
  <div class="brand">
    <h1>Plugento 语义图</h1>
    <div class="sub">spec/architecture/semantic-graph.yaml · 离线视图</div>
  </div>
  <div class="search"><input id="search" type="search" placeholder="搜索节点 / 标签 / 意图词 / 符号…" aria-label="搜索节点"></div>
  <div class="legend" id="legend"></div>
</header>
<main>
  <div class="stage"><svg id="graph" role="img" aria-label="Plugento 语义图"></svg></div>
  <aside class="panel" id="panel" aria-live="polite"></aside>
</main>
<footer>由 scripts/render-graph.py 生成 · 数据来源 spec/architecture/semantic-graph.yaml · 生成于 <span id="gen-date"></span></footer>
<script>
const DATA = __GRAPH_DATA__;
(function(){
  'use strict';
  const RANK_COLORS = {
    'must-inspect':'#dc2626','should-inspect':'#2563eb','conditional':'#d97706',
    'invariant-only':'#7c3aed','evidence-only':'#64748b'
  };
  const RANK_GLOSS = {
    'must-inspect':'必看','should-inspect':'应看','conditional':'条件',
    'invariant-only':'仅不变量','evidence-only':'仅佐证'
  };
  const ranks = (DATA.rules && DATA.rules.relationRanks) || Object.keys(RANK_COLORS);
  document.getElementById('gen-date').textContent = DATA.generatedAt || '';

  const nodes = [];
  (DATA.sharedPoints || []).forEach(n => nodes.push(Object.assign({}, n, {kind:'shared'})));
  (DATA.nodes || []).forEach(n => nodes.push(Object.assign({}, n, {kind:'domain'})));
  const byId = {};
  nodes.forEach(n => { byId[n.id] = n; });
  const edges = [];
  nodes.forEach(n => (n.edges || []).forEach(e => {
    edges.push({id: n.id + ' → ' + e.to, from: n.id, to: e.to, rank: e.rank, why: e.why || ''});
  }));

  // ---- 布局：共享点内环，域节点外环 ----
  const W = 1400, H = 1060, CX = 700, CY = 530;
  const inner = nodes.filter(n => n.kind === 'shared');
  const outer = nodes.filter(n => n.kind === 'domain');
  inner.forEach((n, i) => {
    const a = (-90 + i * 360 / Math.max(1, inner.length)) * Math.PI / 180;
    n.x = CX + Math.cos(a) * 235; n.y = CY + Math.sin(a) * 215;
  });
  outer.forEach((n, i) => {
    const a = (-90 + i * 360 / Math.max(1, outer.length)) * Math.PI / 180;
    n.x = CX + Math.cos(a) * 495; n.y = CY + Math.sin(a) * 445;
  });

  function splitLabel(label){
    const m = String(label || '').match(/^([^（]+)（([^）]+)）(.*)$/);
    if (m) return [(m[1] + m[3]).trim(), m[2]];
    return [String(label || ''), ''];
  }
  function textW(s, size){
    let w = 0;
    for (const ch of s) w += (ch.codePointAt(0) > 255 ? size : size * 0.56);
    return w;
  }
  function fit(s, maxW, size){
    if (textW(s, size) <= maxW) return s;
    let out = '';
    for (const ch of s){ if (textW(out + ch + '…', size) > maxW) break; out += ch; }
    return out + '…';
  }
  nodes.forEach(n => {
    const parts = splitLabel(n.label);
    n.l1 = fit(parts[0], 200, 13);
    n.l2 = parts[1] ? fit(parts[1], 200, 11) : '';
    const w1 = textW(n.l1, 13), w2 = n.l2 ? textW(n.l2, 11) : 0;
    n.w = Math.max(116, Math.min(230, Math.max(w1, w2) + 30));
    n.h = n.l2 ? 48 : 34;
  });

  const svgNS = 'http://www.w3.org/2000/svg';
  function el(tag, attrs, parent){
    const e = document.createElementNS(svgNS, tag);
    for (const k in attrs) e.setAttribute(k, attrs[k]);
    if (parent) parent.appendChild(e);
    return e;
  }
  const svg = document.getElementById('graph');
  svg.setAttribute('viewBox', `0 0 ${W} ${H}`);
  const defs = el('defs', {}, svg);
  ranks.forEach(r => {
    const m = el('marker', {id:'arrow-'+r, viewBox:'0 0 10 10', refX:'9', refY:'5', markerWidth:'6', markerHeight:'6', orient:'auto-start-reverse'}, defs);
    el('path', {d:'M0 0L10 5L0 10z', fill: RANK_COLORS[r] || '#64748b'}, m);
  });
  const edgeLayer = el('g', {}, svg);
  const nodeLayer = el('g', {}, svg);

  function clip(n, tx, ty){
    const dx = tx - n.x, dy = ty - n.y;
    const sx = dx === 0 ? Infinity : (n.w / 2) / Math.abs(dx);
    const sy = dy === 0 ? Infinity : (n.h / 2) / Math.abs(dy);
    const t = Math.min(sx, sy);
    return {x: n.x + dx * t, y: n.y + dy * t};
  }

  const edgeEls = {};
  edges.forEach(e => {
    const s = byId[e.from], t = byId[e.to];
    if (!s || !t) return;
    const dx = t.x - s.x, dy = t.y - s.y;
    const len = Math.hypot(dx, dy) || 1;
    const off = s.kind === t.kind ? 48 : 22;
    const mx = (s.x + t.x) / 2 - dy / len * off;
    const my = (s.y + t.y) / 2 + dx / len * off;
    const p0 = clip(s, mx, my), p1 = clip(t, mx, my);
    const d = `M${p0.x.toFixed(1)} ${p0.y.toFixed(1)} Q${mx.toFixed(1)} ${my.toFixed(1)} ${p1.x.toFixed(1)} ${p1.y.toFixed(1)}`;
    const g = el('g', {class:'edge rank-' + e.rank, 'data-edge':e.id, tabindex:'0', role:'button',
      'aria-label':`${e.from} 到 ${e.to}（${e.rank}）`}, edgeLayer);
    el('path', {class:'edge-line', d:d, 'marker-end':`url(#arrow-${e.rank})`}, g);
    el('path', {class:'edge-hit', d:d}, g);
    const title = el('title', {}, g);
    title.textContent = `${e.from} → ${e.to}\n${e.rank}：${e.why}`;
    g.addEventListener('click', ev => { ev.stopPropagation(); select('edge', e.id); });
    g.addEventListener('keydown', ev => { if (ev.key === 'Enter' || ev.key === ' '){ ev.preventDefault(); select('edge', e.id); } });
    edgeEls[e.id] = g;
  });

  const nodeEls = {};
  nodes.forEach(n => {
    const g = el('g', {class:'node ' + n.kind, 'data-node':n.id, tabindex:'0', role:'button', 'aria-label':n.label}, nodeLayer);
    el('rect', {x:n.x - n.w / 2, y:n.y - n.h / 2, width:n.w, height:n.h, rx:10}, g);
    if (n.l2){
      const t1 = el('text', {x:n.x, y:n.y - 3, 'text-anchor':'middle'}, g); t1.textContent = n.l1;
      const t2 = el('text', {x:n.x, y:n.y + 12, 'text-anchor':'middle', class:'sub'}, g); t2.textContent = n.l2;
    } else {
      const t1 = el('text', {x:n.x, y:n.y + 4.5, 'text-anchor':'middle'}, g); t1.textContent = n.l1;
    }
    const title = el('title', {}, g);
    title.textContent = n.label;
    g.addEventListener('click', ev => { ev.stopPropagation(); select('node', n.id); });
    g.addEventListener('keydown', ev => { if (ev.key === 'Enter' || ev.key === ' '){ ev.preventDefault(); select('node', n.id); } });
    nodeEls[n.id] = g;
  });

  // ---- 状态与交互 ----
  const state = {type:null, id:null, query:'', hidden:new Set()};
  const panel = document.getElementById('panel');
  const searchInput = document.getElementById('search');

  function matchNode(n, q){
    if (!n) return false;
    const hay = [n.id, n.label, n.note || '']
      .concat(n.intentTerms || [], n.invariants || [], n.reaches || [], n.specRefs || [])
      .concat((n.codeSeeds || []).map(s => s.file + ' ' + (s.symbol || '')))
      .join(' ').toLowerCase();
    return hay.indexOf(q) !== -1;
  }

  function applyState(){
    const active = state.id ? new Set() : null;
    if (active){
      if (state.type === 'node'){
        active.add(state.id);
        edges.forEach(e => { if (e.from === state.id || e.to === state.id){ active.add(e.from); active.add(e.to); } });
      } else {
        const e = edges.find(x => x.id === state.id);
        if (e){ active.add(e.from); active.add(e.to); }
      }
    }
    const q = state.query.trim().toLowerCase();
    nodes.forEach(n => {
      const g = nodeEls[n.id];
      const show = !q || matchNode(n, q);
      const related = !active || active.has(n.id);
      g.classList.toggle('dim', !related || !show);
      g.classList.toggle('sel', state.type === 'node' && state.id === n.id);
    });
    edges.forEach(e => {
      const g = edgeEls[e.id];
      const hidden = state.hidden.has(e.rank);
      let related = true;
      if (state.type === 'node') related = e.from === state.id || e.to === state.id;
      else if (state.type === 'edge') related = e.id === state.id;
      const qOk = !q || matchNode(byId[e.from], q) || matchNode(byId[e.to], q);
      g.classList.toggle('hidden', hidden);
      g.classList.toggle('dim', !related || !qOk);
      g.classList.toggle('sel', state.type === 'edge' && state.id === e.id);
    });
    renderPanel();
  }

  function select(type, id){ state.type = type; state.id = id; applyState(); }
  function clearSelection(){ state.type = null; state.id = null; applyState(); }

  function h(tag, cls, text){
    const e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  }
  function chip(rank, small){
    const s = h('span', 'chip small' + (small ? '' : ''), rank + (RANK_GLOSS[rank] ? ' · ' + RANK_GLOSS[rank] : ''));
    s.style.setProperty('--c', RANK_COLORS[rank] || '#64748b');
    return s;
  }
  function backButton(){
    const b = h('button', 'back-btn', '← 返回总览');
    b.type = 'button';
    b.addEventListener('click', clearSelection);
    return b;
  }
  function listItem(n){
    const li = h('li');
    const b = h('button', 'link-btn');
    b.type = 'button';
    b.appendChild(h('span', 'dot ' + n.kind));
    b.appendChild(h('span', '', n.label));
    b.addEventListener('click', () => select('node', n.id));
    li.appendChild(b);
    return li;
  }
  function edgeRow(e){
    const row = h('button', 'edge-row');
    row.type = 'button';
    row.appendChild(chip(e.rank, true));
    const from = byId[e.from], to = byId[e.to];
    row.appendChild(h('span', 'edge-text', (from ? from.label : e.from) + ' → ' + (to ? to.label : e.to)));
    if (e.why) row.appendChild(h('span', 'why', e.why));
    row.addEventListener('click', () => select('edge', e.id));
    return row;
  }

  function renderOverview(){
    panel.innerHTML = '';
    panel.appendChild(h('h2', '', '语义图总览'));
    panel.appendChild(h('p', 'lead', '手工维护的改动影响索引，不是真源——真源是代码与 spec/。改动触及某节点的 codeSeeds 或影响半径时，在同一提交里复核该节点断言并更新 verifiedAt；发版前全量核对一遍。'));
    const stats = h('div', 'stats');
    [['共享点', inner.length], ['域节点', outer.length], ['边', edges.length]].forEach(pair => {
      const s = h('div', 'stat');
      s.appendChild(h('b', '', String(pair[1])));
      s.appendChild(h('span', '', pair[0]));
      stats.appendChild(s);
    });
    panel.appendChild(stats);
    panel.appendChild(h('p', 'hint', '点击图中节点或边查看详情；顶部搜索可定位节点，点击等级可开关对应的边。'));
    panel.appendChild(h('h3', '', '共享点'));
    const ul1 = h('ul', 'node-list');
    inner.forEach(n => ul1.appendChild(listItem(n)));
    panel.appendChild(ul1);
    panel.appendChild(h('h3', '', '域节点'));
    const ul2 = h('ul', 'node-list');
    outer.forEach(n => ul2.appendChild(listItem(n)));
    panel.appendChild(ul2);
  }

  function renderNode(n){
    panel.innerHTML = '';
    panel.appendChild(backButton());
    panel.appendChild(h('div', 'kicker', (n.kind === 'shared' ? '共享点' : '域节点') + ' · ' + n.id));
    panel.appendChild(h('h2', '', n.label));
    if (n.rank){
      const r = h('div');
      r.appendChild(chip(n.rank));
      panel.appendChild(r);
    }
    if (n.note) panel.appendChild(h('p', 'lead', String(n.note).trim()));
    if (n.invariants && n.invariants.length){
      panel.appendChild(h('h3', '', '不变量（不能改坏）'));
      const ul = h('ul', 'bullets');
      n.invariants.forEach(x => ul.appendChild(h('li', '', x)));
      panel.appendChild(ul);
    }
    if (n.codeSeeds && n.codeSeeds.length){
      panel.appendChild(h('h3', '', '代码种子 codeSeeds'));
      const ul = h('ul', 'seeds');
      n.codeSeeds.forEach(s => {
        const li = h('li');
        if (s.symbol) li.appendChild(h('code', '', s.symbol));
        li.appendChild(h('span', 'path', s.file));
        ul.appendChild(li);
      });
      panel.appendChild(ul);
    }
    if (n.reaches && n.reaches.length){
      panel.appendChild(h('h3', '', '影响范围 reaches'));
      const ul = h('ul', 'reaches');
      n.reaches.forEach(x => ul.appendChild(h('li', '', x)));
      panel.appendChild(ul);
    }
    const out = edges.filter(e => e.from === n.id);
    const inc = edges.filter(e => e.to === n.id);
    if (out.length || inc.length){
      panel.appendChild(h('h3', '', '关联边 edges'));
      out.forEach(e => panel.appendChild(edgeRow(e)));
      inc.forEach(e => panel.appendChild(edgeRow(e)));
    }
    if (n.specRefs && n.specRefs.length){
      panel.appendChild(h('h3', '', '规格引用 specRefs'));
      const ul = h('ul', 'refs');
      n.specRefs.forEach(x => ul.appendChild(h('li', '', x)));
      panel.appendChild(ul);
    }
    panel.appendChild(h('div', 'meta', '复核日期 verifiedAt：' + (n.verifiedAt || '—')));
  }

  function renderEdge(e){
    panel.innerHTML = '';
    panel.appendChild(backButton());
    panel.appendChild(h('div', 'kicker', '边 · ' + e.rank));
    const ends = h('div', 'edge-ends');
    const from = byId[e.from], to = byId[e.to];
    const b1 = h('button', 'link-btn', from ? from.label : e.from); b1.type = 'button';
    b1.addEventListener('click', () => select('node', e.from));
    const b2 = h('button', 'link-btn', to ? to.label : e.to); b2.type = 'button';
    b2.addEventListener('click', () => select('node', e.to));
    ends.appendChild(b1);
    ends.appendChild(h('span', 'arrow', '→'));
    ends.appendChild(b2);
    panel.appendChild(ends);
    panel.appendChild(chip(e.rank));
    panel.appendChild(h('h3', '', '为什么看这条边'));
    panel.appendChild(h('p', 'lead', e.why || '—'));
    panel.appendChild(h('div', 'meta', e.from + ' → ' + e.to));
  }

  function renderPanel(){
    if (state.type === 'node' && byId[state.id]) return renderNode(byId[state.id]);
    if (state.type === 'edge'){
      const e = edges.find(x => x.id === state.id);
      if (e) return renderEdge(e);
    }
    renderOverview();
  }

  const legend = document.getElementById('legend');
  ranks.forEach(r => {
    const count = edges.filter(e => e.rank === r).length;
    const b = document.createElement('button');
    b.type = 'button';
    b.className = 'chip';
    b.style.setProperty('--c', RANK_COLORS[r] || '#64748b');
    b.title = '点击显示 / 隐藏该等级的边';
    b.appendChild(h('i'));
    b.appendChild(document.createTextNode(r + ' '));
    b.appendChild(h('span', 'gloss', RANK_GLOSS[r] || ''));
    b.appendChild(h('span', 'count', ' ' + count));
    b.addEventListener('click', () => {
      if (state.hidden.has(r)) state.hidden.delete(r); else state.hidden.add(r);
      b.classList.toggle('off', state.hidden.has(r));
      applyState();
    });
    legend.appendChild(b);
  });

  searchInput.addEventListener('input', () => { state.query = searchInput.value; applyState(); });
  svg.addEventListener('click', clearSelection);
  document.addEventListener('keydown', ev => { if (ev.key === 'Escape') clearSelection(); });

  applyState();
})();
</script>
</body>
</html>
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=str(DEFAULT_OUT))
    args = ap.parse_args()
    graph = yaml.safe_load(GRAPH.read_text(encoding="utf-8"))
    payload = {
        "graphId": graph.get("graphId", ""),
        "rules": graph.get("rules", {}),
        "sharedPoints": graph.get("sharedPoints", []),
        "nodes": graph.get("nodes", []),
        "generatedAt": date.today().isoformat(),
    }
    data = json.dumps(payload, ensure_ascii=False).replace("<", "\\u003c")
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(TEMPLATE.replace("__GRAPH_DATA__", data), encoding="utf-8")
    print(f"已生成 {out}")


if __name__ == "__main__":
    main()
