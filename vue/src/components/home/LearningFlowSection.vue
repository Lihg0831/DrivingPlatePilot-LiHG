<template>
  <section id="flow" class="home-section flow-section" aria-labelledby="flow-title">
    <div class="flow-header">
      <div class="section-heading">
        <p class="eyebrow">
          <svg class="eyebrow-icon" viewBox="0 0 24 24" aria-hidden="true" focusable="false">
            <circle cx="12" cy="12" r="9" />
            <polygon points="16 8 14 14 8 16 10 10 16 8" />
          </svg>
          <span>拿证路线图</span>
        </p>
        <h2 id="flow-title">学车拿证全流程</h2>
        <p>四阶段透明路线，一站式看清各科考试标准、必考项目、避坑要点与下一步行动。</p>
      </div>

      <div class="flow-header-aside">
        <div class="progress-summary-card" data-testid="roadmap-progress-summary">
          <div class="progress-summary-top">
            <span class="progress-summary-label">{{ progressSummaryLabel }}</span>
            <span class="progress-summary-meta">{{ progressSummaryMeta }}</span>
          </div>
          <div class="progress-segments" aria-hidden="true">
            <span
              v-for="stage in stages"
              :key="stage.id"
              :class="[
                'progress-segment',
                {
                  'is-done': isCompleted(stage.id),
                  'is-current': !completedStage && activeStage === stage.id,
                },
              ]"
            ></span>
          </div>
        </div>

        <button
          type="button"
          class="toggle-all-btn"
          data-testid="roadmap-toggle-all"
          :aria-expanded="allExpanded ? 'true' : 'false'"
          @click="toggleAll"
        >
          <span>{{ allExpanded ? '仅看当前科目' : '展开 4 科全景对比' }}</span>
        </button>
      </div>
    </div>

    <div class="flow-highway">
      <div class="highway-rail" aria-hidden="true">
        <span class="highway-rail-fill" :style="{ '--rail-progress': railProgressPercent }"></span>
      </div>

      <div class="flow-track">
        <article
          v-for="stage in stages"
          :key="stage.id"
          :class="[
            'flow-step',
            {
              active: activeStage === stage.id,
              'is-completed': isCompleted(stage.id),
              'is-upcoming': isUpcoming(stage.id),
              'is-expanded': expanded.includes(stage.id),
            },
          ]"
        >
          <span class="road-node" aria-hidden="true">
            <svg v-if="isCompleted(stage.id)" class="road-node-check" viewBox="0 0 16 16" focusable="false">
              <path d="M3.5 8.5 6.5 11.5 12.5 4.8" />
            </svg>
          </span>

          <button
            :id="`learning-flow-stage-${stage.id}-button`"
            type="button"
            class="flow-step-trigger"
            :aria-controls="`learning-flow-stage-${stage.id}-detail`"
            :aria-expanded="expanded.includes(stage.id) ? 'true' : 'false'"
            @click="toggle(stage.id)"
          >
            <div class="step-top-row">
              <div class="step-id-group">
                <span class="step-number">0{{ stage.id }}</span>
                <span class="step-icon" aria-hidden="true">
                  <svg v-if="stage.id === 1" viewBox="0 0 24 24" focusable="false">
                    <path d="M4 5.5A2.5 2.5 0 0 1 6.5 3H20v17H6.5A2.5 2.5 0 0 0 4 22V5.5Z" />
                    <path d="M8 7h8M8 11h6" />
                  </svg>
                  <svg v-else-if="stage.id === 2" viewBox="0 0 24 24" focusable="false">
                    <circle cx="12" cy="12" r="8.5" />
                    <circle cx="12" cy="12" r="2.2" />
                    <path d="M12 3.5v6.3M4.4 15.2l5.6-2.4M19.6 15.2l-5.6-2.4" />
                  </svg>
                  <svg v-else-if="stage.id === 3" viewBox="0 0 24 24" focusable="false">
                    <path d="M6 20 9.5 4h5L18 20" />
                    <path d="M12 7v3M12 13v3" />
                  </svg>
                  <svg v-else viewBox="0 0 24 24" focusable="false">
                    <path d="M12 3 5 6v6c0 4.5 3 7.8 7 9 4-1.2 7-4.5 7-9V6l-7-3Z" />
                    <path d="m9 12 2 2 4-4" />
                  </svg>
                </span>
              </div>
              <span class="step-marker" aria-hidden="true">{{ expanded.includes(stage.id) ? '−' : '+' }}</span>
            </div>

            <div class="step-heading">
              <span class="step-name">{{ stage.name }}</span>
              <span class="step-subtitle">{{ stage.subtitle }}</span>
            </div>

            <div class="step-chips">
              <span class="step-chip">{{ stage.modeBadge }}</span>
              <span class="step-chip step-chip--score">{{ stage.passLine }}</span>
              <span class="step-chip">{{ stage.duration }}</span>
            </div>
          </button>

          <div
            v-if="activeStage === stage.id || (completedStage && stage.id === 4) || (isCompleted(stage.id) && activeStage !== stage.id)"
            class="stage-meta-row"
          >
            <p v-if="activeStage === stage.id" class="stage-badge">
              {{ completedStage ? (persona?.reviewSubmitted ? '已结业（已评价）' : '已结业（可评价）') : isStudent ? '当前阶段' : '了解流程' }}
            </p>
            <p v-else-if="isCompleted(stage.id)" class="stage-done-badge">已通过</p>
            <p v-if="completedStage && stage.id === 4" class="stage-completion">已完成/结业</p>
          </div>
        </article>
      </div>
    </div>

    <div class="flow-details-stack">
      <div
        v-for="stage in stages"
        :key="`detail-${stage.id}`"
        v-show="expanded.includes(stage.id)"
        :id="`learning-flow-stage-${stage.id}-detail`"
        :class="[
          'stage-detail',
          {
            'is-active-detail': activeStage === stage.id,
            'is-completed-detail': isCompleted(stage.id),
          },
        ]"
        role="region"
        :aria-labelledby="`learning-flow-stage-${stage.id}-button`"
        :aria-hidden="expanded.includes(stage.id) ? 'false' : 'true'"
      >
        <div class="detail-primary-col">
          <div class="detail-head">
            <span class="detail-step-pill">阶段 0{{ stage.id }}</span>
            <h3 class="detail-title">{{ stage.name }} · {{ stage.fullTitle }}</h3>
          </div>
          <p class="detail-summary">{{ stage.detail }}</p>

          <dl class="detail-specs" :data-testid="`stage-${stage.id}-specs`">
            <div v-for="spec in stage.specs" :key="spec.label" class="spec-item">
              <dt>{{ spec.label }}</dt>
              <dd>{{ spec.value }}</dd>
            </div>
          </dl>

          <div class="detail-topics" :data-testid="`stage-${stage.id}-topics`">
            <span class="detail-block-label">{{ stage.topicsLabel }}</span>
            <ul class="topic-list">
              <li v-for="topic in stage.topics" :key="topic" class="topic-pill">
                <span class="topic-dot" aria-hidden="true"></span>
                <span>{{ topic }}</span>
              </li>
            </ul>
          </div>
        </div>

        <div class="detail-aside-col">
          <div class="tips-card" :data-testid="`stage-${stage.id}-tips`">
            <p class="tips-title">通关避坑贴士</p>
            <ul class="tips-list">
              <li v-for="tip in stage.tips" :key="tip">{{ tip }}</li>
            </ul>
          </div>

          <div class="detail-actions">
            <button
              type="button"
              class="detail-action-primary"
              :data-testid="`stage-${stage.id}-primary-action`"
              @click="triggerPrimaryAction(stage)"
            >
              <span>{{ stage.primaryAction.label }}</span>
              <span aria-hidden="true">→</span>
            </button>
            <button
              type="button"
              class="detail-action-secondary"
              :data-testid="`stage-${stage.id}-ai-action`"
              @click="emit('ask-ai', stage.aiPrompt)"
            >
              <span>问 AI 制定本阶段计划</span>
            </button>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue'

