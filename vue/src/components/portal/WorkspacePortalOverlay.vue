<template>
  <div
    v-if="state.active"
    class="portal-overlay"
    :class="phaseClass"
    :data-portal-theme="portalTheme"
    :style="portalStyle"
    role="status"
    aria-live="polite"
    aria-busy="true"
    data-testid="workspace-portal-overlay"
  >
    <div class="portal-grid" aria-hidden="true"></div>
    <div class="portal-horizon" aria-hidden="true"></div>

    <div class="portal-hud">
      <div class="portal-emblem">
        <svg class="portal-ring" viewBox="0 0 88 88" aria-hidden="true" focusable="false">
          <defs>
            <linearGradient id="portal-cobalt-ring" x1="0%" y1="0%" x2="100%" y2="100%">
              <stop offset="0%" stop-color="var(--portal-ring-start, rgba(37, 99, 235, 0))" />
              <stop offset="60%" stop-color="var(--portal-ring-mid, #2563eb)" />
              <stop offset="100%" stop-color="var(--portal-ring-end, #60a5fa)" />
            </linearGradient>
          </defs>
          <circle class="portal-ring-track" cx="44" cy="44" r="36" />
          <g class="portal-ring-sweep">
            <circle class="portal-ring-arc" cx="44" cy="44" r="36" />
            <circle class="portal-ring-node" cx="44" cy="8" r="2.6" />
          </g>
        </svg>

        <div class="portal-mark-badge">
          <BrandMark :size="26" variant="mono" />
        </div>
      </div>

      <div class="portal-role-pill">
        <span class="portal-role-dot" aria-hidden="true"></span>
        <span>{{ state.roleLabel || '工作台' }}</span>
      </div>

      <p class="portal-subtitle">正在进入 · {{ state.targetTitle || '工作台' }}</p>

      <div class="portal-beam-track" aria-hidden="true">
        <span class="portal-beam-fill"></span>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import BrandMark from '@/components/BrandMark.vue'
import { useWorkspacePortal } from '@/features/portal/useWorkspacePortal'
import { useWorkspaceTheme } from '@/features/workspace/useWorkspaceTheme'

const { state } = useWorkspacePortal()
const { isDark } = useWorkspaceTheme()

const portalTheme = computed(() => (isDark.value ? 'dark' : 'light'))
const phaseClass = computed(() => `is-phase-${state.phase || 'idle'}`)

const portalStyle = computed(() => ({
  '--portal-x': `${Number.isFinite(Number(state.originX)) ? Number(state.originX) : 0}px`,
  '--portal-y': `${Number.isFinite(Number(state.originY)) ? Number(state.originY) : 0}px`,
}))
</script>

