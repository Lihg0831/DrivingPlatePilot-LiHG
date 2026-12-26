export const LIGHTING_ACTIONS = Object.freeze([
  {
    code: 'LOW_BEAM',
    label: '近光灯',
    shortLabel: '近光灯',
    hint: '有路灯 / 会车 / 跟车 / 信号灯路口',
    hotkey: '1',
  },
  {
    code: 'HIGH_BEAM',
    label: '远光灯',
    shortLabel: '远光灯',
    hint: '无路灯、照明不良道路行驶',
    hotkey: '2',
  },
  {
    code: 'FLASH_BEAM',
    label: '远近光灯交替',
    shortLabel: '远近交替',
    hint: '超车 / 急弯坡路拱桥 / 无信号灯路口 / 人行横道',
    hotkey: '3',
  },
  {
    code: 'PARKING_HAZARD',
    label: '示廓灯 + 危险报警闪光灯',
    shortLabel: '示廓灯+双闪',
    hint: '路边临时停车 / 故障难以移动',
    hotkey: '4',
  },
  {
    code: 'OFF_ALL',
    label: '关闭所有灯光',
    shortLabel: '关闭所有灯光',
    hint: '模拟灯光考试结束收尾',
    hotkey: '5',
  },
])

const ACTION_MAP = Object.freeze(
  Object.fromEntries(LIGHTING_ACTIONS.map((item) => [item.code, item])),
)

export const LIGHTING_MODES = Object.freeze({
  EXAM_5: {
    code: 'EXAM_5',
    label: '全真随机盲测',
    subtitle: '开场 + 4 题均衡随机 + 收尾关灯',
    description: '模拟考场真实节奏：固定开场开启前照灯，随机抽取 4 道覆盖全部灯型的夜间场景，最后统一关闭所有灯光。',
  },
  DRILL_12: {
    code: 'DRILL_12',
    label: '12 题专项强化',
    subtitle: '162 号令高频易错点全覆盖',
    description: '集中训练信号灯路口、无信号灯路口、超车、会车、急弯坡路与临时停车等 12 个高频必考点。',
  },
})

export const OPENING_COMMAND = Object.freeze({
  id: 'open-headlights',
  role: 'OPENING',
  prompt: '请开启前照灯',
  voiceText: '下面将进行模拟夜间行驶场景灯光使用的考试，请按语音指令在5秒内做出相应的灯光操作。请开启前照灯',
  answer: 'LOW_BEAM',
  deductionRule: '不按规定使用近光灯或未及时开启前照灯，扣 100 分',
  tip: '开启前照灯即打开近光灯，上车先检查灯光旋钮与拨杆是否归零复位。',
})

export const CLOSING_COMMAND = Object.freeze({
  id: 'close-all-lights',
  role: 'CLOSING',
  prompt: '模拟夜间考试完成，请关闭所有灯光',
  voiceText: '模拟夜间考试完成，请关闭所有灯光',
  answer: 'OFF_ALL',
  deductionRule: '考试结束未按指令关闭所有灯光，扣 100 分',
  tip: '收尾听到“关闭所有灯光”时，需同时将双闪、示廓灯与前照灯全部归零。',
})

