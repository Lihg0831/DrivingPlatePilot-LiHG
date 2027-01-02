<template>
  <section id="schools" class="home-section" aria-labelledby="schools-title">
    <div class="section-heading">
      <p class="eyebrow">
        <svg class="eyebrow-icon" viewBox="0 0 24 24" aria-hidden="true" focusable="false">
          <circle cx="12" cy="8.5" r="5" />
          <path d="M8.5 13 7 21l5-2.5L17 21l-1.5-8" />
        </svg>
        <span>公开口碑与透明对比</span>
      </p>
      <h2 id="schools-title">驾校榜单与学员评价</h2>
      <p>用公开信息比较驾校、教练和真实学习体验。</p>
    </div>

    <div class="discovery-layout">
      <div class="discovery-grid">
        <SchoolRankPanel
          :school-rank="schoolRank"
          :school-insights="schoolInsights"
          :loading="schoolLoading"
          :error="schoolError"
          @retry="retrySchools"
          @open-school="openDetail"
        />

        <CoachRankPanel
          :coach-rank="coachRank"
          :loading="coachLoading"
          :error="coachError"
          @retry="retryCoaches"
          @inquire-school="inquireSchool"
        />
      </div>

      <article class="reviews-panel">
        <div class="reviews-panel-inner">
          <header>
            <div class="panel-title">
              <span class="panel-icon panel-icon--coral" aria-hidden="true">
                <svg viewBox="0 0 24 24"><path d="M9 11H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2h3v6a4 4 0 0 1-4 4m16-4h-4a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2h3v6a4 4 0 0 1-4 4" /></svg>
              </span>
              <h3>近期评价</h3>
            </div>
            <button type="button" class="text-button" @click="retryReviews">刷新评价</button>
          </header>
          <StateBlock :loading="reviewLoading" :error="reviewError" :items="reviews" @retry="retryReviews">
            <ReviewCarouselPanel
              v-if="reviews.length"
              :marquee="marquee"
              :can-report="canReport"
              @report-review="emit('report-review', $event)"
            />
          </StateBlock>
          <p class="reviews-trust-note" aria-hidden="true">公开展示结业学员真实评分，鼠标悬停、按住或键盘聚焦评价区时自动暂停滚动。</p>
        </div>
      </article>
    </div>

    <SchoolDetailDialog
      :detail-visible="detailVisible"
      :detail-loading="detailLoading"
      :detail-error="detailError"
      :school-detail="schoolDetail"
      :detail-insight="detailInsight"
      :detail-insight-loading="detailInsightLoading"
      dialog-width="min(92vw, 680px)"
      @close-detail="emit('close-detail')"
      @retry-detail="retrySchoolDetail"
      @inquire-school="inquireSchool"
    />
  </section>
</template>

<script setup>
import { toRef } from 'vue'
import StateBlock from './HomeStateBlock.vue'
import SchoolRankPanel from './SchoolRankPanel.vue'
import CoachRankPanel from './CoachRankPanel.vue'
import ReviewCarouselPanel from './ReviewCarouselPanel.vue'
import SchoolDetailDialog from './SchoolDetailDialog.vue'
import { DEFAULT_REVIEW_SCROLL_SPEED_PX_PER_SEC, useReviewMarquee } from '@/features/home/useReviewMarquee'

const props = defineProps({
  schoolRank: { type: Array, default: () => [] },
  coachRank: { type: Array, default: () => [] },
  reviews: { type: Array, default: () => [] },
  schoolLoading: Boolean,
  coachLoading: Boolean,
  reviewLoading: Boolean,
  schoolError: { type: String, default: '' },
  coachError: { type: String, default: '' },
  reviewError: { type: String, default: '' },
  retrySchools: { type: Function, default: null },
  retryCoaches: { type: Function, default: null },
  retryReviews: { type: Function, default: null },
  retrySchoolDetail: { type: Function, default: null },
  schoolDetail: { type: Object, default: null },
  detailVisible: Boolean,
  detailLoading: Boolean,
  detailError: { type: String, default: '' },
  schoolInsights: { type: Object, default: () => ({}) },
  detailInsight: { type: Object, default: null },
  detailInsightLoading: Boolean,
  canReport: { type: Boolean, default: false },
  reviewScrollSpeedPxPerSec: { type: Number, default: DEFAULT_REVIEW_SCROLL_SPEED_PX_PER_SEC },
})

