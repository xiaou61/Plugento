import '@fontsource-variable/space-grotesk'
import '@fontsource-variable/jetbrains-mono'
import './style.css'
import { SLOTS } from './slots'

const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches
const $ = <T extends Element = HTMLElement>(sel: string, root: ParentNode = document) => root.querySelector<T>(sel)
const $$ = <T extends HTMLElement = HTMLElement>(sel: string, root: ParentNode = document) => Array.from(root.querySelectorAll<T>(sel))
const esc = (s: string) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
const clamp = (v: number, a: number, b: number) => Math.min(b, Math.max(a, v))

/* ---------- 导航、滚动进度、移动端菜单 ---------- */
const nav = $('#nav')
const progress = $('#progress')
const scrollHooks: (() => void)[] = []
const syncScroll = () => {
  nav?.classList.toggle('scrolled', window.scrollY > 16)
  if (progress) {
    const max = document.documentElement.scrollHeight - window.innerHeight
    progress.style.transform = `scaleX(${max > 0 ? Math.min(1, window.scrollY / max) : 0})`
  }
  for (const fn of scrollHooks) fn()
}
let scrollTick = 0
window.addEventListener(
  'scroll',
  () => {
    if (scrollTick) return
    scrollTick = window.requestAnimationFrame(() => {
      scrollTick = 0
      syncScroll()
    })
  },
  { passive: true },
)

const navToggle = $('#nav-toggle')
const mobileMenu = $('#mobile-menu')
const setMenu = (open: boolean) => {
  if (!mobileMenu || !navToggle) return
  mobileMenu.hidden = !open
  navToggle.setAttribute('aria-expanded', String(open))
  navToggle.classList.toggle('open', open)
}
navToggle?.addEventListener('click', () => setMenu(mobileMenu?.hidden ?? true))
mobileMenu?.querySelectorAll('a').forEach((a) => a.addEventListener('click', () => setMenu(false)))

/* ---------- 滚动入场 ---------- */
const revealEls = $$('[data-reveal]')
if (reduceMotion || !('IntersectionObserver' in window)) {
  revealEls.forEach((el) => el.classList.add('in'))
} else {
  const revealIO = new IntersectionObserver(
    (entries) => {
      for (const entry of entries) {
        if (entry.isIntersecting) {
          entry.target.classList.add('in')
          revealIO.unobserve(entry.target)
        }
      }
    },
    { rootMargin: '0px 0px -8% 0px', threshold: 0.1 },
  )
  revealEls.forEach((el) => revealIO.observe(el))
}

/* ---------- Hero：磁吸微内核（连线电流 + 状态轮播 + 视差 + 计数） ---------- */
const stage = $<HTMLElement>('#kernel-stage')
const tilt = $<HTMLElement>('#kernel-tilt')
const linksSvg = $<SVGSVGElement>('#k-links')
const tip = $<HTMLElement>('#k-tip')

