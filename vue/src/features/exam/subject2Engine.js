export const SUBJECT2_ITEMS = Object.freeze([
  {
    key: 'REVERSE_PARKING',
    name: '倒车入库',
    subtitle: '右倒库 · 车尾入库不压角',
    badge: '必考核心',
  },
  {
    key: 'PARALLEL_PARKING',
    name: '侧方停车',
    subtitle: '一进一退 · 90 秒限时入库',
    badge: '高频易错',
  },
  {
    key: 'RIGHT_ANGLE_TURN',
    name: '直角转弯',
    subtitle: '看点打死 · 防后轮压内角',
    badge: '细节把控',
  },
  {
    key: 'S_CURVE',
    name: '曲线行驶',
    subtitle: 'S 弯走外沿 · 引擎盖追线法',
    badge: '稳速控向',
  },
])

export const CAR_SPEC = Object.freeze({
  length: 120,
  width: 54,
  wheelbase: 76,
  maxWheelAngleDeg: 34,
  maxSteerDeg: 540,
})

function degToRad(deg) {
  return (deg * Math.PI) / 180
}

function normalizeDeg(deg) {
  let d = ((deg % 360) + 360) % 360
  if (d > 180) d -= 360
  return d
}

function buildSCurveGeometry() {
  const halfWidth = 62
  const samples = 24
  const startX = 60
  const endX = 580
  const span = endX - startX
  const centerPoints = []
  const upperPoints = []
  const lowerPoints = []

  for (let i = 0; i <= samples; i += 1) {
    const t = i / samples
    const x = startX + t * span
    const phase = t * Math.PI * 2
    const y = 220 - 52 * Math.sin(phase)
    const dyDx = (-52 * (Math.PI * 2) / span) * Math.cos(phase)
    const normLen = Math.hypot(1, dyDx)
    const nx = -dyDx / normLen
    const ny = 1 / normLen
    centerPoints.push({ x, y })
    upperPoints.push({ x: x - nx * halfWidth, y: y - ny * halfWidth })
    lowerPoints.push({ x: x + nx * halfWidth, y: y + ny * halfWidth })
  }

  const solidLines = []
  for (let i = 0; i < samples; i += 1) {
    solidLines.push({
      x1: upperPoints[i].x,
      y1: upperPoints[i].y,
      x2: upperPoints[i + 1].x,
      y2: upperPoints[i + 1].y,
    })
    solidLines.push({
      x1: lowerPoints[i].x,
      y1: lowerPoints[i].y,
      x2: lowerPoints[i + 1].x,
      y2: lowerPoints[i + 1].y,
    })
  }
  solidLines.push({
    x1: upperPoints[0].x,
    y1: upperPoints[0].y,
    x2: lowerPoints[0].x,
    y2: lowerPoints[0].y,
  })

  return {
    centerPoints,
    upperPoints,
    lowerPoints,
    solidLines,
  }
}

const S_CURVE_GEO = buildSCurveGeometry()