const props = defineProps({
  persona: { type: Object, default: () => ({ kind: 'GUEST' }) },
})

const emit = defineEmits(['toggle-stage', 'start-practice', 'find-school', 'open-lighting', 'ask-ai'])

const legacyIdentityFields = ['id', 'userId', 'studentId', 'username', 'displayName']

const stages = [
  {
    id: 1,
    name: '科目一',
    subtitle: '法规标志与交规基础',
    fullTitle: '道路交通安全法律、法规和相关知识',
    modeBadge: '机考理论',
    passLine: '90 分合格',
    duration: '约 7–10 天',
    detail: '掌握交通法规、标志标线、记分规则与基础安全常识，是整个拿证流程的入门门槛。',
    specs: [
      { label: '考试题量', value: '100 题（单选 + 判断）' },
      { label: '合格标准', value: '90 分及以上 / 45 分钟' },
      { label: '约考规则', value: '建档审核后可约 · 挂科满 10 日重约' },
    ],
    topicsLabel: '高频核心考点',
    topics: ['交通信号灯与交警手势', '禁令/指示/警告标志', '新规记分与罚款', '高速公路限速与车距', '优先通行与让行原则'],
    tips: [
      '不要死记硬背整套题库，先按「标志标线 / 扣分 / 速度」归类刷完，再集中消灭错题本。',
      '考前连续 3 次全真模拟稳定在 93 分以上，实考基本一次稳过。',
    ],
    primaryAction: { type: 'practice', subject: 1, label: '开始科目一刷题' },
    aiPrompt: '请帮我制定一份 7 天通过科目一的高效刷题与错题复盘计划。',
  },
  {
    id: 2,
    name: '科目二',
    subtitle: '五项场地精准控车',
    fullTitle: '场地驾驶技能实操考试',
    modeBadge: '场地实操',
    passLine: '80 分合格',
    duration: '约 15–20 天',
    detail: '完成场地驾驶项目，建立离合控速、方向盘打回与后视镜观察的精准车感。',
    specs: [
      { label: '必考项目', value: 'C1 五项 / C2 四项（免坡道）' },
      { label: '合格标准', value: '80 分及以上（满 100 分）' },
      { label: '约考规则', value: '科一通过满 10 日可约 · 最多 5 次机会' },
    ],
    topicsLabel: '场地必考项目',
    topics: ['倒车入库', '侧方停车', '坡道定点停车和起步（C1）', '曲线行驶', '直角转弯'],
    tips: [
      '科二核心不是背点位，而是用离合把车速压稳压慢；车慢一分，修方向的时间就多一倍。',
      '上车先调座椅靠背、后视镜角度并系安全带，避免坐姿偏差导致所有参考点整体漂移。',
    ],
    primaryAction: { type: 'schools', label: '查看高口碑驾校' },
    aiPrompt: '科目二倒车入库和坡道定点老是压线，应该怎么安排练车节奏？',
  },
  {
    id: 3,
    name: '科目三',
    subtitle: '实际道路与灯光考核',
    fullTitle: '道路驾驶技能实操考试',
    modeBadge: '道路实操',
    passLine: '90 分合格',
    duration: '约 10–15 天',
    detail: '在真实社会道路中完成 16 项规范操作，重点考察灯光反应、档速匹配与安全观察意识。',
    specs: [
      { label: '考试项目', value: '上车准备 + 模拟灯光 + 3 公里路考' },
      { label: '合格标准', value: '90 分及以上（细节扣分严）' },
      { label: '约考规则', value: 'C1 科一满 30 日 / C2 满 20 日可约' },
    ],
    topicsLabel: '核心路考环节',
    topics: ['绕车检查与模拟灯光', '起步与加减挡操作', '直线行驶', '变更车道与超车', '通过路口/学校/人行横道', '靠边停车 30cm'],
    tips: [
      '模拟灯光是第一道鬼门关，考前先用语音盲测练到听完指令 3 秒内条件反射完成操作。',
      '转向灯必须打满 3 秒再动方向盘，经过路口、人行横道与公交站务必轻点刹车并左右观察。',
    ],
    primaryAction: { type: 'lighting', label: '体验科三模拟灯光' },
    aiPrompt: '科目三路考最容易直接挂科的 5 个细节有哪些？考前怎么模拟演练？',
  },
  {
    id: 4,
    name: '科目四',
    subtitle: '安全文明与应急处置',
    fullTitle: '安全文明驾驶常识（最后一科）',
    modeBadge: '机考理论',
    passLine: '90 分合格',
    duration: '约 5–7 天',
    detail: '复习安全文明驾驶常识、复杂天气与突发险情处置，通关即可宣誓领取驾驶证。',
    specs: [
      { label: '考试题量', value: '50 题（含 10 道多选题，每题 2 分）' },
      { label: '合格标准', value: '90 分及以上 / 45 分钟' },
      { label: '拿证衔接', value: '科三通过后可随时约考 · 不限预约次数' },
    ],
    topicsLabel: '重点拉分题型',
    topics: ['多选题专项防漏选', '雨雪雾/山区夜间安全行车', '爆胎/刹车失灵应急避险', '事故现场救护与动画情景题', '文明礼让与防御性驾驶'],
    tips: [
      '科四最容易丢分的是后 10 道多选题（错选、漏选均不得分），务必专项集中刷透。',
      '遇到紧急情况类题目牢记「先减速控方向、安全避让、不急打方向/不空挡滑行」原则。',
    ],
    primaryAction: { type: 'practice', subject: 4, label: '开始科目四刷题' },
    aiPrompt: '科目四多选题怎么避免漏选？请给我一套考前 3 天冲刺复盘方案。',
  },
]

