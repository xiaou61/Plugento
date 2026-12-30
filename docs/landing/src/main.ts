import '@fontsource-variable/space-grotesk'
import '@fontsource-variable/jetbrains-mono'
import './style.css'
import { SLOTS } from './slots'

const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches
const $ = <T extends Element = HTMLElement>(sel: string, root: ParentNode = document) => root.querySelector<T>(sel)
const $$ = <T extends HTMLElement = HTMLElement>(sel: string, root: ParentNode = document) => Array.from(root.querySelectorAll<T>(sel))
const esc = (s: string) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')

/* ---------- 导航、滚动进度、移动端菜单 ---------- */
const nav = $('#nav')
const progress = $('#progress')
const syncScroll = () => {
  nav?.classList.toggle('scrolled', window.scrollY > 16)
  if (progress) {
    const max = document.documentElement.scrollHeight - window.innerHeight
    progress.style.transform = `scaleX(${max > 0 ? Math.min(1, window.scrollY / max) : 0})`
  }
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
syncScroll()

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

/* ---------- Hero：磁吸微内核（含连线电流与内核状态轮播） ---------- */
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

    // 沿同一条连线流动的「电流」脉冲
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

/* ---------- 界面剧场：自动播放的产品电影（四套剧本可换） ---------- */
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
const tStage = $<HTMLElement>('#theater-stage')
const wb = $<HTMLElement>('#wb')
const wbChat = $<HTMLElement>('.wb-chat')
const wcApprove = $<HTMLElement>('#wc-approve')
const wbSpot = $<HTMLElement>('#wb-spot')
const wbTools = $('#wb-tools')
const thSteps = $$<HTMLElement>('#th-steps li')
const thBar = $<HTMLElement>('#th-progress-bar')
const thPause = $<HTMLButtonElement>('#th-pause')
const thReplay = $<HTMLButtonElement>('#th-replay')
const thScBtns = $$<HTMLButtonElement>('.th-sc')
const CHAPTER_MS = 4200

let thStep = 0
let thSub = 0
let thPlaying = true
let thVisible = false
let thRaf = 0
let thLastTs = 0
let thSpotStep = -1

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

const focusTargets = (step: number): HTMLElement[] => {
  if (!tStage) return []
  const q = (s: string) => $$<HTMLElement>(s, tStage).filter((e) => e.getClientRects().length > 0)
  if (step === 0) return q('.wb-files, .wb-msg')
  if (step === 1) return q('.wb-tools')
  if (step === 2) return q('.wb-confirm')
  const art = q('#wb-art-file, #wb-trace')
  return art.length ? art : q('.wb-reply')
}

/* 聚光：围住当前章节的主角，其余部分轻虚化 */
const positionSpot = (step: number) => {
  if (!wb || !wbSpot) return
  const els = focusTargets(step)
  if (!els.length) {
    wbSpot.classList.remove('on')
    return
  }
  const base = wb.getBoundingClientRect()
  let l = Infinity
  let t = Infinity
  let r = -Infinity
  let b = -Infinity
  for (const el of els) {
    const rc = el.getBoundingClientRect()
    l = Math.min(l, rc.left)
    t = Math.min(t, rc.top)
    r = Math.max(r, rc.right)
    b = Math.max(b, rc.bottom)
  }
  const pad = 7
  wbSpot.style.left = `${Math.max(0, l - base.left - pad)}px`
  wbSpot.style.top = `${Math.max(0, t - base.top - pad)}px`
  wbSpot.style.width = `${Math.min(base.width, r - l + pad * 2)}px`
  wbSpot.style.height = `${Math.min(base.height, b - t + pad * 2)}px`
  wbSpot.classList.add('on')
}

const applyTheater = (step: number, sub: number) => {
  if (!tStage) return
  tStage.dataset.step = String(step)
  thSteps.forEach((li) => {
    const on = Number(li.dataset.th) === step
    li.classList.toggle('active', on)
    const btn = li.querySelector('.th-step')
    if (on) btn?.setAttribute('aria-current', 'step')
    else btn?.removeAttribute('aria-current')
  })
  if (thBar) thBar.style.transform = `scaleX(${Math.min(1, Math.max(0, (step + sub) / 4)).toFixed(3)})`
  $$<HTMLElement>('[data-th]', tStage).forEach((el) => {
    el.classList.toggle('on', Number(el.dataset.th) <= step)
  })
  const clicked = step > 2 || (step === 2 && sub >= 0.5)
  tStage.classList.toggle('clicked', clicked)
  if (wbChat && wcApprove) {
    if (step === 2 && thSpotStep !== 2) {
      const c = wbChat.getBoundingClientRect()
      const a = wcApprove.getBoundingClientRect()
      tStage.style.setProperty('--cx', `${Math.round(a.left - c.left + a.width * 0.6)}px`)
      tStage.style.setProperty('--cy', `${Math.round(a.top - c.top + a.height * 0.55)}px`)
    } else if (step !== 2 && thSpotStep === 2) {
      tStage.style.setProperty('--cx', '86%')
      tStage.style.setProperty('--cy', '86%')
    }
  }
  if (step !== thSpotStep) {
    thSpotStep = step
    positionSpot(step)
  }
}

const thTick = (ts: number) => {
  thRaf = 0
  if (!thVisible || !thPlaying) {
    thLastTs = 0
    return
  }
  if (!thLastTs) thLastTs = ts
  const dt = Math.min(120, ts - thLastTs)
  thLastTs = ts
  thSub += dt / CHAPTER_MS
  while (thSub >= 1) {
    thSub -= 1
    thStep = (thStep + 1) % 4
    thSpotStep = -1
  }
  applyTheater(thStep, thSub)
  thRaf = window.requestAnimationFrame(thTick)
}

const kickTheater = () => {
  if (reduceMotion || thRaf || !thVisible || !thPlaying) return
  thLastTs = 0
  thRaf = window.requestAnimationFrame(thTick)
}

const setPlaying = (on: boolean) => {
  thPlaying = on
  if (thPause) {
    thPause.textContent = on ? '暂停' : '继续'
    thPause.setAttribute('aria-label', on ? '暂停播放' : '继续播放')
  }
  if (on) {
    kickTheater()
  } else if (thRaf) {
    window.cancelAnimationFrame(thRaf)
    thRaf = 0
  }
}

let thScene = 'finance'

const selectScene = (key: string) => {
  const scene = SCENES[key]
  if (!scene || !tStage) return
  thScene = key
  thScBtns.forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.scenario === key)))
  applyScene(scene)
  if (wb) {
    wb.classList.remove('swap')
    void wb.offsetWidth
    wb.classList.add('swap')
  }
  thStep = 0
  thSub = 0
  thSpotStep = -1
  if (reduceMotion) {
    applyTheater(3, 1)
    window.requestAnimationFrame(() => positionSpot(3))
    return
  }
  setPlaying(true)
  applyTheater(0, 0)
  window.requestAnimationFrame(() => positionSpot(0))
  kickTheater()
}

