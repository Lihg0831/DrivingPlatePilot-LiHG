<template>
  <section id="ai" class="home-section ai-section" aria-labelledby="ai-title">
    <div class="ai-workbench-frame">
      <div class="ai-frame-header">
        <div class="ai-frame-title-group">
          <span class="ai-frame-icon" aria-hidden="true">
            <MessageSquareText class="frame-icon-svg" />
          </span>
          <h2 id="ai-title">AI 学车助手</h2>
          <span class="ai-frame-divider" aria-hidden="true"></span>
          <p class="ai-description">{{ props.description }}</p>
        </div>
        <span class="role-badge">{{ props.roleLabel }}模式</span>
      </div>

      <AiChatPanel
        ref="chatPanelRef"
        :role-label="props.roleLabel"
        :description="props.description"
        :prompts="props.prompts"
        :show-header="false"
        variant="hero"
        @prefill-enroll="emit('prefill-enroll', $event)"
        @inquire-school="emit('inquire-school', $event)"
        @start-smart-drill="emit('start-smart-drill', $event)"
      />
    </div>

    <div class="ai-role-band">
      <div class="ai-role-intro">
        <span class="ai-role-kicker">多角色 AI 协同</span>
        <p class="ai-role-subtitle">首页即问即答，登录后解锁学员、教练、驾校专属智能分析工作台</p>
      </div>

      <div class="ai-role-grid" aria-label="AI 特色能力覆盖角色">
        <article class="ai-role-card">
          <div class="ai-role-head">
            <span class="ai-role-icon" aria-hidden="true">
              <GraduationCap class="role-icon-svg" />
            </span>
            <span class="ai-role-chip">学员备考</span>
          </div>
          <h3>随身 AI 备考陪练</h3>
          <p>结合题库依据即时答疑，登录后可按学习阶段与错题薄弱点定制复习建议。</p>
          <button
            type="button"
            class="ai-role-action"
            data-testid="ai-role-student-cta"
            @click="authenticated ? emit('open-workspace', $event) : emit('register-student')"
          >
            <span>{{ authenticated ? '进入工作台体验' : '学员注册解锁档案' }}</span>
            <ArrowRight class="action-arrow" aria-hidden="true" />
          </button>
        </article>

        <article class="ai-role-card">
          <div class="ai-role-head">
            <span class="ai-role-icon" aria-hidden="true">
              <Users class="role-icon-svg" />
            </span>
            <span class="ai-role-chip">教练带教</span>
          </div>
          <h3>AI 智能带教助手</h3>
          <p>快速识别滞留与易错学员，聚焦重点跟进名单与练车排期建议，带教更省心。</p>
          <button
            type="button"
            class="ai-role-action"
            data-testid="ai-role-coach-cta"
            @click="authenticated ? emit('open-workspace', $event) : emit('register-coach')"
          >
            <span>{{ authenticated ? '前往工作台查看' : '教练免费注册' }}</span>
            <ArrowRight class="action-arrow" aria-hidden="true" />
          </button>
        </article>

        <article class="ai-role-card">
          <div class="ai-role-head">
            <span class="ai-role-icon ai-role-icon--primary" aria-hidden="true">
              <Building2 class="role-icon-svg" />
            </span>
            <span class="ai-role-chip">驾校运营</span>
          </div>
          <h3>AI 经营与口碑智囊</h3>
          <p>透视本校培训进度与理论通过率，叠加首页公开评分榜，让好口碑持续获客。</p>
          <button
            type="button"
            class="ai-role-action ai-role-action--highlight"
            data-testid="ai-role-school-cta"
            @click="authenticated ? emit('open-workspace', $event) : emit('register-school')"
          >
            <span>{{ authenticated ? '查看经营看板' : '申请驾校入驻' }}</span>
            <ArrowRight class="action-arrow" aria-hidden="true" />
          </button>
        </article>
      </div>
    </div>
  </section>
</template>

<script setup>
import { ref } from 'vue'
import { ArrowRight, Building2, GraduationCap, MessageSquareText, Users } from 'lucide-vue-next'
import AiChatPanel from '@/components/ai/AiChatPanel.vue'

const props = defineProps({
  roleLabel: { type: String, required: true },
  description: { type: String, required: true },
  prompts: { type: Array, default: () => [] },
  authenticated: { type: Boolean, default: false },
})
const emit = defineEmits([
  'register-student',
  'register-coach',
  'register-school',
  'open-workspace',
  'prefill-enroll',
  'inquire-school',
  'start-smart-drill',
])
const chatPanelRef = ref(null)

function focusInput(options) {
  chatPanelRef.value?.focusInput?.(options)
}

function prefillPrompt(text, options) {
  if (typeof chatPanelRef.value?.prefillPrompt === 'function') {
    chatPanelRef.value.prefillPrompt(text, options)
    return
  }
  focusInput(options)
}

defineExpose({ focusInput, prefillPrompt })
</script>

