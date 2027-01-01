<template>
  <section
    data-testid="subject2-simulator"
    aria-label="科目二纯 SVG 点位模拟器"
    class="space-y-4"
  >
    <!-- Item Tabs + Live Status -->
    <div class="flex flex-wrap items-center justify-between gap-2">
      <div class="flex flex-wrap items-center gap-1.5" role="tablist" aria-label="科目二训练项目">
        <button
          v-for="item in SUBJECT2_ITEMS"
          :key="item.key"
          type="button"
          role="tab"
          :aria-selected="String(simState.itemKey === item.key)"
          :data-testid="`sim-tab-${item.key}`"
          class="inline-flex min-h-[44px] items-center gap-1.5 rounded-xl border px-3 text-xs sm:text-sm font-semibold transition-colors cursor-pointer"
          :class="simState.itemKey === item.key
            ? 'border-primary bg-primary text-primary-foreground shadow-2xs'
            : 'border-border bg-card text-foreground hover:bg-accent'"
          @click="selectItem(item.key)"
        >
          <span>{{ item.name }}</span>
          <span
            class="hidden sm:inline-block rounded-full px-1.5 py-0.5 text-[10px]"
            :class="simState.itemKey === item.key ? 'bg-white/20 text-white' : 'bg-muted text-muted-foreground'"
          >
            {{ item.badge }}
          </span>
        </button>
      </div>

      <span
        data-testid="sim-status-badge"
        class="inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-semibold"
        :class="statusBadgeClass"
      >
        <span class="size-2 rounded-full" :class="statusDotClass" />
        <span>{{ statusLabel }}</span>
      </span>
    </div>

    <!-- Violation / Pass Alert -->
    <div
      v-if="simState.status === 'LINE_CROSSED'"
      data-testid="sim-line-crossed-alert"
      role="alert"
      class="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-rose-300 bg-rose-50/90 px-4 py-3 text-xs sm:text-sm font-semibold text-rose-900 dark:border-rose-800 dark:bg-rose-950/50 dark:text-rose-200"
    >
      <div class="flex items-center gap-2">
        <AlertTriangle class="size-4 shrink-0 text-rose-600 dark:text-rose-400" aria-hidden="true" />
        <span>{{ simState.violationReason }}</span>
      </div>
      <button
        type="button"
        data-testid="sim-retry-after-cross"
        class="inline-flex min-h-[36px] items-center rounded-lg bg-rose-600 px-3 text-xs font-semibold text-white hover:bg-rose-700 cursor-pointer"
        @click="resetScenario"
      >
        重新练本项
      </button>
    </div>

    <div
      v-else-if="simState.status === 'PASSED'"
      data-testid="sim-passed-alert"
      class="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-emerald-300 bg-emerald-50/90 px-4 py-3 text-xs sm:text-sm font-semibold text-emerald-900 dark:border-emerald-800 dark:bg-emerald-950/50 dark:text-emerald-200"
    >
      <div class="flex items-center gap-2">
        <CheckCircle2 class="size-4 shrink-0 text-emerald-600 dark:text-emerald-400" aria-hidden="true" />
        <span>🎉 {{ currentDef.name }}通关！车身完整入位且全程零压线。</span>
      </div>
      <button
        type="button"
        class="inline-flex min-h-[36px] items-center rounded-lg bg-emerald-600 px-3 text-xs font-semibold text-white hover:bg-emerald-700 cursor-pointer"
        @click="resetScenario"
      >
        再练一次
      </button>
    </div>

    <!-- Main Split: Canvas + Controls -->
    <div class="grid grid-cols-1 gap-4 lg:grid-cols-12">
      <!-- Top-down 2D SVG Field -->
      <div class="lg:col-span-7 rounded-2xl border border-border bg-slate-900 p-2 sm:p-3 shadow-xs">
        <svg
          data-testid="subject2-svg-canvas"
          :viewBox="`0 0 ${currentDef.viewBox.width} ${currentDef.viewBox.height}`"
          class="w-full h-auto rounded-xl bg-slate-800/95 select-none"
          role="img"
          :aria-label="`${currentDef.name}二维俯视模拟场地`"
        >
          <!-- Subtle grid lines -->
          <defs>
            <pattern id="s2-grid" width="32" height="32" patternUnits="userSpaceOnUse">
              <path d="M 32 0 L 0 0 0 32" fill="none" stroke="rgba(148,163,184,0.08)" stroke-width="1" />
            </pattern>
          </defs>
          <rect width="640" height="420" fill="url(#s2-grid)" />

          <!-- Target pass zone -->
          <rect
            :x="currentDef.targetZone.xMin"
            :y="currentDef.targetZone.yMin"
            :width="currentDef.targetZone.xMax - currentDef.targetZone.xMin"
            :height="currentDef.targetZone.yMax - currentDef.targetZone.yMin"
            rx="6"
            fill="rgba(16, 185, 129, 0.14)"
            stroke="rgba(52, 211, 153, 0.45)"
            stroke-width="1.5"
            stroke-dasharray="5 4"
          />
          <text
            :x="(currentDef.targetZone.xMin + currentDef.targetZone.xMax) / 2"
            :y="currentDef.targetZone.yMax - 10"
            text-anchor="middle"
            font-size="11"
            fill="rgba(110, 231, 183, 0.85)"
          >
            {{ currentDef.targetZone.label }}
          </text>

          <!-- Dashed guide lines -->
          <line
            v-for="(line, idx) in currentDef.dashedLines"
            :key="`dash-${idx}`"
            :x1="line.x1"
            :y1="line.y1"
            :x2="line.x2"
            :y2="line.y2"
            stroke="#fbbf24"
            stroke-width="2"
            stroke-dasharray="6 5"
            stroke-opacity="0.75"
          />

          <!-- Solid curb / garage boundary lines -->
          <line
            v-for="(line, idx) in currentDef.solidLines"
            :key="`solid-${idx}`"
            :x1="line.x1"
            :y1="line.y1"
            :x2="line.x2"
            :y2="line.y2"
            stroke="#f8fafc"
            stroke-width="3.5"
            stroke-linecap="round"
          />

          <!-- Active guided target point -->
          <g v-if="simState.activeCue?.targetPoint && simState.status === 'READY'">
            <circle
              :cx="simState.activeCue.targetPoint.x"
              :cy="simState.activeCue.targetPoint.y"
              r="11"
              fill="rgba(59, 130, 246, 0.22)"
              stroke="#60a5fa"
              stroke-width="2"
            />
            <circle
              :cx="simState.activeCue.targetPoint.x"
              :cy="simState.activeCue.targetPoint.y"
              r="3.5"
              fill="#93c5fd"
            />
          </g>

          <!-- Trajectory path -->
          <polyline
            v-if="trajectoryPoints"
            data-testid="sim-trajectory"
            :points="trajectoryPoints"
            fill="none"
            stroke="#38bdf8"
            stroke-width="2.5"
            stroke-dasharray="5 4"
            stroke-linecap="round"
            stroke-linejoin="round"
          />

          <!-- Car group -->
          <g
            data-testid="sim-car-group"
            :transform="`translate(${simState.x}, ${simState.y}) rotate(${simState.headingDeg})`"
          >
            <!-- Front steerable wheels -->
            <rect
              x="28"
              y="-31"
              width="20"
              height="6"
              rx="2"
              fill="#0f172a"
              stroke="#cbd5e1"
              stroke-width="1"
              :transform="`rotate(${frontWheelDeg}, 38, -28)`"
            />
            <rect
              x="28"
              y="25"
              width="20"
              height="6"
              rx="2"
              fill="#0f172a"
              stroke="#cbd5e1"
              stroke-width="1"
              :transform="`rotate(${frontWheelDeg}, 38, 28)`"
            />
            <!-- Rear wheels -->
            <rect x="-48" y="-31" width="20" height="6" rx="2" fill="#0f172a" stroke="#cbd5e1" stroke-width="1" />
            <rect x="-48" y="25" width="20" height="6" rx="2" fill="#0f172a" stroke="#cbd5e1" stroke-width="1" />

            <!-- Side mirrors -->
            <rect x="14" y="-33" width="6" height="6" rx="1.5" fill="#93c5fd" />
            <rect x="14" y="27" width="6" height="6" rx="1.5" fill="#93c5fd" />

            <!-- Car body -->
            <rect
              x="-60"
              y="-27"
              width="120"
              height="54"
              rx="10"
              :fill="simState.status === 'LINE_CROSSED' ? '#7f1d1d' : '#2563eb'"
              :stroke="simState.status === 'LINE_CROSSED' ? '#f87171' : '#bfdbfe'"
              stroke-width="2"
            />
            <!-- Roof & windows -->
            <rect x="-26" y="-20" width="52" height="40" rx="6" fill="#1e3a8a" stroke="#60a5fa" stroke-width="1" />
            <polygon points="18,-18 38,-14 38,14 18,18" fill="#bae6fd" fill-opacity="0.85" />
            <polygon points="-24,-16 -40,-13 -40,13 -24,16" fill="#93c5fd" fill-opacity="0.55" />

            <!-- Headlights -->
            <rect x="55" y="-22" width="4" height="10" rx="1.5" fill="#fef08a" />
            <rect x="55" y="12" width="4" height="10" rx="1.5" fill="#fef08a" />
            <!-- Reverse/Tail lights -->
            <rect x="-59" y="-22" width="4" height="10" rx="1.5" :fill="simState.gear === 'R' ? '#f87171' : '#dc2626'" />
            <rect x="-59" y="12" width="4" height="10" rx="1.5" :fill="simState.gear === 'R' ? '#f87171' : '#dc2626'" />
          </g>

          <!-- Highlight violating corner(s) in world coordinates -->
          <circle
            v-for="c in violatingCornerCoords"
            :key="`viol-${c.index}`"
            data-testid="sim-violating-corner"
            :cx="c.x"
            :cy="c.y"
            r="8"
            fill="rgba(239, 68, 68, 0.35)"
            stroke="#ef4444"
            stroke-width="2.5"
          />
        </svg>
      </div>

      <!-- Right / Bottom Control Panel -->
      <div class="lg:col-span-5 flex flex-col gap-3">
        <!-- Mirror & Point Cues -->
        <div class="rounded-2xl border border-border bg-card p-3.5 sm:p-4 space-y-2.5">
          <div class="flex items-center justify-between gap-2">
            <div class="text-xs font-bold text-primary">
              第 {{ Math.min(simState.stepIndex + 1, currentDef.guidedSteps.length) }} / {{ currentDef.guidedSteps.length }} 步点位指引
            </div>
            <span class="rounded-full bg-secondary px-2 py-0.5 text-[11px] font-medium text-foreground">
              {{ currentDef.name }}
            </span>
          </div>
          <p class="text-sm font-semibold text-foreground">
            {{ simState.activeCue?.title || '自由练习中' }}
          </p>
          <div class="grid grid-cols-1 gap-2 sm:grid-cols-2 lg:grid-cols-1">
            <div class="rounded-xl border border-border/70 bg-muted/35 p-2.5 text-xs">
              <span class="font-semibold text-foreground">左后视镜：</span>
              <span class="text-muted-foreground">{{ simState.activeCue?.leftMirrorCue }}</span>
            </div>
            <div class="rounded-xl border border-border/70 bg-muted/35 p-2.5 text-xs">
              <span class="font-semibold text-foreground">右后视镜：</span>
              <span class="text-muted-foreground">{{ simState.activeCue?.rightMirrorCue }}</span>
            </div>
          </div>
          <p v-if="simState.activeCue?.cueTip" class="text-[11px] text-amber-700 dark:text-amber-300">
            教练口诀：{{ simState.activeCue.cueTip }}
          </p>
        </div>

        <!-- Steering Wheel + Gear + Drive Controls -->
        <div class="rounded-2xl border border-border bg-card p-3.5 sm:p-4 space-y-3">
          <div class="flex items-center justify-between gap-3">
            <!-- Visual Steering Wheel SVG -->
            <div class="flex items-center gap-3">
              <svg
                data-testid="sim-steering-wheel"
                viewBox="0 0 100 100"
                class="size-16 shrink-0 transition-transform duration-150"
                :style="{ transform: `rotate(${simState.steerDeg}deg)` }"
                aria-hidden="true"
              >
                <circle cx="50" cy="50" r="42" fill="none" stroke="currentColor" stroke-width="8" class="text-slate-700 dark:text-slate-200" />
                <rect x="46" y="6" width="8" height="10" rx="2" fill="#ef4444" />
                <path d="M10 50H90M50 50V90" stroke="currentColor" stroke-width="7" stroke-linecap="round" class="text-slate-600 dark:text-slate-300" />
                <circle cx="50" cy="50" r="11" fill="#2563eb" />
              </svg>
              <div class="space-y-0.5 text-xs">
                <div class="text-muted-foreground">方向盘转角</div>
                <div data-testid="sim-steer-readout" class="text-sm font-bold tabular-nums text-foreground">
                  {{ steerLabel }}
                </div>
              </div>
            </div>

            <!-- Gears -->
            <div class="flex items-center gap-1" role="group" aria-label="挡位选择">
              <button
                v-for="g in ['D', 'R', 'N']"
                :key="g"
                type="button"
                :data-testid="`sim-gear-${g}`"
                :aria-pressed="String(simState.gear === g)"
                class="inline-flex min-h-[44px] min-w-[44px] items-center justify-center rounded-xl border text-xs font-bold transition-colors cursor-pointer"
                :class="simState.gear === g
                  ? 'border-primary bg-primary text-primary-foreground'
                  : 'border-border bg-background text-foreground hover:bg-accent'"
                @click="handleGear(g)"
              >
                {{ g }}
              </button>
            </div>
          </div>

          <!-- 5 quick steer presets (thumb-friendly >=44px) -->
          <div class="grid grid-cols-5 gap-1.5" role="group" aria-label="方向盘快捷打法">
            <button
              v-for="preset in STEER_PRESETS"
              :key="preset.deg"
              type="button"
              :data-testid="`sim-steer-${preset.deg}`"
              :aria-pressed="String(simState.steerDeg === preset.deg)"
              class="inline-flex min-h-[44px] items-center justify-center rounded-xl border px-1 text-[11px] font-semibold transition-colors cursor-pointer"
              :class="simState.steerDeg === preset.deg
                ? 'border-primary bg-primary/15 text-primary'
                : 'border-border bg-muted/40 text-foreground hover:bg-accent'"
              @click="handleSteer(preset.deg)"
            >
              {{ preset.label }}
            </button>
          </div>

          <!-- Movement & Guided Step Actions -->
          <div class="grid grid-cols-2 gap-2">
            <button
              type="button"
              data-testid="sim-step-btn"
              :disabled="isTerminal || simState.gear === 'N'"
              class="inline-flex min-h-[44px] items-center justify-center gap-1.5 rounded-xl bg-primary px-3 text-xs sm:text-sm font-semibold text-primary-foreground hover:opacity-95 disabled:opacity-45 cursor-pointer disabled:cursor-not-allowed"
              @click="handleStep(18)"
            >
              <Navigation class="size-4" aria-hidden="true" />
              <span>{{ simState.gear === 'R' ? '倒车步进' : '前进步进' }}</span>
            </button>

            <button
              type="button"
              data-testid="sim-guided-step-btn"
              :disabled="isTerminal"
              class="inline-flex min-h-[44px] items-center justify-center gap-1.5 rounded-xl border border-primary/40 bg-primary/10 px-3 text-xs sm:text-sm font-semibold text-primary hover:bg-primary/15 disabled:opacity-45 cursor-pointer disabled:cursor-not-allowed"
              @click="handleGuidedStep"
            >
              <Sparkles class="size-4" aria-hidden="true" />
              <span>按指引走一步</span>
            </button>

            <button
              type="button"
              data-testid="sim-micro-step-btn"
              :disabled="isTerminal || simState.gear === 'N'"
              class="inline-flex min-h-[44px] items-center justify-center rounded-xl border border-border bg-background px-3 text-xs font-semibold text-foreground hover:bg-accent disabled:opacity-45 cursor-pointer"
              @click="handleStep(6)"
            >
              点动微调
            </button>

            <button
              type="button"
              data-testid="sim-reset-btn"
              class="inline-flex min-h-[44px] items-center justify-center gap-1.5 rounded-xl border border-border bg-secondary/75 px-3 text-xs font-semibold text-foreground hover:bg-accent cursor-pointer"
              @click="resetScenario"
            >
              <RotateCcw class="size-3.5" aria-hidden="true" />
              <span>重置车位</span>
            </button>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, ref } from 'vue'
