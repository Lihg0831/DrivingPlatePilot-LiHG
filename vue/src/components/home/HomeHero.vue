<template>
  <section class="hero-section" aria-labelledby="home-hero-title">
    <div class="hero-copy">
      <div class="hero-badges">
        <p class="eyebrow">
          <svg class="eyebrow-icon" viewBox="0 0 24 24" aria-hidden="true" focusable="false">
            <path d="M7 17 17 7M8 7h9v9" />
          </svg>
          <span>驾培服务平台 · 从第一道题开始</span>
        </p>
        <button type="button" class="ai-pill-trigger" @click="emit('open-ai')">
          <span class="ai-pill-dot" aria-hidden="true"></span>
          <span>全角色 AI 副驾赋能</span>
        </button>
      </div>

      <h1 id="home-hero-title" class="hero-title">
        <span class="hero-title-line">学车有路径</span>
        <span class="hero-title-line hero-title-accent">练习有反馈</span>
      </h1>

      <p class="hero-description">
        {{ isStudent ? '把今天的学习任务集中在这里，按阶段稳步通过每一科。' : '先练习、再了解流程，也可以从公开驾校榜单开始选择。' }}
      </p>

      <div class="hero-actions">
        <button class="primary-action start-practice" data-testid="start-practice" type="button" @click="startPractice">
          <span>{{ practiceLabel }}</span>
          <svg class="btn-arrow" viewBox="0 0 24 24" aria-hidden="true" focusable="false">
            <path d="M5 12h14m-6-6 6 6-6 6" />
          </svg>
        </button>
        <button class="secondary-action find-school" data-testid="find-school" type="button" @click="emit('find-school')">
          <span>找驾校</span>
        </button>
      </div>

      <div class="hero-support-actions">
        <button type="button" class="text-action" data-testid="open-workspace" @click="emit('open-workspace', $event)">
          {{ workspaceActionLabel }}
        </button>
        <button type="button" class="text-action text-action-ai" @click="emit('open-ai')">
          <svg class="inline-icon" viewBox="0 0 24 24" aria-hidden="true" focusable="false">
            <path d="M12 3a7 7 0 0 0-7 7v4a3 3 0 0 0 3 3h1v-6H7v-1a5 5 0 0 1 10 0v1h-2v6h1a3 3 0 0 0 3-3v-4a7 7 0 0 0-7-7Z" />
            <path d="M12 17v4" />
          </svg>
          <span>咨询 AI 学车助手</span>
        </button>
      </div>

      <div v-if="isStudent" class="student-data-status" aria-live="polite">
        <div v-if="studentWrongBookLoading" class="state-skeleton" data-testid="student-wrong-book-loading"><span></span><span></span></div>
        <div v-else-if="studentWrongBookError" class="state-error" data-testid="student-wrong-book-error">错题不可用：{{ studentWrongBookError }}<button type="button" class="text-action" data-testid="retry-wrong-book" @click="retryWrongBook?.()">重试</button></div>
        <div v-if="studentRecordsLoading" class="state-skeleton" data-testid="student-records-loading"><span></span><span></span></div>
        <div v-else-if="studentRecordsError" class="state-error" data-testid="student-records-error">成绩不可用：{{ studentRecordsError }}<button type="button" class="text-action" data-testid="retry-records" @click="retryRecords?.()">重试</button></div>
      </div>

      <div class="hero-pillars" aria-label="平台特色亮点">
        <div class="hero-pillar">
          <span class="pillar-icon" aria-hidden="true">
            <svg viewBox="0 0 24 24"><path d="m5 12 5 5L20 7" /></svg>
          </span>
          <div>
            <strong>即点即刷真题</strong>
            <span>科一/科四即时判题解析</span>
          </div>
        </div>
        <div class="hero-pillar">
          <span class="pillar-icon pillar-icon--amber" aria-hidden="true">
            <svg viewBox="0 0 24 24"><path d="M12 3a7 7 0 0 0-7 7v4a3 3 0 0 0 3 3h1v-6H7v-1a5 5 0 0 1 10 0v1h-2v6h1a3 3 0 0 0 3-3v-4a7 7 0 0 0-7-7Z" /></svg>
          </span>
          <div>
            <strong>AI 副驾全流程</strong>
            <span>学员、教练、驾校协同赋能</span>
          </div>
        </div>
        <div class="hero-pillar">
          <span class="pillar-icon pillar-icon--coral" aria-hidden="true">
            <svg viewBox="0 0 24 24"><circle cx="12" cy="8.5" r="5" /><path d="M8.5 13 7 21l5-2.5L17 21l-1.5-8" /></svg>
          </span>
          <div>
            <strong>驾校透明口碑</strong>
            <span>公开班型价格与学员实评</span>
          </div>
        </div>
      </div>
    </div>

    <div class="hero-visual-stack">
      <div class="hero-media">
        <img
          v-if="!imageError"
          :src="heroImage"
          loading="eager"
          alt="学员在教练陪同下进行车内驾驶练习"
          @error="imageError = true"
        />
        <div v-else class="hero-fallback" role="img" aria-label="车内驾驶练习图片暂时无法加载">
          <span>安全陪练，从第一步开始</span>
          <small>车内驾驶练习场景</small>
        </div>

        <div class="media-overlay-top" aria-hidden="true">
          <span class="media-tag-dark">科一至科四 · 全程导航</span>
          <span class="media-tag-amber">AI 实时答疑</span>
        </div>
        <div class="media-overlay-bottom" aria-hidden="true">
          <span class="media-caption-title">边练边懂 · 透明选校</span>
          <span class="media-caption-sub">学员练题 · 教练带教 · 驾校直招</span>
        </div>
      </div>

      <div class="hero-telemetry-card">
        <div class="telemetry-head">
          <span class="telemetry-title">{{ isStudent ? '我的学车仪表盘' : '平台公开透明数据' }}</span>
          <span class="telemetry-pill" aria-hidden="true">实时同步</span>
        </div>

        <div v-if="isStudent" class="student-snapshot" aria-label="学习状态">
          <div class="stat-cell"><span>当前阶段</span><strong>{{ stageLabel }}</strong></div>
          <div class="stat-cell"><span>错题待巩固</span><strong>{{ wrongBookLabel }}</strong></div>
          <div class="stat-cell"><span>最近成绩</span><strong>{{ recordsLabel }}</strong></div>
          <div class="stat-cell"><span>报名状态</span><strong>{{ enrollmentStatusLabel }}</strong></div>
        </div>
        <div v-else-if="statsLoading" class="public-stats skeleton-stats" aria-label="公开平台统计加载中">
          <div v-for="label in ['驾校', '教练', '评价']" :key="label" class="stat-cell">
            <strong class="skeleton-bar" data-testid="stat-skeleton-bar" aria-hidden="true"></strong>
            <span>{{ label }}</span>
          </div>
        </div>
        <div v-else class="public-stats" aria-label="公开平台统计">
          <div class="stat-cell"><strong>{{ stats.schools ?? 0 }}</strong><span>家驾校</span></div>
          <div class="stat-cell"><strong>{{ stats.coaches ?? 0 }}</strong><span>位教练</span></div>
          <div class="stat-cell stat-cell-highlight"><strong>{{ stats.reviews ?? 0 }}</strong><span>条评价</span></div>
        </div>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, ref } from 'vue'