const isStudent = computed(() => props.persona?.kind === 'STUDENT')
const identityKey = computed(() => props.persona?.identityKey)
const legacyIdentity = computed(() => {
  const persona = props.persona || {}
  if (persona.identityKey !== undefined && persona.identityKey !== null && persona.identityKey !== '') {
    return `identityKey:${persona.identityKey}`
  }
  const field = legacyIdentityFields.find((key) => persona[key] !== undefined && persona[key] !== null && persona[key] !== '')
  return field ? `${field}:${persona[field]}` : `kind:${persona.kind || 'GUEST'}`
})

const learningStage = computed(() => Number(props.persona?.learningStage || 1))
const completedStage = computed(() => isStudent.value && learningStage.value === 5)
const activeStage = computed(() => {
  if (!isStudent.value) return 1
  return completedStage.value ? 4 : Math.min(Math.max(learningStage.value, 1), 4)
})

const completedCount = computed(() => {
  if (!isStudent.value) return 0
  if (completedStage.value) return 4
  return Math.min(Math.max(learningStage.value - 1, 0), 3)
})

const activeStageInfo = computed(() => stages.find((s) => s.id === activeStage.value) || stages[0])

const progressSummaryLabel = computed(() => {
  if (!isStudent.value) return '4 科全流程 · 常规 45–60 天拿证'
  if (completedStage.value) return '已完成 4/4 科 · 全部通关拿证'
  return `已完成 ${completedCount.value}/4 科 · 当前冲刺 ${activeStageInfo.value.name}`
})

