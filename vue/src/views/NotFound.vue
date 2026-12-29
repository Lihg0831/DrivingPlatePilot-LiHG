<template>
  <main
    class="not-found-page"
    :data-theme="currentTheme"
    data-testid="not-found-page"
  >
    <div class="not-found-grid" aria-hidden="true"></div>

    <section class="not-found-card" aria-labelledby="not-found-title">
      <div class="not-found-brand">
        <BrandMark :size="30" />
        <span class="not-found-brand-name">驾考直通车</span>
      </div>

      <div class="not-found-emblem" aria-hidden="true">
        <svg class="not-found-svg" viewBox="0 0 120 80" fill="none" focusable="false">
          <rect x="8" y="14" width="104" height="52" rx="14" class="nf-road-bg" />
          <path d="M24 54L46 26H56L38 54H24Z" class="nf-lane" />
          <path d="M96 54L74 26H64L82 54H96Z" class="nf-lane" />
          <rect x="57.5" y="30" width="5" height="9" rx="2.5" class="nf-dash" />
          <rect x="57.5" y="44" width="5" height="9" rx="2.5" class="nf-dash" />
        </svg>
        <span class="not-found-code">404</span>
      </div>

      <h1 id="not-found-title" class="not-found-title">页面未找到</h1>
      <p class="not-found-desc">
        您访问的地址不存在或已迁移，请返回首页继续浏览，或直接进入工作台办理业务。
      </p>

      <p v-if="missingPath" class="not-found-path" data-testid="not-found-path">
        请求路径：<code>{{ missingPath }}</code>
      </p>

      <div class="not-found-actions">
        <button
          type="button"
          class="nf-btn nf-btn-primary"
          data-testid="not-found-home-btn"
          @click="goHome"
        >
          返回首页
        </button>
        <button
          type="button"
          class="nf-btn nf-btn-secondary"
          data-testid="not-found-workspace-btn"
          @click="goWorkspace"
        >
          返回工作台
        </button>
      </div>
    </section>
  </main>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import BrandMark from '@/components/BrandMark.vue'
import { useWorkspaceTheme } from '@/features/workspace/useWorkspaceTheme'
import { defaultWorkspacePath } from '@/router'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const { isDark } = useWorkspaceTheme()

const currentTheme = computed(() => (isDark.value ? 'dark' : 'light'))
const missingPath = computed(() => route.fullPath || '')

function goHome() {
  router.push('/')
}

function goWorkspace() {
  if (userStore.token && userStore.user?.roleCode) {
    router.push(defaultWorkspacePath(userStore.user.roleCode))
    return
  }
  router.push('/app')
}
</script>

<style scoped>
.not-found-page {
  color-scheme: light;
  --nf-bg: #f7f8fa;
  --nf-grid: rgba(15, 23, 42, 0.045);
  --nf-glow: rgba(37, 99, 235, 0.1);
  --nf-card-bg: #ffffff;
  --nf-card-border: #e2e8f0;
  --nf-card-shadow: 0 20px 48px rgba(15, 23, 42, 0.08);
  --nf-text: #0f172a;
  --nf-muted: #475569;
  --nf-subtle: #64748b;
  --nf-path-bg: #f1f5f9;
  --nf-path-border: #cbd5e1;
  --nf-road-bg: #eff6ff;
  --nf-lane: #2563eb;
  --nf-dash: #f59e0b;
  --nf-primary-bg: #2563eb;
  --nf-primary-hover: #1d4ed8;
  --nf-primary-fg: #ffffff;
  --nf-secondary-bg: #ffffff;
  --nf-secondary-hover: #f1f5f9;
  --nf-secondary-border: #cbd5e1;
  --nf-secondary-fg: #0f172a;

  position: relative;
  min-height: 100vh;
  display: grid;
  place-items: center;
  padding: 24px;
  overflow: hidden;
  background-color: var(--nf-bg);
  background-image: radial-gradient(680px circle at 50% 24%, var(--nf-glow), transparent 62%);
  color: var(--nf-text);
}