export const SCENARIO_COMMANDS = Object.freeze([
  {
    id: 'night-no-light-road',
    role: 'SCENARIO',
    prompt: '夜间在没有路灯、照明不良条件下行驶',
    voiceText: '夜间在没有路灯，照明不良条件下行驶',
    answer: 'HIGH_BEAM',
    deductionRule: '照明不良路段未正确开启远光灯，扣 100 分',
    tip: '全套题库中只有“没有路灯、照明不良”才使用远光灯，其余场景切勿常开远光。',
  },
  {
    id: 'night-meet-car',
    role: 'SCENARIO',
    prompt: '夜间与机动车会车',
    voiceText: '夜间与机动车会车',
    answer: 'LOW_BEAM',
    deductionRule: '会车时使用远光灯造成对向炫目，扣 100 分',
    tip: '只要听到“会车”，无论机动车还是非机动车，一律使用近光灯。',
  },
  {
    id: 'night-follow-car',
    role: 'SCENARIO',
    prompt: '夜间同方向近距离跟车行驶',
    voiceText: '夜间同方向近距离跟车行驶',
    answer: 'LOW_BEAM',
    deductionRule: '近距离跟车使用远光灯，扣 100 分',
    tip: '跟车口诀：跟车、会车、有路灯，统统近光灯。',
  },
  {
    id: 'night-traffic-light-intersection',
    role: 'SCENARIO',
    prompt: '夜间通过有交通信号灯控制的路口',
    voiceText: '夜间通过有交通信号灯控制的路口',
    answer: 'LOW_BEAM',
    deductionRule: '有信号灯控制路口误用远光或交替闪灯，扣 100 分',
    tip: '高频陷阱！“有”交通信号灯用近光，“没有”交通信号灯才交替闪灯。',
  },
  {
    id: 'night-narrow-bridge-nonmotor',
    role: 'SCENARIO',
    prompt: '夜间在窄路、窄桥与非机动车会车',
    voiceText: '夜间在窄路，窄桥与非机动车会车',
    answer: 'LOW_BEAM',
    deductionRule: '与非机动车会车未切换近光灯，扣 100 分',
    tip: '听到“窄路窄桥”先别急着闪灯，继续听结尾是“与非机动车会车”就选近光灯。',
  },
  {
    id: 'night-lit-road',
    role: 'SCENARIO',
    prompt: '夜间在有路灯、照明良好的道路上行驶',
    voiceText: '夜间在有路灯，照明良好的道路上行驶',
    answer: 'LOW_BEAM',
    deductionRule: '照明良好道路开启远光灯，扣 100 分',
    tip: '有路灯、照明良好只需保持近光灯。',
  },
  {
    id: 'night-turn-intersection',
    role: 'SCENARIO',
    prompt: '夜间通过路口转弯',
    voiceText: '夜间通过路口转弯',
    answer: 'LOW_BEAM',
    deductionRule: '路口转弯使用远光灯，扣 100 分',
    tip: '路口左转、右转或直行均使用近光灯。',
  },
  {
    id: 'night-overtake',
    role: 'SCENARIO',
    prompt: '夜间超越前方车辆',
    voiceText: '夜间超越前方车辆',
    answer: 'FLASH_BEAM',
    deductionRule: '超车未交替使用远近光灯示意，扣 100 分',
    tip: '交替闪灯需连续拨动 2 次后回到近光位置，切勿停留在远光。',
  },
  {
    id: 'night-no-signal-intersection',
    role: 'SCENARIO',
    prompt: '夜间通过没有交通信号灯控制的路口',
    voiceText: '夜间通过没有交通信号灯控制的路口',
    answer: 'FLASH_BEAM',
    deductionRule: '通过无信号灯路口未交替使用远近光灯，扣 100 分',
    tip: '抓关键词“没有交通信号灯”，立即执行远近光灯交替。',
  },
  {
    id: 'night-slope-arch-curve',
    role: 'SCENARIO',
    prompt: '夜间通过急弯、坡路、拱桥、人行横道',
    voiceText: '夜间通过急弯，坡路，拱桥，人行横道',
    answer: 'FLASH_BEAM',
    deductionRule: '通过急弯、坡路、拱桥或人行横道未交替闪灯，扣 100 分',
    tip: '口诀“急弯坡路拱桥人行道，远近交替闪两下”。',
  },
  {
    id: 'night-crosswalk',
    role: 'SCENARIO',
    prompt: '夜间通过人行横道',
    voiceText: '夜间通过人行横道',
    answer: 'FLASH_BEAM',
    deductionRule: '夜间通过人行横道未交替使用远近光灯，扣 100 分',
    tip: '提醒过街行人注意来车，采用远近光灯交替并回归近光。',
  },
  {
    id: 'night-roadside-stop',
    role: 'SCENARIO',
    prompt: '路边临时停车',
    voiceText: '路边临时停车',
    answer: 'PARKING_HAZARD',
    deductionRule: '夜间路边临时停车未开示廓灯和危险报警闪光灯，扣 100 分',
    tip: '听到“临时停车”或“故障难以移动”，先关近光开示廓灯，再按双闪。',
  },
  {
    id: 'night-breakdown',
    role: 'SCENARIO',
    prompt: '夜间在道路上发生故障，妨碍交通又难以移动',
    voiceText: '夜间在道路上发生故障，妨碍交通又难以移动',
    answer: 'PARKING_HAZARD',
    deductionRule: '道路故障难以移动未开启示廓灯与危险报警闪光灯，扣 100 分',
    tip: '与“路边临时停车”动作完全一致：示廓灯 + 危险报警闪光灯。',
  },
])

