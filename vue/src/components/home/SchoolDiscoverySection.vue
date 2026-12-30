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
                  <div
                    v-if="schoolTopPros(school.id).length"
                    class="rank-insight-tags"
                    :data-testid="`school-rank-tags-${school.id}`"
                  >
                    <span
                      v-for="tag in schoolTopPros(school.id)"
                      :key="tag"
                      class="rank-insight-tag"
                    >{{ tag }}</span>
                  </div>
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
                <button
                  v-if="coach.coachId || coach.id"
                  type="button"
                  class="inquire-btn"
                  :data-testid="`coach-rank-inquire-${coach.coachId || coach.id}`"
                  @click="inquireSchool(coach.schoolId ?? null, coach.coachId || coach.id)"
                >
                  咨询报班
                </button>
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
              :aria-roledescription="shouldLoopReviews ? '滚动列表' : undefined"
              :data-scroll-mode="reviewScrollMode"
              :data-scroll-state="reviewScrollState"
              :data-scroll-offset="Math.round(reviewScrollOffset)"
              :data-review-count="reviewCount"
              @mouseenter="pauseReview('hover')"
              @mouseleave="resumeReview('hover')"
              @focusin="handleFocusIn"
              @focusout="handleFocusOut"
              @pointerdown="handlePointerDown"
              @pointerup="handlePointerRelease"
              @pointercancel="handlePointerRelease"
              @touchstart.passive="pauseReview('touch')"
              @touchend="resumeReview('touch')"
              @touchcancel="resumeReview('touch')"
              @keydown="handleCarouselKeydown"
            >
              <div
                ref="reviewViewportRef"
                :class="['review-viewport', shouldLoopReviews ? 'is-looping' : 'is-static', { 'is-paused': shouldLoopReviews && isReviewPaused }]"
                data-testid="review-viewport"
                @mouseenter="pauseReview('hover')"
                @wheel="handleReviewWheel"
              >
                <div
                  class="review-track"
                  data-testid="review-track"
                  :style="reviewTrackStyle"
                >
                  <div ref="reviewGroupRef" class="review-group" data-testid="review-group-primary">
                    <article
                      v-for="(reviewItem, index) in reviewItems"
                      :key="reviewItem.key"
                      :data-testid="`review-slide-${index}`"
                      class="review-item review-slide"
                      :aria-label="`第 ${index + 1} 条评价，共 ${reviewCount} 条`"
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
                    v-if="shouldLoopReviews"
                    class="review-group review-group--clone"
                    data-testid="review-group-clone"
                    aria-hidden="true"
                  >
                    <article
                      v-for="reviewItem in reviewItems"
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

              <div v-if="shouldLoopReviews || (reviewReducedMotion && reviewOverflowsViewport)" class="review-controls">
                <span class="review-stream-status" data-testid="review-stream-status">
                  <span class="status-dot" :class="{ 'is-active': isAutoScrolling }" aria-hidden="true"></span>
                  <span>{{ reviewStreamStatusText }}</span>
                </span>
                <div v-if="shouldLoopReviews" class="review-control-actions">
                  <button
                    type="button"
                    data-testid="review-toggle-pause"
                    class="review-control-btn review-control-btn--pause"
                    @click="toggleManualPause"
                  >
                    <svg v-if="reviewUserPaused" class="control-icon" viewBox="0 0 24 24" aria-hidden="true">
                      <polygon points="7 5 19 12 7 19 7 5" />
                    </svg>
                    <svg v-else class="control-icon" viewBox="0 0 24 24" aria-hidden="true">
                      <rect x="6" y="5" width="4" height="14" rx="1" />
                      <rect x="14" y="5" width="4" height="14" rx="1" />
                    </svg>
                    <span>{{ reviewUserPaused ? '继续滚动' : '暂停滚动' }}</span>
                  </button>
                  <button
                    type="button"
                    data-testid="review-prev"
                    class="review-control-btn"
                    aria-label="向上滚动评价"
                    @click="showPrevious"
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
                    @click="showNext"
                  >
                    <svg class="control-icon" viewBox="0 0 24 24" aria-hidden="true">
                      <path d="M6 9l6 6 6-6" />
                    </svg>
                    <span>向下</span>
                  </button>
                </div>
              </div>
            </div>
          </StateBlock>
          <p class="reviews-trust-note" aria-hidden="true">公开展示结业学员真实评分，鼠标悬停、按住或键盘聚焦评价区时自动暂停滚动。</p>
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
            <span class="rating-stars" aria-hidden="true" :style="starStyle(schoolDetail.ratingAvg)">★★★★★</span>
            <strong>{{ formatRating(schoolDetail.ratingAvg) }}</strong>
            <small>{{ schoolDetail.ratingCount ?? 0 }} 条评价</small>
            <button
              v-if="schoolDetail.id"
              type="button"
              class="detail-inquire-btn"
              data-testid="school-detail-inquire-btn"
              @click="inquireSchool(schoolDetail.id, null)"
            >
              在线咨询驾校
            </button>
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
        <div
          v-if="detailInsightLoading || detailInsight"
          class="detail-insight-section"
          data-testid="school-detail-insight"
        >
          <ReviewInsightCard
            :insight="detailInsight"
            :loading="detailInsightLoading"
            mode="full"
            title="AI 口碑多维洞察"
            :refreshable="false"
          />
        </div>
        <div class="coach-section">
          <h4>教练团队</h4>
          <div v-if="schoolDetail.coaches?.length" class="coach-grid">
            <div v-for="coach in schoolDetail.coaches" :key="coach.coachId || coach.id" class="coach-card">
              <strong>{{ coach.coachName || coach.nickname || coach.name || coach.username || '未命名教练' }}</strong>
              <span>{{ coach.specialty || '综合教学' }}</span>
              <small><span class="rating-stars" aria-hidden="true" :style="starStyle(coach.ratingAvg)">★★★★★</span> {{ formatRating(coach.ratingAvg) }} 分 · {{ coach.ratingCount ?? 0 }} 条评价</small>
              <button
                v-if="schoolDetail.id && (coach.coachId || coach.id)"
                type="button"
                class="inquire-btn coach-card-inquire-btn"
                :data-testid="`school-detail-coach-inquire-${coach.coachId || coach.id}`"
                @click="inquireSchool(schoolDetail.id, coach.coachId || coach.id)"
              >
                咨询报班
              </button>
            </div>
          </div>
          <p v-else class="detail-muted">暂无教练信息</p>
        </div>
      </div>
    </el-dialog>
  </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import StateBlock from './HomeStateBlock.vue'