const SCENARIO_DEFS = {
  REVERSE_PARKING: {
    key: 'REVERSE_PARKING',
    name: '倒车入库',
    viewBox: { width: 640, height: 420 },
    initialPose: { x: 446, y: 112, headingDeg: 0, steerDeg: 0, gear: 'R' },
    solidLines: [
      { x1: 60, y1: 48, x2: 580, y2: 48 },
      { x1: 60, y1: 48, x2: 60, y2: 176 },
      { x1: 580, y1: 48, x2: 580, y2: 176 },
      { x1: 60, y1: 176, x2: 266, y2: 176 },
      { x1: 374, y1: 176, x2: 580, y2: 176 },
      { x1: 266, y1: 176, x2: 266, y2: 368 },
      { x1: 266, y1: 368, x2: 374, y2: 368 },
      { x1: 374, y1: 176, x2: 374, y2: 368 },
    ],
    dashedLines: [
      { x1: 266, y1: 176, x2: 374, y2: 176, label: '入库基准虚线' },
      { x1: 446, y1: 48, x2: 446, y2: 176, label: '右控制线' },
    ],
    targetZone: {
      xMin: 268,
      xMax: 372,
      yMin: 180,
      yMax: 366,
      headingTargetDeg: -90,
      headingToleranceDeg: 14,
      label: '标准库位区',
    },
    guidedSteps: [
      {
        title: '挂倒挡观察左后视镜',
        gear: 'R',
        steerDeg: 0,
        distance: 14,
        leftMirrorCue: '左后视镜下沿刚遮住横向控制虚线时，准备打方向',
        rightMirrorCue: '保持车身与库前边线平行，距离约 1.5m',
        cueTip: '匀速缓慢倒车，防止起步过快错过打死时机',
        targetPoint: { x: 432, y: 112 },
      },
      {
        title: '向右打死方向盘（+540°）',
        gear: 'R',
        steerDeg: 540,
        distance: 177,
        leftMirrorCue: '观察右后视镜：库右前角出现后保持与后轮 30cm 间距',
        rightMirrorCue: '右后轮切入库口，若小于 30cm 可微回半圈修正',
        cueTip: '一圈半打满，让车尾自然画弧切入库区中线',
        targetPoint: { x: 320, y: 224 },
      },
      {
        title: '车身平行迅速回正入库',
        gear: 'R',
        steerDeg: 0,
        distance: 76,
        leftMirrorCue: '左后视镜见左侧库线与车身平行，立即回正一圈半',
        rightMirrorCue: '当左后视镜下沿盖住库前虚线时停车入库完成',
        cueTip: '回正后微调方向，确保不压库底线、车身完全入库',
        targetPoint: { x: 320, y: 292 },
      },
    ],
  },

  PARALLEL_PARKING: {
    key: 'PARALLEL_PARKING',
    name: '侧方停车',
    viewBox: { width: 640, height: 420 },
    initialPose: { x: 495, y: 126, headingDeg: 0, steerDeg: 0, gear: 'R' },
    solidLines: [
      { x1: 50, y1: 58, x2: 605, y2: 58 },
      { x1: 50, y1: 58, x2: 50, y2: 192 },
      { x1: 605, y1: 58, x2: 605, y2: 192 },
      { x1: 50, y1: 192, x2: 215, y2: 192 },
      { x1: 435, y1: 192, x2: 605, y2: 192 },
      { x1: 215, y1: 192, x2: 215, y2: 288 },
      { x1: 215, y1: 288, x2: 435, y2: 288 },
      { x1: 435, y1: 192, x2: 435, y2: 288 },
    ],
    dashedLines: [
      { x1: 215, y1: 192, x2: 435, y2: 192, label: '侧方库边虚线' },
    ],
    targetZone: {
      xMin: 217,
      xMax: 433,
      yMin: 194,
      yMax: 286,
      headingTargetDeg: 0,
      headingToleranceDeg: 6,
      label: '侧方停车位',
    },
    guidedSteps: [
      {
        title: '挂倒挡退至右库前角消失',
        gear: 'R',
        steerDeg: 0,
        distance: 15,
        leftMirrorCue: '保持车身距库边线 30–40cm 平行倒车',
        rightMirrorCue: '右后视镜中库前角刚好消失时，准备向右打死',
        cueTip: '切忌距库边过宽或过窄，控制在 30cm 最稳妥',
        targetPoint: { x: 480, y: 126 },
      },
      {
        title: '向右打死方向盘（+540°）',
        gear: 'R',
        steerDeg: 540,
        distance: 88,
        leftMirrorCue: '紧盯左后视镜，等待库后内角完整露出来',
        rightMirrorCue: '车尾快速斜向摆入侧方库口',
        cueTip: '右打死直到左后视镜能看到整个库底内角',
        targetPoint: { x: 401, y: 159 },
      },
      {
        title: '见库底角立即回正斜退',
        gear: 'R',
        steerDeg: 0,
        distance: 68,
        leftMirrorCue: '左后轮外缘即将压到侧方虚线时准备左打死',
        rightMirrorCue: '右前角远离前库线，安全留出摆正空间',
        cueTip: '回正直退控制进库深度，防后尾碰线',
        targetPoint: { x: 353, y: 207 },
      },
      {
        title: '向左打死（-540°）摆正车身',
        gear: 'R',
        steerDeg: -540,
        distance: 88,
        leftMirrorCue: '车头进入库线并车身摆正后踩停',
        rightMirrorCue: '观察右侧车身与库线平行且不压线',
        cueTip: '摆正后记得回正方向并打左转向灯起步出库',
        targetPoint: { x: 280, y: 240 },
      },
    ],
  },

  RIGHT_ANGLE_TURN: {
    key: 'RIGHT_ANGLE_TURN',
    name: '直角转弯',
    viewBox: { width: 640, height: 420 },
    initialPose: { x: 122, y: 318, headingDeg: 0, steerDeg: 0, gear: 'D' },
    solidLines: [
      { x1: 45, y1: 256, x2: 262, y2: 256 },
      { x1: 262, y1: 52, x2: 262, y2: 256 },
      { x1: 45, y1: 382, x2: 386, y2: 382 },
      { x1: 386, y1: 52, x2: 386, y2: 382 },
      { x1: 45, y1: 256, x2: 45, y2: 382 },
    ],
    dashedLines: [
      { x1: 262, y1: 256, x2: 386, y2: 256, label: '直角内角基准' },
    ],
    targetZone: {
      xMin: 264,
      xMax: 384,
      yMin: 52,
      yMax: 215,
      headingTargetDeg: -90,
      headingToleranceDeg: 16,
      label: '直角出弯区',
    },
    guidedSteps: [
      {
        title: '靠右沿外边线直行靠近拐角',
        gear: 'D',
        steerDeg: 0,
        distance: 84,
        leftMirrorCue: '提前开启左转向灯，车身靠外侧保持 30cm 边距',
        rightMirrorCue: '右车头沿外边线前进，为左转留足内轮差空间',
        cueTip: '切忌贴内角太近，否则左后轮必压直角内角',
        targetPoint: { x: 206, y: 318 },
      },
      {
        title: '门把手对齐内角向左打死（-540°）',
        gear: 'D',
        steerDeg: -540,
        distance: 178,
        leftMirrorCue: '左后视镜观察左后轮安全绕过直角内角尖端',
        rightMirrorCue: '车头外侧沿外墙顺滑绕转，不触外边线',
        cueTip: '看准左门把手/内角对齐时机一次打满',
        targetPoint: { x: 320, y: 204 },
      },
      {
        title: '车身回正驶出直角区',
        gear: 'D',
        steerDeg: 0,
        distance: 64,
        leftMirrorCue: '车身平行垂直车道后迅速回正方向盘',
        rightMirrorCue: '驶过终点区即完成直角转弯',
        cueTip: '出弯回正后关闭转向灯，平稳直行',
        targetPoint: { x: 320, y: 140 },
      },
    ],
  },

  S_CURVE: {
    key: 'S_CURVE',
    name: '曲线行驶',
    viewBox: { width: 640, height: 420 },
    initialPose: { x: 122, y: 186, headingDeg: -24, steerDeg: 0, gear: 'D' },
    solidLines: S_CURVE_GEO.solidLines,
    dashedLines: [
      { x1: 500, y1: 175, x2: 560, y2: 265, label: 'S弯终点感应线' },
    ],
    targetZone: {
      xMin: 430,
      xMax: 585,
      yMin: 155,
      yMax: 335,
      headingTargetDeg: -20,
      headingToleranceDeg: 45,
      label: '曲线出口区',
    },
    guidedSteps: [
      {
        title: '轻右带方向进入第一弯弧顶',
        gear: 'D',
        steerDeg: 280,
        distance: 84,
        leftMirrorCue: '车头左角沿左侧外弧线行进，保持平稳匀速',
        rightMirrorCue: '观察右后视镜与右弯内沿保持 30cm 余量',
        cueTip: '慢速行驶，切勿在弯中大幅猛打方向',
        targetPoint: { x: 204, y: 170 },
      },
      {
        title: '过弧顶继续顺弯右转切入中段',
        gear: 'D',
        steerDeg: 340,
        distance: 146,
        leftMirrorCue: '引擎盖中点贴近弯道过渡线，稳稳向右过渡',
        rightMirrorCue: '右后视镜余光确认右后轮不切入内弯',
        cueTip: '进左弯靠右走，进右弯靠左走，留足内轮差',
        targetPoint: { x: 340, y: 222 },
      },
      {
        title: '入第二弯向左反打贴合外线（-380°）',
        gear: 'D',
        steerDeg: -380,
        distance: 142,
        leftMirrorCue: '右车头角沿外弧线行进，防右后轮压内弧',
        rightMirrorCue: '保持一圈左右动态微调，顺弧出弯',
        cueTip: '切勿回正过早导致后轮扫压内线',
        targetPoint: { x: 472, y: 268 },
      },
      {
        title: '回正方向平稳驶出曲线区',
        gear: 'D',
        steerDeg: -80,
        distance: 54,
        leftMirrorCue: '车身逐步摆正后回正方向盘',
        rightMirrorCue: '全车驶出出口感应线即通过曲线行驶',
        cueTip: '保持车速平稳直至完全出弯',
        targetPoint: { x: 520, y: 238 },
      },
    ],
  },
}