if (stage && tilt && linksSvg) {
  const mods = $$<HTMLButtonElement>('.k-mod', stage)
  const NS = 'http://www.w3.org/2000/svg'
  const lineBySlot = new Map<string, SVGLineElement>()
  const CX = 300
  const CY = 300

  mods.forEach((mod, i) => {
    const x = Number(mod.dataset.x)
    const y = Number(mod.dataset.y)
    const dx = x - CX
    const dy = y - CY
    const r = Math.hypot(dx, dy) || 1
    const ux = dx / r
    const uy = dy / r
    const coords = { x1: CX + ux * 84, y1: CY + uy * 84, x2: x - ux * 44, y2: y - uy * 44 }
    const line = document.createElementNS(NS, 'line')
    for (const [k, v] of Object.entries(coords)) line.setAttribute(k, String(v))
    linksSvg.appendChild(line)
    const len = Math.hypot(coords.x2 - coords.x1, coords.y2 - coords.y1)
    line.style.strokeDasharray = `${len}`
    line.style.strokeDashoffset = '0'
    lineBySlot.set(mod.dataset.slot ?? '', line)

    const pulse = document.createElementNS(NS, 'line')
    for (const [k, v] of Object.entries(coords)) pulse.setAttribute(k, String(v))
    pulse.setAttribute('class', 'k-pulse')
    pulse.style.setProperty('--i', String(i))
    linksSvg.appendChild(pulse)

    mod.style.setProperty('--i', String(i))
  })

  /* 悬停 / 聚焦提示 */
  const showTip = (mod: HTMLButtonElement) => {
    const en = mod.dataset.slot ?? ''
    const info = SLOTS[en]
    if (!info || !tip) return
    tip.querySelector('.tip-en')!.textContent = en
    tip.querySelector('.tip-zh')!.textContent = info.zh
    const sx = stage.clientWidth / 600
    const w = tip.offsetWidth
    let left = Number(mod.dataset.x) * sx - w / 2
    left = Math.max(6, Math.min(stage.clientWidth - w - 6, left))
    const top = Number(mod.dataset.y) * sx - 46
    tip.style.left = `${left}px`
    tip.style.top = `${Math.max(4, top)}px`
    tip.classList.add('show')
    lineBySlot.get(en)?.classList.add('hot')
  }
  const hideTip = (mod: HTMLButtonElement) => {
    tip?.classList.remove('show')
    lineBySlot.get(mod.dataset.slot ?? '')?.classList.remove('hot')
  }
  for (const mod of mods) {
    mod.addEventListener('mouseenter', () => showTip(mod))
    mod.addEventListener('mouseleave', () => hideTip(mod))
    mod.addEventListener('focus', () => showTip(mod))
    mod.addEventListener('blur', () => hideTip(mod))
  }

  /* 指针 3D 倾斜 */
  if (!reduceMotion && window.matchMedia('(hover: hover)').matches) {
    stage.addEventListener('pointermove', (e) => {
      const r = stage.getBoundingClientRect()
      const px = (e.clientX - r.left) / r.width - 0.5
      const py = (e.clientY - r.top) / r.height - 0.5
      tilt.style.transform = `rotateX(${(-py * 5.5).toFixed(2)}deg) rotateY(${(px * 7).toFixed(2)}deg)`
    })
    stage.addEventListener('pointerleave', () => {
      tilt.style.transform = ''
    })
  }

  /* 磁吸入场：模块从轨道外吸到插座上 */
  if (!reduceMotion) {
    const k = stage.clientWidth / 600
    mods.forEach((mod, i) => {
      const x = Number(mod.dataset.x)
      const y = Number(mod.dataset.y)
      const fx = (x - CX) * k * 1.75
      const fy = (y - CY) * k * 1.75
      const line = lineBySlot.get(mod.dataset.slot ?? '')
      if (line) {
        const len = Number(line.style.strokeDasharray)
        line.style.strokeDashoffset = `${len}`
        window.setTimeout(() => {
          line.style.transition = 'stroke-dashoffset 0.5s ease'
          line.style.strokeDashoffset = '0'
        }, 180 + i * 70)
      }
      const anim = mod.animate(
        [
          { transform: `translate(calc(-50% + ${fx}px), calc(-50% + ${fy}px)) translateZ(34px) scale(0.42)`, opacity: 0 },
          { opacity: 1, offset: 0.35 },
          { transform: 'translate(-50%, -50%) translateZ(34px) scale(1)', opacity: 1 },
        ],
        { duration: 640, delay: 140 + i * 70, easing: 'cubic-bezier(0.2, 1.3, 0.3, 1)', fill: 'backwards' },
      )
      anim.onfinish = () => {
        const ripple = document.createElement('i')
        ripple.className = 'k-ripple'
        ripple.style.left = `${(x / 600) * 100}%`
        ripple.style.top = `${(y / 600) * 100}%`
        tilt.appendChild(ripple)
        window.setTimeout(() => ripple.remove(), 750)
      }
    })
    window.setTimeout(() => stage.classList.add('ready'), 140 + mods.length * 70 + 500)
  } else {
    stage.classList.add('ready')
  }
}

/* 内核状态文字轮播 */
const coreState = $('#core-state')
if (coreState && !reduceMotion) {
  const states = ['编排中', '调用工具', '审查权限', '生成结果']
  let si = 0
  window.setInterval(() => {
    si = (si + 1) % states.length
    coreState.textContent = states[si]
    coreState.classList.remove('swap')
    void coreState.offsetWidth
    coreState.classList.add('swap')
  }, 2300)
}

/* Hero 视差 + 计数 */
const heroCopy = $<HTMLElement>('.hero-copy')
const heroBg = $<HTMLElement>('.hero-bg')
const kernelPersp = $<HTMLElement>('.kernel-persp')
if (!reduceMotion) {
  scrollHooks.push(() => {
    const y = window.scrollY
    const vh = window.innerHeight
    if (y > vh * 1.5) return
    const p = y / vh
    if (heroCopy) {
      heroCopy.style.transform = `translate3d(0, ${(y * 0.14).toFixed(1)}px, 0)`
      heroCopy.style.opacity = String(Math.max(0, 1 - p * 1.1))
    }
    if (kernelPersp) kernelPersp.style.transform = `translate3d(0, ${(y * 0.26).toFixed(1)}px, 0) scale(${(1 - p * 0.06).toFixed(4)})`
    if (heroBg) heroBg.style.transform = `translate3d(0, ${(y * 0.35).toFixed(1)}px, 0)`
  })
  $$<HTMLElement>('[data-count]').forEach((el) => {
    const targetN = Number(el.dataset.count)
    const suffix = el.dataset.suffix ?? ''
    if (!Number.isFinite(targetN)) return
    const start = performance.now() + 480
    const dur = 900
    const tick = (now: number) => {
      const t = clamp((now - start) / dur, 0, 1)
      el.textContent = `${Math.round(targetN * (1 - Math.pow(1 - t, 3)))}${suffix}`
      if (t < 1) window.requestAnimationFrame(tick)
    }
    window.requestAnimationFrame(tick)
  })
}

/* ---------- 界面剧场：钉住视口的 3D 滚动电影（滚动驱动镜头 + 可选自动播放） ---------- */
interface SceneToolRow {
  name?: string
  meta?: string
  code?: string
}
interface Scene {
  agent: string
  agentIc: string
  f1: string
  f1Meta: string
  f2: string
  f2Meta: string
  ic1: string
  ic2: string
  ic3: string
  prompt: string
  tools: SceneToolRow[]
  writeTool: string
  writeDesc: string
  writeArgs: string
  reply: string
  input: string
  art: string
  artMeta: string
  trace1: string
}

