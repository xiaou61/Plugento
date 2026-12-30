import '@fontsource-variable/space-grotesk'
import '@fontsource-variable/jetbrains-mono'
import './style.css'
import { SLOTS } from './slots'

const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches
const $ = <T extends HTMLElement>(sel: string) => document.querySelector<T>(sel)
const $$ = <T extends HTMLElement>(sel: string) => Array.from(document.querySelectorAll<T>(sel))

/* ---------- 导航、滚动进度、移动端菜单 ---------- */
const nav = $('#nav')
const progress = $('#progress')
const syncScroll = () => {
  nav?.classList.toggle('scrolled', window.scrollY > 24)
  if (progress) {
    const max = document.documentElement.scrollHeight - window.innerHeight
    progress.style.transform = `scaleX(${max > 0 ? Math.min(1, window.scrollY / max) : 0})`
  }
}
window.addEventListener('scroll', syncScroll, { passive: true })
syncScroll()

const navToggle = $('#nav-toggle')
const mobileMenu = $('#mobile-menu')
const setMenu = (open: boolean) => {
  if (!mobileMenu || !navToggle) return
  mobileMenu.hidden = !open
  navToggle.setAttribute('aria-expanded', String(open))
  navToggle.classList.toggle('open', open)
  document.body.classList.toggle('menu-open', open)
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
    { rootMargin: '0px 0px -8% 0px', threshold: 0.12 },
  )
  revealEls.forEach((el) => revealIO.observe(el))
}

/* ---------- 受控调用链：光点沿五步循环 ---------- */
const pipeline = $('.pipeline')
const pSteps = $$('.p-step')
const runner = $('.p-runner')
let pipeIdx = -1
let pipeTimer = 0
const setStep = (i: number) => {
  pipeIdx = i
  pSteps.forEach((s, k) => s.classList.toggle('active', k === i))
  const step = pSteps[i]
  if (step && runner) runner.style.transform = `translateX(${step.offsetLeft + 5}px)`
}
if (pipeline && pSteps.length) {
  if (reduceMotion) {
    pSteps.forEach((s) => s.classList.add('active'))
  } else {
    const cycle = () => setStep((pipeIdx + 1) % pSteps.length)
    const pipeIO = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (entry.isIntersecting) {
            if (!pipeTimer) {
              cycle()
              pipeTimer = window.setInterval(cycle, 1700)
            }
          } else if (pipeTimer) {
            clearInterval(pipeTimer)
            pipeTimer = 0
          }
        }
      },
      { threshold: 0.3 },
    )
    pipeIO.observe(pipeline)
    window.addEventListener('resize', () => {
      if (pipeIdx >= 0 && pSteps[pipeIdx] && runner) runner.style.transform = `translateX(${pSteps[pipeIdx].offsetLeft + 5}px)`
    })
  }
}

