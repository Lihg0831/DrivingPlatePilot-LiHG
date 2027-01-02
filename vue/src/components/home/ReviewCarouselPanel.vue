<template>
  <div
    class="review-list review-carousel"
    data-testid="reviews-carousel"
    tabindex="0"
    role="region"
    aria-label="近期评价"
    :aria-roledescription="marquee.shouldLoopReviews.value ? '滚动列表' : undefined"
    :data-scroll-mode="marquee.reviewScrollMode.value"
    :data-scroll-state="marquee.reviewScrollState.value"
    :data-scroll-offset="Math.round(marquee.reviewScrollOffset.value)"
    :data-review-count="marquee.reviewCount.value"
    @mouseenter="marquee.pauseReview('hover')"
    @mouseleave="marquee.resumeReview('hover')"
    @focusin="marquee.handleFocusIn"
    @focusout="marquee.handleFocusOut"
    @pointerdown="marquee.handlePointerDown"
    @pointerup="marquee.handlePointerRelease"
    @pointercancel="marquee.handlePointerRelease"
    @touchstart.passive="marquee.pauseReview('touch')"
    @touchend="marquee.resumeReview('touch')"
    @touchcancel="marquee.resumeReview('touch')"
    @keydown="marquee.handleCarouselKeydown"
  >
    <div
      :ref="setViewportRef"
      :class="[
        'review-viewport',
        marquee.shouldLoopReviews.value ? 'is-looping' : 'is-static',
        { 'is-paused': marquee.shouldLoopReviews.value && marquee.isReviewPaused.value },
      ]"
      data-testid="review-viewport"
      @mouseenter="marquee.pauseReview('hover')"
      @wheel="marquee.handleReviewWheel"
    >
      <div
        class="review-track"
        data-testid="review-track"
        :style="marquee.reviewTrackStyle.value"
      >
        <div :ref="setGroupRef" class="review-group" data-testid="review-group-primary">
          <article
            v-for="(reviewItem, index) in marquee.reviewItems.value"
            :key="reviewItem.key"
            :data-testid="`review-slide-${index}`"
            class="review-item review-slide"
            :aria-label="`第 ${index + 1} 条评价，共 ${marquee.reviewCount.value} 条`"
          >
            <div class="review-top">
              <strong>{{ reviewItem.review.reviewerLabel || '学员' }}</strong>
              <span>{{ reviewItem.review.schoolName || '驾校' }} · {{ reviewItem.review.coachName || '教练' }}</span>
              <span>驾校评分：<span class="rating-stars" aria-hidden="true" :style="starStyle(reviewItem.review.schoolStars)">★★★★★</span> {{ formatRating(reviewItem.review.schoolStars) }} 分</span>
              <span>教练评分：<span class="rating-stars" aria-hidden="true" :style="starStyle(reviewItem.review.coachStars)">★★★★★</span> {{ formatRating(reviewItem.review.coachStars) }} 分</span>
              <time>{{ reviewItem.review.createTime || '时间待补充' }}</time>
              <button
                v-if="canReport && reviewItem.review.id"
                type="button"
                class="review-report-btn"
                :data-testid="`review-report-${reviewItem.review.id}`"
                @click.stop="emit('report-review', reviewItem.review)"
              >
                举报
              </button>
            </div>
            <p>{{ reviewItem.review.content || '暂无文字评价' }}</p>
            <div
              v-if="reviewItem.review.schoolReply"
              class="review-school-reply"
              :data-testid="`review-school-reply-${index}`"
            >
              <span class="review-school-reply-badge">驾校回复</span>
              <span class="review-school-reply-text">{{ reviewItem.review.schoolReply }}</span>
              <time v-if="reviewItem.review.schoolReplyAt" class="review-school-reply-time">{{ reviewItem.review.schoolReplyAt }}</time>
            </div>
          </article>
        </div>

        <div
          v-if="marquee.shouldLoopReviews.value"
          class="review-group review-group--clone"
          data-testid="review-group-clone"
          aria-hidden="true"
        >
          <article
            v-for="reviewItem in marquee.reviewItems.value"
            :key="`clone-${reviewItem.key}`"
            class="review-item review-slide"
          >
            <div class="review-top">
              <strong>{{ reviewItem.review.reviewerLabel || '学员' }}</strong>
              <span>{{ reviewItem.review.schoolName || '驾校' }} · {{ reviewItem.review.coachName || '教练' }}</span>
              <span>驾校评分：<span class="rating-stars" aria-hidden="true" :style="starStyle(reviewItem.review.schoolStars)">★★★★★</span> {{ formatRating(reviewItem.review.schoolStars) }} 分</span>
              <span>教练评分：<span class="rating-stars" aria-hidden="true" :style="starStyle(reviewItem.review.coachStars)">★★★★★</span> {{ formatRating(reviewItem.review.coachStars) }} 分</span>
              <time>{{ reviewItem.review.createTime || '时间待补充' }}</time>
            </div>
            <p>{{ reviewItem.review.content || '暂无文字评价' }}</p>
            <div v-if="reviewItem.review.schoolReply" class="review-school-reply">
              <span class="review-school-reply-badge">驾校回复</span>
              <span class="review-school-reply-text">{{ reviewItem.review.schoolReply }}</span>
            </div>
          </article>
        </div>
      </div>
    </div>

    <div v-if="marquee.shouldLoopReviews.value || (marquee.reviewReducedMotion.value && marquee.reviewOverflowsViewport.value)" class="review-controls">
      <span class="review-stream-status" data-testid="review-stream-status">
        <span class="status-dot" :class="{ 'is-active': marquee.isAutoScrolling.value }" aria-hidden="true"></span>
        <span>{{ marquee.reviewStreamStatusText.value }}</span>
      </span>
      <div v-if="marquee.shouldLoopReviews.value" class="review-control-actions">
        <button
          type="button"
          data-testid="review-toggle-pause"
          class="review-control-btn review-control-btn--pause"
          @click="marquee.toggleManualPause"
        >
          <svg v-if="marquee.reviewUserPaused.value" class="control-icon" viewBox="0 0 24 24" aria-hidden="true">
            <polygon points="7 5 19 12 7 19 7 5" />
          </svg>
          <svg v-else class="control-icon" viewBox="0 0 24 24" aria-hidden="true">
            <rect x="6" y="5" width="4" height="14" rx="1" />
            <rect x="14" y="5" width="4" height="14" rx="1" />
          </svg>
          <span>{{ marquee.reviewUserPaused.value ? '继续滚动' : '暂停滚动' }}</span>
        </button>
        <button
          type="button"
          data-testid="review-prev"
          class="review-control-btn"
          aria-label="向上滚动评价"
          @click="marquee.showPrevious"
        >
          <svg class="control-icon" viewBox="0 0 24 24" aria-hidden="true">
            <path d="M6 15l6-6 6 6" />
          </svg>
          <span>向上</span>
        </button>
        <button
          type="button"
          data-testid="review-next"
          class="review-control-btn"
          aria-label="向下滚动评价"
          @click="marquee.showNext"
        >
          <svg class="control-icon" viewBox="0 0 24 24" aria-hidden="true">
            <path d="M6 9l6 6 6-6" />
          </svg>
          <span>向下</span>
        </button>
      </div>
    </div>
  </div>