const SCENES: Record<string, Scene> = {
  finance: {
    agent: '月末对账专员',
    agentIc: '对',
    f1: '9月供应商对账单.xlsx',
    f1Meta: '上传完成 · 128 KB',
    f2: '系统台账.xlsx',
    f2Meta: '上传完成 · 96 KB',
    ic1: 'X',
    ic2: 'Y',
    ic3: 'Z',
    prompt: '把两份表按供应商名称和数量比一下，有差异的生成差异表。',
    tools: [
      { name: 'excel__list_sheets', meta: '2 个工作表 · 12ms' },
      { name: 'excel__read_table', meta: '读取 58 行 · 24ms' },
      { code: '{"supplier": "采购方", "qty": "应收数量", "sheet": "对账单"}' },
      { name: 'excel__diff', meta: '发现 3 条差异 · 31ms' },
    ],
    writeTool: 'excel__write_result',
    writeDesc: '该工具会修改或生成文件，确认后执行：',
    writeArgs: '{"target": "差异表.xlsx", "rows": 3}',
    reply: '已生成差异表：共 3 条差异（供应商名称不一致 2 条、数量不一致 1 条），并写入文本报告。',
    input: '给 月末对账专员 发送消息…',
    art: '差异表.xlsx',
    artMeta: '3 条差异 · 刚刚',
    trace1: 'tool.call · excel__diff',
  },
  ticket: {
    agent: '客服工单助手',
    agentIc: '客',
    f1: '今日工单导出.csv',
    f1Meta: '上传完成 · 412 KB',
    f2: '退换货政策.pdf',
    f2Meta: '上传完成 · 860 KB',
    ic1: 'C',
    ic2: 'P',
    ic3: 'R',
    prompt: '把今天的工单按问题类型归类，退款类的对照退换货政策给出处理建议。',
    tools: [
      { name: 'ticket__list_open', meta: '读取 86 条工单 · 18ms' },
      { name: 'policy__search', meta: '命中 4 条条款 · 22ms' },
      { code: '{"policy": "退换货政策", "top_k": 4, "category": "退款"}' },
      { name: 'ticket__classify', meta: '归类 5 类 · 41ms' },
    ],
    writeTool: 'ticket__save_tags',
    writeDesc: '该工具会批量更新工单标签，确认后执行：',
    writeArgs: '{"tickets": 12, "tag": "退款-待补件"}',
    reply: '已归类 86 条工单：退款 12 条（其中 5 条缺物流单号），已按政策生成逐条处理建议。',
    input: '给 客服工单助手 发送消息…',
    art: '工单分类汇总.xlsx',
    artMeta: '5 类 · 86 条 · 刚刚',
    trace1: 'tool.call · ticket__classify',
  },
  weekly: {
    agent: '研发周报助手',
    agentIc: '研',
    f1: '本周提交记录.json',
    f1Meta: '上传完成 · 64 KB',
    f2: '迭代任务.csv',
    f2Meta: '上传完成 · 18 KB',
    ic1: 'G',
    ic2: 'J',
    ic3: 'M',
    prompt: '汇总本周提交和已关闭的任务，按模块写一份研发周报。',
    tools: [
      { name: 'git__log_summary', meta: '142 次提交 · 27ms' },
      { name: 'repo__module_map', meta: '识别 9 个模块 · 19ms' },
      { code: '{"since": "本周一", "group_by": "module", "include": ["feat", "fix"]}' },
      { name: 'report__draft', meta: '生成 6 节草稿 · 52ms' },
    ],
    writeTool: 'report__write_file',
    writeDesc: '该工具会生成周报文件，确认后执行：',
    writeArgs: '{"target": "研发周报-W52.md", "sections": 6}',
    reply: '已生成研发周报：9 个模块、142 次提交、23 个已关闭任务，其中 3 项风险已单独标出。',
    input: '给 研发周报助手 发送消息…',
    art: '研发周报-W52.md',
    artMeta: '6 节 · 刚刚',
    trace1: 'tool.call · report__draft',
  },
  contract: {
    agent: '合同审查助手',
    agentIc: '审',
    f1: '采购框架合同.docx',
    f1Meta: '上传完成 · 342 KB',
    f2: '审查清单.md',
    f2Meta: '上传完成 · 6 KB',
    ic1: 'W',
    ic2: 'L',
    ic3: 'R',
    prompt: '对照审查清单逐条检查这份合同，标出缺失和风险条款。',
    tools: [
      { name: 'doc__extract_clauses', meta: '提取 37 条条款 · 45ms' },
      { name: 'clause__match_checklist', meta: '比对 18 项清单 · 28ms' },
      { code: '{"checklist": "审查清单", "clauses": 37, "risk_level": "中"}' },
      { name: 'risk__score', meta: '命中 4 处风险 · 36ms' },
    ],
    writeTool: 'doc__write_annotations',
    writeDesc: '该工具会生成带批注的审查意见，确认后执行：',
    writeArgs: '{"target": "合同审查意见.docx", "risks": 4}',
    reply: '已生成审查意见：清单 18 项中 3 项缺失、4 处风险条款（付款周期、违约金上限、保密期限、单方解除权）。',
    input: '给 合同审查助手 发送消息…',
    art: '合同审查意见.docx',
    artMeta: '4 处风险 · 刚刚',
    trace1: 'tool.call · risk__score',
  },
}

const toolHtml = (rows: SceneToolRow[]) =>
  rows
    .map((t) =>
      t.code !== undefined
        ? `<pre class="wt-code">${esc(t.code)}</pre>`
        : `<div class="wt-row"><i class="wt-dot"></i><b>${esc(t.name ?? '')}</b><span>${esc(t.meta ?? '')}</span></div>`,
    )
    .join('')

