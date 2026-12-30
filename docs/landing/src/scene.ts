import * as THREE from 'three'
import { SLOTS } from './slots'

// Hero 3D 场景：中心光核（微内核）+ 3 条倾斜轨道上的 14 个插件节点，节点通过连线向内核回传光点；
// 指针移动产生视差，悬停节点显示槽位名，滚动时镜头轻微推近。所有交互在 WebGL 不可用时由 CSS 兜底。
export interface SceneHover {
  en: string
  zh: string
  x: number
  y: number
}

export interface KernelSceneOptions {
  onHover: (hover: SceneHover | null) => void
  reduceMotion: boolean
}

interface Satellite {
  mesh: THREE.Mesh
  glow: THREE.Sprite
  packet: THREE.Sprite
  local: THREE.Vector3
  phase: number
  speed: number
  en: string
  baseColor: THREE.Color
}

interface Ring {
  spinner: THREE.Group
  speed: number
}

function glowTexture(r: number, g: number, b: number): THREE.CanvasTexture {
  const size = 128
  const c = document.createElement('canvas')
  c.width = c.height = size
  const ctx = c.getContext('2d')!
  const grad = ctx.createRadialGradient(size / 2, size / 2, 0, size / 2, size / 2, size / 2)
  grad.addColorStop(0, `rgba(${r},${g},${b},1)`)
  grad.addColorStop(0.35, `rgba(${r},${g},${b},0.4)`)
  grad.addColorStop(1, `rgba(${r},${g},${b},0)`)
  ctx.fillStyle = grad
  ctx.fillRect(0, 0, size, size)
  const tex = new THREE.CanvasTexture(c)
  tex.colorSpace = THREE.SRGBColorSpace
  return tex
}

