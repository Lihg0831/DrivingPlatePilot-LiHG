<template>
  <section id="ai" class="home-section ai-pavilion" aria-labelledby="ai-title">
    <div class="ai-top">
      <div class="ai-heading">
        <div>
          <p class="eyebrow">
            <svg class="eyebrow-icon" viewBox="0 0 24 24" aria-hidden="true" focusable="false">
              <path d="M12 3a7 7 0 0 0-7 7v4a3 3 0 0 0 3 3h1v-6H7v-1a5 5 0 0 1 10 0v1h-2v6h1a3 3 0 0 0 3-3v-4a7 7 0 0 0-7-7Z" />
              <path d="M12 17v4" />
            </svg>
            <span>平台核心特色 · 全角色 AI 副驾</span>
          </p>
          <h2 id="ai-title">AI 学车助手</h2>
        </div>
        <span class="role-badge">{{ props.roleLabel }}模式</span>
      </div>

      <p class="ai-description">{{ props.description }}</p>

      <div class="ai-role-grid" aria-label="AI 特色能力覆盖角色">
        <article class="ai-role-card ai-role-card--student">
          <div class="ai-role-head">
            <span class="ai-role-icon" aria-hidden="true">
              <svg viewBox="0 0 24 24"><path d="M12 3 2 8.5 12 14l10-5.5L12 3Z" /><path d="M6 11v5.2c0 1.4 2.7 2.8 6 2.8s6-1.4 6-2.8V11" /></svg>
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
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12h14m-6-6 6 6-6 6" /></svg>
          </button>
        </article>

        <article class="ai-role-card ai-role-card--coach">
          <div class="ai-role-head">
            <span class="ai-role-icon" aria-hidden="true">
              <svg viewBox="0 0 24 24"><circle cx="12" cy="8" r="4" /><path d="M4 20a8 8 0 0 1 16 0" /></svg>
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
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12h14m-6-6 6 6-6 6" /></svg>
          </button>
        </article>

        <article class="ai-role-card ai-role-card--school">
          <div class="ai-role-head">
            <span class="ai-role-icon" aria-hidden="true">
              <svg viewBox="0 0 24 24"><path d="M4 20h16M6 20V5a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v15" /><path d="M9 8h2m2 0h2M9 12h2m2 0h2M10 20v-4h4v4" /></svg>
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
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12h14m-6-6 6 6-6 6" /></svg>
          </button>
        </article>
      </div>
    </div>

    <div class="ai-panel-stage">
      <div class="ai-stage-bar" aria-hidden="true">
        <span class="stage-live-dot"></span>
        <span>在线实时对话 · 立即体验 AI 学车顾问</span>
      </div>
      <AiChatPanel
        :role-label="props.roleLabel"
        :description="props.description"
        :prompts="props.prompts"
        :show-header="false"
      />
    </div>
  </section>
</template>

<script setup>
import AiChatPanel from '@/components/ai/AiChatPanel.vue'

const props = defineProps({
  roleLabel: { type: String, required: true },
  description: { type: String, required: true },
  prompts: { type: Array, default: () => [] },
  authenticated: { type: Boolean, default: false },
})
const emit = defineEmits(['register-student', 'register-coach', 'register-school', 'open-workspace'])
</script>

<style scoped>
.ai-pavilion {
  position: relative;
  padding: clamp(20px, 2.8vw, 30px);
  border: 1px solid #263d34;
  border-radius: 26px;
  background-color: var(--hp-asphalt, #14241e);
  background-image:
    radial-gradient(circle at 12% 0%, rgba(245, 176, 39, 0.2), transparent 40%),
    radial-gradient(circle at 90% 10%, rgba(21, 143, 100, 0.28), transparent 44%),
    radial-gradient(circle at 55% 100%, rgba(228, 94, 50, 0.12), transparent 40%);
  color: #fffdf9;
  box-shadow: 0 26px 60px rgba(20, 36, 30, 0.2);
  overflow: clip;
  scroll-margin-top: 96px;
}

.ai-heading {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 14px 20px;
}

.eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  margin: 0 0 10px;
  color: #ffd66b;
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
  color: #fffdf9;
  font-size: clamp(26px, 3vw, 34px);
  font-weight: 900;
  letter-spacing: -0.02em;
}