const theater = $<HTMLElement>('#theater')
const thTrack = $<HTMLElement>('#theater-track')
const thSticky = $<HTMLElement>('.theater-sticky')
const wb = $<HTMLElement>('#wb')
const wbChat = $<HTMLElement>('.wb-chat')
const wcApprove = $<HTMLElement>('#wc-approve')
const wbSpot = $<HTMLElement>('#wb-spot')
const wbTools = $('#wb-tools')
const thScBtns = $$<HTMLButtonElement>('.th-sc')
const thWord = $<HTMLElement>('#th-k-word')
const thNum = $<HTMLElement>('#th-k-num')
const thSegBars = $$<HTMLElement>('#th-seg i')
const thPlay = $<HTMLButtonElement>('#th-play')
const WORDS = ['交文件', '看过程', '先确认', '拿产物']
const AUTO_MS = 4600

const applyScene = (scene: Scene) => {
  const set = (k: string, v: string) => $$(`[data-sc="${k}"]`).forEach((el) => (el.textContent = v))
  set('agent', scene.agent)
  set('agent-ic', scene.agentIc)
  set('f1', scene.f1)
  set('f1-meta', scene.f1Meta)
  set('f2', scene.f2)
  set('f2-meta', scene.f2Meta)
  set('ic1', scene.ic1)
  set('ic2', scene.ic2)
  set('ic3', scene.ic3)
  set('prompt', scene.prompt)
  set('write-tool', scene.writeTool)
  set('write-desc', scene.writeDesc)
  set('write-args', scene.writeArgs)
  set('reply', scene.reply)
  set('input', scene.input)
  set('art', scene.art)
  set('art-meta', scene.artMeta)
  set('trace1', scene.trace1)
  if (wbTools) wbTools.innerHTML = toolHtml(scene.tools)
}

/* 布局坐标（不受 3D 变换影响），用于聚光与光标定位 */
const relBox = (el: HTMLElement, root: HTMLElement) => {
  let x = 0
  let y = 0
  let n: HTMLElement | null = el
  while (n && n !== root) {
    x += n.offsetLeft
    y += n.offsetTop
    n = n.offsetParent as HTMLElement | null
  }
  return { x, y, w: el.offsetWidth, h: el.offsetHeight }
}

const focusTargets = (step: number): HTMLElement[] => {
  if (!wb) return []
  const q = (s: string) => $$<HTMLElement>(s, wb).filter((e) => e.offsetParent !== null)
  if (step === 0) return q('.wb-files, .wb-msg')
  if (step === 1) return q('.wb-tools')
  if (step === 2) return q('.wb-confirm')
  const art = q('#wb-art-file, #wb-trace')
  return art.length ? art : q('.wb-reply')
}

const positionSpot = (step: number) => {
  if (!wb || !wbSpot) return
  const els = focusTargets(step)
  if (!els.length) {
    wbSpot.classList.remove('on')
    return
  }
  let l = Infinity
  let t = Infinity
  let r = -Infinity
  let b = -Infinity
  for (const el of els) {
    const box = relBox(el, wb)
    l = Math.min(l, box.x)
    t = Math.min(t, box.y)
    r = Math.max(r, box.x + box.w)
    b = Math.max(b, box.y + box.h)
  }
  const pad = 7
  wbSpot.style.left = `${Math.max(0, l - pad)}px`
  wbSpot.style.top = `${Math.max(0, t - pad)}px`
  wbSpot.style.width = `${Math.min(wb.clientWidth, r - l + pad * 2)}px`
  wbSpot.style.height = `${Math.min(wb.clientHeight, b - t + pad * 2)}px`
  wbSpot.classList.add('on')
}

type CamKey = { rx: number; ry: number; s: number; x: number; y: number }
const CAM: CamKey[] = [
  { rx: 30, ry: -26, s: 0.76, x: 0, y: 90 },
  { rx: 11, ry: -8, s: 0.93, x: 0, y: 16 },
  { rx: 3, ry: 0, s: 1.02, x: 0, y: 0 },
  { rx: 0, ry: 0, s: 1.07, x: 0, y: 6 },
  { rx: 5, ry: -16, s: 1.0, x: 30, y: 0 },
]
const smooth = (t: number) => t * t * (3 - 2 * t)

let thProgress = 0
let thTarget = 0
let thMode: 'scroll' | 'auto' | 'paused' = 'scroll'
let thVisible = false
let thRaf = 0
let thLastTs = 0
let thLastStep = -1
let thLastClicked: boolean | null = null
let thSpotStep = -1

const scrollProgress = () => {
  if (!thTrack || !thSticky) return 0
  const r = thTrack.getBoundingClientRect()
  const denom = Math.max(1, thTrack.offsetHeight - thSticky.offsetHeight)
  return clamp(-r.top / denom, 0, 1) * 4
}

