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
          <p v-if="activeStage === stage.id" class="stage-badge">{{ completedStage ? '已结业（可评价）' : isStudent ? '当前阶段' : '了解流程' }}</p>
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
  padding: clamp(24px, 3vw, 34px);
  border: 1px solid var(--hp-border, #e2d9c8);
  border-radius: 26px;
  background: var(--hp-surface, #fffdf9);
  box-shadow: var(--hp-shadow-sm, 0 2px 10px rgba(23, 35, 30, 0.045));
  scroll-margin-top: 96px;
}

.section-heading {
  max-inline-size: 520px;
}

.eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0 0 10px;
  color: var(--hp-green, #0e6b4b);
  font-size: 12px;
  font-weight: 800;
  letter-spacing: 0.04em;
}

.eyebrow-icon {
  inline-size: 16px;
  block-size: 16px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2;
  stroke-linecap: round;
  stroke-linejoin: round;
}

h2 {
  margin: 0;
  color: var(--hp-ink, #17231e);
  font-size: 26px;
  font-weight: 900;
  line-height: 1.2;
  letter-spacing: -0.015em;
}

.section-heading p:last-child {
  margin: 8px 0 0;
  color: var(--hp-ink-muted, #62716a);
  font-size: 14px;
  line-height: 1.65;
}

.flow-track {
  position: relative;
  display: grid;
  gap: 12px;
  margin-block-start: 26px;
  padding-inline-start: 24px;
}

.flow-track::before {
  content: "";
  position: absolute;
  inset-inline-start: 7px;
  inset-block: 18px;
  inline-size: 2px;
  border-radius: 999px;
  background-image: repeating-linear-gradient(
    to bottom,
    var(--hp-amber, #f5b027) 0 8px,
    transparent 8px 15px
  );
}

.flow-step {
  position: relative;
  min-inline-size: 0;
  padding: 14px 16px;
  border: 1px solid var(--hp-border, #e2d9c8);
  border-radius: 16px;
  background: var(--hp-surface-soft, #f5efe2);
  transition: border-color 220ms var(--hp-ease, ease), background-color 220ms var(--hp-ease, ease), transform 220ms var(--hp-ease, ease), box-shadow 220ms var(--hp-ease, ease);
}

.flow-step:hover {
  border-color: var(--hp-green-line, #b5dfcc);
  background: #fbf8f0;
  transform: translateX(2px);
}

.flow-step.active {
  border-color: var(--hp-green, #0e6b4b);
  background: var(--hp-green-tint, #eaf7f1);
  box-shadow: 0 8px 20px rgba(14, 107, 75, 0.09);
}

.road-node {
  position: absolute;
  inset-inline-start: -24px;
  inset-block-start: 22px;
  inline-size: 14px;
  block-size: 14px;
  border: 3px solid var(--hp-surface, #fffdf9);
  border-radius: 999px;
  background: #c7bba6;
  box-shadow: 0 0 0 1px var(--hp-border-strong, #cfc3ad);
  transition: background-color 220ms var(--hp-ease, ease), box-shadow 220ms var(--hp-ease, ease);
}

.flow-step.active .road-node {
  background: var(--hp-green, #0e6b4b);
  box-shadow: 0 0 0 4px rgba(14, 107, 75, 0.2);
}

.flow-step button {
  display: flex;
  align-items: center;
  gap: 12px;
  inline-size: 100%;
  min-block-size: 38px;
  padding: 0;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: var(--hp-ink, #17231e);
  cursor: pointer;
  font: inherit;
  text-align: start;
}

.flow-step button:focus-visible {
  outline: 3px solid var(--hp-green, #0e6b4b);
  outline-offset: 4px;
}

.step-number {
  display: inline-grid;
  place-items: center;
  inline-size: 30px;
  block-size: 26px;
  border-radius: 8px;
  background: var(--hp-surface, #fffdf9);
  border: 1px solid var(--hp-border, #e2d9c8);
  color: var(--hp-green, #0e6b4b);
  font-size: 12px;
  font-weight: 900;
  font-variant-numeric: tabular-nums;
}

.flow-step.active .step-number {
  border-color: var(--hp-green, #0e6b4b);
  background: var(--hp-green, #0e6b4b);
  color: #fff;
}

.step-name {
  flex: 1;
  font-size: 15px;
  font-weight: 800;
}

.step-marker {
  display: inline-grid;
  place-items: center;
  inline-size: 26px;
  block-size: 26px;
  border-radius: 8px;
  color: var(--hp-ink-muted, #62716a);
  font-size: 18px;
  font-weight: 700;
}

.flow-step.active .step-marker {
  color: var(--hp-green, #0e6b4b);
}

.stage-meta-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-block-start: 8px;
  padding-inline-start: 42px;
}

.stage-badge {
  display: inline-flex;
  align-items: center;
  margin: 0;
  padding: 2px 9px;
  border-radius: 999px;
  background: var(--hp-green, #0e6b4b);
  color: #fff;
  font-size: 11px;
  font-weight: 700;
}

.stage-completion {
  display: inline-flex;
  align-items: center;
  margin: 0;
  padding: 2px 9px;
  border: 1px solid var(--hp-amber-line, #f0d188);
  border-radius: 999px;
  background: var(--hp-amber-tint, #fff6df);
  color: var(--hp-amber-text, #8a5600);
  font-size: 11px;
  font-weight: 700;
}

.stage-detail {
  margin-block-start: 10px;
  padding-inline-start: 42px;
  color: var(--hp-ink-secondary, #485850);
  font-size: 13px;
  line-height: 1.7;
}

@media (max-width: 600px) {
  .home-section {
    padding: 22px 18px;
    border-radius: 20px;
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