const progressSummaryMeta = computed(() => {
  if (!isStudent.value) return 'C1 / C2 通用路线'
  if (completedStage.value) return '恭喜结业'
  return `第 ${activeStage.value} 站 / 共 4 站`
})

const railProgressPercent = computed(() => {
  if (!isStudent.value) return '16%'
  if (completedStage.value) return '100%'
  const map = { 1: '12%', 2: '42%', 3: '72%', 4: '96%' }
  return map[activeStage.value] || '12%'
})

const expanded = ref([activeStage.value])
const allExpanded = computed(() => stages.every((stage) => expanded.value.includes(stage.id)))

watch([identityKey, legacyIdentity, isStudent, () => props.persona?.learningStage, activeStage], () => {
  expanded.value = [activeStage.value]
})

function isCompleted(stageId) {
  if (!isStudent.value) return false
  if (completedStage.value) return true
  return stageId < activeStage.value
}

function isUpcoming(stageId) {
  if (!isStudent.value) return stageId > activeStage.value
  if (completedStage.value) return false
  return stageId > activeStage.value
}

function toggle(id) {
  expanded.value = expanded.value.includes(id)
    ? expanded.value.filter((item) => item !== id)
    : [...expanded.value, id]
  emit('toggle-stage', id)
}

function toggleAll() {
  expanded.value = allExpanded.value ? [activeStage.value] : stages.map((stage) => stage.id)
}

function triggerPrimaryAction(stage) {
  const action = stage?.primaryAction
  if (!action) return
  if (action.type === 'practice') {
    emit('start-practice', { subject: action.subject })
  } else if (action.type === 'schools') {
    emit('find-school')
  } else if (action.type === 'lighting') {
    emit('open-lighting')
  }
}
</script>