export function getScenarioDef(itemKey = 'REVERSE_PARKING') {
  return SCENARIO_DEFS[itemKey] || SCENARIO_DEFS.REVERSE_PARKING
}

export function getCarCorners(state) {
  const { x, y, headingDeg } = state
  const rad = degToRad(headingDeg)
  const cos = Math.cos(rad)
  const sin = Math.sin(rad)
  const hl = CAR_SPEC.length / 2
  const hw = CAR_SPEC.width / 2

  const locals = [
    { lx: hl, ly: -hw, label: '左前角' },
    { lx: hl, ly: hw, label: '右前角' },
    { lx: -hl, ly: hw, label: '右后角' },
    { lx: -hl, ly: -hw, label: '左后角' },
  ]

  return locals.map((p, index) => ({
    index,
    label: p.label,
    x: x + p.lx * cos - p.ly * sin,
    y: y + p.lx * sin + p.ly * cos,
  }))
}

function orientation(ax, ay, bx, by, cx, cy) {
  const val = (by - ay) * (cx - bx) - (bx - ax) * (cy - by)
  if (Math.abs(val) < 1e-6) return 0
  return val > 0 ? 1 : 2
}

function onSegment(ax, ay, bx, by, cx, cy) {
  return (
    bx <= Math.max(ax, cx) + 1e-6
    && bx >= Math.min(ax, cx) - 1e-6
    && by <= Math.max(ay, cy) + 1e-6
    && by >= Math.min(ay, cy) - 1e-6
  )
}

