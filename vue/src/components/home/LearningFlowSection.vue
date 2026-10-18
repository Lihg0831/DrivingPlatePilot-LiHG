<template>
  <section id="flow" class="home-section flow-section" aria-labelledby="flow-title">
    <div class="section-heading"><p class="eyebrow">LEARNING PATH</p><h2 id="flow-title">学车流程</h2><p>按阶段理解目标，知道下一步该练什么。</p></div>
    <div class="flow-track">
      <article v-for="stage in stages" :key="stage.id" :class="['flow-step', { active: activeStage === stage.id }]">
        <button :id="`learning-flow-stage-${stage.id}-button`" type="button" :aria-controls="`learning-flow-stage-${stage.id}-detail`" :aria-expanded="expanded.includes(stage.id) ? 'true' : 'false'" @click="toggle(stage.id)">
          <span class="step-number">0{{ stage.id }}</span><span class="step-name">{{ stage.name }}</span><span class="step-marker">{{ expanded.includes(stage.id) ? '−' : '+' }}</span>
        </button>
        <p v-if="activeStage === stage.id" class="stage-badge">{{ completedStage ? '已结业（可评价）' : isStudent ? '当前阶段' : '了解流程' }}</p>
        <p v-if="completedStage && stage.id === 4" class="stage-completion">已完成/结业</p>
        <div v-show="expanded.includes(stage.id)" :id="`learning-flow-stage-${stage.id}-detail`" class="stage-detail" role="region" :aria-labelledby="`learning-flow-stage-${stage.id}-button`" :aria-hidden="expanded.includes(stage.id) ? 'false' : 'true'">{{ stage.detail }}</div>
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
.home-section { padding: 76px 0; }
.section-heading { max-width: 620px; }
.eyebrow { margin: 0 0 8px; color: var(--ydt-blue); font-size: 12px; font-weight: 800; letter-spacing: .08em; }
h2 { margin: 0; color: var(--ydt-navy); font-size: 32px; line-height: 1.2; }
.section-heading p:last-child { margin: 10px 0 0; color: var(--ydt-muted); }
.flow-track { display: grid; grid-template-columns: repeat(4, minmax(190px, 1fr)); gap: 12px; margin-top: 32px; }
.flow-step { min-width: 0; padding: 18px; border-top: 2px solid var(--ydt-border); background: var(--ydt-surface); }
.flow-step.active { border-color: var(--ydt-blue); background: #f5f8ff; }
.flow-step button { display: flex; align-items: center; gap: 12px; width: 100%; min-height: 42px; padding: 0; border: 0; background: transparent; color: var(--ydt-ink); cursor: pointer; text-align: left; }
.flow-step button:focus-visible { outline: 3px solid var(--ydt-blue); outline-offset: 4px; }
.step-number { color: var(--ydt-blue); font-weight: 800; }
.step-name { flex: 1; font-weight: 800; }
.step-marker { color: var(--ydt-muted); font-size: 20px; }
.stage-badge { margin: 10px 0 0; color: var(--ydt-blue); font-size: 12px; font-weight: 700; }
.stage-detail { margin-top: 12px; color: var(--ydt-text-secondary); font-size: 13px; line-height: 1.7; }
@media (max-width: 760px) { .flow-track { display: flex; overflow-x: auto; padding-bottom: 8px; scroll-snap-type: x proximity; } .flow-step { flex: 0 0 min(78vw, 280px); scroll-snap-align: start; } }
</style>