import heroImage from '@/assets/imgs/home-hero.jpg'

const props = defineProps({
  persona: { type: Object, default: () => ({ kind: 'GUEST' }) },
  stats: { type: Object, default: () => ({ schools: 0, coaches: 0, reviews: 0 }) },
  statsLoading: { type: Boolean, default: false },
  studentEnrollmentLoading: Boolean,
  studentEnrollmentError: { type: String, default: '' },
  studentWrongBookLoading: Boolean,
  studentWrongBookError: { type: String, default: '' },
  retryWrongBook: { type: Function, default: null },
  studentRecordsLoading: Boolean,
  studentRecordsError: { type: String, default: '' },
  retryRecords: { type: Function, default: null },
})
const emit = defineEmits(['start-practice', 'find-school', 'open-workspace', 'open-ai'])
const imageError = ref(false)
const isStudent = computed(() => props.persona?.kind === 'STUDENT')
const wrongBookKnown = computed(() => !props.studentWrongBookLoading && !props.studentWrongBookError)
const practiceLabel = computed(() => {
  const wrongCount = Number(props.persona?.wrongCount || 0)
  return isStudent.value && wrongBookKnown.value && wrongCount > 0 ? `巩固 ${wrongCount} 道错题` : '开始科目一练习'
})
function startPractice() {
  const wrongCount = Number(props.persona?.wrongCount || 0)
  emit('start-practice', isStudent.value && wrongBookKnown.value && wrongCount > 0
    ? { subject: 1, mode: 'WRONG_BOOK', wrongCount }
    : { subject: 1, mode: 'PRACTICE' })
}
const wrongBookLabel = computed(() => {
  if (props.studentWrongBookLoading) return '加载中'
  if (props.studentWrongBookError) return '暂不可用'
  return props.persona?.wrongCount == null || Number(props.persona.wrongCount) === 0
    ? '暂无'
    : `${props.persona.wrongCount} 道`
})
const recordsLabel = computed(() => {
  if (props.studentRecordsLoading) return '加载中'
  if (props.studentRecordsError) return '暂不可用'
  return props.persona?.latestScore ?? '暂无'
})
const enrollmentStatusLabel = computed(() => {
  if (props.studentEnrollmentLoading) return '加载中'
  if (props.studentEnrollmentError) return '暂不可用'
  return props.persona?.enrollmentLabel || '尚未报名驾校'
})
const stageLabel = computed(() => {
  const stage = Number(props.persona?.learningStage || 1)
  return ({ 1: '科目一阶段', 2: '科目二阶段', 3: '科目三阶段', 4: '科目四阶段', 5: '已结业（可评价）' })[stage] || '科目一阶段'
})
const workspaceActionLabel = computed(() => {
  if (isStudent.value) return '进入学习工作台'
  const kind = String(props.persona?.kind || 'GUEST').toUpperCase()
  return kind !== 'GUEST' ? '进入工作台' : '登录 / 注册'
})
</script>

