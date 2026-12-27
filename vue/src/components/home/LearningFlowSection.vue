<template>
  <section id="flow" class="home-section flow-section" aria-labelledby="flow-title">
    <div class="section-heading">
      <p class="eyebrow">
        <svg class="eyebrow-icon" viewBox="0 0 24 24" aria-hidden="true" focusable="false">
          <circle cx="12" cy="12" r="9" />
          <polygon points="16 8 14 14 8 16 10 10 16 8" />
        </svg>
        <span>拿证路线图</span>
      </p>
      <h2 id="flow-title">学车流程</h2>
      <p>按阶段理解目标，知道下一步该练什么。</p>
    </div>

    <div class="flow-track">
      <article v-for="stage in stages" :key="stage.id" :class="['flow-step', { active: activeStage === stage.id }]">
        <span class="road-node" aria-hidden="true"></span>
        <button
          :id="`learning-flow-stage-${stage.id}-button`"
          type="button"
          :aria-controls="`learning-flow-stage-${stage.id}-detail`"
          :aria-expanded="expanded.includes(stage.id) ? 'true' : 'false'"
          @click="toggle(stage.id)"
        >
          <span class="step-number">0{{ stage.id }}</span>
          <span class="step-name">{{ stage.name }}</span>
          <span class="step-marker" aria-hidden="true">{{ expanded.includes(stage.id) ? '−' : '+' }}</span>
        </button>

        <div v-if="activeStage === stage.id || (completedStage && stage.id === 4)" class="stage-meta-row">
          <p v-if="activeStage === stage.id" class="stage-badge">{{ completedStage ? (persona?.reviewSubmitted ? '已结业（已评价）' : '已结业（可评价）') : isStudent ? '当前阶段' : '了解流程' }}</p>
          <p v-if="completedStage && stage.id === 4" class="stage-completion">已完成/结业</p>
        </div>

        <div
          v-show="expanded.includes(stage.id)"
          :id="`learning-flow-stage-${stage.id}-detail`"
          class="stage-detail"
          role="region"
          :aria-labelledby="`learning-flow-stage-${stage.id}-button`"
          :aria-hidden="expanded.includes(stage.id) ? 'false' : 'true'"
        >{{ stage.detail }}</div>
      </article>
    </div>
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue'

const props = defineProps({
  persona: { type: Object, default: () => ({ kind: 'GUEST' }) },
})
const emit = defineEmits(['toggle-stage'])
const legacyIdentityFields = ['id', 'userId', 'studentId', 'username', 'displayName']
const stages = [
  { id: 1, name: '科目一', detail: '掌握交通法规、标志标线与安全常识。' },
  { id: 2, name: '科目二', detail: '完成场地驾驶项目，建立车辆控制感。' },
  { id: 3, name: '科目三', detail: '在实际道路中练习规范驾驶与安全观察。' },
  { id: 4, name: '科目四', detail: '复习安全文明驾驶常识，准备最后一科。' },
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
const expanded = ref([activeStage.value])

watch([identityKey, legacyIdentity, isStudent, () => props.persona?.learningStage, activeStage], () => {
  expanded.value = [activeStage.value]
})

function toggle(id) {
  expanded.value = expanded.value.includes(id) ? expanded.value.filter((item) => item !== id) : [...expanded.value, id]
  emit('toggle-stage', id)
}
</script>

<style scoped>
.home-section {
  display: flex;
  flex-direction: column;
  min-inline-size: 0;
  padding: clamp(22px, 2.8vw, 30px);
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 18px;
  background: var(--hp-surface, #ffffff);
  box-shadow: var(--hp-shadow-xs, 0 1px 2px rgba(15, 23, 42, 0.04));
  scroll-margin-top: 76px;
}

.section-heading {
  max-inline-size: 520px;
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
  font-size: 24px;
  font-weight: 800;
  line-height: 1.25;
  letter-spacing: -0.02em;
}

.section-heading p:last-child {
  margin: 6px 0 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 13.5px;
  line-height: 1.65;
}

.flow-track {
  position: relative;
  display: grid;
  gap: 10px;
  margin-block-start: 22px;
  padding-inline-start: 22px;
}

.flow-track::before {
  content: "";
  position: absolute;
  inset-inline-start: 6px;
  inset-block: 18px;
  inline-size: 2px;
  border-radius: 999px;
  background: #e2e8f0;
}

.flow-step {
  position: relative;
  min-inline-size: 0;
  padding: 13px 15px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 14px;
  background: #f8fafc;
  transition: border-color 180ms var(--hp-ease, ease), background-color 180ms var(--hp-ease, ease), transform 180ms var(--hp-ease, ease);
}

.flow-step:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: #ffffff;
  transform: translateX(2px);
}

.flow-step.active {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
}

.road-node {
  position: absolute;
  inset-inline-start: -22px;
  inset-block-start: 20px;
  inline-size: 14px;
  block-size: 14px;
  border: 3px solid var(--hp-surface, #ffffff);
  border-radius: 999px;
  background: #cbd5e1;
  box-shadow: 0 0 0 1px #cbd5e1;
  transition: background-color 180ms var(--hp-ease, ease), box-shadow 180ms var(--hp-ease, ease);
}

.flow-step.active .road-node {
  background: var(--hp-primary, #2563eb);
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.2);
}

.flow-step button {
  display: flex;
  align-items: center;
  gap: 12px;
  inline-size: 100%;
  min-block-size: 36px;
  padding: 0;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--hp-ink, #0f172a);
  cursor: pointer;
  font: inherit;
  text-align: start;
}

.flow-step button:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 3px;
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

.step-name {
  flex: 1;
  font-size: 15px;
  font-weight: 700;
}

.step-marker {
  display: inline-grid;
  place-items: center;
  inline-size: 26px;
  block-size: 26px;
  border-radius: 8px;
  color: var(--hp-ink-muted, #64748b);
  font-size: 18px;
  font-weight: 600;
}

.flow-step.active .step-marker {
  color: var(--hp-primary, #2563eb);
}

.stage-meta-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-block-start: 6px;
  padding-inline-start: 42px;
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

.stage-detail {
  margin-block-start: 8px;
  padding-inline-start: 42px;
  color: var(--hp-ink-secondary, #334155);
  font-size: 13px;
  line-height: 1.7;
}

@media (max-width: 600px) {
  .home-section {
    padding: 20px 16px;
    border-radius: 16px;
  }

  .stage-meta-row,
  .stage-detail {
    padding-inline-start: 0;
  }
}

@media (prefers-reduced-motion: reduce) {
  .flow-step,
  .road-node {
    transition: none;
  }

  .flow-step:hover {
    transform: none;
  }
}
</style>