const emit = defineEmits(['close-detail', 'open-school', 'inquire-school', 'report-review'])

const marquee = useReviewMarquee(
  toRef(props, 'reviews'),
  toRef(props, 'reviewScrollSpeedPxPerSec'),
)

const { reviewItems, reviewCollectionKey, reviewScrollOffset, measureReviewLayout } = marquee

defineExpose({
  reviewItems,
  reviewCollectionKey,
  reviewScrollOffset,
  measureReviewLayout,
})

function retrySchools() {
  props.retrySchools?.()
}

function retryCoaches() {
  props.retryCoaches?.()
}

function retryReviews() {
  props.retryReviews?.()
}

function retrySchoolDetail() {
  props.retrySchoolDetail?.()
}

function openDetail(id) {
  emit('open-school', id)
}

function inquireSchool({ schoolId = null, coachId = null } = {}) {
  emit('inquire-school', { schoolId: schoolId ?? null, coachId: coachId ?? null })
}
</script>

<style scoped>
.home-section {
  scroll-margin-top: 76px;
}

.section-heading {
  max-inline-size: 620px;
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
  font-size: clamp(24px, 2.4vw, 30px);
  font-weight: 800;
  letter-spacing: -0.02em;
}

.section-heading p:last-child {
  margin: 8px 0 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 14px;
  line-height: 1.65;
}

.discovery-layout {
  display: grid;
  grid-template-columns: minmax(0, 5fr) minmax(0, 7fr);
  gap: 24px;
  align-items: stretch;
  margin-block-start: 22px;
}

.discovery-grid {
  display: grid;
  gap: 20px;
  align-content: start;
  min-inline-size: 0;
}

.reviews-panel {
  display: flex;
  flex-direction: column;
  min-inline-size: 0;
  padding: 22px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 18px;
  background: var(--hp-surface, #ffffff);
  box-shadow: var(--hp-shadow-xs, 0 1px 2px rgba(15, 23, 42, 0.04));
  transition: border-color 180ms var(--hp-ease, ease);
}

.reviews-panel:hover {
  border-color: var(--hp-border-strong, #cbd5e1);
}

.reviews-panel-inner {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}

.reviews-panel :deep(.home-state-block) {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}

.reviews-panel header {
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

.reviews-panel h3 {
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

.reviews-trust-note {
  margin: 12px 0 0;
  padding-block-start: 12px;
  border-top: 1px dashed var(--hp-border, #e5e7eb);
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
  flex-shrink: 0;
}

/* Preserved layout & review overflow contract rules */
.review-carousel { display: grid; flex: 1; min-height: 0; grid-template-rows: minmax(0, 1fr) auto; border-radius: 14px; }
.review-carousel:focus-visible { outline: 2px solid var(--hp-primary, #2563eb); outline-offset: 4px; }
.review-viewport.is-looping {
  mask-image: linear-gradient(to bottom, transparent 0%, #000 22px, #000 calc(100% - 22px), transparent 100%);
  -webkit-mask-image: linear-gradient(to bottom, transparent 0%, #000 22px, #000 calc(100% - 22px), transparent 100%);
}
.review-top > * { min-width: 0; overflow-wrap: anywhere; }
.review-item p { margin: 8px 0 0; color: var(--hp-ink-secondary, #334155); line-height: 1.7; overflow-wrap: anywhere; }

@media (min-width: 981px) {
  .reviews-panel {
    position: relative;
    min-height: 480px;
    padding: 0;
  }

  .reviews-panel-inner {
    position: absolute;
    inset: 0;
    padding: 22px;
    display: flex;
    flex-direction: column;
  }
}

@media (max-width: 980px) {
  .discovery-layout {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 640px) {
  .reviews-panel {
    padding: 16px;
    border-radius: 16px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .reviews-panel,
  .text-button {
    transition: none;
  }
}
</style>