</template>

<script setup>
const props = defineProps({
  marquee: { type: Object, required: true },
  canReport: { type: Boolean, default: false },
})

const emit = defineEmits(['report-review'])

function setViewportRef(el) {
  props.marquee.reviewViewportRef.value = el
}

function setGroupRef(el) {
  props.marquee.reviewGroupRef.value = el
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
.review-list { display: grid; gap: 12px; margin-top: 16px; }
.review-carousel { display: grid; flex: 1; min-height: 0; grid-template-rows: minmax(0, 1fr) auto; border-radius: 14px; }
.review-carousel:focus-visible { outline: 2px solid var(--hp-primary, #2563eb); outline-offset: 4px; }

.review-viewport {
  position: relative;
  min-height: 0;
  overflow: hidden;
}

.review-viewport.is-looping {
  mask-image: linear-gradient(to bottom, transparent 0%, #000 22px, #000 calc(100% - 22px), transparent 100%);
  -webkit-mask-image: linear-gradient(to bottom, transparent 0%, #000 22px, #000 calc(100% - 22px), transparent 100%);
}

.review-viewport.is-static {
  overflow-y: auto;
  scrollbar-gutter: stable;
  overscroll-behavior: contain;
  padding-inline-end: 4px;
}

.review-track {
  display: flex;
  flex-direction: column;
  will-change: transform;
}

.review-viewport.is-looping .review-track {
  padding-block-start: 14px;
}

.review-viewport.is-static .review-track {
  will-change: auto;
}

.review-group {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.review-viewport.is-looping .review-group {
  padding-block-end: 10px;
}

.review-slide { min-width: 0; }

.review-controls {
  display: flex;
  grid-column: 1;
  grid-row: 2;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  padding-block-start: 12px;
  border-top: 1px solid var(--hp-border, #e5e7eb);
}

.review-stream-status {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.status-dot {
  inline-size: 7px;
  block-size: 7px;
  border-radius: 999px;
  background: var(--hp-border-control, #94a3b8);
  flex-shrink: 0;
  transition: background-color 180ms var(--hp-ease, ease), box-shadow 180ms var(--hp-ease, ease);
}

.status-dot.is-active {
  background: var(--hp-primary, #2563eb);
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.16);
}

.review-control-actions {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.review-controls button {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-block-size: 30px;
  padding: 0 11px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 8px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink-secondary, #334155);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  transition: border-color 160ms var(--hp-ease, ease), background-color 160ms var(--hp-ease, ease), color 160ms var(--hp-ease, ease);
}

.review-controls button:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.review-controls button:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

.control-icon {
  inline-size: 13px;
  block-size: 13px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2;
  stroke-linecap: round;
  stroke-linejoin: round;
  flex-shrink: 0;
}

.review-control-btn--pause .control-icon polygon,
.review-control-btn--pause .control-icon rect {
  fill: currentColor;
  stroke: none;
}

.review-item {
  padding: 14px 16px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 14px;
  background: #f8fafc;
  transition: border-color 180ms var(--hp-ease, ease), background-color 180ms var(--hp-ease, ease), box-shadow 180ms var(--hp-ease, ease);
}

.review-item:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: #ffffff;
  box-shadow: 0 4px 12px rgba(37, 99, 235, 0.06);
}

.review-top {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
}

.review-top > * { min-width: 0; overflow-wrap: anywhere; }

.review-top strong {
  color: var(--hp-ink, #0f172a);
  font-weight: 700;
}

.rating-stars {
  display: inline-block;
  color: var(--hp-warning-star, #d97706);
  letter-spacing: 1px;
  font-size: 13px;
}

.review-item p { margin: 8px 0 0; color: var(--hp-ink-secondary, #334155); line-height: 1.7; overflow-wrap: anywhere; }

.review-report-btn {
  margin-inline-start: auto;
  padding: 1px 7px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 6px;
  background: transparent;
  color: var(--hp-ink-muted, #64748b);
  font-size: 11px;
  font-weight: 500;
  cursor: pointer;
  transition: color 150ms ease, border-color 150ms ease, background-color 150ms ease;
}

.review-report-btn:hover {
  border-color: #fca5a5;
  background: #fef2f2;
  color: #b91c1c;
}

.review-school-reply {
  margin-block-start: 10px;
  padding: 8px 10px;
  border-left: 3px solid var(--hp-primary, #2563eb);
  border-radius: 8px;
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-ink-secondary, #334155);
  font-size: 12px;
  line-height: 1.6;
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 4px 8px;
}

.review-school-reply-badge {
  display: inline-flex;
  align-items: center;
  padding: 1px 6px;
  border-radius: 6px;
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
  font-size: 11px;
  font-weight: 600;
  flex-shrink: 0;
}

.review-school-reply-text {
  flex: 1;
  min-width: 0;
  overflow-wrap: anywhere;
}

.review-school-reply-time {
  color: var(--hp-ink-muted, #64748b);
  font-size: 11px;
  font-variant-numeric: tabular-nums;
}

@media (max-width: 980px) {
  .review-carousel {
    min-height: 420px;
    max-height: 520px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .review-controls button {
    transition: none;
  }
}
</style>
