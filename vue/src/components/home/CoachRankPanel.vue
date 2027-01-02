<template>
  <article class="rank-panel">
    <header>
      <div class="panel-title">
        <span class="panel-icon panel-icon--amber" aria-hidden="true">
          <svg viewBox="0 0 24 24"><circle cx="12" cy="8" r="4" /><path d="M4 20a8 8 0 0 1 16 0" /></svg>
        </span>
        <h3>教练评分榜</h3>
      </div>
      <button v-if="coachRank.length > 3" type="button" class="text-button" @click="toggleExpanded">
        {{ expanded ? '收起榜单' : '查看完整榜单' }}
      </button>
    </header>
    <StateBlock :loading="loading" :error="error" :items="coachRank" @retry="emit('retry')">
      <ol v-if="coachRank.length">
        <li v-for="(coach, index) in visibleCoaches" :key="coach.coachId || coach.id || index">
          <span :class="['rank-number', rankMedalClass(offset + index + 1)]">{{ offset + index + 1 }}</span>
          <div class="rank-meta">
            <strong>{{ coach.coachName || coach.name || '未命名教练' }}</strong>
            <small>{{ coach.schoolName || '驾校待补充' }} · <span class="rating-stars" :style="starStyle(coach.ratingAvg ?? coach.rating ?? coach.score)" :aria-label="`${formatRating(coach.ratingAvg ?? coach.rating ?? coach.score)} 分`">★★★★★</span> <span class="rank-stat-nowrap">{{ formatRating(coach.ratingAvg ?? coach.rating ?? coach.score) }} 分</span> · <span class="rank-stat-nowrap">{{ coach.ratingCount ?? coach.reviewCount ?? 0 }} 条评价</span></small>
          </div>
          <button
            v-if="coach.coachId || coach.id"
            type="button"
            class="inquire-btn"
            :data-testid="`coach-rank-inquire-${coach.coachId || coach.id}`"
            @click="emit('inquire-school', { schoolId: coach.schoolId ?? null, coachId: coach.coachId || coach.id })"
          >
            咨询报班
          </button>
        </li>
      </ol>
      <nav v-if="expanded && pageCount > 1" class="ranking-pagination" aria-label="教练榜单分页">
        <button v-for="page in paginationPages(pageCount, currentPage)" :key="page" type="button" :aria-current="currentPage === page ? 'page' : undefined" @click="currentPage = page">{{ page }}</button>
      </nav>
    </StateBlock>
  </article>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import StateBlock from './HomeStateBlock.vue'

const props = defineProps({
  coachRank: { type: Array, default: () => [] },
  loading: Boolean,
  error: { type: String, default: '' },
})

const emit = defineEmits(['retry', 'inquire-school'])

const expanded = ref(false)
const currentPage = ref(1)
const pageSize = 3

const pageCount = computed(() => Math.max(1, Math.ceil(props.coachRank.length / pageSize)))
const offset = computed(() => (expanded.value ? (currentPage.value - 1) * pageSize : 0))
const visibleCoaches = computed(() => props.coachRank.slice(offset.value, offset.value + pageSize))

watch(() => props.coachRank.length, () => {
  currentPage.value = Math.min(currentPage.value, pageCount.value)
})

function toggleExpanded() {
  expanded.value = !expanded.value
  currentPage.value = 1
}

function paginationPages(total, current) {
  const count = Math.min(5, total)
  const start = Math.min(Math.max(1, current - 2), Math.max(1, total - count + 1))
  return Array.from({ length: count }, (_, index) => start + index)
}

function rankMedalClass(rank) {
  if (rank === 1) return 'rank-gold'
  if (rank === 2) return 'rank-silver'
  if (rank === 3) return 'rank-bronze'
  return ''
}

function formatRating(value) {
  const number = Number(value)
  return Number.isFinite(number) ? number.toFixed(1) : '暂无'
}

function starStyle(value) {
  const n = Number(value)
  const percent = Number.isFinite(n) ? (Math.max(0, Math.min(5, n)) / 5) * 100 : 0
  return {
    background: `linear-gradient(90deg, #d97706 ${percent}%, #e2e8f0 ${percent}%)`,
    WebkitBackgroundClip: 'text',
    color: 'transparent',
  }
}
</script>