const applyTheater = (p: number) => {
  if (!theater) return
  const step = Math.min(3, Math.floor(p))
  const sub = p - step
  if (theater.dataset.step !== String(step)) theater.dataset.step = String(step)

  if (wb && !reduceMotion && !narrowTheater) {
    const i = Math.min(3, Math.floor(p))
    const t = smooth(clamp(p - i, 0, 1))
    const a = CAM[i]
    const b = CAM[i + 1]
    const k = window.innerWidth <= 900 ? 0.5 : 1
    const rx = (a.rx + (b.rx - a.rx) * t) * k
    const ry = (a.ry + (b.ry - a.ry) * t) * k
    const sc = a.s + (b.s - a.s) * t
    const x = (a.x + (b.x - a.x) * t) * k
    const y = (a.y + (b.y - a.y) * t) * k
    wb.style.transform = `translate3d(${x.toFixed(2)}px, ${y.toFixed(2)}px, 0) rotateX(${rx.toFixed(2)}deg) rotateY(${ry.toFixed(2)}deg) scale(${sc.toFixed(3)})`
  }

  if (step !== thLastStep) {
    thLastStep = step
    if (thWord) {
      thWord.textContent = WORDS[step]
      thWord.classList.remove('swap')
      void thWord.offsetWidth
      thWord.classList.add('swap')
    }
    if (thNum) thNum.textContent = `0${step + 1}`
  }
  thSegBars.forEach((bar, i) => bar.style.setProperty('--f', clamp(p - i, 0, 1).toFixed(3)))
  if (wb) $$<HTMLElement>('[data-th]', wb).forEach((el) => el.classList.toggle('on', Number(el.dataset.th) <= step))

  const clicked = step > 2 || (step === 2 && sub >= 0.5)
  if (clicked !== thLastClicked) {
    thLastClicked = clicked
    theater.classList.toggle('clicked', clicked)
  }

  if (step !== thSpotStep) {
    const prev = thSpotStep
    thSpotStep = step
    if (step === 2 && wbChat && wcApprove) {
      const a = relBox(wcApprove, wbChat)
      theater.style.setProperty('--cx', `${Math.round(a.x + a.w * 0.6)}px`)
      theater.style.setProperty('--cy', `${Math.round(a.y + a.h * 0.55)}px`)
    } else if (prev === 2) {
      theater.style.setProperty('--cx', '86%')
      theater.style.setProperty('--cy', '86%')
    }
    positionSpot(step)
  }
}

const syncPlayLabel = () => {
  if (!thPlay) return
  if (thMode === 'auto') thPlay.textContent = '⏸ 暂停'
  else if (thMode === 'paused') thPlay.textContent = thTarget >= 3.999 || thProgress >= 3.99 ? '↻ 重播' : '▶ 继续'
  else thPlay.textContent = thProgress >= 3.99 ? '↻ 重播' : '▶ 自动播放'
}

const narrowTheater = window.matchMedia('(max-width: 820px)').matches

const thFrame = (ts: number) => {
  thRaf = 0
  if (!thVisible) return
  if (!thLastTs) thLastTs = ts
  const dt = Math.min(80, ts - thLastTs)
  thLastTs = ts
  if (thMode === 'auto') {
    thTarget += dt / AUTO_MS
    if (thTarget >= 4) {
      if (narrowTheater) {
        thTarget = 0
        thProgress = 0
        thLastStep = -1
        thLastClicked = null
        thSpotStep = -1
      } else {
        thTarget = 4
        syncPlayLabel()
      }
    }
  }
  thProgress += (thTarget - thProgress) * (1 - Math.exp(-dt / 130))
  if (thMode !== 'auto' && Math.abs(thTarget - thProgress) < 0.0004) thProgress = thTarget
  applyTheater(thProgress)
  if (thVisible) thRaf = window.requestAnimationFrame(thFrame)
}

const kickTheater = () => {
  if (reduceMotion || thRaf || !thVisible) return
  thLastTs = 0
  thRaf = window.requestAnimationFrame(thFrame)
}

const selectScene = (key: string) => {
  const scene = SCENES[key]
  if (!scene || !wb) return
  thScBtns.forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.scenario === key)))
  applyScene(scene)
  wb.classList.remove('swap')
  void wb.offsetWidth
  wb.classList.add('swap')
  if (reduceMotion) {
    positionSpot(3)
    return
  }
  thProgress = 0
  thTarget = 0
  thMode = 'auto'
  thLastStep = -1
  thLastClicked = null
  thSpotStep = -1
  syncPlayLabel()
  applyTheater(0)
  kickTheater()
}

if (theater && thTrack && thSticky && wb) {
  wbChat?.addEventListener('animationend', (e) => {
    if (e.target === wbChat) wb.classList.remove('swap')
  })
  thScBtns.forEach((btn) => btn.addEventListener('click', () => selectScene(btn.dataset.scenario ?? '')))

  if (reduceMotion) {
    theater.dataset.step = '3'
    theater.classList.add('clicked')
    $$<HTMLElement>('[data-th]', wb).forEach((el) => el.classList.add('on'))
    if (thWord) thWord.textContent = WORDS[3]
    if (thNum) thNum.textContent = '04'
    thSegBars.forEach((bar) => bar.style.setProperty('--f', '1'))
    positionSpot(3)
  } else {
    thPlay?.addEventListener('click', () => {
      if (thMode === 'auto') {
        thMode = 'paused'
        thTarget = thProgress
      } else if (!narrowTheater && (thTarget >= 3.999 || thProgress >= 3.99)) {
        thProgress = 0
        thTarget = 0
        thMode = 'auto'
      } else {
        thMode = 'auto'
      }
      syncPlayLabel()
      kickTheater()
    })

    if (narrowTheater) {
      thMode = 'auto'
      thProgress = 0
      thTarget = 0
      applyTheater(0)
      syncPlayLabel()
    } else {
      thProgress = thTarget = scrollProgress()
      applyTheater(thProgress)
      syncPlayLabel()
      scrollHooks.push(() => {
        const next = scrollProgress()
        if (thMode !== 'scroll') {
          thMode = 'scroll'
          syncPlayLabel()
        }
        thTarget = next
      })
      window.addEventListener('resize', () => {
        applyTheater(thProgress)
        positionSpot(thSpotStep >= 0 ? thSpotStep : 0)
      })
    }

    if ('IntersectionObserver' in window) {
      const thIO = new IntersectionObserver(
        (entries) => {
          for (const entry of entries) {
            thVisible = entry.isIntersecting
            if (thVisible) kickTheater()
          }
        },
        { threshold: 0.01 },
      )
      thIO.observe(thTrack)
    } else {
      thVisible = true
      kickTheater()
    }
  }
}