<style scoped>
.ai-section {
  scroll-margin-top: 72px;
}

.ai-workbench-frame {
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 18px;
  background: var(--hp-surface, #ffffff);
  box-shadow: var(--hp-shadow-sm, 0 4px 16px rgba(15, 23, 42, 0.05));
  overflow: clip;
}

.ai-frame-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 16px;
  min-block-size: 50px;
  padding: 10px 20px;
  border-bottom: 1px solid var(--hp-border, #e5e7eb);
  background: var(--hp-surface, #ffffff);
}

.ai-frame-title-group {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  min-inline-size: 0;
  flex: 1 1 320px;
}

.ai-frame-icon {
  display: inline-grid;
  place-items: center;
  inline-size: 28px;
  block-size: 28px;
  border-radius: 8px;
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
  flex: none;
}

.frame-icon-svg {
  inline-size: 16px;
  block-size: 16px;
}

h2 {
  margin: 0;
  color: var(--hp-ink, #0f172a);
  font-size: 16px;
  font-weight: 800;
  letter-spacing: -0.015em;
  white-space: nowrap;
}

.ai-frame-divider {
  inline-size: 1px;
  block-size: 14px;
  background: var(--hp-border, #e5e7eb);
  flex: none;
}

.ai-description {
  margin: 0;
  min-inline-size: 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 13px;
  line-height: 1.5;
}

.role-badge {
  flex: none;
  padding: 4px 12px;
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  border-radius: 999px;
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
  font-size: 12px;
  font-weight: 700;
}

.ai-role-band {
  inline-size: min(1440px, 100%);
  margin: 36px auto 0;
}

.ai-role-intro {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 6px 16px;
  margin-block-end: 14px;
}

.ai-role-kicker {
  color: var(--hp-ink, #0f172a);
  font-size: 16px;
  font-weight: 800;
  letter-spacing: -0.015em;
}

.ai-role-subtitle {
  margin: 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 13px;
}

.ai-role-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

.ai-role-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-inline-size: 0;
  padding: 20px 22px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 16px;
  background: var(--hp-surface, #ffffff);
  box-shadow: var(--hp-shadow-xs, 0 1px 2px rgba(15, 23, 42, 0.04));
  transition: border-color 180ms ease, box-shadow 180ms ease, transform 180ms ease;
}

.ai-role-card:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  box-shadow: var(--hp-shadow-sm, 0 4px 16px rgba(15, 23, 42, 0.05));
  transform: translateY(-2px);
}

.ai-role-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.ai-role-icon {
  display: inline-grid;
  place-items: center;
  inline-size: 34px;
  block-size: 34px;
  border-radius: 10px;
  background: var(--hp-surface-soft, #f3f5f8);
  color: var(--hp-ink-secondary, #334155);
}

.ai-role-icon--primary {
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.role-icon-svg {
  inline-size: 18px;
  block-size: 18px;
}

.ai-role-chip {
  padding: 3px 10px;
  border-radius: 999px;
  background: var(--hp-surface-soft, #f3f5f8);
  color: var(--hp-ink-secondary, #334155);
  font-size: 11.5px;
  font-weight: 600;
}

.ai-role-card h3 {
  margin: 4px 0 0;
  color: var(--hp-ink, #0f172a);
  font-size: 16px;
  font-weight: 800;
}

.ai-role-card p {
  margin: 0;
  flex: 1;
  color: var(--hp-ink-muted, #64748b);
  font-size: 13px;
  line-height: 1.65;
}

.ai-role-action {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  align-self: flex-start;
  min-block-size: 34px;
  margin-block-start: 6px;
  padding: 0 13px;
  border: 1px solid var(--hp-border-strong, #cbd5e1);
  border-radius: 9px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink, #0f172a);
  cursor: pointer;
  font: inherit;
  font-size: 12.5px;
  font-weight: 600;
  transition: background-color 160ms ease, border-color 160ms ease, color 160ms ease;
}

.ai-role-action:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.ai-role-action--highlight {
  border-color: var(--hp-primary, #2563eb);
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
}

.ai-role-action--highlight:hover {
  border-color: var(--hp-primary-hover, #1d4ed8);
  background: var(--hp-primary-hover, #1d4ed8);
  color: #ffffff;
}

.action-arrow {
  inline-size: 14px;
  block-size: 14px;
  flex: none;
}

.ai-role-action:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

@media (max-width: 900px) {
  .ai-role-grid {
    grid-template-columns: 1fr;
  }

  .ai-frame-divider {
    display: none;
  }
}

@media (max-width: 600px) {
  .ai-workbench-frame {
    border-radius: 14px;
  }

  .ai-frame-header {
    padding: 10px 14px;
  }

  .ai-role-band {
    margin-block-start: 24px;
  }

  .ai-role-card {
    padding: 16px 18px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .ai-role-card,
  .ai-role-action {
    transition: none;
  }

  .ai-role-card:hover {
    transform: none;
  }
}
</style>