export function segmentsIntersect(a1x, a1y, a2x, a2y, b1x, b1y, b2x, b2y) {
  const o1 = orientation(a1x, a1y, a2x, a2y, b1x, b1y)
  const o2 = orientation(a1x, a1y, a2x, a2y, b2x, b2y)
  const o3 = orientation(b1x, b1y, b2x, b2y, a1x, a1y)
  const o4 = orientation(b1x, b1y, b2x, b2y, a2x, a2y)

  if (o1 !== o2 && o3 !== o4) return true
  if (o1 === 0 && onSegment(a1x, a1y, b1x, b1y, a2x, a2y)) return true
  if (o2 === 0 && onSegment(a1x, a1y, b2x, b2y, a2x, a2y)) return true
  if (o3 === 0 && onSegment(b1x, b1y, a1x, a1y, b2x, b2y)) return true
  if (o4 === 0 && onSegment(b1x, b1y, a2x, a2y, b2x, b2y)) return true
  return false
}

function pointToSegmentDist(px, py, x1, y1, x2, y2) {
  const dx = x2 - x1
  const dy = y2 - y1
  const lenSq = dx * dx + dy * dy
  if (lenSq === 0) return Math.hypot(px - x1, py - y1)
  const t = Math.max(0, Math.min(1, ((px - x1) * dx + (py - y1) * dy) / lenSq))
  const projX = x1 + t * dx
  const projY = y1 + t * dy
  return Math.hypot(px - projX, py - projY)
}