.not-found-page[data-theme='dark'] {
  color-scheme: dark;
  --nf-bg: #09090b;
  --nf-grid: rgba(255, 255, 255, 0.04);
  --nf-glow: rgba(59, 130, 246, 0.18);
  --nf-card-bg: #111827;
  --nf-card-border: rgba(148, 163, 184, 0.22);
  --nf-card-shadow: 0 24px 56px rgba(0, 0, 0, 0.45);
  --nf-text: #f8fafc;
  --nf-muted: #cbd5e1;
  --nf-subtle: #94a3b8;
  --nf-path-bg: rgba(15, 23, 42, 0.85);
  --nf-path-border: rgba(148, 163, 184, 0.25);
  --nf-road-bg: rgba(37, 99, 235, 0.16);
  --nf-lane: #60a5fa;
  --nf-dash: #fbbf24;
  --nf-primary-bg: #3b82f6;
  --nf-primary-hover: #2563eb;
  --nf-primary-fg: #ffffff;
  --nf-secondary-bg: rgba(30, 41, 59, 0.72);
  --nf-secondary-hover: rgba(51, 65, 85, 0.85);
  --nf-secondary-border: rgba(148, 163, 184, 0.3);
  --nf-secondary-fg: #f8fafc;
}

.not-found-grid {
  position: absolute;
  inset: 0;
  pointer-events: none;
  background-image:
    linear-gradient(to right, var(--nf-grid) 1px, transparent 1px),
    linear-gradient(to bottom, var(--nf-grid) 1px, transparent 1px);
  background-size: 28px 28px;
}

.not-found-card {
  position: relative;
  z-index: 1;
  width: min(500px, 100%);
  padding: 36px 32px;
  border-radius: 20px;
  border: 1px solid var(--nf-card-border);
  background: var(--nf-card-bg);
  box-shadow: var(--nf-card-shadow);
  text-align: center;
}

.not-found-brand {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 20px;
}

.not-found-brand-name {
  font-size: 15px;
  font-weight: 700;
  letter-spacing: 0.02em;
  color: var(--nf-text);
}

.not-found-emblem {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}

.not-found-svg {
  width: 120px;
  height: 80px;
}

.nf-road-bg {
  fill: var(--nf-road-bg);
}

.nf-lane {
  fill: var(--nf-lane);
}

.nf-dash {
  fill: var(--nf-dash);
}

.not-found-code {
  font-size: 48px;
  font-weight: 800;
  line-height: 1;
  letter-spacing: -0.04em;
  color: var(--nf-lane);
}

.not-found-title {
  margin: 0 0 10px;
  font-size: 22px;
  font-weight: 700;
  color: var(--nf-text);
}

.not-found-desc {
  margin: 0 auto 18px;
  max-width: 380px;
  font-size: 14px;
  line-height: 1.65;
  color: var(--nf-muted);
}

.not-found-path {
  margin: 0 auto 24px;
  padding: 8px 12px;
  border-radius: 10px;
  border: 1px solid var(--nf-path-border);
  background: var(--nf-path-bg);
  font-size: 12px;
  color: var(--nf-subtle);
  word-break: break-all;
}

.not-found-path code {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  color: var(--nf-text);
}

.not-found-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 12px;
}

.nf-btn {
  min-width: 128px;
  height: 40px;
  padding: 0 20px;
  border-radius: 10px;
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;
  transition: background-color 150ms ease, border-color 150ms ease, transform 120ms ease;
}

.nf-btn:active {
  transform: translateY(1px);
}

.nf-btn-primary {
  border: 1px solid transparent;
  background: var(--nf-primary-bg);
  color: var(--nf-primary-fg);
}

.nf-btn-primary:hover {
  background: var(--nf-primary-hover);
}

.nf-btn-secondary {
  border: 1px solid var(--nf-secondary-border);
  background: var(--nf-secondary-bg);
  color: var(--nf-secondary-fg);
}

.nf-btn-secondary:hover {
  background: var(--nf-secondary-hover);
}
</style>