/* ---------- 确认卡交互演示 ---------- */
const demoCard = $('#demo-card')
if (demoCard) {
  const approveBtn = demoCard.querySelector<HTMLButtonElement>('[data-action="approve"]')!
  const denyBtn = demoCard.querySelector<HTMLButtonElement>('[data-action="deny"]')!
  const resetBtn = demoCard.querySelector<HTMLButtonElement>('[data-action="reset"]')!
  const stepsEl = demoCard.querySelector<HTMLOListElement>('.dc-steps')!
  const stepItems = Array.from(stepsEl.querySelectorAll<HTMLLIElement>('li'))
  const resultEl = demoCard.querySelector<HTMLDivElement>('.dc-result')!
  let timers: number[] = []
  const clearTimers = () => {
    timers.forEach((t) => clearTimeout(t))
    timers = []
  }
  const reset = () => {
    clearTimers()
    demoCard.dataset.state = 'idle'
    approveBtn.disabled = false
    denyBtn.disabled = false
    stepsEl.hidden = true
    stepItems.forEach((li) => li.classList.remove('active', 'done'))
    resultEl.hidden = true
    resultEl.className = 'dc-result'
    resultEl.textContent = ''
    resetBtn.hidden = true
  }
  approveBtn.addEventListener('click', () => {
    clearTimers()
    demoCard.dataset.state = 'running'
    approveBtn.disabled = true
    denyBtn.disabled = true
    resultEl.hidden = true
    resetBtn.hidden = true
    stepsEl.hidden = false
    stepItems.forEach((li) => li.classList.remove('active', 'done'))
    stepItems.forEach((li, i) => {
      timers.push(
        window.setTimeout(() => {
          stepItems.forEach((x) => x.classList.remove('active'))
          li.classList.add('active')
        }, i * 420),
      )
      timers.push(
        window.setTimeout(() => {
          li.classList.remove('active')
          li.classList.add('done')
        }, i * 420 + 300),
      )
    })
    const end = stepItems.length * 420
    timers.push(
      window.setTimeout(() => {
        demoCard.dataset.state = 'approved'
        resultEl.className = 'dc-result ok'
        resultEl.textContent = '已执行 · 3 条差异写入 差异表.xlsx · 产物已登记 · 操作已写入审计'
        resultEl.hidden = false
        resetBtn.hidden = false
      }, end),
    )
  })
  denyBtn.addEventListener('click', () => {
    clearTimers()
    demoCard.dataset.state = 'denied'
    approveBtn.disabled = false
    denyBtn.disabled = true
    stepsEl.hidden = true
    resultEl.className = 'dc-result warn'
    resultEl.textContent = '已拒绝 · 文件没有被修改 · 拒绝已记录到审计'
    resultEl.hidden = false
    resetBtn.hidden = false
  })
  resetBtn.addEventListener('click', reset)
}

/* ---------- 工作台截图：指针 3D 倾斜与高光 ---------- */
const stage = $('.stage')
const tiltCard = $('#tilt-card')
if (stage && tiltCard && !reduceMotion && window.matchMedia('(hover: hover)').matches) {
  stage.addEventListener('pointermove', (e) => {
    const r = tiltCard.getBoundingClientRect()
    const px = (e.clientX - r.left) / r.width - 0.5
    const py = (e.clientY - r.top) / r.height - 0.5
    tiltCard.style.setProperty('--ry', `${(px * 6).toFixed(2)}deg`)
    tiltCard.style.setProperty('--rx', `${(-py * 5).toFixed(2)}deg`)
    tiltCard.style.setProperty('--gx', `${((px + 0.5) * 100).toFixed(1)}%`)
    tiltCard.style.setProperty('--gy', `${((py + 0.5) * 100).toFixed(1)}%`)
  })
  stage.addEventListener('pointerleave', () => {
    tiltCard.style.setProperty('--ry', '0deg')
    tiltCard.style.setProperty('--rx', '0deg')
  })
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

/* ---------- Hero 3D 场景（WebGL 不可用时由 CSS 兜底） ---------- */
const canvas = $<HTMLCanvasElement>('#kernel-canvas')
const hero = $('.hero')
const tip = $('#slot-tip')
if (canvas && hero) {
  const tipEn = tip?.querySelector<HTMLElement>('.tip-en')
  const tipZh = tip?.querySelector<HTMLElement>('.tip-zh')
  let lastTip: string | null = null
  import('./scene')
    .then(({ initKernelScene }) => {
      try {
        initKernelScene(canvas, {
          reduceMotion,
          onHover: (h) => {
            if (!tip || !tipEn || !tipZh) return
            if (h) {
              tipEn.textContent = h.en
              tipZh.textContent = h.zh
              if (lastTip !== h.en) {
                tip.classList.remove('show')
                void tip.offsetWidth
                tip.classList.add('show')
                lastTip = h.en
              }
              const tw = tip.offsetWidth
              const th = tip.offsetHeight
              const x = Math.min(window.innerWidth - tw - 12, h.x + 16)
              const y = Math.max(12, h.y - th - 14)
              tip.style.transform = `translate(${x}px, ${y}px)`
            } else if (lastTip !== null) {
              tip.classList.remove('show')
              lastTip = null
            }
          },
        })
      } catch {
        hero.classList.add('no-webgl')
      }
    })
    .catch(() => hero.classList.add('no-webgl'))
}