<style scoped>
.home-section {
  display: flex;
  flex-direction: column;
  min-inline-size: 0;
  padding: clamp(24px, 3vw, 34px);
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 20px;
  background: var(--hp-surface, #ffffff);
  box-shadow: var(--hp-shadow-xs, 0 1px 2px rgba(15, 23, 42, 0.04));
  scroll-margin-top: 76px;
}

.flow-header {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px 24px;
}

.section-heading {
  max-inline-size: 560px;
}

.eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0 0 8px;
  color: var(--hp-primary, #2563eb);
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.02em;
}

.eyebrow-icon {
  inline-size: 15px;
  block-size: 15px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2;
  stroke-linecap: round;
  stroke-linejoin: round;
}

h2 {
  margin: 0;
  color: var(--hp-ink, #0f172a);
  font-size: clamp(22px, 2.2vw, 26px);
  font-weight: 800;
  line-height: 1.25;
  letter-spacing: -0.02em;
}

.section-heading p:last-child {
  margin: 6px 0 0;
  color: var(--hp-ink-muted, #526074);
  font-size: 13.5px;
  line-height: 1.65;
}

.flow-header-aside {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}

.progress-summary-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-inline-size: min(290px, 100%);
  padding: 10px 14px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 12px;
  background: #f8fafc;
}

.progress-summary-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: 12px;
}

.progress-summary-label {
  color: var(--hp-ink, #0f172a);
  font-weight: 700;
}

.progress-summary-meta {
  color: var(--hp-primary, #2563eb);
  font-weight: 600;
  white-space: nowrap;
}

.progress-segments {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 6px;
}

.progress-segment {
  block-size: 5px;
  border-radius: 999px;
  background: #e2e8f0;
  transition: background-color 220ms var(--hp-ease, ease);
}

.progress-segment.is-done {
  background: #059669;
}

.progress-segment.is-current {
  background: var(--hp-primary, #2563eb);
}

.toggle-all-btn {
  min-block-size: 40px;
  padding: 0 14px;
  border: 1px solid var(--hp-border-strong, #cbd5e1);
  border-radius: 10px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink-secondary, #334155);
  cursor: pointer;
  font: inherit;
  font-size: 12.5px;
  font-weight: 600;
  white-space: nowrap;
  transition: border-color 160ms var(--hp-ease, ease), background-color 160ms var(--hp-ease, ease), color 160ms var(--hp-ease, ease);
}

.toggle-all-btn:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.toggle-all-btn:focus-visible,
.flow-step-trigger:focus-visible,
.detail-action-primary:focus-visible,
.detail-action-secondary:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

/* Horizontal 4-Station Milestone Highway */
.flow-highway {
  position: relative;
  margin-block-start: 28px;
}

.highway-rail {
  position: absolute;
  inset-inline: 10%;
  inset-block-start: 11px;
  block-size: 4px;
  border-radius: 999px;
  background: repeating-linear-gradient(
    90deg,
    #cbd5e1 0 10px,
    transparent 10px 16px
  );
  background-color: #e2e8f0;
  overflow: hidden;
  pointer-events: none;
}

.highway-rail-fill {
  display: block;
  inline-size: var(--rail-progress, 16%);
  block-size: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #059669 0%, #2563eb 100%);
  transition: inline-size 360ms var(--hp-ease, ease);
}

.flow-track {
  position: relative;
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 16px;
  padding-block-start: 28px;
}

.flow-step {
  position: relative;
  display: flex;
  flex-direction: column;
  min-inline-size: 0;
  padding: 16px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 16px;
  background: #f8fafc;
  transition:
    border-color 180ms var(--hp-ease, ease),
    background-color 180ms var(--hp-ease, ease),
    box-shadow 180ms var(--hp-ease, ease),
    transform 180ms var(--hp-ease, ease);
}

.flow-step:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-surface, #ffffff);
  box-shadow: var(--hp-shadow-sm, 0 4px 16px rgba(15, 23, 42, 0.05));
  transform: translateY(-2px);
}

.flow-step.is-expanded {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-surface, #ffffff);
  box-shadow: 0 6px 18px rgba(37, 99, 235, 0.08);
}

.flow-step.active {
  border-color: var(--hp-primary, #2563eb);
  background: linear-gradient(180deg, #eff6ff 0%, #ffffff 76%);
  box-shadow: 0 8px 22px rgba(37, 99, 235, 0.11);
}

.flow-step.is-completed:not(.active) {
  border-color: #a7f3d0;
  background: linear-gradient(180deg, #ecfdf5 0%, #ffffff 74%);
}

.road-node {
  position: absolute;
  inset-block-start: -24px;
  inset-inline-start: 50%;
  transform: translateX(-50%);
  display: inline-grid;
  place-items: center;
  inline-size: 20px;
  block-size: 20px;
  border: 3px solid var(--hp-surface, #ffffff);
  border-radius: 999px;
  background: #cbd5e1;
  box-shadow: 0 0 0 1px #cbd5e1;
  transition: background-color 200ms var(--hp-ease, ease), box-shadow 200ms var(--hp-ease, ease);
}

.flow-step.is-completed .road-node {
  background: #059669;
  box-shadow: 0 0 0 2px rgba(5, 150, 105, 0.22);
}

.flow-step.active .road-node {
  background: var(--hp-primary, #2563eb);
  box-shadow: 0 0 0 4px rgba(37, 99, 235, 0.22);
}

.road-node-check {
  inline-size: 10px;
  block-size: 10px;
  fill: none;
  stroke: #ffffff;
  stroke-width: 2.6;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.flow-step-trigger {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 10px;
  inline-size: 100%;
  padding: 0;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: var(--hp-ink, #0f172a);
  cursor: pointer;
  font: inherit;
  text-align: start;
}

.step-top-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.step-id-group {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.step-number {
  display: inline-grid;
  place-items: center;
  inline-size: 30px;
  block-size: 26px;
  border-radius: 8px;
  background: var(--hp-surface, #ffffff);
  border: 1px solid var(--hp-border, #e5e7eb);
  color: var(--hp-ink-secondary, #334155);
  font-size: 12px;
  font-weight: 800;
  font-variant-numeric: tabular-nums;
}

.flow-step.active .step-number {
  border-color: var(--hp-primary, #2563eb);
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
}

.flow-step.is-completed:not(.active) .step-number {
  border-color: #059669;
  background: #059669;
  color: #ffffff;
}

.step-icon {
  display: inline-grid;
  place-items: center;
  inline-size: 28px;
  block-size: 28px;
  border-radius: 8px;
  background: #eff6ff;
  color: var(--hp-primary, #2563eb);
}

.flow-step.is-completed:not(.active) .step-icon {
  background: #ecfdf5;
  color: #047857;
}

.step-icon svg {
  inline-size: 16px;
  block-size: 16px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.9;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.step-marker {
  display: inline-grid;
  place-items: center;
  inline-size: 26px;
  block-size: 26px;
  border-radius: 8px;
  background: rgba(15, 23, 42, 0.04);
  color: var(--hp-ink-muted, #526074);
  font-size: 17px;
  font-weight: 600;
  line-height: 1;
}

.flow-step.active .step-marker,
.flow-step.is-expanded .step-marker {
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.step-heading {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.step-name {
  color: var(--hp-ink, #0f172a);
  font-size: 17px;
  font-weight: 800;
  letter-spacing: -0.015em;
}

.step-subtitle {
  color: var(--hp-ink-muted, #526074);
  font-size: 12.5px;
  line-height: 1.45;
}

.step-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-block-start: 2px;
}

.step-chip {
  padding: 2px 8px;
  border-radius: 6px;
  background: #edf1f7;
  color: var(--hp-ink-secondary, #334155);
  font-size: 11px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.step-chip--score {
  background: #eff6ff;
  color: #1d4ed8;
}

.stage-meta-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-block-start: 10px;
  padding-block-start: 10px;
  border-top: 1px dashed var(--hp-border, #e5e7eb);
}

.stage-badge {
  display: inline-flex;
  align-items: center;
  margin: 0;
  padding: 2px 9px;
  border-radius: 999px;
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
  font-size: 11px;
  font-weight: 700;
}

.stage-done-badge,
.stage-completion {
  display: inline-flex;
  align-items: center;
  margin: 0;
  padding: 2px 9px;
  border: 1px solid var(--hp-success-line, #a7f3d0);
  border-radius: 999px;
  background: var(--hp-success-tint, #ecfdf5);
  color: var(--hp-success, #047857);
  font-size: 11px;
  font-weight: 700;
}

/* Full-width Expanded Stage Detail Showcase */
.flow-details-stack {
  display: grid;
  gap: 14px;
  margin-block-start: 18px;
}

.stage-detail {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(0, 1fr);
  gap: 20px 28px;
  padding: 20px 24px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-inline-start: 4px solid var(--hp-primary, #2563eb);
  border-radius: 16px;
  background: linear-gradient(135deg, #f8fafc 0%, #ffffff 55%);
}

.stage-detail.is-completed-detail:not(.is-active-detail) {
  border-inline-start-color: #059669;
  background: linear-gradient(135deg, #f0fdf4 0%, #ffffff 55%);
}

.detail-primary-col {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-inline-size: 0;
}

.detail-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.detail-step-pill {
  padding: 3px 9px;
  border-radius: 999px;
  background: var(--hp-primary-tint, #eff6ff);
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  color: var(--hp-primary, #2563eb);
  font-size: 11px;
  font-weight: 700;
}

.detail-title {
  margin: 0;
  color: var(--hp-ink, #0f172a);
  font-size: 17px;
  font-weight: 800;
  line-height: 1.3;
}

.detail-summary {
  margin: 0;
  color: var(--hp-ink-secondary, #334155);
  font-size: 13.5px;
  line-height: 1.65;
}

.detail-specs {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin: 0;
}

.spec-item {
  padding: 10px 12px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 10px;
  background: var(--hp-surface, #ffffff);
}

.spec-item dt {
  color: var(--hp-ink-muted, #526074);
  font-size: 11px;
  font-weight: 600;
}

.spec-item dd {
  margin: 4px 0 0;
  color: var(--hp-ink, #0f172a);
  font-size: 12.5px;
  font-weight: 700;
  line-height: 1.4;
}

.detail-topics {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.detail-block-label {
  color: var(--hp-ink-muted, #526074);
  font-size: 12px;
  font-weight: 700;
}

.topic-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.topic-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 11px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 999px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink-secondary, #334155);
  font-size: 12.5px;
  font-weight: 600;
}

.topic-dot {
  inline-size: 6px;
  block-size: 6px;
  border-radius: 999px;
  background: var(--hp-primary, #2563eb);
  flex: none;
}

.detail-aside-col {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 14px;
  min-inline-size: 0;
}

.tips-card {
  padding: 14px 16px;
  border: 1px solid var(--hp-warning-line, #fde68a);
  border-radius: 12px;
  background: var(--hp-warning-tint, #fffbeb);
}

.tips-title {
  margin: 0 0 8px;
  color: var(--hp-warning, #b45309);
  font-size: 12.5px;
  font-weight: 800;
}

.tips-list {
  margin: 0;
  padding-inline-start: 16px;
  display: grid;
  gap: 6px;
  color: #78350f;
  font-size: 12.5px;
  line-height: 1.6;
}

.detail-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}

.detail-action-primary,
.detail-action-secondary {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-block-size: 38px;
  padding: 0 15px;
  border-radius: 10px;
  cursor: pointer;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  transition: background-color 160ms var(--hp-ease, ease), border-color 160ms var(--hp-ease, ease), color 160ms var(--hp-ease, ease);
}

.detail-action-primary {
  border: 1px solid var(--hp-primary, #2563eb);
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
}

.detail-action-primary:hover {
  border-color: var(--hp-primary-hover, #1d4ed8);
  background: var(--hp-primary-hover, #1d4ed8);
}

.detail-action-secondary {
  border: 1px solid var(--hp-border-strong, #cbd5e1);
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink-secondary, #334155);
}

.detail-action-secondary:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

@media (max-width: 1040px) {
  .highway-rail {
    display: none;
  }

  .flow-track {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    padding-block-start: 0;
  }

  .road-node {
    display: none;
  }

  .stage-detail {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 640px) {
  .home-section {
    padding: 20px 16px;
    border-radius: 16px;
  }

  .flow-track {
    grid-template-columns: 1fr;
    gap: 12px;
  }

  .detail-specs {
    grid-template-columns: 1fr;
  }

  .stage-detail {
    padding: 16px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .flow-step,
  .road-node,
  .highway-rail-fill,
  .progress-segment,
  .toggle-all-btn,
  .detail-action-primary,
  .detail-action-secondary {
    transition: none;
  }

  .flow-step:hover {
    transform: none;
  }
}
</style>