/* ---------- 能玩的 Bento：进场自动演一遍 + 3D 倾斜 + 点 / 拖即可玩 ---------- */
const bentoGrid = $<HTMLElement>('#bento-grid')
const bCards = $$<HTMLElement>('.bcard')
const bConfirm = $('.b-confirm')
const bmApprove = $<HTMLButtonElement>('#bm-approve')
bmApprove?.addEventListener('click', () => {
  const on = bConfirm?.classList.toggle('done') ?? false
  bmApprove.setAttribute('aria-pressed', String(on))
  bmApprove.textContent = on ? '已执行 ✓' : '同意并执行'
})

const bCite = $('.b-cite')
const citeChips = bCite ? $$<HTMLButtonElement>('.bm-chip', bCite) : []
if (bCite) {
  citeChips.forEach((chip) => {
    chip.addEventListener('click', () => {
      const which = chip.classList.contains('c1') ? '1' : '2'
      const next = bCite.dataset.active === which ? '' : which
      bCite.dataset.active = next
      citeChips.forEach((c) => c.setAttribute('aria-pressed', String(c === chip && next === which)))
    })
  })
}

const bTrace = $('.b-trace')
const btReplay = $<HTMLButtonElement>('#bt-replay')
btReplay?.addEventListener('click', () => {
  if (!bTrace) return
  bTrace.classList.remove('replay')
  void bTrace.offsetWidth
  bTrace.classList.add('replay')
})

const bQuota = $('.b-quota')
const bqRange = $<HTMLInputElement>('#bq-range')
const bqNoteBase = $('#bq-note')?.textContent ?? ''
if (bQuota && bqRange) {
  const bqFill = $('#bq-fill')
  const bqVal = $('#bq-val')
  const bqNote = $('#bq-note')
  bqRange.addEventListener('input', () => {
    const v = Number(bqRange.value)
    bqFill?.style.setProperty('--w', `${v}%`)
    if (bqVal) bqVal.textContent = `${v}%`
    const over = v >= 85
    bQuota.classList.toggle('over', over)
    if (bqNote) bqNote.textContent = over ? '已超 85%：接近上限，超额后新的 Run 会被自动拒绝。' : bqNoteBase
  })
}

const bMcp = $('.b-mcp')
const mcpToggle = $<HTMLButtonElement>('#bm2-toggle')
const mcpNote = $('#bm2-note')
const mcpVers = $$<HTMLButtonElement>('.ver', bMcp ?? document)
const MCP_NOTE: Record<string, string> = {
  '1': '当前生效 v0.1.0 · zip 安装 · 按工作区生效',
  '2': '当前生效 v0.2.0 · zip 安装 · 按工作区生效',
}
let mcpVer = '2'
let mcpRollTimer = 0
const mcpOn = () => mcpToggle?.getAttribute('aria-checked') === 'true'
const mcpSelect = (v: string) => {
  mcpVer = v
  mcpVers.forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.ver === v)))
  if (mcpNote && mcpOn()) mcpNote.textContent = MCP_NOTE[v] ?? ''
}
mcpVers.forEach((btn) =>
  btn.addEventListener('click', () => {
    const v = btn.dataset.ver
    if (!bMcp || !mcpNote) return
    if (v === '3') {
      mcpSelect('1')
      if (!mcpOn()) return
      bMcp.classList.remove('roll')
      void bMcp.offsetWidth
      bMcp.classList.add('roll')
      mcpNote.textContent = '已从 v0.2.0 回滚到 v0.1.0 · 按工作区生效'
      window.clearTimeout(mcpRollTimer)
      mcpRollTimer = window.setTimeout(() => bMcp.classList.remove('roll'), 900)
    } else {
      mcpSelect(v ?? '2')
    }
  }),
)
mcpToggle?.addEventListener('click', () => {
  if (!bMcp || !mcpToggle) return
  const on = !mcpOn()
  mcpToggle.setAttribute('aria-checked', String(on))
  bMcp.classList.toggle('off', !on)
  if (mcpNote) mcpNote.textContent = on ? MCP_NOTE[mcpVer] ?? '' : '插件已停用 · 工作台不再暴露它的工具'
})

