import '@fontsource-variable/space-grotesk'
import '@fontsource-variable/jetbrains-mono'
import './style.css'
import { SLOTS } from './slots'

const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches
const $ = <T extends Element = HTMLElement>(sel: string) => document.querySelector<T>(sel)
const $$ = <T extends HTMLElement>(sel: string, root: ParentNode = document) => Array.from(root.querySelectorAll<T>(sel))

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
      updateTheater()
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

/* ---------- Hero：磁吸微内核 ---------- */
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

  for (const mod of mods) {
    const x = Number(mod.dataset.x)
    const y = Number(mod.dataset.y)
    const dx = x - CX
    const dy = y - CY
    const r = Math.hypot(dx, dy) || 1
    const ux = dx / r
    const uy = dy / r
    const line = document.createElementNS(NS, 'line')
    line.setAttribute('x1', String(CX + ux * 84))
    line.setAttribute('y1', String(CY + uy * 84))
    line.setAttribute('x2', String(x - ux * 44))
    line.setAttribute('y2', String(y - uy * 44))
    linksSvg.appendChild(line)
    const len = Math.hypot(x - 40 * ux - (CX + 84 * ux), y - 44 * uy - (CY + 84 * uy))
    line.style.strokeDasharray = `${len}`
    line.style.strokeDashoffset = '0'
    lineBySlot.set(mod.dataset.slot ?? '', line)
    mod.style.setProperty('--i', String(mods.indexOf(mod)))
  }

  /* 悬停 / 聚焦提示 */
  const showTip = (mod: HTMLButtonElement) => {
    const en = mod.dataset.slot ?? ''
    const info = SLOTS[en]
    if (!info || !tip) return
    tip.querySelector('.tip-en')!.textContent = en
    tip.querySelector('.tip-zh')!.textContent = info.zh
    const sx = stage.clientWidth / 600
    const w = tip.offsetWidth
    let left = (Number(mod.dataset.x) * sx) - w / 2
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
        if (reduceMotion) return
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

/* ---------- 界面剧场：滚动驱动 4 步（窄屏自动播放，减弱动效静态） ---------- */
const track = $<HTMLElement>('#theater-track')
const tStage = $<HTMLElement>('#theater-stage')
const thSteps = $$<HTMLElement>('#th-steps li')
const thBar = $<HTMLElement>('#th-progress-bar')
const wbChat = $<HTMLElement>('.wb-chat')
const wcApprove = $<HTMLElement>('#wc-approve')
const narrowMQ = window.matchMedia('(max-width: 820px)')
let thLastStep = -1
let thLastClicked: boolean | null = null
let thAutoplay = 0

function applyTheater(step: number, sub: number, progressRatio: number) {
  if (!tStage) return
  tStage.dataset.step = String(step)
  thSteps.forEach((li) => li.classList.toggle('active', Number(li.dataset.th) === step))
  if (thBar) thBar.style.transform = `scaleX(${Math.min(1, Math.max(0, progressRatio)).toFixed(3)})`
  $$('[data-th]', tStage).forEach((el) => {
    el.classList.toggle('on', Number((el as HTMLElement).dataset.th) <= step)
  })
  const clicked = step > 2 || (step === 2 && sub > 0.45)
  if (thLastStep !== step || thLastClicked !== clicked) {
    if (step === 2 && wbChat && wcApprove) {
      const c = wbChat.getBoundingClientRect()
      const a = wcApprove.getBoundingClientRect()
      tStage.style.setProperty('--cx', `${Math.round(a.left - c.left + a.width * 0.6)}px`)
      tStage.style.setProperty('--cy', `${Math.round(a.top - c.top + a.height * 0.55)}px`)
    } else if (step !== 2) {
      tStage.style.setProperty('--cx', '86%')
      tStage.style.setProperty('--cy', '86%')
    }
    thLastStep = step
    thLastClicked = clicked
  }
  tStage.classList.toggle('clicked', clicked)
}

function updateTheater() {
  if (!track || !tStage || reduceMotion || narrowMQ.matches) return
  const sticky = track.querySelector<HTMLElement>('.theater-sticky')
  if (!sticky) return
  const rect = track.getBoundingClientRect()
  const denom = Math.max(1, track.offsetHeight - sticky.offsetHeight)
  const p = Math.min(1, Math.max(0, -rect.top / denom))
  const fp = p * 4
  let step = Math.floor(fp)
  if (step > 3) step = 3
  const sub = fp - step
  applyTheater(step, sub, p)
}

if (track && tStage) {
  if (reduceMotion) {
    $$('[data-th]', tStage).forEach((el) => el.classList.add('on'))
    tStage.dataset.step = '3'
    tStage.classList.add('clicked')
    thSteps.forEach((li) => li.classList.add('active'))
  } else {
    const startAutoplay = () => {
      if (thAutoplay) return
      let step = 0
      applyTheater(0, 0, 0.02)
      thAutoplay = window.setInterval(() => {
        step = (step + 1) % 4
        applyTheater(step, step === 2 ? 0.7 : step / 4, (step + 0.5) / 4)
      }, 1700)
    }
    const stopAutoplay = () => {
      if (thAutoplay) {
        clearInterval(thAutoplay)
        thAutoplay = 0
      }
    }
    const syncMode = () => {
      stopAutoplay()
      thLastStep = -1
      thLastClicked = null
      if (narrowMQ.matches) {
        applyTheater(0, 0, 0)
      } else {
        updateTheater()
      }
    }
    narrowMQ.addEventListener?.('change', syncMode)
    const thIO = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (!narrowMQ.matches) continue
          if (entry.isIntersecting) startAutoplay()
          else stopAutoplay()
        }
      },
      { threshold: 0.2 },
    )
    thIO.observe(tStage)
    syncMode()
    window.addEventListener('resize', updateTheater)
    window.addEventListener('scroll', updateTheater, { passive: true })
  }
}

/* ---------- Bento：进入视口才开始播放小机关 ---------- */
const bentoGrid = $('#bento-grid')
if (bentoGrid) {
  if (reduceMotion) {
    bentoGrid.classList.add('playing')
  } else {
    const bentoIO = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) bentoGrid.classList.toggle('playing', entry.isIntersecting)
      },
      { threshold: 0.12 },
    )
    bentoIO.observe(bentoGrid)
  }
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