import { AlertTriangle, CheckCircle2, Navigation, RotateCcw, Sparkles } from 'lucide-vue-next'
import {
  SUBJECT2_ITEMS,
  applyGuidedStep,
  createScenarioState,
  getCarCorners,
  getScenarioDef,
  getWheelAngleDeg,
  setGear,
  setSteer,
  stepVehicle,
} from '@/features/exam/subject2Engine'

const STEER_PRESETS = Object.freeze([
  { label: '左打死', deg: -540 },
  { label: '左半圈', deg: -180 },
  { label: '回正', deg: 0 },
  { label: '右半圈', deg: 180 },
  { label: '右打死', deg: 540 },
])

const props = defineProps({
  initialItem: { type: String, default: 'REVERSE_PARKING' },
})

const emit = defineEmits(['status-change'])

const simState = ref(createScenarioState(props.initialItem))

const currentDef = computed(() => getScenarioDef(simState.value.itemKey))
const isTerminal = computed(() => simState.value.status === 'LINE_CROSSED' || simState.value.status === 'PASSED')
const frontWheelDeg = computed(() => getWheelAngleDeg(simState.value.steerDeg))
const trajectoryPoints = computed(() =>
  simState.value.path.map((pt) => `${pt.x},${pt.y}`).join(' '),
)

