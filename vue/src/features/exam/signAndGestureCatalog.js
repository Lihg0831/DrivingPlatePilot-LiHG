export const LICENSE_TYPE_OPTIONS = Object.freeze([
  { code: 'C1', label: 'C1 小型汽车', shortLabel: 'C1', desc: '手动挡/自动挡小型客车（最常见）' },
  { code: 'C2', label: 'C2 小型自动挡', shortLabel: 'C2', desc: '小型自动挡载客汽车' },
  { code: 'A', label: 'A1/A2/A3 客车牵引', shortLabel: 'A 照', desc: '大型客车、重型牵引挂车、城市公交' },
  { code: 'B', label: 'B1/B2 中客大货', shortLabel: 'B 照', desc: '中型客车、大型货车' },
  { code: 'D', label: 'D 普通三轮摩托', shortLabel: 'D 照', desc: '普通三轮摩托车及 E/F 准驾车型' },
  { code: 'E', label: 'E 普通二轮摩托', shortLabel: 'E 照', desc: '普通二轮摩托车及 F 准驾车型' },
  { code: 'F', label: 'F 轻便摩托车', shortLabel: 'F 照', desc: '排量 <=50ml 轻便摩托车' },
])

export const REGION_OPTIONS = Object.freeze([
  { code: 'ALL', label: '全国通用题库' },
  { code: 'HB', label: '湖北地方题库' },
  { code: 'BJ', label: '北京地方题库' },
  { code: 'SH', label: '上海地方题库' },
  { code: 'GD', label: '广东地方题库' },
  { code: 'SC', label: '四川地方题库' },
  { code: 'ZJ', label: '浙江地方题库' },
  { code: 'JS', label: '江苏地方题库' },
])

export const SPECIAL_TOPIC_OPTIONS = Object.freeze([
  { code: 'ALL', label: '全部专项' },
  { code: 'TRAFFIC_SIGN', label: '交通标志标线' },
  { code: 'POLICE_GESTURE', label: '交警手势信号' },
])

