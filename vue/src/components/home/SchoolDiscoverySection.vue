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
        <article class="rank-panel">
          <header>
            <div class="panel-title">
              <span class="panel-icon" aria-hidden="true">
                <svg viewBox="0 0 24 24"><path d="M4 20h16M6 20V5a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v15" /><path d="M9 8h2m2 0h2M9 12h2m2 0h2M10 20v-4h4v4" /></svg>
              </span>
              <h3>驾校评分榜</h3>
            </div>
            <button v-if="schoolRank.length > 3" type="button" class="text-button" @click="toggleSchoolExpanded">{{ schoolExpanded ? '收起榜单' : '查看完整榜单' }}</button>
          </header>
          <StateBlock :loading="schoolLoading" :error="schoolError" :items="schoolRank" @retry="retrySchools">
            <ol v-if="schoolRank.length">
              <li v-for="(school, index) in visibleSchools" :key="school.id || index">
                <span :class="['rank-number', rankMedalClass(schoolOffset + index + 1)]">{{ schoolOffset + index + 1 }}</span>
                <div class="rank-meta">
                  <strong>{{ school.name || '未命名驾校' }}</strong>
                  <small>{{ school.city || '城市待补充' }} · <span class="rating-stars" :style="starStyle(school.ratingAvg ?? school.rating ?? school.score)" :aria-label="`${formatRating(school.ratingAvg ?? school.rating ?? school.score)} 分`">★★★★★</span> {{ formatRating(school.ratingAvg ?? school.rating ?? school.score) }} 分 · {{ school.ratingCount ?? school.reviewCount ?? 0 }} 条评价</small>
                </div>
                <button type="button" class="text-button detail-link" @click="openDetail(school.id)">查看详情</button>
              </li>
            </ol>
            <nav v-if="schoolExpanded && schoolPageCount > 1" data-testid="school-pagination" class="ranking-pagination" aria-label="驾校榜单分页">
              <button v-for="page in paginationPages(schoolPageCount, schoolPage)" :key="page" type="button" :data-testid="`school-page-${page}`" :aria-current="schoolPage === page ? 'page' : undefined" @click="schoolPage = page">{{ page }}</button>
            </nav>
          </StateBlock>
        </article>

        <article class="rank-panel">
          <header>
            <div class="panel-title">
              <span class="panel-icon panel-icon--amber" aria-hidden="true">
                <svg viewBox="0 0 24 24"><circle cx="12" cy="8" r="4" /><path d="M4 20a8 8 0 0 1 16 0" /></svg>
              </span>
              <h3>教练评分榜</h3>
            </div>
            <button v-if="coachRank.length > 3" type="button" class="text-button" @click="toggleCoachExpanded">{{ coachExpanded ? '收起榜单' : '查看完整榜单' }}</button>
          </header>
          <StateBlock :loading="coachLoading" :error="coachError" :items="coachRank" @retry="retryCoaches">
            <ol v-if="coachRank.length">
              <li v-for="(coach, index) in visibleCoaches" :key="coach.coachId || coach.id || index">
                <span :class="['rank-number', rankMedalClass(coachOffset + index + 1)]">{{ coachOffset + index + 1 }}</span>
                <div class="rank-meta">
                  <strong>{{ coach.coachName || coach.name || '未命名教练' }}</strong>
                  <small>{{ coach.schoolName || '驾校待补充' }} · <span class="rating-stars" :style="starStyle(coach.ratingAvg ?? coach.rating ?? coach.score)" :aria-label="`${formatRating(coach.ratingAvg ?? coach.rating ?? coach.score)} 分`">★★★★★</span> {{ formatRating(coach.ratingAvg ?? coach.rating ?? coach.score) }} 分 · {{ coach.ratingCount ?? coach.reviewCount ?? 0 }} 条评价</small>
                </div>
              </li>
            </ol>
            <nav v-if="coachExpanded && coachPageCount > 1" class="ranking-pagination" aria-label="教练榜单分页">
              <button v-for="page in paginationPages(coachPageCount, coachPage)" :key="page" type="button" :aria-current="coachPage === page ? 'page' : undefined" @click="coachPage = page">{{ page }}</button>
            </nav>
          </StateBlock>
        </article>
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
            <div
              v-if="reviews.length"
              class="review-list review-carousel"
              data-testid="reviews-carousel"
              tabindex="0"
              role="region"
              aria-label="近期评价"
              :aria-roledescription="reviewPageCount > 1 ? '轮播' : undefined"
              :data-active-index="activeReviewIndex"
              :data-page-count="reviewPageCount"
              @mouseenter="pauseReview('hover')"
              @mouseleave="resumeReview('hover')"
              @focusin="pauseReview('focus')"
              @focusout="handleFocusOut"
              @pointerdown="handlePointerDown"
              @pointerup="handlePointerRelease"
              @pointercancel="handlePointerRelease"
              @touchstart.passive="pauseReview('touch')"
              @touchend="resumeReview('touch')"
              @touchcancel="resumeReview('touch')"
              @keydown="handleCarouselKeydown"
            >
              <div class="review-pages">
                <div
                  v-for="(page, pageIndex) in reviewPages"
                  :key="page.key"
                  class="review-page"
                  :data-testid="`review-page-${pageIndex}`"
                  role="group"
                  :aria-hidden="activeReviewIndex === pageIndex ? 'false' : 'true'"
                  :aria-current="activeReviewIndex === pageIndex ? 'true' : 'false'"
                  :aria-label="`第 ${pageIndex + 1} 页评价，共 ${reviewPageCount} 页`"
                  v-show="activeReviewIndex === pageIndex"
                >
                  <article
                    v-for="reviewItem in page.items"
                    :key="reviewItem.key"
                    :data-testid="`review-slide-${reviewItem.index}`"
                    class="review-item review-slide"
                    :aria-hidden="activeReviewIndex === pageIndex ? 'false' : 'true'"
                    :aria-current="activeReviewIndex === pageIndex ? 'true' : 'false'"
                    :aria-label="`第 ${reviewItem.index + 1} 条评价，共 ${reviewCount} 条`"
                  >
                    <div class="review-top">
                      <strong>{{ reviewItem.review.reviewerLabel || '学员' }}</strong>
                      <span>{{ reviewItem.review.schoolName || '驾校' }} · {{ reviewItem.review.coachName || '教练' }}</span>
                      <span>驾校评分：<span class="rating-stars" :style="starStyle(reviewItem.review.schoolStars)">★★★★★</span> {{ formatRating(reviewItem.review.schoolStars) }} 分</span>
                      <span>教练评分：<span class="rating-stars" :style="starStyle(reviewItem.review.coachStars)">★★★★★</span> {{ formatRating(reviewItem.review.coachStars) }} 分</span>
                      <time>{{ reviewItem.review.createTime || '时间待补充' }}</time>
                    </div>
                    <p>{{ reviewItem.review.content || '暂无文字评价' }}</p>
                  </article>
                </div>
              </div>
              <div v-if="reviewPageCount > 1" class="review-controls">
                <span class="review-page-indicator" aria-hidden="true">{{ activeReviewIndex + 1 }} / {{ reviewPageCount }}</span>
                <button type="button" data-testid="review-prev" aria-label="上一页评价" @click="showPrevious">上一页</button>
                <button type="button" data-testid="review-next" aria-label="下一页评价" @click="showNext">下一页</button>
              </div>
            </div>
          </StateBlock>
          <p class="reviews-trust-note" aria-hidden="true">公开展示结业学员真实评分，鼠标悬停或键盘聚焦评价区时自动暂停轮播。</p>
        </div>
      </article>
    </div>

    <el-dialog
      :model-value="detailVisible"
      title="驾校详情"
      width="min(92vw, 680px)"
      class="school-detail-dialog"
      append-to-body
      @close="emit('close-detail')"
    >
      <div v-if="detailLoading">正在加载详情...</div>
      <div v-else-if="detailError" class="state-error">
        {{ detailError }}
        <button type="button" class="text-button" data-testid="retry-school-detail" @click="retrySchoolDetail">重试</button>
      </div>
      <div v-else-if="schoolDetail" class="detail-content">
        <div class="detail-hero">
          <div>
            <p class="detail-kicker">入驻驾校公示</p>
            <h3>{{ schoolDetail.name }}</h3>
            <p>{{ schoolDetail.shortName || '驾校信息' }} · {{ schoolDetail.city || '城市待补充' }}</p>
          </div>
          <div class="detail-score">
            <span class="rating-stars" :style="starStyle(schoolDetail.ratingAvg)">★★★★★</span>
            <strong>{{ formatRating(schoolDetail.ratingAvg) }}</strong>
            <small>{{ schoolDetail.ratingCount ?? 0 }} 条评价</small>
          </div>
        </div>
        <div class="detail-grid">
          <div><span>备案号</span><strong>{{ schoolDetail.licenseNo || '—' }}</strong></div>
          <div><span>工作时间</span><strong>{{ schoolDetail.workHours || '—' }}</strong></div>
          <div class="detail-wide"><span>地址</span><strong>{{ schoolDetail.address || '—' }}</strong></div>
          <div><span>电话</span><strong>{{ schoolDetail.contactPhone || schoolDetail.phone || '—' }}</strong></div>
          <div><span>邮箱</span><strong>{{ schoolDetail.contactEmail || schoolDetail.email || '—' }}</strong></div>
        </div>
        <div class="detail-prices">
          <div><span>C1 价格</span><strong>{{ price(schoolDetail.priceC1) }}</strong></div>
          <div><span>C2 价格</span><strong>{{ price(schoolDetail.priceC2) }}</strong></div>
        </div>
        <div class="coach-section">
          <h4>教练团队</h4>
          <div v-if="schoolDetail.coaches?.length" class="coach-grid">
            <div v-for="coach in schoolDetail.coaches" :key="coach.coachId || coach.id" class="coach-card">
              <strong>{{ coach.coachName || coach.nickname || coach.name || coach.username || '未命名教练' }}</strong>
              <span>{{ coach.specialty || '综合教学' }}</span>
              <small><span class="rating-stars" :style="starStyle(coach.ratingAvg)">★★★★★</span> {{ formatRating(coach.ratingAvg) }} 分 · {{ coach.ratingCount ?? 0 }} 条评价</small>
            </div>
          </div>
          <p v-else class="detail-muted">暂无教练信息</p>
        </div>
      </div>
    </el-dialog>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import StateBlock from './HomeStateBlock.vue'