export const LIGHTING_BANK = Object.freeze([
  OPENING_COMMAND,
  ...SCENARIO_COMMANDS,
  CLOSING_COMMAND,
])

function pickOne(list, rng) {
  if (!list.length) return null
  const idx = Math.floor(rng() * list.length)
  return list[Math.min(list.length - 1, Math.max(0, idx))]
}

function shuffle(items, rng) {
  const arr = [...items]
  for (let i = arr.length - 1; i > 0; i -= 1) {
    const j = Math.floor(rng() * (i + 1))
    const tmp = arr[i]
    arr[i] = arr[j]
    arr[j] = tmp
  }
  return arr
}

export function buildLightingSession(mode = 'EXAM_5', rng = Math.random) {
  const safeRng = typeof rng === 'function' ? rng : Math.random

  if (mode === 'DRILL_12') {
    const highBeam = SCENARIO_COMMANDS.filter((c) => c.answer === 'HIGH_BEAM')
    const flashBeam = shuffle(SCENARIO_COMMANDS.filter((c) => c.answer === 'FLASH_BEAM'), safeRng).slice(0, 4)
    const parkingHazard = shuffle(SCENARIO_COMMANDS.filter((c) => c.answer === 'PARKING_HAZARD'), safeRng).slice(0, 2)
    const lowBeam = shuffle(SCENARIO_COMMANDS.filter((c) => c.answer === 'LOW_BEAM'), safeRng).slice(0, 3)
    const middle = shuffle([...highBeam, ...flashBeam, ...parkingHazard, ...lowBeam], safeRng)
    return [OPENING_COMMAND, ...middle, CLOSING_COMMAND].map((item, index) => ({
      ...item,
      stepIndex: index + 1,
    }))
  }

  // EXAM_5: fixed opening ("请开启前照灯") + 4 balanced random scenarios covering all 4 active lamp operations + fixed closing ("关闭所有灯光")
  const buckets = [
    SCENARIO_COMMANDS.filter((c) => c.answer === 'HIGH_BEAM'),
    SCENARIO_COMMANDS.filter((c) => c.answer === 'LOW_BEAM'),
    SCENARIO_COMMANDS.filter((c) => c.answer === 'FLASH_BEAM'),
    SCENARIO_COMMANDS.filter((c) => c.answer === 'PARKING_HAZARD'),
  ]
  const picked = buckets.map((bucket) => pickOne(bucket, safeRng)).filter(Boolean)
  const middle = shuffle(picked, safeRng)

  return [OPENING_COMMAND, ...middle, CLOSING_COMMAND].map((item, index) => ({
    ...item,
    stepIndex: index + 1,
  }))
}

export function computeSpeechFallbackMs(text) {
  const len = String(text || '').length
  return Math.min(4500, Math.max(1800, len * 220))
}

export function getLightingActionLabel(code) {
  return ACTION_MAP[code]?.label || code || '未操作'
}

export function evaluateLightingAnswer(question, selectedAction, { timedOut = false } = {}) {
  const expectedAction = question?.answer || ''
  const correct = !timedOut && Boolean(selectedAction) && selectedAction === expectedAction
  return {
    questionId: question?.id || '',
    prompt: question?.prompt || '',
    correct,
    timedOut: Boolean(timedOut),
    expectedAction,
    expectedLabel: getLightingActionLabel(expectedAction),
    selectedAction: timedOut ? null : (selectedAction || null),
    selectedLabel: timedOut ? '超时未操作' : getLightingActionLabel(selectedAction),
    deductionRule: question?.deductionRule || '灯光操作不符合 162 号令要求，扣 100 分',
    tip: question?.tip || '',
  }
}