import ReviewInsightCard from '@/components/review/ReviewInsightCard.vue'

const DEFAULT_REVIEW_SCROLL_SPEED_PX_PER_SEC = 26
const REVIEW_STATIC_FALLBACK_THRESHOLD = 5
const FALLBACK_CARD_HEIGHT_PX = 104
const REVIEW_ITEM_GAP_PX = 10
const STEP_GLIDE_DURATION_MS = 280
const MAX_FRAME_DELTA_MS = 100
const OVERFLOW_TOLERANCE_PX = 2

const props = defineProps({
  schoolRank: { type: Array, default: () => [] }, coachRank: { type: Array, default: () => [] }, reviews: { type: Array, default: () => [] },
  schoolLoading: Boolean, coachLoading: Boolean, reviewLoading: Boolean,
  schoolError: { type: String, default: '' }, coachError: { type: String, default: '' }, reviewError: { type: String, default: '' },
  retrySchools: { type: Function, default: null }, retryCoaches: { type: Function, default: null }, retryReviews: { type: Function, default: null },
  retrySchoolDetail: { type: Function, default: null }, schoolDetail: { type: Object, default: null }, detailVisible: Boolean, detailLoading: Boolean, detailError: { type: String, default: '' },
  schoolInsights: { type: Object, default: () => ({}) },
  detailInsight: { type: Object, default: null },
  detailInsightLoading: Boolean,
  canReport: { type: Boolean, default: false },
  reviewScrollSpeedPxPerSec: { type: Number, default: DEFAULT_REVIEW_SCROLL_SPEED_PX_PER_SEC },
})
const emit = defineEmits(['close-detail', 'open-school', 'inquire-school', 'report-review'])
const schoolExpanded = ref(false); const coachExpanded = ref(false)
const schoolPage = ref(1); const coachPage = ref(1)
const pageSize = computed(() => 3)