export const TRAFFIC_SIGNS = Object.freeze([
  {
    code: 'SPEED_LIMIT_40',
    name: '最高限速 40km/h',
    category: '禁令标志',
    topic: 'TRAFFIC_SIGN',
    imageUrl: '/signs/speed-limit-40.svg',
    meaning: '表示前方路段最高行驶速度不得超过 40 公里/小时。',
    memoryTip: '红圈白底黑字是最高限速，蓝底白字是最低限速，黑圈白底带斜杠是解除限速。',
  },
  {
    code: 'NO_ENTRY',
    name: '禁止驶入',
    category: '禁令标志',
    topic: 'TRAFFIC_SIGN',
    imageUrl: '/signs/no-entry.svg',
    meaning: '禁止一切车辆驶入该路口或单行道逆向入口。',
    memoryTip: '红圆圈里一条白横杠，像一根栏杆挡住车头，记住“禁止驶入”。',
  },
  {
    code: 'NO_PASSING',
    name: '禁止通行',
    category: '禁令标志',
    topic: 'TRAFFIC_SIGN',
    imageUrl: '/signs/no-passing.svg',
    meaning: '禁止一切车辆和行人继续向前通行。',
    memoryTip: '大白圆加红边框，中间空无一物，表示车辆与行人都“禁止通行”。',
  },
  {
    code: 'NO_HONKING',
    name: '禁止鸣喇叭',
    category: '禁令标志',
    topic: 'TRAFFIC_SIGN',
    imageUrl: '/signs/no-honking.svg',
    meaning: '禁止机动车在此区域或路段鸣喇叭。',
    memoryTip: '喇叭图标被红斜杠划掉，医院、学校和市区禁鸣区高频出现。',
  },
  {
    code: 'STOP_YIELD',
    name: '停车让行',
    category: '禁令标志',
    topic: 'TRAFFIC_SIGN',
    imageUrl: '/signs/stop-yield.svg',
    meaning: '车辆必须在停止线以外停车瞭望，确认安全后方可通行。',
    memoryTip: '全交通标志里唯一红色正八角形，写着“停”，必须刹停再观察。',
  },
  {
    code: 'SLOW_YIELD',
    name: '减速让行',
    category: '禁令标志',
    topic: 'TRAFFIC_SIGN',
    imageUrl: '/signs/slow-yield.svg',
    meaning: '车辆应减速并让干道车辆先行，确认安全后通过。',
    memoryTip: '倒立三角形写“让”，无需完全停车但必须主动让主干道来车。',
  },
  {
    code: 'WATCH_PEDESTRIANS',
    name: '注意行人',
    category: '警告标志',
    topic: 'TRAFFIC_SIGN',
    imageUrl: '/signs/watch-pedestrians.svg',
    meaning: '警告车辆前方有人行横道或行人较多的路段，注意减速避让。',
    memoryTip: '黄底黑边正三角是警告标志，单人跨过斑马线即“注意行人”。',
  },
  {
    code: 'CAUTION_DANGER',
    name: '注意危险',
    category: '警告标志',
    topic: 'TRAFFIC_SIGN',
    imageUrl: '/signs/caution-danger.svg',
    meaning: '警告前方道路存在急弯、落石、施工等不易察觉的危险。',
    memoryTip: '黄色三角形中间一个大感叹号，代表“注意危险”。',
  },
  {
    code: 'CROSSROAD',
    name: '交叉路口',
    category: '警告标志',
    topic: 'TRAFFIC_SIGN',
    imageUrl: '/signs/crossroad.svg',
    meaning: '提醒前方为十字平面交叉路口，需减速观察横向来车。',
    memoryTip: '黄底三角里的“十”字叉，代表前方有十字交叉路口。',
  },
  {
    code: 'ROUNDABOUT',
    name: '环岛行驶',
    category: '指示标志',
    topic: 'TRAFFIC_SIGN',
    imageUrl: '/signs/roundabout.svg',
    meaning: '指示车辆进入环形路口按逆时针方向绕行。',
    memoryTip: '蓝底三枚首尾相连的白色箭头构成圆环，注意“进环岛不开转向灯，出环岛打右转向”。',
  },
  {
    code: 'STRAIGHT_ONLY',
    name: '只准直行',
    category: '指示标志',
    topic: 'TRAFFIC_SIGN',
    imageUrl: '/signs/straight-only.svg',
    meaning: '指示车辆在此路口只能直行，不得左转或右转。',
    memoryTip: '圆形蓝底白箭头向上为“直行”，方形蓝底白箭头为“单行路”。',
  },
  {
    code: 'WATCH_CHILDREN',
    name: '注意儿童',
    category: '警告标志',
    topic: 'TRAFFIC_SIGN',
    imageUrl: '/signs/watch-children.svg',
    meaning: '提示前方靠近学校、幼儿园或游乐区，注意减速礼让儿童。',
    memoryTip: '黄色三角内一大一小两个牵手奔跑的小人，对应“注意儿童”。',
  },
])