const REVIEW_PAGE_SIZE = 5
const REVIEW_ROTATION_INTERVAL_MS = 8000

const props = defineProps({
  schoolRank: { type: Array, default: () => [] }, coachRank: { type: Array, default: () => [] }, reviews: { type: Array, default: () => [] },
  schoolLoading: Boolean, coachLoading: Boolean, reviewLoading: Boolean,
  schoolError: { type: String, default: '' }, coachError: { type: String, default: '' }, reviewError: { type: String, default: '' },
  retrySchools: { type: Function, default: null }, retryCoaches: { type: Function, default: null }, retryReviews: { type: Function, default: null },
  retrySchoolDetail: { type: Function, default: null }, schoolDetail: { type: Object, default: null }, detailVisible: Boolean, detailLoading: Boolean, detailError: { type: String, default: '' },
  reviewRotationIntervalMs: { type: Number, default: REVIEW_ROTATION_INTERVAL_MS },
})
const emit = defineEmits(['close-detail', 'open-school'])
const schoolExpanded = ref(false); const coachExpanded = ref(false)
const schoolPage = ref(1); const coachPage = ref(1)
const pageSize = computed(() => 3)
const activeReviewIndex = ref(0)
const reviewCount = computed(() => props.reviews.length)
const REVIEW_FINGERPRINT_FIELDS = ['reviewerLabel', 'schoolName', 'coachName', 'schoolStars', 'coachStars', 'createTime', 'content']
function hasReviewId(review) {
  return review?.id !== undefined && review?.id !== null && review.id !== ''
}
function reviewIdentity(review) {
  if (hasReviewId(review)) return `id:${JSON.stringify(review.id)}`
  const fingerprint = REVIEW_FINGERPRINT_FIELDS.map((field) => [field, review?.[field] ?? null])
  return `fields:${JSON.stringify(fingerprint)}`
}
const reviewItems = computed(() => {
  const occurrences = new Map()
  return props.reviews.map((review) => {
    const baseKey = reviewIdentity(review)
    const occurrence = occurrences.get(baseKey) ?? 0
    occurrences.set(baseKey, occurrence + 1)
    return { review, key: `${baseKey}:${occurrence}` }
  })
})
const reviewPages = computed(() => {
  const pages = []
  for (let start = 0; start < reviewItems.value.length; start += REVIEW_PAGE_SIZE) {
    const items = reviewItems.value.slice(start, start + REVIEW_PAGE_SIZE).map((item, offset) => ({
      ...item,
      index: start + offset,
    }))
    pages.push({ key: items.map(({ key }) => key).join('|'), items })
  }
  return pages
})
const reviewPageCount = computed(() => reviewPages.value.length)
const reviewCollectionKey = computed(() => JSON.stringify(reviewItems.value.map(({ key }) => key)))
const reviewPauseReasons = new Set()
const activeReviewPointerIds = new Set()
let reviewPointerListenersAttached = false
const reviewReducedMotion = ref(false)
let reviewTimer = null
let reviewMotionQuery = null
let reviewMotionListener = null
let reviewMotionListenerMode = null
const schoolPageCount = computed(() => Math.max(1, Math.ceil(props.schoolRank.length / pageSize.value)))
const coachPageCount = computed(() => Math.max(1, Math.ceil(props.coachRank.length / pageSize.value)))
function paginationPages(total, current) {
  const count = Math.min(5, total)
  const start = Math.min(Math.max(1, current - 2), Math.max(1, total - count + 1))
  return Array.from({ length: count }, (_, index) => start + index)
}
const schoolOffset = computed(() => schoolExpanded.value ? (schoolPage.value - 1) * pageSize.value : 0)
const coachOffset = computed(() => coachExpanded.value ? (coachPage.value - 1) * pageSize.value : 0)
const visibleSchools = computed(() => props.schoolRank.slice(schoolOffset.value, schoolOffset.value + pageSize.value))
const visibleCoaches = computed(() => props.coachRank.slice(coachOffset.value, coachOffset.value + pageSize.value))
watch(() => props.schoolRank.length, () => { schoolPage.value = Math.min(schoolPage.value, schoolPageCount.value) })
watch(() => props.coachRank.length, () => { coachPage.value = Math.min(coachPage.value, coachPageCount.value) })
function clampActiveReviewIndex() { activeReviewIndex.value = Math.min(activeReviewIndex.value, Math.max(0, reviewPageCount.value - 1)) }
function preserveActiveReview(previousCollectionKey) {
  if (reviewPageCount.value === 0) {
    activeReviewIndex.value = 0
    return
  }
  const previousKeys = previousCollectionKey ? JSON.parse(previousCollectionKey) : []
  const previousPageStart = activeReviewIndex.value * REVIEW_PAGE_SIZE
  const previousPageKeys = previousKeys.slice(previousPageStart, previousPageStart + REVIEW_PAGE_SIZE)
  const nextActiveItemIndex = reviewItems.value.findIndex(({ key }) => previousPageKeys.includes(key))
  if (nextActiveItemIndex >= 0) activeReviewIndex.value = Math.floor(nextActiveItemIndex / REVIEW_PAGE_SIZE)
  else clampActiveReviewIndex()
}
function clearReviewTimer() { if (reviewTimer !== null) { clearInterval(reviewTimer); reviewTimer = null } }
function handleReviewMotionChange(event) {
  reviewReducedMotion.value = Boolean(event.matches)
  syncReviewTimer()
}
function setupReviewMotionPreference() {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return
  reviewMotionQuery = window.matchMedia('(prefers-reduced-motion: reduce)')
  reviewReducedMotion.value = Boolean(reviewMotionQuery.matches)
  reviewMotionListener = handleReviewMotionChange
  if (typeof reviewMotionQuery.addEventListener === 'function') {
    reviewMotionQuery.addEventListener('change', reviewMotionListener)
    reviewMotionListenerMode = 'event'
  } else if (typeof reviewMotionQuery.addListener === 'function') {
    reviewMotionQuery.addListener(reviewMotionListener)
    reviewMotionListenerMode = 'listener'
  }
}
function cleanupReviewMotionPreference() {
  if (!reviewMotionQuery || !reviewMotionListener) return
  if (reviewMotionListenerMode === 'event' && typeof reviewMotionQuery.removeEventListener === 'function') {
    reviewMotionQuery.removeEventListener('change', reviewMotionListener)
  } else if (reviewMotionListenerMode === 'listener' && typeof reviewMotionQuery.removeListener === 'function') {
    reviewMotionQuery.removeListener(reviewMotionListener)
  }
  reviewMotionQuery = null
  reviewMotionListener = null
  reviewMotionListenerMode = null
}
function syncReviewTimer() {
  clearReviewTimer()
  if (reviewPageCount.value <= 1 || reviewPauseReasons.size > 0 || reviewReducedMotion.value) return
  const interval = Number(props.reviewRotationIntervalMs)
  if (!Number.isFinite(interval) || interval <= 0) return
  reviewTimer = setInterval(() => {
    activeReviewIndex.value = (activeReviewIndex.value + 1) % reviewPageCount.value
  }, interval)
}
watch(reviewCollectionKey, (nextCollectionKey, previousCollectionKey) => {
  if (reviewCount.value === 0) {
    reviewPauseReasons.clear()
    clearReviewPointerTracking()
  }
  preserveActiveReview(previousCollectionKey)
  syncReviewTimer()
})
onMounted(() => {
  setupReviewMotionPreference()
  syncReviewTimer()
})
onBeforeUnmount(() => {
  clearReviewPointerTracking()
  clearReviewTimer()
  cleanupReviewMotionPreference()
})
function pauseReview(reason) {
  reviewPauseReasons.add(reason)
  syncReviewTimer()
}
function resumeReview(reason) {
  reviewPauseReasons.delete(reason)
  syncReviewTimer()
}
function attachReviewPointerListeners() {
  if (reviewPointerListenersAttached || typeof document === 'undefined') return
  document.addEventListener('pointerup', handlePointerRelease, true)
  document.addEventListener('pointercancel', handlePointerRelease, true)
  reviewPointerListenersAttached = true
}
function detachReviewPointerListeners() {
  if (!reviewPointerListenersAttached || typeof document === 'undefined') return
  document.removeEventListener('pointerup', handlePointerRelease, true)
  document.removeEventListener('pointercancel', handlePointerRelease, true)
  reviewPointerListenersAttached = false
}
function clearReviewPointerTracking() {
  activeReviewPointerIds.clear()
  detachReviewPointerListeners()
}
function handlePointerDown(event) {
  activeReviewPointerIds.add(event.pointerId ?? 'unknown')
  pauseReview('pointer')
  attachReviewPointerListeners()
}
function handlePointerRelease(event) {
  if (activeReviewPointerIds.size === 0 && !reviewPauseReasons.has('pointer')) return
  if (event.pointerId === undefined || event.pointerId === null) activeReviewPointerIds.clear()
  else activeReviewPointerIds.delete(event.pointerId)
  if (activeReviewPointerIds.size > 0) return
  detachReviewPointerListeners()
  resumeReview('pointer')
}
function handleFocusOut(event) {
  if (!event.currentTarget.contains(event.relatedTarget)) resumeReview('focus')
}
function showPrevious() {
  if (reviewPageCount.value <= 1) return
  activeReviewIndex.value = (activeReviewIndex.value - 1 + reviewPageCount.value) % reviewPageCount.value
}
function showNext() {
  if (reviewPageCount.value <= 1) return
  activeReviewIndex.value = (activeReviewIndex.value + 1) % reviewPageCount.value
}
function handleCarouselKeydown(event) {
  if (reviewPageCount.value <= 1) return
  if (event.key === 'ArrowLeft') {
    event.preventDefault()
    showPrevious()
  } else if (event.key === 'ArrowRight') {
    event.preventDefault()
    showNext()
  } else if (event.key === 'Home') {
    event.preventDefault()
    activeReviewIndex.value = 0
  } else if (event.key === 'End') {
    event.preventDefault()
    activeReviewIndex.value = reviewPageCount.value - 1
  }
}
function toggleSchoolExpanded() { schoolExpanded.value = !schoolExpanded.value; schoolPage.value = 1 }
function toggleCoachExpanded() { coachExpanded.value = !coachExpanded.value; coachPage.value = 1 }
function retrySchools() { props.retrySchools?.() }
function retryCoaches() { props.retryCoaches?.() }
function retryReviews() { props.retryReviews?.() }
function retrySchoolDetail() { props.retrySchoolDetail?.() }
function openDetail(id) {
  emit('open-school', id)
}
function rankMedalClass(rank) {
  if (rank === 1) return 'rank-gold'
  if (rank === 2) return 'rank-silver'
  if (rank === 3) return 'rank-bronze'
  return ''
}
function formatRating(value) { const number = Number(value); return Number.isFinite(number) ? number.toFixed(1) : '暂无' }
function starStyle(value) {
  const n = Number(value)
  const percent = Number.isFinite(n) ? Math.max(0, Math.min(5, n)) / 5 * 100 : 0
  return {
    background: `linear-gradient(90deg, #d97706 ${percent}%, #e2e8f0 ${percent}%)`,
    WebkitBackgroundClip: 'text',
    color: 'transparent',
  }
}
function price(value) { return value == null || value === '' ? '—' : `¥${value}` }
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