function queryReducedMotionMedia() {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return null
  return window.matchMedia('(prefers-reduced-motion: reduce)')
}

let reviewMotionQuery = queryReducedMotionMedia()
const reviewViewportRef = ref(null)
const reviewGroupRef = ref(null)
const measuredViewportHeight = ref(0)
const measuredGroupHeight = ref(0)
const measuredStepHeight = ref(FALLBACK_CARD_HEIGHT_PX)
const reviewScrollOffset = ref(0)
const reviewUserPaused = ref(false)
const reviewReducedMotion = ref(Boolean(reviewMotionQuery?.matches))
const reviewDocumentHidden = ref(false)
const reviewPauseRevision = ref(0)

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
const reviewCollectionKey = computed(() => JSON.stringify(reviewItems.value.map(({ key }) => key)))

const hasMeasuredGeometry = computed(() => measuredViewportHeight.value > 0 && measuredGroupHeight.value > 0)
const reviewOverflowsViewport = computed(() => {
  if (reviewCount.value <= 1) return false
  if (hasMeasuredGeometry.value) {
    return measuredGroupHeight.value > measuredViewportHeight.value + OVERFLOW_TOLERANCE_PX
  }
  return reviewCount.value > REVIEW_STATIC_FALLBACK_THRESHOLD
})
const shouldLoopReviews = computed(() => reviewOverflowsViewport.value && !reviewReducedMotion.value)
const effectiveLoopHeight = computed(() => {
  if (measuredGroupHeight.value > 0) return measuredGroupHeight.value
  return Math.max(FALLBACK_CARD_HEIGHT_PX, reviewCount.value * FALLBACK_CARD_HEIGHT_PX)
})
const effectiveViewportHeight = computed(() => {
  if (measuredViewportHeight.value > 0) return measuredViewportHeight.value
  return Math.min(effectiveLoopHeight.value, REVIEW_STATIC_FALLBACK_THRESHOLD * FALLBACK_CARD_HEIGHT_PX)
})

const reviewPauseReasons = new Set()
const activeReviewPointerIds = new Set()
let reviewPointerListenersAttached = false
let lastReviewInteractionWasPointer = false
let reviewRafId = null
let lastFrameTimestamp = null
let activeGlide = null
let reviewMotionListener = null
let reviewMotionListenerMode = null
let reviewResizeObserver = null

const isReviewPaused = computed(() => {
  void reviewPauseRevision.value
  return reviewUserPaused.value || reviewPauseReasons.size > 0 || reviewDocumentHidden.value
})
const isAutoScrolling = computed(() => {
  const speed = Number(props.reviewScrollSpeedPxPerSec)
  return shouldLoopReviews.value && !isReviewPaused.value && Number.isFinite(speed) && speed > 0
})
const reviewScrollMode = computed(() => (shouldLoopReviews.value ? 'marquee' : 'static'))
const reviewScrollState = computed(() => {
  if (!shouldLoopReviews.value) return 'static'
  return isAutoScrolling.value ? 'scrolling' : 'paused'
})
const reviewStreamStatusText = computed(() => {
  if (reviewReducedMotion.value && reviewOverflowsViewport.value) {
    return `已按系统偏好关闭自动滚动 · 共 ${reviewCount.value} 条`
  }
  if (!shouldLoopReviews.value) {
    return `共 ${reviewCount.value} 条评价`
  }
  return isAutoScrolling.value
    ? `自动滚动中 · 共 ${reviewCount.value} 条`
    : `已暂停 · 共 ${reviewCount.value} 条`
})
const reviewTrackStyle = computed(() => {
  if (!shouldLoopReviews.value) return undefined
  const rounded = Math.round(reviewScrollOffset.value * 100) / 100
  const y = rounded === 0 ? '0px' : `${-rounded}px`
  return { transform: `translate3d(0, ${y}, 0)` }
})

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

function normalizeLoopOffset(offset, loopHeight = effectiveLoopHeight.value) {
  if (!Number.isFinite(offset) || loopHeight <= 0) return 0
  const mod = offset % loopHeight
  return mod < 0 ? mod + loopHeight : mod
}

function easeOutCubic(t) {
  return 1 - Math.pow(1 - t, 3)
}