if (theater && tStage) {
  wbChat?.addEventListener('animationend', (e) => {
    if (e.target === wbChat) wb?.classList.remove('swap')
  })

  thSteps.forEach((li, i) => {
    li.querySelector<HTMLButtonElement>('.th-step')?.addEventListener('click', () => {
      thStep = i
      thSub = 0
      thSpotStep = -1
      if (reduceMotion) {
        applyTheater(i, 0)
        return
      }
      setPlaying(true)
      applyTheater(thStep, thSub)
      kickTheater()
    })
  })
  thPause?.addEventListener('click', () => setPlaying(!thPlaying))
  thReplay?.addEventListener('click', () => {
    thStep = 0
    thSub = 0
    thSpotStep = -1
    if (reduceMotion) {
      applyTheater(3, 1)
      return
    }
    setPlaying(true)
    applyTheater(0, 0)
    kickTheater()
  })
  thScBtns.forEach((btn) => btn.addEventListener('click', () => selectScene(btn.dataset.scenario ?? '')))
  window.addEventListener('resize', () => positionSpot(thStep))

  if (reduceMotion) {
    applyTheater(3, 1)
    $$('[data-th]', tStage).forEach((el) => el.classList.add('on'))
  } else {
    applyTheater(0, 0)
    if ('IntersectionObserver' in window) {
      const thIO = new IntersectionObserver(
        (entries) => {
          for (const entry of entries) {
            thVisible = entry.isIntersecting
            if (thVisible) kickTheater()
          }
        },
        { threshold: 0.35 },
      )
      thIO.observe(tStage)
    } else {
      thVisible = true
      kickTheater()
    }
  }
  // 保持当前场景状态（初始 HTML 即财务对账）
  void thScene
}