const bRoute = $('.b-route')
const brSend = $<HTMLButtonElement>('#br-send')
const brNoteText = $('#br-note-text')
if (bRoute && brSend) {
  let routeTimers: number[] = []
  brSend.addEventListener('click', () => {
    routeTimers.forEach((t) => window.clearTimeout(t))
    routeTimers = []
    bRoute.classList.remove('a-run', 'a-fail', 'b-ok')
    void bRoute.offsetWidth
    brSend.disabled = true
    if (brNoteText) brNoteText.textContent = '请求已发出 · 正在尝试 Provider A…'
    bRoute.classList.add('a-run')
    routeTimers.push(
      window.setTimeout(() => {
        bRoute.classList.remove('a-run')
        bRoute.classList.add('a-fail')
        if (brNoteText) brNoteText.textContent = 'A 超时 2.4s → 自动切到 B…'
      }, 900),
    )
    routeTimers.push(
      window.setTimeout(() => {
        bRoute.classList.add('b-ok')
        brSend.disabled = false
        if (brNoteText) brNoteText.textContent = 'A 超时 2.4s → 自动切到 B · 200 OK'
      }, 1500),
    )
  })
}

/* Bento：3D 倾斜 + 进场错峰 + 首次露面自动演示一遍 */
if (!reduceMotion && window.matchMedia('(hover: hover)').matches) {
  bCards.forEach((card) => {
    card.addEventListener('pointermove', (e) => {
      const r = card.getBoundingClientRect()
      const px = (e.clientX - r.left) / r.width - 0.5
      const py = (e.clientY - r.top) / r.height - 0.5
      card.style.setProperty('--ry', `${(px * 7).toFixed(2)}deg`)
      card.style.setProperty('--rx', `${(-py * 6).toFixed(2)}deg`)
    })
    card.addEventListener('pointerleave', () => {
      card.style.removeProperty('--rx')
      card.style.removeProperty('--ry')
    })
  })
}

const runBentoShowcase = () => {
  if (reduceMotion) return
  window.setTimeout(() => {
    if (bConfirm && !bConfirm.classList.contains('done')) bmApprove?.click()
  }, 700)
  window.setTimeout(() => citeChips[0]?.click(), 950)
  window.setTimeout(() => citeChips[1]?.click(), 1600)
  window.setTimeout(() => btReplay?.click(), 800)
  if (bqRange) {
    let v = 68
    const t = window.setInterval(() => {
      v = Math.min(92, v + 2)
      bqRange.value = String(v)
      bqRange.dispatchEvent(new Event('input', { bubbles: true }))
      if (v >= 92) window.clearInterval(t)
    }, 45)
  }
  window.setTimeout(() => {
    if (mcpVers[2] && mcpOn()) mcpVers[2].click()
  }, 1100)
  window.setTimeout(() => {
    if (brSend && !brSend.disabled) brSend.click()
  }, 650)
}

if (bentoGrid) {
  if (reduceMotion || !('IntersectionObserver' in window)) {
    bCards.forEach((c) => c.classList.add('in'))
  } else {
    const bentoIO = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (!entry.isIntersecting) continue
          bCards.forEach((c, i) => window.setTimeout(() => c.classList.add('in'), i * 80))
          runBentoShowcase()
          bentoIO.unobserve(entry.target)
        }
      },
      { threshold: 0.12 },
    )
    bentoIO.observe(bentoGrid)
  }
}

/* ---------- 插槽实验台：从货架挑插件插进槽位，预览当场变样 ---------- */
type LabSlot = 'MODEL_PROVIDER' | 'TOOL_PROVIDER' | 'CHANNEL'
interface LabPlug {
  short: string
  model?: string
  tool?: string
  toolNote?: string
  ic?: string
  channel?: string
  channelNote?: string
}
const LAB_PLUGS: Record<LabSlot, Record<string, LabPlug>> = {
  MODEL_PROVIDER: {
    qwen: { short: '通义千问', model: '通义千问 · qwen-max' },
    claude: { short: 'Claude', model: 'Claude · sonnet-5-6' },
    deepseek: { short: 'DeepSeek', model: 'DeepSeek · V3' },
  },
  TOOL_PROVIDER: {
    excel: { short: 'Excel 对账插件', tool: 'excel__diff', toolNote: 'Excel 对账插件 · 发现 3 条差异' },
    mcp: { short: 'ERP MCP Server', tool: 'erp__query_ledger', toolNote: 'ERP MCP · 读取台账 58 行' },
    sdk: { short: '自研对账插件', tool: 'finance__reconcile', toolNote: 'Python 插件 SDK · 自定义核对逻辑' },
  },
  CHANNEL: {
    web: { short: 'Web 工作台', ic: '台', channel: 'Web 工作台', channelNote: '结果直接展示在会话里' },
    wecom: { short: '企业微信', ic: '企', channel: '企业微信', channelNote: '已推送到「财务共享群」 · 刚刚' },
    feishu: { short: '飞书', ic: '飞', channel: '飞书', channelNote: '已推送到「采购协作群」 · 刚刚' },
    dingtalk: { short: '钉钉', ic: '钉', channel: '钉钉', channelNote: '已推送到「运营日报群」 · 刚刚' },
  },
}