function cancelReviewRaf() {
  if (reviewRafId !== null && typeof cancelAnimationFrame === 'function') {
    cancelAnimationFrame(reviewRafId)
  }
  reviewRafId = null
  lastFrameTimestamp = null
}

function needsAnimationFrame() {
  return Boolean(activeGlide) || isAutoScrolling.value
}

function syncReviewAnimation() {
  if (!needsAnimationFrame()) {
    cancelReviewRaf()
    return
  }
  if (reviewRafId === null && typeof requestAnimationFrame === 'function') {
    lastFrameTimestamp = null
    reviewRafId = requestAnimationFrame(stepReviewFrame)
  }
}

function stepReviewFrame(timestamp) {
  reviewRafId = null
  if (!needsAnimationFrame()) {
    lastFrameTimestamp = null
    return
  }
  if (lastFrameTimestamp === null) {
    lastFrameTimestamp = timestamp
    reviewRafId = requestAnimationFrame(stepReviewFrame)
    return
  }
  const rawDelta = timestamp - lastFrameTimestamp
  lastFrameTimestamp = timestamp
  const deltaMs = Math.min(Math.max(0, rawDelta), MAX_FRAME_DELTA_MS)
  const loopHeight = effectiveLoopHeight.value

  if (activeGlide) {
    activeGlide.elapsedMs += deltaMs
    const progress = Math.min(1, activeGlide.elapsedMs / activeGlide.durationMs)
    const nextRaw = activeGlide.startOffset + activeGlide.delta * easeOutCubic(progress)
    reviewScrollOffset.value = activeGlide.wrap
      ? normalizeLoopOffset(nextRaw, loopHeight)
      : Math.max(0, Math.min(loopHeight, nextRaw))
    if (progress >= 1) {
      activeGlide = null
    }
  } else if (isAutoScrolling.value && loopHeight > 0) {
    const speed = Number(props.reviewScrollSpeedPxPerSec)
    const distance = (speed * deltaMs) / 1000
    reviewScrollOffset.value = normalizeLoopOffset(reviewScrollOffset.value + distance, loopHeight)
  }

  if (needsAnimationFrame()) {
    reviewRafId = requestAnimationFrame(stepReviewFrame)
  } else {
    lastFrameTimestamp = null
  }
}

function measureReviewLayout() {
  const viewport = reviewViewportRef.value
  const group = reviewGroupRef.value
  measuredViewportHeight.value = viewport ? viewport.clientHeight : 0
  measuredGroupHeight.value = group ? group.offsetHeight : 0
  const firstCard = group?.querySelector?.('.review-item')
  const cardHeight = firstCard?.offsetHeight || 0
  measuredStepHeight.value = cardHeight > 0 ? cardHeight + REVIEW_ITEM_GAP_PX : FALLBACK_CARD_HEIGHT_PX

  if (!shouldLoopReviews.value) {
    activeGlide = null
    reviewScrollOffset.value = 0
  } else if (measuredGroupHeight.value > 0 && reviewScrollOffset.value > measuredGroupHeight.value) {
    reviewScrollOffset.value = normalizeLoopOffset(reviewScrollOffset.value, measuredGroupHeight.value)
  }
  syncReviewAnimation()
}

function disconnectResizeObserver() {
  if (reviewResizeObserver) {
    reviewResizeObserver.disconnect()
    reviewResizeObserver = null
  }
}

function reconnectResizeObserver() {
  disconnectResizeObserver()
  if (typeof ResizeObserver !== 'function') return
  const viewport = reviewViewportRef.value
  const group = reviewGroupRef.value
  if (!viewport && !group) return
  reviewResizeObserver = new ResizeObserver(() => {
    measureReviewLayout()
  })
  if (viewport) reviewResizeObserver.observe(viewport)
  if (group) reviewResizeObserver.observe(group)
}

function handleVisibilityChange() {
  reviewDocumentHidden.value = typeof document !== 'undefined' && Boolean(document.hidden)
  syncReviewAnimation()
}