const violatingCornerCoords = computed(() => {
  if (!simState.value.violatingCorners?.length) return []
  const corners = getCarCorners(simState.value)
  return simState.value.violatingCorners
    .map((idx) => corners[idx])
    .filter(Boolean)
})

const steerLabel = computed(() => {
  const deg = simState.value.steerDeg
  if (deg === 0) return '回正 0°'
  if (deg < 0) return `左打 ${Math.abs(deg)}°`
  return `右打 ${deg}°`
})

const statusLabel = computed(() => {
  if (simState.value.status === 'LINE_CROSSED') return '压线扣 100 分'
  if (simState.value.status === 'PASSED') return '合格通过'
  return '练车中 · 未压线'
})

const statusBadgeClass = computed(() => {
  if (simState.value.status === 'LINE_CROSSED') {
    return 'bg-rose-50 text-rose-700 dark:bg-rose-950/50 dark:text-rose-300'
  }
  if (simState.value.status === 'PASSED') {
    return 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300'
  }
  return 'bg-blue-50 text-blue-700 dark:bg-blue-950/50 dark:text-blue-300'
})

const statusDotClass = computed(() => {
  if (simState.value.status === 'LINE_CROSSED') return 'bg-rose-500'
  if (simState.value.status === 'PASSED') return 'bg-emerald-500'
  return 'bg-blue-500'
})

function updateState(next) {
  const prevStatus = simState.value.status
  simState.value = next
  if (next.status !== prevStatus) {
    emit('status-change', { itemKey: next.itemKey, status: next.status })
  }
}

function selectItem(itemKey) {
  updateState(createScenarioState(itemKey))
}

function resetScenario() {
  updateState(createScenarioState(simState.value.itemKey))
}

function handleGear(gear) {
  updateState(setGear(simState.value, gear))
}

function handleSteer(deg) {
  updateState(setSteer(simState.value, deg))
}

function handleStep(distance) {
  updateState(stepVehicle(simState.value, distance))
}

function handleGuidedStep() {
  updateState(applyGuidedStep(simState.value))
}

defineExpose({
  simState,
  selectItem,
  resetScenario,
  handleGear,
  handleSteer,
  handleStep,
  handleGuidedStep,
})
</script>