.role-badge {
  padding: 6px 14px;
  border: 1px solid rgba(245, 176, 39, 0.45);
  border-radius: 999px;
  background: rgba(245, 176, 39, 0.16);
  color: #ffe08a;
  font-size: 12px;
  font-weight: 800;
}

.ai-description {
  max-inline-size: 680px;
  margin: 12px 0 0;
  color: rgba(255, 253, 249, 0.8);
  font-size: 14px;
  line-height: 1.72;
}

.ai-role-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin-block: 16px 18px;
}

.ai-role-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-inline-size: 0;
  padding: 13px 15px;
  border: 1px solid rgba(255, 253, 249, 0.14);
  border-radius: 16px;
  background: rgba(255, 253, 249, 0.06);
  transition: transform 240ms var(--hp-ease, ease), border-color 240ms var(--hp-ease, ease), background-color 240ms var(--hp-ease, ease);
}

.ai-role-card:hover {
  border-color: rgba(245, 176, 39, 0.52);
  background: rgba(255, 253, 249, 0.1);
  transform: translateY(-3px);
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
  inline-size: 30px;
  block-size: 30px;
  border-radius: 9px;
  background: rgba(21, 143, 100, 0.28);
  color: #7ee3bd;
}

.ai-role-card--coach .ai-role-icon {
  background: rgba(245, 176, 39, 0.22);
  color: #ffd66b;
}

.ai-role-card--school .ai-role-icon {
  background: rgba(228, 94, 50, 0.24);
  color: #ffad90;
}