<style scoped>
.portal-overlay {
  color-scheme: light;
  --portal-ring-start: rgba(37, 99, 235, 0);
  --portal-ring-mid: #2563eb;
  --portal-ring-end: #60a5fa;
  --portal-grid-line: rgba(15, 23, 42, 0.045);
  --portal-horizon-edge: rgba(37, 99, 235, 0.12);
  --portal-horizon-core: rgba(37, 99, 235, 0.34);
  --portal-ring-track: rgba(15, 23, 42, 0.09);
  --portal-ring-node: #2563eb;
  --portal-ring-node-glow: rgba(37, 99, 235, 0.45);
  --portal-badge-border: rgba(37, 99, 235, 0.22);
  --portal-badge-bg: linear-gradient(155deg, #ffffff 0%, #eff6ff 100%);
  --portal-badge-fg: #2563eb;
  --portal-badge-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9), 0 10px 28px rgba(37, 99, 235, 0.14);
  --portal-pill-border: #bfdbfe;
  --portal-pill-bg: #eff6ff;
  --portal-pill-fg: #1d4ed8;
  --portal-dot-bg: #2563eb;
  --portal-dot-glow: rgba(37, 99, 235, 0.45);
  --portal-subtitle-fg: #0f172a;
  --portal-beam-track: rgba(15, 23, 42, 0.08);
  --portal-beam-fill: linear-gradient(90deg, rgba(37, 99, 235, 0.28) 0%, #2563eb 60%, #60a5fa 100%);
  --portal-beam-glow: rgba(37, 99, 235, 0.32);

  position: fixed;
  inset: 0;
  z-index: 9999;
  display: grid;
  place-items: center;
  padding: 24px;
  overflow: hidden;
  background-color: #f7f8fa;
  background-image:
    radial-gradient(640px circle at var(--portal-x, 50%) var(--portal-y, 50%), rgba(37, 99, 235, 0.12), transparent 58%),
    radial-gradient(520px circle at 50% 42%, rgba(59, 130, 246, 0.08), transparent 64%);
  color: #0f172a;
  user-select: none;
  will-change: clip-path, opacity;
}

.portal-overlay[data-portal-theme="dark"] {
  color-scheme: dark;
  --portal-ring-start: rgba(59, 130, 246, 0);
  --portal-ring-mid: #3b82f6;
  --portal-ring-end: #93c5fd;
  --portal-grid-line: rgba(255, 255, 255, 0.038);
  --portal-horizon-edge: rgba(59, 130, 246, 0.16);
  --portal-horizon-core: rgba(96, 165, 250, 0.42);
  --portal-ring-track: rgba(255, 255, 255, 0.1);
  --portal-ring-node: #93c5fd;
  --portal-ring-node-glow: rgba(59, 130, 246, 0.95);
  --portal-badge-border: rgba(96, 165, 250, 0.38);
  --portal-badge-bg: linear-gradient(155deg, rgba(37, 99, 235, 0.28), rgba(15, 23, 42, 0.94));
  --portal-badge-fg: #eff6ff;
  --portal-badge-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.18), 0 0 28px rgba(37, 99, 235, 0.38);
  --portal-pill-border: rgba(59, 130, 246, 0.36);
  --portal-pill-bg: rgba(37, 99, 235, 0.16);
  --portal-pill-fg: #dbeafe;
  --portal-dot-bg: #60a5fa;
  --portal-dot-glow: rgba(96, 165, 250, 0.95);
  --portal-subtitle-fg: #fafafa;
  --portal-beam-track: rgba(255, 255, 255, 0.1);
  --portal-beam-fill: linear-gradient(90deg, rgba(37, 99, 235, 0.25) 0%, #3b82f6 60%, #bfdbfe 100%);
  --portal-beam-glow: rgba(59, 130, 246, 0.85);

  background-color: #09090b;
  background-image:
    radial-gradient(640px circle at var(--portal-x, 50%) var(--portal-y, 50%), rgba(37, 99, 235, 0.24), transparent 58%),
    radial-gradient(520px circle at 50% 42%, rgba(59, 130, 246, 0.14), transparent 64%);
  color: #fafafa;
}

.portal-overlay.is-phase-expand {
  animation: portal-radial-expand 260ms cubic-bezier(0.22, 1, 0.36, 1) forwards;
}

.portal-overlay.is-phase-ready {
  clip-path: inset(0 0 0 0);
  opacity: 1;
}

.portal-overlay.is-phase-reveal {
  animation: portal-curtain-reveal 260ms cubic-bezier(0.65, 0, 0.35, 1) forwards;
}

.portal-grid {
  position: absolute;
  inset: 0;
  pointer-events: none;
  background-image:
    linear-gradient(to right, var(--portal-grid-line) 1px, transparent 1px),
    linear-gradient(to bottom, var(--portal-grid-line) 1px, transparent 1px);
  background-size: 24px 24px;
  mask-image: radial-gradient(circle at 50% 48%, rgba(0, 0, 0, 0.92) 14%, transparent 72%);
}

.portal-horizon {
  position: absolute;
  inset-inline: 0;
  inset-block-start: 50%;
  block-size: 1px;
  pointer-events: none;
  background: linear-gradient(
    90deg,
    transparent 0%,
    var(--portal-horizon-edge) 24%,
    var(--portal-horizon-core) 50%,
    var(--portal-horizon-edge) 76%,
    transparent 100%
  );
  transform: translateY(-48px);
  opacity: 0.6;
}

.portal-hud {
  position: relative;
  z-index: 1;
  display: grid;
  justify-items: center;
  gap: 14px;
  text-align: center;
  will-change: transform, opacity;
  animation: portal-hud-rise 260ms cubic-bezier(0.22, 1, 0.36, 1) both;
}

.is-phase-reveal .portal-hud {
  transform: translateY(-16px) scale(0.98);
  opacity: 0;
  transition: transform 220ms cubic-bezier(0.65, 0, 0.35, 1), opacity 200ms ease;
}

.portal-emblem {
  position: relative;
  display: grid;
  place-items: center;
  inline-size: 88px;
  block-size: 88px;
}

.portal-ring {
  position: absolute;
  inset: 0;
  inline-size: 88px;
  block-size: 88px;
  overflow: visible;
}

.portal-ring-track {
  fill: none;
  stroke: var(--portal-ring-track);
  stroke-width: 1.5;
}

.portal-ring-sweep {
  transform-origin: 44px 44px;
  animation: portal-orbit 1.05s cubic-bezier(0.4, 0, 0.2, 1) infinite;
  will-change: transform;
}

.portal-ring-arc {
  fill: none;
  stroke: url(#portal-cobalt-ring);
  stroke-width: 2.25;
  stroke-linecap: round;
  stroke-dasharray: 156 72;
}

.portal-ring-node {
  fill: var(--portal-ring-node);
  filter: drop-shadow(0 0 6px var(--portal-ring-node-glow));
}

.portal-mark-badge {
  display: grid;
  place-items: center;
  inline-size: 48px;
  block-size: 48px;
  border: 1px solid var(--portal-badge-border);
  border-radius: 14px;
  background: var(--portal-badge-bg);
  color: var(--portal-badge-fg);
  box-shadow: var(--portal-badge-shadow);
}

.portal-role-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 5px 12px;
  border: 1px solid var(--portal-pill-border);
  border-radius: 999px;
  background: var(--portal-pill-bg);
  color: var(--portal-pill-fg);
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.04em;
  line-height: 1.2;
}

.portal-role-dot {
  inline-size: 6px;
  block-size: 6px;
  border-radius: 999px;
  background: var(--portal-dot-bg);
  box-shadow: 0 0 10px var(--portal-dot-glow);
}

.portal-subtitle {
  margin: 0;
  color: var(--portal-subtitle-fg);
  font-size: 18px;
  font-weight: 600;
  letter-spacing: -0.01em;
  line-height: 1.35;
}

.portal-beam-track {
  inline-size: min(240px, 68vw);
  block-size: 2px;
  overflow: hidden;
  border-radius: 999px;
  background: var(--portal-beam-track);
}

.portal-beam-fill {
  display: block;
  inline-size: 100%;
  block-size: 100%;
  border-radius: 999px;
  transform-origin: left center;
  background: var(--portal-beam-fill);
  box-shadow: 0 0 12px var(--portal-beam-glow);
  transition: transform 240ms cubic-bezier(0.22, 1, 0.36, 1);
  will-change: transform;
}

.is-phase-expand .portal-beam-fill {
  animation: portal-beam-charge 260ms cubic-bezier(0.22, 1, 0.36, 1) forwards;
}

.is-phase-ready .portal-beam-fill {
  transform: scaleX(0.94);
}

.is-phase-reveal .portal-beam-fill {
  transform: scaleX(1);
}

@keyframes portal-radial-expand {
  0% {
    clip-path: circle(0px at var(--portal-x, 50%) var(--portal-y, 50%));
    opacity: 0.9;
  }
  100% {
    clip-path: circle(150vmax at var(--portal-x, 50%) var(--portal-y, 50%));
    opacity: 1;
  }
}

@keyframes portal-curtain-reveal {
  0% {
    clip-path: inset(0 0 0 0);
    opacity: 1;
  }
  100% {
    clip-path: inset(0 0 100% 0);
    opacity: 0.96;
  }
}

@keyframes portal-hud-rise {
  0% {
    opacity: 0;
    transform: translateY(10px) scale(0.97);
  }
  100% {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

@keyframes portal-orbit {
  0% {
    transform: rotate(-45deg);
  }
  100% {
    transform: rotate(315deg);
  }
}

@keyframes portal-beam-charge {
  0% {
    transform: scaleX(0.08);
  }
  100% {
    transform: scaleX(0.76);
  }
}

@media (prefers-reduced-motion: reduce) {
  .portal-overlay,
  .portal-overlay.is-phase-expand,
  .portal-overlay.is-phase-reveal,
  .portal-hud,
  .portal-ring-sweep,
  .portal-beam-fill,
  .is-phase-expand .portal-beam-fill {
    animation: none;
    transition: none;
  }

  .portal-overlay {
    clip-path: none;
    opacity: 1;
  }

  .portal-beam-fill {
    transform: scaleX(1);
  }

  .is-phase-reveal .portal-hud {
    transition: none;
    transform: none;
    opacity: 1;
  }
}
</style>