/* ---------- 能玩的 Bento：卡片小机关 ---------- */
const bConfirm = $('.b-confirm')
const bmApprove = $<HTMLButtonElement>('#bm-approve')
bmApprove?.addEventListener('click', () => {
  const on = bConfirm?.classList.toggle('done') ?? false
  bmApprove.setAttribute('aria-pressed', String(on))
  bmApprove.textContent = on ? '已执行 ✓' : '同意并执行'
})

const bCite = $('.b-cite')
if (bCite) {
  const chips = $$<HTMLButtonElement>('.bm-chip', bCite)
  chips.forEach((chip) => {
    chip.addEventListener('click', () => {
      const which = chip.classList.contains('c1') ? '1' : '2'
      const next = bCite.dataset.active === which ? '' : which
      bCite.dataset.active = next
      chips.forEach((c) => c.setAttribute('aria-pressed', String(c === chip && next === which)))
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
if (bQuota && bqRange) {
  const bqFill = $('#bq-fill')
  const bqVal = $('#bq-val')
  const bqNote = $('#bq-note')
  const noteBase = bqNote?.textContent ?? ''
  bqRange.addEventListener('input', () => {
    const v = Number(bqRange.value)
    bqFill?.style.setProperty('--w', `${v}%`)
    if (bqVal) bqVal.textContent = `${v}%`
    const over = v >= 85
    bQuota.classList.toggle('over', over)
    if (bqNote) bqNote.textContent = over ? '已超 85%：接近上限，超额后新的 Run 会被自动拒绝。' : noteBase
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
    setLab('summary', `${model.short} · ${tool.short} · ${channel.short}`)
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

/* ---------- 槽位浏览器 ---------- */
const slotTabs = $$<HTMLButtonElement>('.slot-tab')
const slotPanel = $('#slot-panel')
const selectSlot = (en: string) => {
  const info = SLOTS[en]
  if (!info || !slotPanel) return
  slotTabs.forEach((t) => {
    const on = t.dataset.slot === en
    t.setAttribute('aria-selected', String(on))
    t.tabIndex = on ? 0 : -1
  })
  slotPanel.setAttribute('aria-labelledby', `tab-${en}`)
  const enEl = slotPanel.querySelector('.sp-en')
  const zhEl = slotPanel.querySelector('.sp-zh')
  const descEl = slotPanel.querySelector('.sp-desc')
  const metaEls = slotPanel.querySelectorAll('.sp-meta dd')
  if (enEl) enEl.textContent = en
  if (zhEl) zhEl.textContent = info.zh
  if (descEl) descEl.textContent = info.desc
  if (metaEls[0]) metaEls[0].textContent = info.defaultImpl
  if (metaEls[1]) {
    metaEls[1].textContent = ''
    for (const alt of info.alt) {
      const chip = document.createElement('span')
      chip.textContent = alt
      metaEls[1].appendChild(chip)
    }
  }
  slotPanel.classList.remove('swap')
  void slotPanel.offsetWidth
  slotPanel.classList.add('swap')
}
slotTabs.forEach((tab, i) => {
  tab.addEventListener('click', () => selectSlot(tab.dataset.slot!))
  tab.addEventListener('keydown', (e) => {
    let next: HTMLButtonElement | undefined
    if (e.key === 'ArrowDown' || e.key === 'ArrowRight') next = slotTabs[(i + 1) % slotTabs.length]
    else if (e.key === 'ArrowUp' || e.key === 'ArrowLeft') next = slotTabs[(i - 1 + slotTabs.length) % slotTabs.length]
    if (next) {
      e.preventDefault()
      next.focus()
      selectSlot(next.dataset.slot!)
    }
  })
})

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