.ai-role-icon svg {
  inline-size: 18px;
  block-size: 18px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.ai-role-chip {
  padding: 3px 9px;
  border-radius: 999px;
  background: rgba(255, 253, 249, 0.1);
  color: rgba(255, 253, 249, 0.86);
  font-size: 11px;
  font-weight: 700;
}

.ai-role-card h3 {
  margin: 2px 0 0;
  color: #fffdf9;
  font-size: 15px;
  font-weight: 800;
}

.ai-role-card p {
  margin: 0;
  flex: 1;
  color: rgba(255, 253, 249, 0.76);
  font-size: 12.5px;
  line-height: 1.55;
}

.ai-role-action {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  align-self: flex-start;
  min-block-size: 30px;
  margin-block-start: 2px;
  padding: 0 11px;
  border: 1px solid rgba(255, 253, 249, 0.22);
  border-radius: 999px;
  background: transparent;
  color: #fffdf9;
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 700;
  transition: background-color 200ms var(--hp-ease, ease), border-color 200ms var(--hp-ease, ease), color 200ms var(--hp-ease, ease);
}

.ai-role-action svg {
  inline-size: 14px;
  block-size: 14px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2.2;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.ai-role-action:hover {
  border-color: #ffe08a;
  background: rgba(245, 176, 39, 0.16);
  color: #ffe08a;
}

.ai-role-action--highlight {
  border-color: var(--hp-amber, #f5b027);
  background: var(--hp-amber, #f5b027);
  color: var(--hp-ink, #17231e);
}

.ai-role-action--highlight:hover {
  border-color: #ffc84d;
  background: #ffc84d;
  color: var(--hp-ink, #17231e);
}

.ai-role-action:focus-visible {
  outline: 3px solid var(--hp-amber, #f5b027);
  outline-offset: 2px;
}

.ai-panel-stage {
  padding: 14px 16px;
  border: 1px solid rgba(255, 253, 249, 0.18);
  border-radius: 20px;
  background: var(--hp-surface, #fffdf9);
  color: var(--hp-ink, #17231e);
  box-shadow: 0 20px 44px rgba(0, 0, 0, 0.24);
  --el-color-primary: #0e6b4b;
  --el-color-primary-light-3: #158f64;
  --el-color-primary-light-5: #88bfa9;
  --el-color-primary-light-7: #b5dfcc;
  --el-color-primary-light-9: #eaf7f1;
  --el-color-primary-dark-2: #0a543a;
}

.ai-panel-stage :deep(.el-button--primary) {
  border-color: #0e6b4b;
  background-color: #0e6b4b;
}

.ai-panel-stage :deep(.el-button--primary.is-disabled) {
  border-color: #9ecbb9;
  background-color: #9ecbb9;
  color: #fffdf9;
}

.ai-panel-stage :deep(.el-textarea__inner) {
  border-radius: 12px;
  border-color: var(--hp-border, #e2d9c8);
  background: var(--hp-surface, #fffdf9);
  color: var(--hp-ink, #17231e);
}

.ai-panel-stage :deep(.el-textarea__inner:focus) {
  box-shadow: 0 0 0 1px #0e6b4b inset;
}

.ai-stage-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-block-end: 14px;
  padding-block-end: 12px;
  border-bottom: 1px solid var(--hp-border, #e2d9c8);
  color: var(--hp-ink-secondary, #485850);
  font-size: 12px;
  font-weight: 700;
}

.stage-live-dot {
  inline-size: 8px;
  block-size: 8px;
  border-radius: 999px;
  background: var(--hp-green-vivid, #158f64);
  box-shadow: 0 0 0 3px rgba(21, 143, 100, 0.2);
}

/* Harmonize embedded AiChatPanel inside homepage without modifying shared component */
.ai-panel-stage :deep(.ai-conversation-column),
.ai-panel-stage :deep(.ai-prompt-column),
.ai-panel-stage :deep(.ai-messages) {
  border-color: var(--hp-border, #e2d9c8);
  border-radius: 14px;
  background: var(--hp-surface-soft, #f5efe2);
}

.ai-panel-stage :deep(.ai-prompt),
.ai-panel-stage :deep(.ai-inline-prompts button),
.ai-panel-stage :deep(.ai-sidebar-toggle) {
  border-color: var(--hp-border, #e2d9c8);
  border-radius: 10px;
  background: var(--hp-surface, #fffdf9);
  color: var(--hp-ink, #17231e);
  transition: border-color 180ms ease, color 180ms ease, background-color 180ms ease;
}

.ai-panel-stage :deep(.ai-prompt:hover),
.ai-panel-stage :deep(.ai-inline-prompts button:hover),
.ai-panel-stage :deep(.ai-sidebar-toggle:hover) {
  border-color: var(--hp-green, #0e6b4b);
  background: var(--hp-green-tint, #eaf7f1);
  color: var(--hp-green, #0e6b4b);
}

.ai-panel-stage :deep(.ai-collapsed-new-btn) {
  border-color: var(--hp-green, #0e6b4b);
  background: var(--hp-green, #0e6b4b);
  color: #fffdf9;
}

.ai-panel-stage :deep(.ai-collapsed-new-btn:hover) {
  border-color: var(--hp-green-vivid, #158f64);
  background: var(--hp-green-vivid, #158f64);
}

.ai-panel-stage :deep(.ai-markdown strong) {
  color: var(--hp-green, #0e6b4b);
}

.ai-panel-stage :deep(.ai-markdown blockquote) {
  border-left-color: var(--hp-green, #0e6b4b);
  background: var(--hp-surface-soft, #f5efe2);
}

.ai-panel-stage :deep(.ai-bubble) {
  border-color: var(--hp-border, #e2d9c8);
  border-radius: 14px;
  background: var(--hp-surface, #fffdf9);
}

.ai-panel-stage :deep(.ai-bubble.user) {
  border-color: var(--hp-green-line, #b5dfcc);
  background: var(--hp-green-tint, #eaf7f1);
}

.ai-panel-stage :deep(.ai-sources-title) {
  color: var(--hp-green, #0e6b4b);
}

@media (max-width: 900px) {
  .ai-role-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 600px) {
  .ai-pavilion {
    padding: 22px 16px;
    border-radius: 22px;
  }

  .ai-panel-stage {
    padding: 12px;
    border-radius: 16px;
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