export const POLICE_GESTURES = Object.freeze([
  {
    code: 'GESTURE_STOP',
    name: '停止信号',
    category: '交警手势',
    topic: 'POLICE_GESTURE',
    imageUrl: '/signs/gesture-stop.svg',
    meaning: '左臂向前上方直伸，掌心向前，不准前方车辆通行。',
    memoryTip: '口诀：高举左手掌心前，犹如一堵墙，前方车辆全停下。',
  },
  {
    code: 'GESTURE_STRAIGHT',
    name: '直行信号',
    category: '交警手势',
    topic: 'POLICE_GESTURE',
    imageUrl: '/signs/gesture-straight.svg',
    meaning: '左臂向左平伸，右臂向右平伸后向左摆动，准许左右两方直行车辆通行。',
    memoryTip: '口诀：双臂平伸成一字，左顾右盼放直行。',
  },
  {
    code: 'GESTURE_LEFT_TURN',
    name: '左转弯信号',
    category: '交警手势',
    topic: 'POLICE_GESTURE',
    imageUrl: '/signs/gesture-left-turn.svg',
    meaning: '右臂向前平伸，左手在下方水平摆动，准许车辆左转弯。',
    memoryTip: '口诀：高抬右手定直行边界，左手在腰下划弧示意左转。',
  },
  {
    code: 'GESTURE_LEFT_WAIT',
    name: '左转弯待转信号',
    category: '交警手势',
    topic: 'POLICE_GESTURE',
    imageUrl: '/signs/gesture-left-wait.svg',
    meaning: '左臂向左下方平伸，上下摆动，准许左转弯车辆进入路口待转区等候。',
    memoryTip: '口诀：左手斜下轻轻压，左转车辆先到待转区等一等。',
  },
  {
    code: 'GESTURE_RIGHT_TURN',
    name: '右转弯信号',
    category: '交警手势',
    topic: 'POLICE_GESTURE',
    imageUrl: '/signs/gesture-right-turn.svg',
    meaning: '左臂向前平伸，右手在下方水平摆动，准许车辆右转弯。',
    memoryTip: '口诀：左臂向前定方向，右手下方划弧示意右转。',
  },
  {
    code: 'GESTURE_LANE_CHANGE',
    name: '变道信号',
    category: '交警手势',
    topic: 'POLICE_GESTURE',
    imageUrl: '/signs/gesture-lane-change.svg',
    meaning: '右臂向前平伸，掌心向左，向左方水平摆动，示意车辆腾空指定车道。',
    memoryTip: '口诀：右臂前伸向左挥，像招手催车并线变道。',
  },
  {
    code: 'GESTURE_SLOW_DOWN',
    name: '减速慢行信号',
    category: '交警手势',
    topic: 'POLICE_GESTURE',
    imageUrl: '/signs/gesture-slow-down.svg',
    meaning: '右臂向右前方平伸，掌心向下，上下摆动，示意车辆减速慢行。',
    memoryTip: '口诀：右手侧平掌心朝下压一压，就是“降速慢点开”。',
  },
  {
    code: 'GESTURE_PULL_OVER',
    name: '示意车辆靠边停车信号',
    category: '交警手势',
    topic: 'POLICE_GESTURE',
    imageUrl: '/signs/gesture-pull-over.svg',
    meaning: '左臂向前上方直伸（停），右臂向左下方反复摆动，示意目标车辆靠边停下。',
    memoryTip: '口诀：左手喊停，右手斜下指路边——靠边停车接受检查。',
  },
])

export const ALL_VISUAL_ITEMS = Object.freeze([
  ...TRAFFIC_SIGNS,
  ...POLICE_GESTURES,
])

export function findSignOrGestureByImageUrl(imageUrl) {
  if (!imageUrl || typeof imageUrl !== 'string') return null
  const normalized = imageUrl.trim()
  return ALL_VISUAL_ITEMS.find((item) => item.imageUrl === normalized) || null
}

export function findSignOrGestureByCode(code) {
  if (!code || typeof code !== 'string') return null
  const upper = code.trim().toUpperCase()
  return ALL_VISUAL_ITEMS.find((item) => item.code === upper) || null
}

export function normalizeLicenseTypeLabel(code) {
  const upper = String(code || 'C1').trim().toUpperCase()
  if (upper === 'ALL') return '全部车型'
  return LICENSE_TYPE_OPTIONS.find((item) => item.code === upper)?.label || upper
}

export function normalizeRegionLabel(code) {
  const upper = String(code || 'ALL').trim().toUpperCase()
  return REGION_OPTIONS.find((item) => item.code === upper)?.label || upper
}

export function normalizeSpecialTopicLabel(code) {
  const upper = String(code || 'ALL').trim().toUpperCase()
  return SPECIAL_TOPIC_OPTIONS.find((item) => item.code === upper)?.label || upper
}