export function evaluateBoundary(state) {
  const def = getScenarioDef(state.itemKey)
  const corners = getCarCorners(state)
  const edges = [
    [corners[0], corners[1]],
    [corners[1], corners[2]],
    [corners[2], corners[3]],
    [corners[3], corners[0]],
  ]

  const violatingCornerSet = new Set()
  let crossedLine = null

  for (const line of def.solidLines) {
    for (let eIdx = 0; eIdx < edges.length; eIdx += 1) {
      const [c1, c2] = edges[eIdx]
      if (segmentsIntersect(c1.x, c1.y, c2.x, c2.y, line.x1, line.y1, line.x2, line.y2)) {
        crossedLine = line
        const d1 = pointToSegmentDist(c1.x, c1.y, line.x1, line.y1, line.x2, line.y2)
        const d2 = pointToSegmentDist(c2.x, c2.y, line.x1, line.y1, line.x2, line.y2)
        violatingCornerSet.add(d1 <= d2 ? c1.index : c2.index)
      }
    }
    for (const corner of corners) {
      if (pointToSegmentDist(corner.x, corner.y, line.x1, line.y1, line.x2, line.y2) < 1.5) {
        crossedLine = line
        violatingCornerSet.add(corner.index)
      }
    }
  }

  if (violatingCornerSet.size > 0) {
    const cornerIndices = Array.from(violatingCornerSet).sort((a, b) => a - b)
    const names = cornerIndices.map((idx) => corners[idx].label).join('、')
    return {
      status: 'LINE_CROSSED',
      crossed: true,
      passed: false,
      violatingCorners: cornerIndices,
      crossedLine,
      violationReason: `车身压线（${names}碰触实线），按科目二评判标准扣 100 分`,
    }
  }

  const zone = def.targetZone
  const allInsideZone = corners.every(
    (c) => c.x >= zone.xMin && c.x <= zone.xMax && c.y >= zone.yMin && c.y <= zone.yMax,
  )
  const headingDiff = Math.abs(normalizeDeg(state.headingDeg - zone.headingTargetDeg))
  const minStepsDone = def.key === 'REVERSE_PARKING' || def.key === 'PARALLEL_PARKING'
    ? allInsideZone && headingDiff <= zone.headingToleranceDeg
    : allInsideZone && headingDiff <= zone.headingToleranceDeg

  if (minStepsDone) {
    return {
      status: 'PASSED',
      crossed: false,
      passed: true,
      violatingCorners: [],
      crossedLine: null,
      violationReason: '',
    }
  }

  return {
    status: 'READY',
    crossed: false,
    passed: false,
    violatingCorners: [],
    crossedLine: null,
    violationReason: '',
  }
}

export function createScenarioState(itemKey = 'REVERSE_PARKING') {
  const def = getScenarioDef(itemKey)
  const firstCue = def.guidedSteps[0] || null
  const initial = {
    itemKey: def.key,
    x: def.initialPose.x,
    y: def.initialPose.y,
    headingDeg: def.initialPose.headingDeg,
    steerDeg: def.initialPose.steerDeg,
    gear: def.initialPose.gear,
    stepIndex: 0,
    path: [{ x: def.initialPose.x, y: def.initialPose.y }],
    status: 'READY',
    violationReason: '',
    violatingCorners: [],
    activeCue: firstCue,
  }
  return initial
}