function handleReviewMotionChange(event) {
  const nextReduced = Boolean(event.matches)
  const prevReduced = reviewReducedMotion.value
  reviewReducedMotion.value = nextReduced
  if (nextReduced && !prevReduced) {
    const currentOffset = reviewScrollOffset.value
    activeGlide = null
    reviewScrollOffset.value = 0
    syncReviewAnimation()
    nextTick(() => {
      if (reviewViewportRef.value) {
        reviewViewportRef.value.scrollTop = currentOffset
      }
    })
  } else if (!nextReduced && prevReduced) {
    const currentScrollTop = reviewViewportRef.value?.scrollTop || 0
    if (reviewViewportRef.value) {
      reviewViewportRef.value.scrollTop = 0
    }
    reviewScrollOffset.value = normalizeLoopOffset(currentScrollTop)
    nextTick(() => {
      measureReviewLayout()
    })
  } else {
    syncReviewAnimation()
  }
}

function setupReviewMotionPreference() {
  if (!reviewMotionQuery) reviewMotionQuery = queryReducedMotionMedia()
  if (!reviewMotionQuery) return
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

watch(reviewCollectionKey, () => {
  if (reviewCount.value === 0) {
    reviewPauseReasons.clear()
    reviewUserPaused.value = false
    reviewPauseRevision.value += 1
    clearReviewPointerTracking()
    activeGlide = null
    reviewScrollOffset.value = 0
    measuredViewportHeight.value = 0
    measuredGroupHeight.value = 0
    disconnectResizeObserver()
    cancelReviewRaf()
    return
  }
  activeGlide = null
  if (!shouldLoopReviews.value) {
    reviewScrollOffset.value = 0
  } else {
    reviewScrollOffset.value = normalizeLoopOffset(reviewScrollOffset.value)
  }
  syncReviewAnimation()
  nextTick(() => {
    reconnectResizeObserver()
    measureReviewLayout()
  })
})

watch(() => props.reviewScrollSpeedPxPerSec, () => {
  syncReviewAnimation()
})

onMounted(() => {
  setupReviewMotionPreference()
  if (typeof document !== 'undefined') {
    reviewDocumentHidden.value = Boolean(document.hidden)
    document.addEventListener('visibilitychange', handleVisibilityChange)
  }
  reconnectResizeObserver()
  measureReviewLayout()
})

onBeforeUnmount(() => {
  clearReviewPointerTracking()
  activeGlide = null
  cancelReviewRaf()
  disconnectResizeObserver()
  cleanupReviewMotionPreference()
  if (typeof document !== 'undefined') {
    document.removeEventListener('visibilitychange', handleVisibilityChange)
  }
})

function pauseReview(reason) {
  if (!reviewPauseReasons.has(reason)) {
    reviewPauseReasons.add(reason)
    reviewPauseRevision.value += 1
  }
  syncReviewAnimation()
}

function resumeReview(reason) {
  if (reviewPauseReasons.delete(reason)) {
    reviewPauseRevision.value += 1
  }
  syncReviewAnimation()
}

function toggleManualPause() {
  if (!shouldLoopReviews.value) return
  const nextPaused = !reviewUserPaused.value
  reviewUserPaused.value = nextPaused
  if (!nextPaused) {
    let changed = false
    if (reviewPauseReasons.delete('hover')) changed = true
    if (reviewPauseReasons.delete('focus')) changed = true
    if (changed) reviewPauseRevision.value += 1
  }
  syncReviewAnimation()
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
  lastReviewInteractionWasPointer = true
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

function handleFocusIn() {
  if (lastReviewInteractionWasPointer) return
  pauseReview('focus')
}

function handleFocusOut(event) {
  if (!event.currentTarget.contains(event.relatedTarget)) {
    lastReviewInteractionWasPointer = false
    resumeReview('focus')
  }
}

function startGlideTo(delta, { wrap = true } = {}) {
  if (!shouldLoopReviews.value) return
  const loopHeight = effectiveLoopHeight.value
  const current = wrap ? normalizeLoopOffset(reviewScrollOffset.value, loopHeight) : reviewScrollOffset.value
  if (typeof requestAnimationFrame !== 'function') {
    reviewScrollOffset.value = wrap
      ? normalizeLoopOffset(current + delta, loopHeight)
      : Math.max(0, Math.min(loopHeight, current + delta))
    return
  }
  activeGlide = {
    startOffset: current,
    delta,
    elapsedMs: 0,
    durationMs: STEP_GLIDE_DURATION_MS,
    wrap,
  }
  syncReviewAnimation()
}

function showPrevious() {
  if (!shouldLoopReviews.value) return
  startGlideTo(-measuredStepHeight.value, { wrap: true })
}

function showNext() {
  if (!shouldLoopReviews.value) return
  startGlideTo(measuredStepHeight.value, { wrap: true })
}

function handleReviewWheel(event) {
  if (!shouldLoopReviews.value) return
  const deltaY = Number(event.deltaY)
  if (!Number.isFinite(deltaY) || deltaY === 0) return
  const loopHeight = effectiveLoopHeight.value
  if (loopHeight <= 0) return

  const current = reviewScrollOffset.value
  if (deltaY < 0 && current <= 0.5) {
    return
  }
  if (deltaY > 0 && current >= loopHeight - 0.5) {
    return
  }

  event.preventDefault()
  activeGlide = null
  const next = Math.max(0, Math.min(loopHeight, current + deltaY))
  reviewScrollOffset.value = next
}

function handleCarouselKeydown(event) {
  lastReviewInteractionWasPointer = false
  if (!shouldLoopReviews.value) return
  if (event.key === 'ArrowUp' || event.key === 'ArrowLeft') {
    event.preventDefault()
    showPrevious()
  } else if (event.key === 'ArrowDown' || event.key === 'ArrowRight') {
    event.preventDefault()
    showNext()
  } else if (event.key === 'Home') {
    event.preventDefault()
    startGlideTo(-reviewScrollOffset.value, { wrap: false })
  } else if (event.key === 'End') {
    event.preventDefault()
    const target = Math.max(0, effectiveLoopHeight.value - effectiveViewportHeight.value)
    startGlideTo(target - reviewScrollOffset.value, { wrap: false })
  } else if (event.key === ' ' && !event.target?.closest?.('button, a, input, textarea, select')) {
    event.preventDefault()
    toggleManualPause()
  }
}

defineExpose({
  reviewItems,
  reviewCollectionKey,
  reviewScrollOffset,
  measureReviewLayout,
})
function toggleSchoolExpanded() { schoolExpanded.value = !schoolExpanded.value; schoolPage.value = 1 }
function toggleCoachExpanded() { coachExpanded.value = !coachExpanded.value; coachPage.value = 1 }
function retrySchools() { props.retrySchools?.() }
function retryCoaches() { props.retryCoaches?.() }
function retryReviews() { props.retryReviews?.() }
function retrySchoolDetail() { props.retrySchoolDetail?.() }
function openDetail(id) {
  emit('open-school', id)
}
function inquireSchool(schoolId, coachId = null) {
  emit('inquire-school', { schoolId: schoolId ?? null, coachId: coachId ?? null })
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
function schoolTopPros(schoolId) {
  if (schoolId == null) return []
  const map = props.schoolInsights
  if (!map || typeof map !== 'object') return []
  const insight = map[schoolId] ?? map[String(schoolId)]
  if (!insight || insight.status !== 'READY' || !Array.isArray(insight.pros)) return []
  return insight.pros
    .map((item) => (typeof item === 'string' ? item.trim() : (typeof item?.label === 'string' ? item.label.trim() : '')))
    .filter(Boolean)
    .slice(0, 2)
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
  min-inline-size: 136px;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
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
  line-height: 1.1;
}

.detail-score small {
  display: block;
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

.detail-inquire-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  margin-top: 8px;
  padding: 6px 12px;
  border: 1px solid #2563eb;
  border-radius: 8px;
  background: #2563eb;
  color: #ffffff;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.detail-inquire-btn:hover {
  background: #1d4ed8;
}

.coach-card-inquire-btn {
  margin-top: 6px;
  align-self: flex-start;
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
    align-items: flex-start;
    text-align: start;
  }

  .detail-wide {
    grid-column: auto;
  }
}

.rank-insight-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
  margin-block-start: 5px;
}

.rank-insight-tag {
  display: inline-flex;
  align-items: center;
  padding: 1px 7px;
  border: 1px solid var(--hp-success-line, #a7f3d0);
  border-radius: 999px;
  background: var(--hp-success-tint, #ecfdf5);
  color: var(--hp-success, #047857);
  font-size: 11px;
  font-weight: 600;
}

.detail-insight-section {
  margin-block-start: 16px;
}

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