export function initKernelScene(canvas: HTMLCanvasElement, opts: KernelSceneOptions): () => void {
  const renderer = new THREE.WebGLRenderer({ canvas, alpha: true, antialias: true, powerPreference: 'high-performance' })
  renderer.setClearColor(0x000000, 0)

  const scene = new THREE.Scene()
  const camera = new THREE.PerspectiveCamera(38, 1, 0.1, 90)
  camera.position.set(0, 0.4, 11)

  const system = new THREE.Group()
  scene.add(system)

  // 光核
  const coreMat = new THREE.ShaderMaterial({
    transparent: true,
    depthWrite: false,
    blending: THREE.AdditiveBlending,
    uniforms: {
      uBase: { value: new THREE.Color('#16327a') },
      uEdge: { value: new THREE.Color('#9ad9ff') },
      uTime: { value: 0 },
    },
    vertexShader: /* glsl */ `
      uniform float uTime;
      varying vec3 vNormal;
      varying vec3 vView;
      void main() {
        vec3 p = position;
        p += normal * sin(p.y * 3.2 + uTime * 1.3) * 0.05;
        vec4 mv = modelViewMatrix * vec4(p, 1.0);
        vNormal = normalize(normalMatrix * normal);
        vView = normalize(-mv.xyz);
        gl_Position = projectionMatrix * mv;
      }
    `,
    fragmentShader: /* glsl */ `
      uniform vec3 uBase;
      uniform vec3 uEdge;
      varying vec3 vNormal;
      varying vec3 vView;
      void main() {
        float fres = pow(1.0 - abs(dot(normalize(vNormal), normalize(vView))), 1.8);
        vec3 col = mix(uBase, uEdge, fres);
        gl_FragColor = vec4(col, 0.2 + fres * 0.85);
      }
    `,
  })
  const coreMesh = new THREE.Mesh(new THREE.IcosahedronGeometry(0.92, 4), coreMat)
  system.add(coreMesh)

  const coreWire = new THREE.LineSegments(
    new THREE.EdgesGeometry(new THREE.IcosahedronGeometry(1.52, 1)),
    new THREE.LineBasicMaterial({ color: 0x5c8aff, transparent: true, opacity: 0.5, blending: THREE.AdditiveBlending, depthWrite: false }),
  )
  system.add(coreWire)

  const halo = new THREE.Sprite(
    new THREE.SpriteMaterial({ map: glowTexture(70, 118, 255), transparent: true, opacity: 0.8, blending: THREE.AdditiveBlending, depthWrite: false }),
  )
  halo.scale.setScalar(6.0)
  system.add(halo)

  const spark = new THREE.Sprite(
    new THREE.SpriteMaterial({ map: glowTexture(196, 236, 255), transparent: true, opacity: 0.95, blending: THREE.AdditiveBlending, depthWrite: false }),
  )
  spark.scale.setScalar(1.05)
  system.add(spark)

  // 轨道与 14 个插件节点
  const ringDefs = [
    { radius: 2.7, tilt: [0.46, 0, 0.18] as const, count: 5, speed: 0.2, offset: 0.2 },
    { radius: 3.75, tilt: [-0.34, 0.42, -0.22] as const, count: 5, speed: -0.14, offset: 1.1 },
    { radius: 4.8, tilt: [0.18, -0.3, 0.52] as const, count: 4, speed: 0.1, offset: 0.6 },
  ]
  const names = Object.keys(SLOTS)
  const rings: Ring[] = []
  const satellites: Satellite[] = []
  const satGlowTex = glowTexture(120, 180, 255)
  const packetTex = glowTexture(196, 240, 255)
  let nameIndex = 0

  for (const def of ringDefs) {
    const ring = new THREE.Group()
    ring.rotation.set(def.tilt[0], def.tilt[1], def.tilt[2])
    system.add(ring)
    const spinner = new THREE.Group()
    ring.add(spinner)
    rings.push({ spinner, speed: def.speed })

    const circlePts: THREE.Vector3[] = []
    for (let i = 0; i < 96; i++) {
      const a = (i / 96) * Math.PI * 2
      circlePts.push(new THREE.Vector3(Math.cos(a) * def.radius, 0, Math.sin(a) * def.radius))
    }
    spinner.add(
      new THREE.LineLoop(
        new THREE.BufferGeometry().setFromPoints(circlePts),
        new THREE.LineBasicMaterial({ color: 0x3f5fd6, transparent: true, opacity: 0.26, blending: THREE.AdditiveBlending, depthWrite: false }),
      ),
    )

    for (let i = 0; i < def.count; i++) {
      const en = names[nameIndex++]
      const angle = (i / def.count) * Math.PI * 2 + def.offset
      const local = new THREE.Vector3(Math.cos(angle) * def.radius, 0, Math.sin(angle) * def.radius)
      const color = new THREE.Color(i % 2 === 0 ? '#a9c8ff' : '#8fe8ff')

      const mesh = new THREE.Mesh(
        new THREE.OctahedronGeometry(0.115, 0),
        new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0.96 }),
      )
      mesh.position.copy(local)
      mesh.userData.en = en
      spinner.add(mesh)

      const glow = new THREE.Sprite(
        new THREE.SpriteMaterial({ map: satGlowTex, transparent: true, opacity: 0.55, blending: THREE.AdditiveBlending, depthWrite: false }),
      )
      glow.position.copy(local)
      glow.scale.setScalar(0.7)
      spinner.add(glow)

      spinner.add(
        new THREE.Line(
          new THREE.BufferGeometry().setFromPoints([new THREE.Vector3(0, 0, 0), local.clone()]),
          new THREE.LineBasicMaterial({ color: 0x4d7dff, transparent: true, opacity: 0.18, blending: THREE.AdditiveBlending, depthWrite: false }),
        ),
      )

      const packet = new THREE.Sprite(
        new THREE.SpriteMaterial({ map: packetTex, transparent: true, opacity: 0.9, blending: THREE.AdditiveBlending, depthWrite: false }),
      )
      packet.scale.setScalar(0.3)
      packet.position.copy(local)
      spinner.add(packet)

      satellites.push({ mesh, glow, packet, local, phase: Math.random(), speed: 0.2 + Math.random() * 0.16, en, baseColor: color })
    }
  }

  // 星尘
  const DUST = 560
  const dustPositions = new Float32Array(DUST * 3)
  for (let i = 0; i < DUST; i++) {
    const dir = new THREE.Vector3().randomDirection()
    const radius = 6.5 + Math.random() * 13
    dustPositions[i * 3] = dir.x * radius
    dustPositions[i * 3 + 1] = dir.y * radius * 0.62
    dustPositions[i * 3 + 2] = dir.z * radius
  }
  const dustGeo = new THREE.BufferGeometry()
  dustGeo.setAttribute('position', new THREE.BufferAttribute(dustPositions, 3))
  const dust = new THREE.Points(
    dustGeo,
    new THREE.PointsMaterial({ color: 0x6f8cff, size: 0.06, transparent: true, opacity: 0.5, blending: THREE.AdditiveBlending, depthWrite: false, sizeAttenuation: true }),
  )
  scene.add(dust)

  // 状态
  const raycaster = new THREE.Raycaster()
  const ndc = new THREE.Vector2(2, 2)
  let pointerClient = { x: 0, y: 0 }
  let pointerInside = false
  let hovered: Satellite | null = null
  let targetTiltX = 0
  let targetTiltY = 0
  let tiltX = 0
  let tiltY = 0
  let spin = 0
  let elapsed = 0
  let scrollP = 0
  let running = false
  let raf = 0
  let lastTime = 0

  const setHover = (sat: Satellite | null) => {
    if (hovered === sat) {
      if (sat) opts.onHover({ en: sat.en, zh: SLOTS[sat.en].zh, x: pointerClient.x, y: pointerClient.y })
      return
    }
    hovered = sat
    if (sat) opts.onHover({ en: sat.en, zh: SLOTS[sat.en].zh, x: pointerClient.x, y: pointerClient.y })
    else opts.onHover(null)
  }

  const onPointerMove = (e: PointerEvent) => {
    if (e.pointerType === 'touch') return
    const rect = canvas.getBoundingClientRect()
    if (rect.width === 0 || rect.height === 0) return
    ndc.x = ((e.clientX - rect.left) / rect.width) * 2 - 1
    ndc.y = -(((e.clientY - rect.top) / rect.height) * 2 - 1)
    pointerClient = { x: e.clientX, y: e.clientY }
    pointerInside = e.clientX >= rect.left && e.clientX <= rect.right && e.clientY >= rect.top && e.clientY <= rect.bottom
    targetTiltY = pointerInside ? ndc.x * 0.26 : 0
    targetTiltX = pointerInside ? ndc.y * 0.16 : 0
  }
  const onPointerLeave = () => {
    pointerInside = false
    targetTiltX = 0
    targetTiltY = 0
    setHover(null)
  }
  const onScroll = () => {
    scrollP = Math.min(1, Math.max(0, window.scrollY / Math.max(1, window.innerHeight)))
  }

  const resize = () => {
    const host = canvas.parentElement
    if (!host) return
    const w = host.clientWidth
    const h = host.clientHeight
    if (w === 0 || h === 0) return
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2))
    renderer.setSize(w, h, false)
    camera.aspect = w / h
    camera.updateProjectionMatrix()
    if (!running) renderer.render(scene, camera)
  }

  const applyFrame = (dt: number, t: number) => {
    elapsed = t

    // 指针视差与滚动推近
    const k = Math.min(1, dt * 3.2)
    tiltX += (targetTiltX - tiltX) * k
    tiltY += (targetTiltY - tiltY) * k
    spin += dt * 0.045
    system.rotation.x = tiltX
    system.rotation.y = spin + tiltY

    camera.position.z = 11 - scrollP * 2.6
    camera.position.y = 0.4 + scrollP * 0.9
    camera.position.x = tiltY * 1.4
    camera.lookAt(0, 0, 0)

    coreMat.uniforms.uTime.value = t
    coreMesh.rotation.y = t * 0.12
    coreMesh.rotation.x = t * 0.06
    coreWire.rotation.y = -t * 0.08
    coreWire.rotation.z = t * 0.05
    const breathe = 1 + Math.sin(t * 1.1) * 0.04
    halo.scale.setScalar(6.0 * breathe)
    spark.scale.setScalar(1.05 * (1 + Math.sin(t * 2.1) * 0.08))

    for (const ring of rings) ring.spinner.rotation.y += ring.speed * dt

    for (const sat of satellites) {
      const progress = (elapsed * sat.speed + sat.phase) % 1
      const rest = 1 - progress
      sat.packet.position.set(sat.local.x * rest, sat.local.y * rest, sat.local.z * rest)
      ;(sat.packet.material as THREE.SpriteMaterial).opacity = Math.sin(Math.PI * progress) * 0.85

      const isHovered = hovered === sat
      const targetScale = isHovered ? 2.4 : 1
      const s = sat.mesh.scale.x + (targetScale - sat.mesh.scale.x) * Math.min(1, dt * 10)
      sat.mesh.scale.setScalar(s)
      ;(sat.mesh.material as THREE.MeshBasicMaterial).color.copy(sat.baseColor).multiplyScalar(isHovered ? 1.6 : 1)
      ;(sat.glow.material as THREE.SpriteMaterial).opacity += ((isHovered ? 1 : 0.55) - (sat.glow.material as THREE.SpriteMaterial).opacity) * Math.min(1, dt * 10)
    }

    dust.rotation.y = t * 0.012
  }

  const frame = (now: number) => {
    if (!running) return
    const dt = Math.min(0.05, (now - lastTime) / 1000 || 0.016)
    lastTime = now
    applyFrame(dt, (elapsed += dt))

    if (pointerInside) {
      raycaster.setFromCamera(ndc, camera)
      const hits = raycaster.intersectObjects(
        satellites.map((s) => s.mesh),
        false,
      )
      const hit = hits[0]?.object as THREE.Mesh | undefined
      const sat = hit ? (satellites.find((s) => s.mesh === hit) ?? null) : null
      setHover(sat)
    } else if (hovered) {
      setHover(null)
    }

    renderer.render(scene, camera)
    raf = requestAnimationFrame(frame)
  }

  const start = () => {
    if (running) return
    running = true
    lastTime = performance.now()
    raf = requestAnimationFrame(frame)
  }
  const stop = () => {
    running = false
    cancelAnimationFrame(raf)
  }

  window.addEventListener('pointermove', onPointerMove, { passive: true })
  window.addEventListener('pointerleave', onPointerLeave)
  window.addEventListener('scroll', onScroll, { passive: true })
  window.addEventListener('resize', resize)
  onScroll()

  let io: IntersectionObserver | null = null
  const onVisibility = () => {
    if (document.hidden) stop()
    else if (canvas.getBoundingClientRect().bottom > 0) start()
  }

  resize()
  if (opts.reduceMotion) {
    applyFrame(0.016, 0)
    renderer.render(scene, camera)
  } else {
    io = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (entry.isIntersecting && !document.hidden) start()
          else stop()
        }
      },
      { threshold: 0.02 },
    )
    io.observe(canvas)
    document.addEventListener('visibilitychange', onVisibility)
    if (canvas.getBoundingClientRect().bottom > 0) start()
  }

  return () => {
    stop()
    io?.disconnect()
    document.removeEventListener('visibilitychange', onVisibility)
    window.removeEventListener('pointermove', onPointerMove)
    window.removeEventListener('pointerleave', onPointerLeave)
    window.removeEventListener('scroll', onScroll)
    window.removeEventListener('resize', resize)
    renderer.dispose()
  }
}