const lab = $('#slot-lab')
if (lab) {
  const labSel: Record<LabSlot, string> = { MODEL_PROVIDER: 'qwen', TOOL_PROVIDER: 'excel', CHANNEL: 'wecom' }
  const preview = $('#lab-preview')
  const setLab = (sel: string, text: string) => $$(`[data-lab="${sel}"]`, lab).forEach((el) => (el.textContent = text))
  const renderLab = (changed?: LabSlot) => {
    const model = LAB_PLUGS.MODEL_PROVIDER[labSel.MODEL_PROVIDER]
    const tool = LAB_PLUGS.TOOL_PROVIDER[labSel.TOOL_PROVIDER]
    const channel = LAB_PLUGS.CHANNEL[labSel.CHANNEL]
    for (const slot of Object.keys(LAB_PLUGS) as LabSlot[]) {
      const cur = LAB_PLUGS[slot][labSel[slot]]
      $$(`[data-lab-cur="${slot}"]`, lab).forEach((el) => (el.textContent = cur.short))
    }
    $$<HTMLButtonElement>('.lab-plug', lab).forEach((b) =>
      b.setAttribute('aria-pressed', String(b.dataset.plugin === labSel[b.dataset.slot as LabSlot])),
    )
    setLab('model', model.model ?? '')
    setLab('tool', tool.tool ?? '')
    setLab('tool-note', tool.toolNote ?? '')
    setLab('channel-ic', channel.ic ?? '')
    setLab('channel', channel.channel ?? '')
    setLab('channel-note', channel.channelNote ?? '')
    if (preview) preview.dataset.channel = labSel.CHANNEL
    if (changed && preview) {
      const sock = lab.querySelector<HTMLElement>(`.lab-socket[data-slot="${changed}"]`)
      if (sock) {
        sock.classList.remove('snap')
        void sock.offsetWidth
        sock.classList.add('snap')
      }
      preview.classList.remove('flash')
      void preview.offsetWidth
      preview.classList.add('flash')
    }
  }
  $$<HTMLButtonElement>('.lab-plug', lab).forEach((btn) =>
    btn.addEventListener('click', () => {
      const slot = btn.dataset.slot as LabSlot
      labSel[slot] = btn.dataset.plugin ?? labSel[slot]
      renderLab(slot)
    }),
  )
  $$<HTMLButtonElement>('.lab-socket', lab).forEach((sock) =>
    sock.addEventListener('click', () => {
      const slot = sock.dataset.slot as LabSlot
      const keys = Object.keys(LAB_PLUGS[slot])
      labSel[slot] = keys[(keys.indexOf(labSel[slot]) + 1) % keys.length]
      renderLab(slot)
    }),
  )
  renderLab()
}

/* ---------- 14 槽位横向走廊：滚动驱动 + 3D 卡片翻转 ---------- */
const strip = $<HTMLElement>('#slot-strip')
const slotRow = $<HTMLElement>('#slot-row')
const stripSticky = $<HTMLElement>('.slot-strip-sticky')
const slotCards = slotRow ? $$<HTMLElement>('.slot-card', slotRow) : []
let stripTravel = 0

const layoutStrip = () => {
  if (!strip || !slotRow || !stripSticky || reduceMotion) return
  stripTravel = Math.max(0, slotRow.scrollWidth - window.innerWidth)
  strip.style.height = `${stripSticky.offsetHeight + stripTravel}px`
}

const updateStrip = () => {
  if (!strip || !slotRow || !stripSticky || reduceMotion || !slotCards.length) return
  const denom = Math.max(1, strip.offsetHeight - stripSticky.offsetHeight)
  const p = clamp(-strip.getBoundingClientRect().top / denom, 0, 1)
  const tx = p * stripTravel
  slotRow.style.transform = `translate3d(${(-tx).toFixed(1)}px, 0, 0)`
  const vw = window.innerWidth
  let nearest = 0
  let nearestD = Infinity
  slotCards.forEach((card, i) => {
    const cx = card.offsetLeft + card.offsetWidth / 2 - tx
    const d = clamp((cx - vw / 2) / (vw / 2), -1, 1)
    const ad = Math.abs(d)
    if (ad < nearestD) {
      nearestD = ad
      nearest = i
    }
    card.style.transform = `perspective(1100px) rotateY(${(-d * 16).toFixed(2)}deg) scale(${(1 - ad * 0.1).toFixed(3)})`
  })
  slotCards.forEach((c, i) => c.classList.toggle('on', i === nearest))
}

if (!reduceMotion && strip && slotRow) {
  layoutStrip()
  updateStrip()
  scrollHooks.push(updateStrip)
  window.addEventListener('resize', () => {
    layoutStrip()
    updateStrip()
  })
  window.addEventListener('load', () => {
    layoutStrip()
    updateStrip()
  })
}

/* ---------- 终端逐行浮现与复制 ---------- */
const terminal = $('.terminal')
const termBody = $('#term-body')
if (terminal && termBody) {
  if (reduceMotion || !('IntersectionObserver' in window)) termBody.classList.add('in')
  else {
    const termIO = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (entry.isIntersecting) {
            termBody.classList.add('in')
            termIO.disconnect()
          }
        }
      },
      { threshold: 0.4 },
    )
    termIO.observe(terminal)
  }
}
const copyBtn = $<HTMLButtonElement>('#copy-cmd')
copyBtn?.addEventListener('click', async () => {
  const text = copyBtn.dataset.copy ?? ''
  if (!text) return
  let ok = false
  try {
    await navigator.clipboard.writeText(text)
    ok = true
  } catch {
    const ta = document.createElement('textarea')
    ta.value = text
    ta.style.position = 'fixed'
    ta.style.opacity = '0'
    document.body.appendChild(ta)
    ta.select()
    ok = document.execCommand('copy')
    ta.remove()
  }
  copyBtn.textContent = ok ? '已复制 ✓' : '复制失败'
  copyBtn.classList.toggle('ok', ok)
  window.setTimeout(() => {
    copyBtn.textContent = '复制'
    copyBtn.classList.remove('ok')
  }, 1600)
})

/* 初次同步 */
syncScroll()