<style scoped>
.rank-panel {
  min-inline-size: 0;
  padding: 22px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 18px;
  background: var(--hp-surface, #ffffff);
  box-shadow: var(--hp-shadow-xs, 0 1px 2px rgba(15, 23, 42, 0.04));
  transition: border-color 180ms var(--hp-ease, ease);
}

.rank-panel:hover {
  border-color: var(--hp-border-strong, #cbd5e1);
}

.rank-panel header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.panel-title {
  display: inline-flex;
  align-items: center;
  gap: 10px;
}

.panel-icon {
  display: inline-grid;
  place-items: center;
  inline-size: 32px;
  block-size: 32px;
  border-radius: 9px;
  background: var(--hp-surface-soft, #f3f5f8);
  color: var(--hp-ink-secondary, #334155);
}

.panel-icon svg {
  inline-size: 16px;
  block-size: 16px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.rank-panel h3 {
  margin: 0;
  color: var(--hp-ink, #0f172a);
  font-size: 16.5px;
  font-weight: 800;
}

.text-button {
  min-block-size: 30px;
  padding: 0 4px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--hp-primary, #2563eb);
  cursor: pointer;
  font: inherit;
  font-size: 12.5px;
  font-weight: 600;
  transition: color 160ms var(--hp-ease, ease);
}

.text-button:hover {
  color: var(--hp-primary-hover, #1d4ed8);
}

.text-button:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

.rank-stat-nowrap {
  white-space: nowrap;
}

.rank-panel ol {
  display: grid;
  gap: 8px;
  margin: 16px 0 0;
  padding: 0;
  list-style: none;
}

.rank-panel li {
  display: grid;
  grid-template-columns: 30px minmax(0, 1fr) auto;
  gap: 12px;
  align-items: center;
  padding: 12px 14px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 12px;
  background: #f8fafc;
  transition: border-color 160ms var(--hp-ease, ease), background-color 160ms var(--hp-ease, ease), transform 160ms var(--hp-ease, ease);
}

.rank-panel li:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: #ffffff;
  transform: translateX(2px);
}

.rank-number {
  display: inline-grid;
  place-items: center;
  inline-size: 28px;
  block-size: 28px;
  border-radius: 8px;
  background: var(--hp-surface, #ffffff);
  border: 1px solid var(--hp-border, #e5e7eb);
  color: var(--hp-ink-secondary, #334155);
  font-size: 12px;
  font-weight: 800;
  font-variant-numeric: tabular-nums;
}

.rank-gold {
  border-color: #fde68a;
  background: #fef3c7;
  color: #b45309;
}

.rank-silver {
  border-color: #cbd5e1;
  background: #f1f5f9;
  color: #475569;
}

.rank-bronze {
  border-color: #fed7aa;
  background: #ffedd5;
  color: #9a3412;
}

.rank-meta {
  min-inline-size: 0;
}

.rank-panel strong,
.rank-panel small {
  display: block;
  overflow-wrap: anywhere;
}

.rank-panel strong {
  color: var(--hp-ink, #0f172a);
  font-size: 14px;
  font-weight: 700;
}

.rating-stars {
  display: inline-block;
  color: var(--hp-warning-star, #d97706);
  letter-spacing: 1px;
  font-size: 13px;
}

.rank-panel small {
  margin-block-start: 3px;
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
}

.inquire-btn {
  flex-shrink: 0;
  padding: 5px 10px;
  border: 1px solid #bfdbfe;
  border-radius: 8px;
  background: #eff6ff;
  color: #1d4ed8;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  transition: background-color 150ms ease, border-color 150ms ease, color 150ms ease;
}

.inquire-btn:hover {
  border-color: #2563eb;
  background: #2563eb;
  color: #ffffff;
}

.ranking-pagination {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  margin-block-start: 16px;
  padding-block-start: 14px;
  border-top: 1px solid var(--hp-border, #e5e7eb);
}

.ranking-pagination button {
  min-inline-size: 32px;
  block-size: 32px;
  padding: 0 9px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 8px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink-secondary, #334155);
  cursor: pointer;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  transition: border-color 160ms ease, background-color 160ms ease, color 160ms ease;
}

.ranking-pagination button:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.ranking-pagination button[aria-current="page"] {
  border-color: var(--hp-primary, #2563eb);
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
}

.ranking-pagination button:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

@media (max-width: 640px) {
  .rank-panel {
    padding: 16px;
    border-radius: 16px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .rank-panel,
  .rank-panel li,
  .text-button {
    transition: none;
  }

  .rank-panel li:hover {
    transform: none;
  }
}
</style>