<style scoped>
.hero-section {
  display: grid;
  grid-template-columns: minmax(0, 7fr) minmax(320px, 5fr);
  gap: clamp(20px, 2.8vw, 30px);
  align-items: stretch;
  padding-block: 16px 12px;
}

.hero-copy {
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  min-inline-size: 0;
  padding: clamp(28px, 3.6vw, 42px);
  border: 1px solid var(--hp-border, #e2d9c8);
  border-radius: 26px;
  background: var(--hp-surface, #fffdf9);
  box-shadow: var(--hp-shadow-sm, 0 2px 10px rgba(23, 35, 30, 0.045));
  overflow: clip;
}

.hero-copy::before {
  content: "";
  position: absolute;
  inset-block-start: 0;
  inset-inline: 0;
  block-size: 4px;
  background: linear-gradient(90deg, var(--hp-green, #0e6b4b) 0%, var(--hp-green-vivid, #158f64) 62%, var(--hp-amber, #f5b027) 100%);
}

.hero-badges {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin-block-end: 22px;
}

.eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  margin: 0;
  padding: 6px 12px;
  border-radius: 999px;
  background: var(--hp-green, #0e6b4b);
  color: #fff;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.02em;
}

.eyebrow-icon,
.btn-arrow,
.inline-icon {
  inline-size: 15px;
  block-size: 15px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2.2;
  stroke-linecap: round;
  stroke-linejoin: round;
  flex: none;
}

.ai-pill-trigger {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-block-size: 30px;
  padding: 4px 12px;
  border: 1px solid var(--hp-coral-line, #f8c6b4);
  border-radius: 999px;
  background: var(--hp-coral-tint, #fff1eb);
  color: #a93b18;
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 700;
  transition: transform 200ms var(--hp-ease, ease), border-color 200ms var(--hp-ease, ease), background-color 200ms var(--hp-ease, ease);
}

.ai-pill-trigger:hover {
  border-color: var(--hp-coral, #e45e32);
  background: #ffe6dc;
  transform: translateY(-1px);
}

.ai-pill-dot {
  inline-size: 7px;
  block-size: 7px;
  border-radius: 999px;
  background: var(--hp-coral, #e45e32);
  box-shadow: 0 0 0 3px rgba(228, 94, 50, 0.2);
}

.hero-title {
  margin: 0;
  color: var(--hp-ink, #17231e);
  font-size: clamp(36px, 4.4vw, 58px);
  font-weight: 900;
  line-height: 1.12;
  letter-spacing: -0.025em;
}

.hero-title-line {
  display: block;
}

.hero-title-accent {
  position: relative;
  z-index: 0;
  display: inline-block;
  margin-block-start: 4px;
  color: var(--hp-green, #0e6b4b);
}

.hero-title-accent::after {
  content: "";
  position: absolute;
  inset-inline: -2px;
  inset-block-end: 3px;
  z-index: -1;
  block-size: 12px;
  border-radius: 999px;
  background: rgba(245, 176, 39, 0.42);
}

.hero-description {
  max-inline-size: 520px;
  margin: 22px 0 0;
  color: var(--hp-ink-secondary, #485850);
  font-size: 16px;
  line-height: 1.75;
}

.hero-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 14px;
  margin-block-start: 30px;
}

button {
  min-block-size: 46px;
  border: 0;
  border-radius: 12px;
  cursor: pointer;
  font: inherit;
  font-weight: 700;
}

button:focus-visible {
  outline: 3px solid var(--hp-green, #0e6b4b);
  outline-offset: 3px;
}

.primary-action {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  padding: 0 24px;
  background: linear-gradient(135deg, var(--hp-green-vivid, #158f64), var(--hp-green, #0e6b4b));
  color: #fff;
  box-shadow: 0 10px 24px rgba(14, 107, 75, 0.24);
  transition: transform 220ms var(--hp-ease, ease), box-shadow 220ms var(--hp-ease, ease), filter 220ms var(--hp-ease, ease);
}

.primary-action:hover {
  transform: translateY(-2px);
  box-shadow: 0 14px 30px rgba(14, 107, 75, 0.3);
  filter: brightness(1.04);
}

.primary-action:hover .btn-arrow {
  transform: translateX(3px);
}

.btn-arrow {
  transition: transform 220ms var(--hp-ease, ease);
}

.secondary-action {
  padding: 0 24px;
  border: 1.5px solid var(--hp-border-strong, #cfc3ad);
  background: var(--hp-surface-soft, #f5efe2);
  color: var(--hp-ink, #17231e);
  transition: transform 220ms var(--hp-ease, ease), border-color 220ms var(--hp-ease, ease), background-color 220ms var(--hp-ease, ease);
}

.secondary-action:hover {
  border-color: var(--hp-green, #0e6b4b);
  background: var(--hp-green-tint, #eaf7f1);
  color: var(--hp-green, #0e6b4b);
  transform: translateY(-2px);
}

.hero-support-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 22px;
  margin-block-start: 20px;
  padding-block-start: 18px;
  border-top: 1px dashed var(--hp-border, #e2d9c8);
}

.text-action {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-block-size: 32px;
  padding: 0 2px;
  border-radius: 6px;
  background: transparent;
  color: var(--hp-ink-secondary, #485850);
  font-size: 13px;
  font-weight: 700;
  transition: color 180ms var(--hp-ease, ease);
}

.text-action:hover {
  color: var(--hp-green, #0e6b4b);
}

.text-action-ai {
  color: var(--hp-green, #0e6b4b);
}

.student-data-status {
  display: grid;
  gap: 8px;
  margin-block-start: 16px;
  max-inline-size: 460px;
}

.hero-pillars {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin-block-start: 28px;
  padding-block-start: 20px;
  border-top: 1px solid #ede5d6;
}

.hero-pillar {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  min-inline-size: 0;
  padding: 11px 12px;
  border: 1px solid #ece4d5;
  border-radius: 14px;
  background: var(--hp-surface-soft, #f5efe2);
}

.pillar-icon {
  display: inline-grid;
  place-items: center;
  flex: none;
  inline-size: 28px;
  block-size: 28px;
  border-radius: 9px;
  background: var(--hp-green-tint, #eaf7f1);
  color: var(--hp-green, #0e6b4b);
}

.pillar-icon--amber {
  background: var(--hp-amber-tint, #fff6df);
  color: var(--hp-amber-text, #8a5600);
}

.pillar-icon--coral {
  background: var(--hp-coral-tint, #fff1eb);
  color: #a93b18;
}

.pillar-icon svg {
  inline-size: 14px;
  block-size: 14px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2.2;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.hero-pillar strong {
  display: block;
  color: var(--hp-ink, #17231e);
  font-size: 13px;
  font-weight: 800;
  line-height: 1.3;
}

.hero-pillar span {
  display: block;
  margin-block-start: 3px;
  color: var(--hp-ink-muted, #62716a);
  font-size: 11px;
  line-height: 1.45;
}

.state-skeleton {
  display: grid;
  gap: 8px;
  padding: 10px 14px;
  border-inline-start: 3px solid var(--hp-border-strong, #cfc3ad);
  border-radius: 8px;
  background: var(--hp-surface-soft, #f5efe2);
}

.state-skeleton span {
  display: block;
  inline-size: 100%;
  block-size: 11px;
  border-radius: 4px;
  background: #e5dccb;
}

.state-skeleton span:last-child {
  inline-size: 66%;
}

.state-error {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  border-radius: 10px;
  background: #fdf2f2;
  color: var(--hp-danger, #c94a4a);
  font-size: 12px;
  font-weight: 600;
}

.hero-visual-stack {
  display: grid;
  grid-template-rows: minmax(0, 1fr) auto;
  gap: 18px;
  min-inline-size: 0;
}

.hero-media {
  position: relative;
  min-inline-size: 0;
  overflow: clip;
  aspect-ratio: 4 / 3;
  border: 1px solid var(--hp-border, #e2d9c8);
  border-radius: 26px;
  background: var(--hp-asphalt, #14241e);
  box-shadow: var(--hp-shadow-md, 0 14px 36px rgba(23, 35, 30, 0.08));
}

.hero-media img {
  display: block;
  inline-size: 100%;
  block-size: 100%;
  object-fit: cover;
  transition: transform 680ms var(--hp-ease, ease);
}

.hero-media:hover img {
  transform: scale(1.03);
}

.hero-fallback {
  display: grid;
  place-content: center;
  block-size: 100%;
  padding: 32px;
  background: linear-gradient(145deg, var(--hp-asphalt, #14241e), var(--hp-green, #0e6b4b));
  color: #fff;
  text-align: center;
}

.hero-fallback span {
  font-size: 20px;
  font-weight: 800;
}

.hero-fallback small {
  margin-block-start: 8px;
  color: rgba(255, 253, 249, 0.78);
}

.media-overlay-top {
  position: absolute;
  inset-block-start: 14px;
  inset-inline: 14px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  pointer-events: none;
}

.media-tag-dark,
.media-tag-amber {
  padding: 5px 11px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 800;
  letter-spacing: 0.02em;
}

.media-tag-dark {
  background: rgba(20, 36, 30, 0.78);
  color: #fffdf9;
  backdrop-filter: blur(8px);
}

.media-tag-amber {
  background: var(--hp-amber, #f5b027);
  color: var(--hp-ink, #17231e);
  box-shadow: 0 6px 16px rgba(20, 36, 30, 0.24);
}

.media-overlay-bottom {
  position: absolute;
  inset-block-end: 14px;
  inset-inline: 14px;
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 4px 12px;
  padding: 11px 14px;
  border: 1px solid rgba(255, 253, 249, 0.22);
  border-radius: 14px;
  background: rgba(20, 36, 30, 0.74);
  backdrop-filter: blur(10px);
  color: #fffdf9;
  pointer-events: none;
}

.media-caption-title {
  font-size: 13px;
  font-weight: 800;
}

.media-caption-sub {
  color: rgba(255, 253, 249, 0.8);
  font-size: 11px;
}

.hero-telemetry-card {
  padding: 20px 22px;
  border-radius: 22px;
  background: linear-gradient(145deg, #127c57 0%, #0c5d41 100%);
  color: #fffdf9;
  box-shadow: var(--hp-shadow-lg, 0 22px 54px rgba(14, 107, 75, 0.14));
}

.telemetry-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-block-end: 14px;
}

.telemetry-title {
  color: rgba(255, 253, 249, 0.86);
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.03em;
}

.telemetry-pill {
  padding: 3px 9px;
  border-radius: 999px;
  background: rgba(255, 253, 249, 0.16);
  color: #ffe08a;
  font-size: 11px;
  font-weight: 700;
}

.student-snapshot,
.public-stats {
  display: grid;
  gap: 10px;
}

.student-snapshot {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}

.public-stats {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}

.stat-cell {
  min-inline-size: 0;
  padding: 12px 14px;
  border: 1px solid rgba(255, 253, 249, 0.14);
  border-radius: 14px;
  background: rgba(255, 253, 249, 0.09);
}

.stat-cell-highlight {
  background: rgba(245, 176, 39, 0.16);
  border-color: rgba(245, 176, 39, 0.34);
}

.student-snapshot span,
.public-stats span {
  display: block;
  color: rgba(255, 253, 249, 0.78);
  font-size: 12px;
}

.student-snapshot strong {
  display: block;
  margin-block-start: 4px;
  overflow-wrap: anywhere;
  color: #fffdf9;
  font-size: 15px;
  font-weight: 800;
}

.public-stats strong {
  display: block;
  color: #fffdf9;
  font-size: 26px;
  font-weight: 900;
  line-height: 1.15;
  font-variant-numeric: tabular-nums;
}

.stat-cell-highlight strong {
  color: #ffd66b;
}

.public-stats span {
  margin-block-start: 4px;
}

.skeleton-bar {
  display: block;
  inline-size: 56px;
  block-size: 24px;
  border-radius: 6px;
  background: rgba(255, 253, 249, 0.22);
}

@media (prefers-reduced-motion: no-preference) {
  .skeleton-bar,
  .state-skeleton span {
    animation: hp-skeleton-pulse 1.5s ease-in-out infinite;
  }

  .ai-pill-dot {
    animation: hp-dot-pulse 2.4s ease-in-out infinite;
  }
}

@keyframes hp-skeleton-pulse {
  0%, 100% { opacity: 0.5; }
  50% { opacity: 1; }
}

@keyframes hp-dot-pulse {
  0%, 100% { box-shadow: 0 0 0 3px rgba(228, 94, 50, 0.22); }
  50% { box-shadow: 0 0 0 6px rgba(228, 94, 50, 0.08); }
}

@media (max-width: 960px) {
  .hero-section {
    grid-template-columns: 1fr;
    gap: 20px;
  }

  .hero-media {
    max-inline-size: 100%;
    aspect-ratio: 16 / 10;
  }
}

@media (max-width: 600px) {
  .hero-copy {
    padding: 24px 20px;
    border-radius: 20px;
  }

  .hero-title {
    font-size: 36px;
  }

  .hero-actions {
    display: grid;
    grid-template-columns: 1fr;
  }

  .primary-action,
  .secondary-action {
    justify-content: center;
  }

  .hero-media,
  .hero-telemetry-card {
    border-radius: 20px;
  }

  .hero-pillars {
    grid-template-columns: 1fr;
  }
}

@media (prefers-reduced-motion: reduce) {
  .hero-media img,
  .primary-action,
  .secondary-action,
  .ai-pill-trigger,
  .btn-arrow {
    transition: none;
  }

  .hero-media:hover img {
    transform: none;
  }

  .media-tag-dark,
  .media-overlay-bottom {
    backdrop-filter: none;
  }
}
</style>