export function setGear(state, gear) {
  const normalized = ['D', 'R', 'N'].includes(String(gear || '').toUpperCase())
    ? String(gear).toUpperCase()
    : state.gear
  return {
    ...state,
    gear: normalized,
  }
}

export function setSteer(state, targetSteerDeg) {
  const num = Number(targetSteerDeg)
  const clamped = Number.isFinite(num)
    ? Math.max(-CAR_SPEC.maxSteerDeg, Math.min(CAR_SPEC.maxSteerDeg, Math.round(num)))
    : state.steerDeg
  return {
    ...state,
    steerDeg: clamped,
  }
}

export function stepVehicle(state, distance = 12) {
  if (state.status === 'LINE_CROSSED' || state.status === 'PASSED') {
    return state
  }
  if (state.gear === 'N') {
    return state
  }

  const rawMag = Math.max(0, Math.abs(Number(distance) || 0))
  if (rawMag === 0) return state

  const signedDist = state.gear === 'R' ? -rawMag : rawMag
  const subStepCount = Math.max(1, Math.ceil(rawMag / 3))
  const ds = signedDist / subStepCount
  const wheelAngleRad = degToRad((state.steerDeg / CAR_SPEC.maxSteerDeg) * CAR_SPEC.maxWheelAngleDeg)
  const tanWheel = Math.tan(wheelAngleRad)

  let x = state.x
  let y = state.y
  let headingRad = degToRad(state.headingDeg)
  const nextPath = [...state.path]

  for (let i = 0; i < subStepCount; i += 1) {
    const dTheta = (ds / CAR_SPEC.wheelbase) * tanWheel
    const midHeading = headingRad + dTheta * 0.5
    x += ds * Math.cos(midHeading)
    y += ds * Math.sin(midHeading)
    headingRad += dTheta

    const probe = {
      ...state,
      x,
      y,
      headingDeg: normalizeDeg((headingRad * 180) / Math.PI),
    }
    const evalRes = evaluateBoundary(probe)
    if (evalRes.crossed || evalRes.passed) {
      nextPath.push({ x: Number(x.toFixed(2)), y: Number(y.toFixed(2)) })
      return {
        ...probe,
        path: nextPath.slice(-300),
        status: evalRes.status,
        violationReason: evalRes.violationReason,
        violatingCorners: evalRes.violatingCorners,
      }
    }
  }

  nextPath.push({ x: Number(x.toFixed(2)), y: Number(y.toFixed(2)) })
  const nextState = {
    ...state,
    x: Number(x.toFixed(2)),
    y: Number(y.toFixed(2)),
    headingDeg: Number(normalizeDeg((headingRad * 180) / Math.PI).toFixed(2)),
    path: nextPath.slice(-300),
  }
  const evalFinal = evaluateBoundary(nextState)
  return {
    ...nextState,
    status: evalFinal.status,
    violationReason: evalFinal.violationReason,
    violatingCorners: evalFinal.violatingCorners,
  }
}

export function applyGuidedStep(state) {
  const def = getScenarioDef(state.itemKey)
  if (state.status === 'LINE_CROSSED' || state.status === 'PASSED') {
    return state
  }
  const idx = Math.min(state.stepIndex, def.guidedSteps.length - 1)
  const step = def.guidedSteps[idx]
  if (!step) return state

  let next = setGear(state, step.gear)
  next = setSteer(next, step.steerDeg)
  next = stepVehicle(next, step.distance)
  const nextIndex = Math.min(idx + 1, def.guidedSteps.length)
  const nextCue = def.guidedSteps[Math.min(nextIndex, def.guidedSteps.length - 1)] || step

  return {
    ...next,
    stepIndex: nextIndex,
    activeCue: nextCue,
  }
}

export function getWheelAngleDeg(steerDeg) {
  return (Number(steerDeg || 0) / CAR_SPEC.maxSteerDeg) * CAR_SPEC.maxWheelAngleDeg
}