.rank-panel,
.reviews-panel {
  min-inline-size: 0;
  padding: 22px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 18px;
  background: var(--hp-surface, #ffffff);
  box-shadow: var(--hp-shadow-xs, 0 1px 2px rgba(15, 23, 42, 0.04));
  transition: border-color 180ms var(--hp-ease, ease);
}

.rank-panel:hover,
.reviews-panel:hover {
  border-color: var(--hp-border-strong, #cbd5e1);
}

.reviews-panel {
  display: flex;
  flex-direction: column;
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

.rank-panel header,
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
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.panel-icon--amber,
.panel-icon--coral {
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

.rank-panel h3,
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
  transition: color 160ms var(--hp-ease, ease), background-color 160ms var(--hp-ease, ease), border-color 160ms var(--hp-ease, ease);
}

.text-button:hover {
  color: var(--hp-primary-hover, #1d4ed8);
}

.text-button:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

.detail-link {
  padding: 4px 10px;
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  border-radius: 999px;
  background: var(--hp-primary-tint, #eff6ff);
}

.detail-link:hover {
  border-color: var(--hp-primary, #2563eb);
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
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

/* Flex-fill review track: stretches cleanly to match left dual-ranking height without dead gap */
.review-list { display: grid; gap: 12px; margin-top: 16px; }
.review-carousel { display: grid; flex: 1; min-height: 0; grid-template-rows: minmax(0, 1fr) auto; }
.review-pages { min-height: 0; overflow-y: auto; scrollbar-gutter: stable; overscroll-behavior: contain; padding-inline-end: 4px; }
.review-page { display: grid; gap: 10px; }
.review-slide { min-width: 0; }

.review-controls {
  display: flex;
  grid-column: 1;
  grid-row: 2;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  padding-block-start: 12px;
  border-top: 1px solid var(--hp-border, #e5e7eb);
}

.review-page-indicator {
  margin-inline-end: auto;
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.review-controls button {
  min-block-size: 30px;
  padding: 0 12px;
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

.review-item {
  padding: 14px 16px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 14px;
  background: #f8fafc;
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

.review-item p { margin: 8px 0 0; color: var(--hp-ink-secondary, #334155); line-height: 1.7; overflow-wrap: anywhere; }

.reviews-trust-note {
  margin: 12px 0 0;
  padding-block-start: 12px;
  border-top: 1px dashed var(--hp-border, #e5e7eb);
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
  flex-shrink: 0;
}

.state-error {
  padding: 16px 0;
  color: var(--hp-danger, #dc2626);
}

.state-empty {
  padding: 24px 0;
  color: var(--hp-ink-muted, #64748b);
}

.state-error .text-button {
  margin-inline-start: 12px;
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

/* School detail modal (teleported to body, uses explicit daylight hex values) */
.detail-content {
  color: #334155;
}

.detail-content p {
  margin: 8px 0;
}

.detail-content h3 {
  margin-top: 0;
}

.detail-content h4 {
  margin-bottom: 6px;
}

.detail-hero {
  display: flex;
  justify-content: space-between;
  gap: 20px;
  padding: 18px 20px;
  border: 1px solid #e5e7eb;
  border-radius: 14px;
  background: #f8fafc;
}

.detail-kicker {
  margin: 0 0 6px;
  color: #2563eb;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.06em;
}

.detail-hero h3 {
  margin: 0;
  color: #0f172a;
  font-size: 22px;
  font-weight: 800;
}

.detail-hero p:last-child {
  margin: 6px 0 0;
  color: #64748b;
}

.detail-score {
  min-inline-size: 130px;
  text-align: end;
}

.detail-score .rating-stars {
  display: block;
  font-size: 18px;
}

.detail-score strong {
  display: block;
  color: #0f172a;
  font-size: 24px;
  font-weight: 800;
}

.detail-score small {
  color: #64748b;
}

.detail-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin-block-start: 14px;
}

.detail-grid > div,
.detail-prices > div {
  display: grid;
  gap: 4px;
  padding: 12px 14px;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  background: #ffffff;
}

.detail-grid span,
.detail-prices span,
.coach-card span {
  color: #64748b;
  font-size: 12px;
}

.detail-grid strong,
.detail-prices strong {
  color: #0f172a;
  overflow-wrap: anywhere;
}

.detail-wide {
  grid-column: 1 / -1;
}

.detail-prices {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin-block-start: 10px;
}

.detail-prices > div {
  background: #eff6ff;
  border-color: #bfdbfe;
}

.detail-prices strong {
  color: #1d4ed8;
  font-size: 18px;
  font-weight: 800;
}

.coach-section {
  margin-block-start: 18px;
}

.coach-section h4 {
  margin: 0 0 10px;
  color: #0f172a;
  font-weight: 700;
}

.coach-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.coach-card {
  display: grid;
  gap: 5px;
  padding: 14px;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  background: #f8fafc;
}

.coach-card strong {
  color: #0f172a;
}

.coach-card small {
  color: #475569;
}

.detail-muted {
  color: #64748b;
}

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

  .review-carousel {
    min-height: 420px;
    max-height: 520px;
  }
}

@media (max-width: 640px) {
  .rank-panel,
  .reviews-panel {
    padding: 16px;
    border-radius: 16px;
  }

  .detail-hero,
  .detail-grid,
  .detail-prices,
  .coach-grid {
    grid-template-columns: 1fr;
  }

  .detail-hero {
    display: grid;
  }

  .detail-score {
    text-align: start;
  }

  .detail-wide {
    grid-column: auto;
  }
}

@media (prefers-reduced-motion: reduce) {
  .rank-panel,
  .reviews-panel,
  .rank-panel li,
  .text-button,
  .review-controls button {
    transition: none;
  }

  .rank-panel li:hover {
    transform: none;
  }
}
</style>
