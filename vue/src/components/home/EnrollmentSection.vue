<template>
  <section id="enroll" class="home-section" aria-labelledby="enroll-title">
    <div class="section-heading">
      <p class="eyebrow">
        <svg class="eyebrow-icon" viewBox="0 0 24 24" aria-hidden="true" focusable="false">
          <path d="M5 12h14m-6-6 6 6-6 6" />
        </svg>
        <span>报名通道与合作入驻</span>
      </p>
      <h2 id="enroll-title">报名与评价</h2>
    </div>

    <div class="enroll-layout">
      <div class="enroll-main">
        <div v-if="kind !== 'STUDENT'" class="public-enrollment">
          <template v-if="kind === 'GUEST'">
            <div
              v-if="guestPrefillLabel"
              class="prefill-banner"
              data-testid="guest-prefill-banner"
              role="status"
            >
              <span>已预选【{{ guestPrefillLabel }}】，登录/注册学员后自动填充</span>
              <button
                type="button"
                class="text-button"
                data-testid="guest-prefill-register-btn"
                @click="emit('register')"
              >
                立即注册
              </button>
            </div>
            <div class="enroll-lead-row">
              <div>
                <h3>注册保存学习记录</h3>
                <p>登录后可保存错题、成绩和报名状态，选择驾校后再开始稳定学习。</p>
              </div>
              <div class="section-actions">
                <button type="button" class="primary-action" @click="emit('login')">登录 / 注册</button>
                <button type="button" class="secondary-action" @click="emit('find-school')">找驾校</button>
                <button
                  type="button"
                  class="paid-checkout-action"
                  data-testid="open-paid-checkout"
                  @click="emit('open-paid-checkout', { schoolId: initialSchoolId || null })"
                >
                  {{ (!persona || String(persona.kind || 'GUEST').toUpperCase() === 'GUEST') ? '登录后选班下单' : '付费选班下单' }}
                </button>
              </div>
            </div>
          </template>
          <template v-else>
            <div class="enroll-lead-row">
              <div>
                <h3>报名驾校，开始完整学车流程</h3>
                <p>学员可以在这里提交报名信息；教练和驾校账号请使用各自工作台管理业务。</p>
              </div>
              <div class="section-actions">
                <button type="button" class="secondary-action" @click="emit('find-school')">浏览驾校榜单</button>
              </div>
            </div>
          </template>

          <div class="public-school-feedback" aria-live="polite">
            <div v-if="schoolLoading" class="public-school-state state-loading state-skeleton" data-testid="public-school-loading">
              <span></span><span></span><p>公开驾校加载中...</p>
            </div>
            <div v-else-if="schoolError" class="public-school-state state-error" data-testid="public-school-error">
              公开驾校加载失败：{{ schoolError }}
              <button type="button" class="text-button" data-testid="retry-public-schools" @click="retrySchools">重试</button>
            </div>
            <div v-else-if="!schoolItems.length" class="public-school-state state-empty" data-testid="public-school-empty">
              暂无公开驾校
              <button type="button" class="text-button" data-testid="retry-public-schools" @click="retrySchools">重新加载</button>
            </div>
            <div v-else class="public-school-block">
              <p class="public-school-caption">已入驻驾校 <strong>{{ schoolItems.length }}</strong> 家</p>
              <ul class="public-school-list" data-testid="public-school-list">
                <li v-for="(school, index) in visiblePublicSchools" :key="school.id ?? index" class="public-school-card">
                  <span class="school-badge" aria-hidden="true">{{ schoolBadge(school) }}</span>
                  <div class="school-body">
                    <strong class="school-name">{{ schoolName(school) }}</strong>
                    <p v-if="schoolMeta(school)" class="public-school-meta">{{ schoolMeta(school) }}</p>
                    <p v-if="schoolAddress(school)" class="public-school-address">{{ schoolAddress(school) }}</p>
                    <template v-if="schoolTags(school).length">
                      <button
                        type="button"
                        class="school-facts-toggle"
                        :aria-expanded="factsExpanded(school, index) ? 'true' : 'false'"
                        @click="toggleSchoolFacts(school, index)"
                      >
                        {{ factsExpanded(school, index) ? '收起价格与电话' : '查看价格与电话' }}
                        <span class="school-facts-caret" aria-hidden="true">{{ factsExpanded(school, index) ? '▴' : '▾' }}</span>
                      </button>
                      <div v-if="factsExpanded(school, index)" class="school-tags">
                        <span v-for="tag in schoolTags(school)" :key="tag.key" class="school-tag" :class="`school-tag-${tag.tone}`">{{ tag.label }}</span>
                      </div>
                    </template>
                  </div>
                </li>
              </ul>
              <nav v-if="publicSchoolPageCount > 1" data-testid="public-school-pagination" class="public-school-pagination" aria-label="公开驾校分页">
                <button v-for="page in paginationPages(publicSchoolPageCount, schoolPage)" :key="page" type="button" :data-testid="`public-school-page-${page}`" :aria-current="schoolPage === page ? 'page' : undefined" @click="schoolPage = page">{{ page }}</button>
              </nav>
            </div>
          </div>
        </div>

        <div v-else-if="studentError" class="state-error" data-testid="student-state-error">
          学习状态加载失败：{{ studentError }}
          <button type="button" class="text-button" data-testid="retry-student" @click="props.retryStudent?.()">重试</button>
        </div>
        <div v-else-if="studentLoading || !enrollment" class="state-loading state-skeleton" data-testid="student-state-loading">
          <span></span><span></span><span></span><p>正在加载你的学习状态...</p>
        </div>
        <div v-else-if="!enrollment.enrolled && schoolError" class="state-error" data-testid="schools-state-error">
          学校列表加载失败：{{ schoolError }}
          <button type="button" class="text-button" data-testid="retry-schools" @click="retrySchools">重试</button>
        </div>
        <div v-else-if="!enrollment.enrolled && schoolLoading" class="state-loading state-skeleton">
          <span></span><span></span><span></span><p>正在加载驾校列表...</p>
        </div>
        <div v-else-if="!enrollment.enrolled" class="enrollment-form">
          <h3>提交报名信息</h3>
          <div class="form-grid">
            <div class="form-field">
              <span class="field-label">选择驾校</span>
              <el-select v-model="form.schoolId" placeholder="请选择驾校" aria-label="选择驾校" @change="handleSchoolChange">
                <el-option v-for="school in schoolItems" :key="school.id" :label="school.name" :value="school.id" />
              </el-select>
            </div>
            <div class="form-field">
              <span class="field-label">选择教练</span>
              <el-select
                v-model="form.coachId"
                :placeholder="coachSelectPlaceholder"
                aria-label="选择教练"
                :disabled="!form.schoolId || coachLoading"
              >
                <el-option v-for="coach in coaches" :key="coach.coachId || coach.id" :label="coach.coachName || coach.nickname || coach.name" :value="coach.coachId || coach.id" />
              </el-select>
            </div>
            <label>手机号<el-input v-model="form.phone" placeholder="11 位手机号" autocomplete="tel" /></label>
            <label>邮箱<el-input v-model="form.email" placeholder="name@example.com" autocomplete="email" /></label>
            <label class="form-field-wide">姓名（选填）<el-input v-model="form.applicantName" placeholder="填写真实姓名，便于驾校和教练称呼与建档" autocomplete="name" /></label>
          </div>
          <p v-if="formError" class="form-error" role="alert">{{ formError }}</p>
          <p v-if="coachError" class="form-error" role="alert">教练加载失败：{{ coachError }} <button type="button" class="text-button" @click="handleSchoolChange(form.schoolId)">重试</button></p>
          <div class="enroll-submit-row">
            <button type="button" class="primary-action" data-testid="submit-enrollment" :disabled="enrollmentSubmitting" @click="handleSubmit">{{ enrollmentSubmitting ? '提交中...' : '提交报名' }}</button>
            <button
              type="button"
              class="paid-checkout-action"
              data-testid="open-paid-checkout"
              @click="emit('open-paid-checkout', { schoolId: form.schoolId || initialSchoolId || null })"
            >
              选付费班型并签约下单
            </button>
          </div>
        </div>
        <div v-else class="enrolled-state">
          <div class="enrollment-details">
            <div class="enrollment-details-head">
              <div>
                <h3>{{ enrollment.schoolName || '已报名驾校' }}</h3>
                <p>教练：{{ enrollment.coachName || '—' }}</p>
              </div>
              <button
                type="button"
                class="primary-action"
                data-testid="enrolled-open-workspace-btn"
                @click="emit('open-workspace')"
              >
                进入学习工作台
              </button>
            </div>
            <p>报名时间：{{ enrollment.enrollTime || enrollment.enrollDate || enrollment.createTime || '—' }}</p>
            <p>手机：{{ enrollment.phone || '—' }} · 邮箱：{{ enrollment.email || '—' }}</p>
          </div>
          <div v-if="enrollment.reviewSubmitted || enrollment.reviewed" class="review-complete">评价已完成，感谢你的反馈。</div>
          <div v-else-if="enrollment.canSubmitReview" class="review-form">
            <h3>评价驾校与教练</h3>
            <div class="rating-row">
              <label>驾校评分<el-rate v-model="review.schoolStars" :max="5" @change="(value) => review.schoolStars = value" /></label>
              <label>教练评分<el-rate v-model="review.coachStars" :max="5" @change="(value) => review.coachStars = value" /></label>
            </div>
            <label class="review-content-label">文字评价<textarea v-model="review.content" maxlength="500" placeholder="请输入对驾校和教练的评价（可选）"></textarea></label>
            <p v-if="reviewError" class="form-error" role="alert">{{ reviewError }}</p>
            <button type="button" class="primary-action" data-testid="submit-review" :disabled="reviewSubmittingState" @click="handleReview">{{ reviewSubmittingState ? '提交中...' : '提交评价' }}</button>
          </div>
        </div>
      </div>

      <aside v-if="kind === 'STUDENT' && enrollment?.enrolled" class="partner-wing" aria-label="学员专属服务引导">
        <div class="partner-top">
          <p class="partner-eyebrow">
            <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false">
              <path d="M5 12h14m-6-6 6 6-6 6" />
            </svg>
            <span>已绑定驾校 · 专属学习中心</span>
          </p>
          <h3>预约练车、AI 备考与师生沟通，<br />一站直达工作台</h3>
          <ul class="partner-benefits">
            <li>
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m5 12 5 5L20 7" /></svg>
              <span>查看科一至科四学习进度与 AI 个性化每日练习计划</span>
            </li>
            <li>
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m5 12 5 5L20 7" /></svg>
              <span>在线预约教练练车、查收课堂 AI 评语与群精华通知</span>
            </li>
            <li>
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m5 12 5 5L20 7" /></svg>
              <span>考场线路 AI 避坑清单与科三灯光盲测随时开练</span>
            </li>
          </ul>
        </div>
        <div class="partner-actions">
          <button type="button" class="partner-cta-primary" @click="emit('open-workspace')">
            <span>进入我的学车工作台</span>
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12h14m-6-6 6 6-6 6" /></svg>
          </button>
          <button type="button" class="partner-cta-link" @click="emit('open-ai')">
            继续向 AI 学车助手提问 →
          </button>
        </div>
      </aside>
      <aside v-else class="partner-wing" aria-label="驾校与教练合作入驻">
        <div class="partner-top">
          <p class="partner-eyebrow">
            <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false">
              <path d="M4 20h16M6 20V5a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v15" />
              <path d="M9 8h2m2 0h2M9 12h2m2 0h2M10 20v-4h4v4" />
            </svg>
            <span>驾校 &amp; 教练合作通道</span>
          </p>
          <h3>用 AI 与透明口碑，<br />把好服务变成招生力</h3>
          <ul class="partner-benefits">
            <li>
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m5 12 5 5L20 7" /></svg>
              <span>首页公开榜单与透明班型展示，直连意向学员</span>
            </li>
            <li>
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m5 12 5 5L20 7" /></svg>
              <span>专属 AI 经营体检与带教预警，省心提通过率</span>
            </li>
            <li>
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m5 12 5 5L20 7" /></svg>
              <span>预约练车、培训进度与报考状态一屏协同</span>
            </li>
          </ul>
        </div>

        <div class="partner-actions">
          <button type="button" class="partner-cta-primary" data-testid="partner-school-cta" @click="emit('register-school')">
            <span>申请驾校入驻</span>
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12h14m-6-6 6 6-6 6" /></svg>
          </button>
          <button type="button" class="partner-cta-secondary" data-testid="partner-coach-cta" @click="emit('register-coach')">
            教练免费注册
          </button>
          <button type="button" class="partner-cta-link" @click="emit('open-ai')">
            先体验 AI 学车助手 →
          </button>
        </div>
      </aside>
    </div>
  </section>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'

const props = defineProps({
  persona: { type: Object, default: () => ({ kind: 'GUEST' }) }, enrollment: { type: Object, default: null }, schools: { type: [Array, Object], default: () => [] }, coaches: { type: Array, default: () => [] }, coachLoading: Boolean, coachError: { type: String, default: '' }, studentLoading: Boolean, studentError: { type: String, default: '' }, retryStudent: { type: Function, default: null }, retrySchools: { type: Function, default: null }, submitting: Boolean, reviewSubmitting: Boolean, identityResetKey: { type: [Number, String], default: 0 },
  initialSchoolId: { type: [Number, String], default: null },
  prefillSeq: { type: Number, default: 0 },
  prefillSchoolName: { type: String, default: '' },
  submitEnrollment: { type: Function, default: null }, loadCoaches: { type: Function, default: null }, submitReview: { type: Function, default: null },
})
const emit = defineEmits(['login', 'register', 'find-school', 'school-change', 'register-school', 'register-coach', 'open-ai', 'open-workspace', 'open-paid-checkout'])
const kind = computed(() => props.persona?.kind || 'GUEST')
const schoolItems = computed(() => Array.isArray(props.schools) ? props.schools : props.schools?.items || [])
const guestPrefillLabel = computed(() => {
  if (kind.value !== 'GUEST') return ''
  const explicit = typeof props.prefillSchoolName === 'string' ? props.prefillSchoolName.trim() : ''
  if (explicit) return explicit
  const targetId = Number(props.initialSchoolId)
  if (!Number.isFinite(targetId) || targetId <= 0) return ''
  const matched = schoolItems.value.find((s) => Number(s?.id) === targetId)
  return matched?.name || ''
})
const schoolLoading = computed(() => !Array.isArray(props.schools) && Boolean(props.schools?.loading))
const schoolError = computed(() => !Array.isArray(props.schools) ? props.schools?.error || '' : '')
const PUBLIC_SCHOOL_PAGE_SIZE = 6
const schoolPage = ref(1)
const publicSchoolPageCount = computed(() => Math.max(1, Math.ceil(schoolItems.value.length / PUBLIC_SCHOOL_PAGE_SIZE)))
const visiblePublicSchools = computed(() => schoolItems.value.slice((schoolPage.value - 1) * PUBLIC_SCHOOL_PAGE_SIZE, schoolPage.value * PUBLIC_SCHOOL_PAGE_SIZE))
const expandedSchoolFacts = ref(new Set())
function schoolFactsKey(school, index) { return school?.id === null || school?.id === undefined ? `idx:${index}` : `id:${school.id}` }
function factsExpanded(school, index) { return expandedSchoolFacts.value.has(schoolFactsKey(school, index)) }
function toggleSchoolFacts(school, index) {
  const key = schoolFactsKey(school, index)
  const next = new Set(expandedSchoolFacts.value)
  if (next.has(key)) next.delete(key)
  else next.add(key)
  expandedSchoolFacts.value = next
}
watch(schoolPage, () => { expandedSchoolFacts.value = new Set() })
watch(publicSchoolPageCount, (pageCount) => { if (schoolPage.value > pageCount) schoolPage.value = pageCount })
function paginationPages(total, current) {
  const count = Math.min(5, total)
  const start = Math.min(Math.max(1, current - 2), Math.max(1, total - count + 1))
  return Array.from({ length: count }, (_, index) => start + index)
}
const form = reactive({ schoolId: null, coachId: null, phone: '', email: '', applicantName: '' })
const coachSelectPlaceholder = computed(() => {
  if (!form.schoolId) return '请先选择驾校'
  if (props.coachLoading) return '正在加载教练...'
  return props.coaches?.length ? '请选择教练' : '该驾校暂无可选教练'
})
const review = reactive({ schoolStars: 0, coachStars: 0, content: '' })
const formError = ref(''); const reviewError = ref('')
const enrollmentInFlight = ref(false)
const reviewInFlight = ref(false)
let enrollmentRequestId = 0
let reviewRequestId = 0
const enrollmentSubmitting = computed(() => props.submitting || enrollmentInFlight.value)
const reviewSubmittingState = computed(() => props.reviewSubmitting || reviewInFlight.value)

watch(() => props.identityResetKey, () => {
  enrollmentRequestId += 1
  reviewRequestId += 1
  enrollmentInFlight.value = false
  reviewInFlight.value = false
  formError.value = ''
  reviewError.value = ''
})

let lastAppliedPrefillSeq = 0

watch(
  [() => kind.value, () => props.initialSchoolId, () => props.prefillSeq, () => schoolItems.value.length, () => props.enrollment?.enrolled],
  () => {
    if (kind.value !== 'STUDENT') return
    const targetId = Number(props.initialSchoolId)
    if (!Number.isFinite(targetId) || targetId <= 0) return
    if (props.enrollment?.enrolled) return
    const isExplicitOverride = Number(props.prefillSeq) > lastAppliedPrefillSeq
    if (!isExplicitOverride && form.schoolId) return
    const matched = schoolItems.value.find((s) => Number(s?.id) === targetId)
    if (matched) {
      if (isExplicitOverride) {
        lastAppliedPrefillSeq = Number(props.prefillSeq)
      }
      form.schoolId = matched.id
      void handleSchoolChange(matched.id)
    }
  },
  { immediate: true },
)

async function handleSchoolChange(value) { form.coachId = null; formError.value = ''; emit('school-change', value); await props.loadCoaches?.(value) }
function retrySchools() {
  if (props.retrySchools) props.retrySchools()
  else props.schools?.retry?.()
}
function textValue(value) { return typeof value === 'string' ? value.trim() : value }
function schoolName(school) { return textValue(school?.name) || '未命名驾校' }
function schoolBadge(school) { return (textValue(school?.name) || textValue(school?.shortName) || '驾').slice(0, 1) }
function schoolMeta(school) {
  return [textValue(school?.shortName), textValue(school?.city), textValue(school?.workHours)].filter(Boolean).join(' · ')
}
function schoolAddress(school) { return textValue(school?.address) }
function formatPrice(value) { return value === null || value === undefined || value === '' ? '' : `¥${value}` }
function schoolTags(school) {
  const tags = []
  const c1 = formatPrice(school?.priceC1)
  const c2 = formatPrice(school?.priceC2)
  const phone = textValue(school?.contactPhone)
  if (c1) tags.push({ key: 'c1', label: `C1 ${c1}`, tone: 'price' })
  if (c2) tags.push({ key: 'c2', label: `C2 ${c2}`, tone: 'price' })
  if (phone) tags.push({ key: 'phone', label: `电话 ${phone}`, tone: 'info' })
  return tags
}
function validPhone(value) { return /^1\d{10}$/.test(value.trim()) }
function validEmail(value) { return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value.trim()) }
async function handleSubmit() {
  if (enrollmentInFlight.value || props.submitting) return
  formError.value = ''
  if (!form.schoolId || !form.coachId || !validPhone(form.phone) || !validEmail(form.email)) { formError.value = '请完整填写报名信息，手机号或邮箱格式不正确'; return }
  const trimmedName = form.applicantName.trim()
  const payload = {
    schoolId: form.schoolId,
    coachId: form.coachId,
    phone: form.phone.trim(),
    email: form.email.trim(),
    ...(trimmedName ? { applicantName: trimmedName } : {}),
  }
  const resetKey = props.identityResetKey
  const requestId = ++enrollmentRequestId
  enrollmentInFlight.value = true
  try {
    await props.submitEnrollment?.(payload)
  } catch (error) {
    if (requestId === enrollmentRequestId && props.identityResetKey === resetKey) formError.value = error?.message || '报名失败，请稍后重试'
  } finally {
    if (requestId === enrollmentRequestId && props.identityResetKey === resetKey) enrollmentInFlight.value = false
  }
}
async function handleReview() {
  if (reviewInFlight.value || props.reviewSubmitting) return
  reviewError.value = ''
  if (!review.schoolStars || !review.coachStars) { reviewError.value = '请完成驾校和教练评分'; return }
  const payload = { schoolStars: review.schoolStars, coachStars: review.coachStars, content: review.content.trim() }
  const resetKey = props.identityResetKey
  const requestId = ++reviewRequestId
  reviewInFlight.value = true
  try {
    await props.submitReview?.(payload)
  } catch (error) {
    if (requestId === reviewRequestId && props.identityResetKey === resetKey) reviewError.value = error?.message || '评价提交失败，请稍后重试'
  } finally {
    if (requestId === reviewRequestId && props.identityResetKey === resetKey) reviewInFlight.value = false
  }
}
</script>

<style scoped>
.home-section {
  scroll-margin-top: 76px;
}

.section-heading {
  margin-block-end: 20px;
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
  stroke-width: 2.2;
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

.enroll-layout {
  display: grid;
  grid-template-columns: minmax(0, 8fr) minmax(300px, 4fr);
  gap: 24px;
  align-items: stretch;
}

.enroll-main {
  min-inline-size: 0;
  display: flex;
  flex-direction: column;
  --el-color-primary: var(--hp-primary, #2563eb);
}

.public-enrollment,
.enrollment-form,
.enrolled-state,
.enroll-main > .state-loading,
.enroll-main > .state-error {
  flex: 1;
  padding: clamp(22px, 2.8vw, 30px);
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 18px;
  background: var(--hp-surface, #ffffff);
  box-shadow: var(--hp-shadow-xs, 0 1px 2px rgba(15, 23, 42, 0.04));
}

.enroll-lead-row {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px 20px;
}

.prefill-banner {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  margin-block-end: 14px;
  padding: 10px 14px;
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  border-radius: 10px;
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary-hover, #1d4ed8);
  font-size: 13px;
  font-weight: 600;
}

.public-enrollment h3,
.enrollment-form h3,
.enrollment-details h3,
.review-form h3 {
  margin: 0;
  color: var(--hp-ink, #0f172a);
  font-size: 19px;
  font-weight: 800;
}

.public-enrollment p {
  max-inline-size: 540px;
  margin: 6px 0 0;
  color: var(--hp-ink-muted, #64748b);
  line-height: 1.65;
}

.section-actions,
.rating-row {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}

button {
  min-block-size: 40px;
  padding: 0 16px;
  border-radius: 10px;
  cursor: pointer;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  transition: background-color 160ms var(--hp-ease, ease), border-color 160ms var(--hp-ease, ease), color 160ms var(--hp-ease, ease);
}

button:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

.primary-action {
  border: 1px solid var(--hp-primary, #2563eb);
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
}

.primary-action:hover:not(:disabled) {
  border-color: var(--hp-primary-hover, #1d4ed8);
  background: var(--hp-primary-hover, #1d4ed8);
}

.primary-action:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.secondary-action {
  border: 1px solid var(--hp-border-strong, #cbd5e1);
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink-secondary, #334155);
}

.secondary-action:hover:not(:disabled) {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.enroll-submit-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.paid-checkout-action {
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary-hover, #1d4ed8);
}

.paid-checkout-action:hover:not(:disabled) {
  border-color: var(--hp-primary, #2563eb);
  background: #dbeafe;
  color: var(--hp-primary-hover, #1d4ed8);
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  margin: 20px 0;
}

.form-grid label,
.form-grid .form-field,
.rating-row label,
.review-content-label {
  display: grid;
  gap: 6px;
  color: var(--hp-ink-secondary, #334155);
  font-size: 13px;
  font-weight: 600;
}

.form-field-wide {
  grid-column: 1 / -1;
}

.enrollment-details-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.review-content-label {
  margin-block-end: 16px;
}

.review-content-label textarea {
  min-block-size: 96px;
  padding: 12px;
  border: 1px solid var(--hp-border-strong, #cbd5e1);
  border-radius: 10px;
  background: #f8fafc;
  color: var(--hp-ink, #0f172a);
  font: inherit;
  resize: vertical;
}

.review-content-label textarea:focus {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 1px;
  background: #ffffff;
}

.form-grid :deep(.el-input),
.form-grid :deep(.el-select) {
  inline-size: 100%;
}

.form-error {
  margin: 0 0 12px;
  color: var(--hp-danger, #dc2626);
  font-size: 13px;
  font-weight: 600;
}

.text-button {
  min-block-size: 26px;
  padding: 0 4px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--hp-primary, #2563eb);
  font-size: 12px;
}

.enrollment-details {
  padding-block-end: 18px;
  border-bottom: 1px solid var(--hp-border, #e5e7eb);
}

.enrollment-details p {
  margin: 8px 0 0;
  color: var(--hp-ink-secondary, #334155);
}

.review-form {
  padding-block-start: 18px;
}

.rating-row {
  margin: 16px 0;
  gap: 24px;
}

.review-complete {
  margin-block-start: 18px;
  padding: 12px 14px;
  border: 1px solid var(--hp-success-line, #a7f3d0);
  border-radius: 10px;
  background: var(--hp-success-tint, #ecfdf5);
  color: var(--hp-success, #047857);
  font-weight: 600;
}

.state-error {
  color: var(--hp-danger, #dc2626);
}

.state-skeleton {
  display: grid;
  gap: 10px;
}

.state-skeleton span {
  display: block;
  inline-size: 100%;
  block-size: 14px;
  border-radius: 6px;
  background: #e2e8f0;
}

.state-skeleton span:nth-child(2) { inline-size: 82%; }
.state-skeleton span:nth-child(3) { inline-size: 58%; }

.state-skeleton p {
  margin: 4px 0 0;
  color: var(--hp-ink-muted, #64748b);
}

@media (prefers-reduced-motion: no-preference) {
  .state-skeleton span {
    animation: hp-enroll-pulse 1.5s ease-in-out infinite;
  }
}

@keyframes hp-enroll-pulse {
  0%, 100% { opacity: 0.55; }
  50% { opacity: 1; }
}

.public-school-feedback {
  margin-block-start: 22px;
  padding-block-start: 18px;
  border-top: 1px solid var(--hp-border, #e5e7eb);
}

.public-enrollment .public-school-caption {
  display: flex;
  align-items: baseline;
  gap: 6px;
  max-inline-size: none;
  margin: 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 12.5px;
  font-weight: 600;
}

.public-enrollment .public-school-caption strong {
  color: var(--hp-primary, #2563eb);
  font-size: 15px;
  font-weight: 800;
}

.public-school-list {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  align-items: start;
  gap: 12px;
  margin: 14px 0 0;
  padding: 0;
  list-style: none;
}

.public-school-card {
  display: grid;
  grid-template-columns: 40px minmax(0, 1fr);
  gap: 12px;
  align-items: start;
  padding: 14px 16px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 14px;
  background: #f8fafc;
  transition: border-color 180ms var(--hp-ease, ease), box-shadow 180ms var(--hp-ease, ease), transform 180ms var(--hp-ease, ease), background-color 180ms var(--hp-ease, ease);
}

.public-school-card:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: #ffffff;
  box-shadow: var(--hp-shadow-xs, 0 1px 2px rgba(15, 23, 42, 0.04));
  transform: translateY(-1px);
}

.school-badge {
  display: grid;
  place-items: center;
  inline-size: 40px;
  block-size: 40px;
  border-radius: 10px;
  background: var(--hp-primary-tint, #eff6ff);
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  color: var(--hp-primary, #2563eb);
  font-size: 16px;
  font-weight: 800;
}

.school-body {
  min-inline-size: 0;
}

.school-name {
  display: block;
  color: var(--hp-ink, #0f172a);
  font-size: 14.5px;
  font-weight: 700;
  overflow-wrap: anywhere;
}

.public-enrollment .public-school-meta,
.public-enrollment .public-school-address {
  max-inline-size: none;
  margin: 4px 0 0;
  font-size: 12px;
  overflow-wrap: anywhere;
}

.public-enrollment .public-school-meta {
  color: var(--hp-ink-muted, #64748b);
}

.public-enrollment .public-school-address {
  padding-inline-start: 8px;
  border-inline-start: 2px solid var(--hp-primary-line, #bfdbfe);
  color: var(--hp-ink-secondary, #334155);
}

.school-facts-toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-block-size: 28px;
  margin-block-start: 8px;
  padding: 0 2px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--hp-primary, #2563eb);
  font-size: 12px;
  font-weight: 600;
}

.school-facts-toggle:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

.school-facts-caret {
  font-size: 10px;
  line-height: 1;
}

.school-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-block-start: 8px;
}

.school-tag {
  padding: 3px 9px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 999px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink-secondary, #334155);
  font-size: 12px;
  font-weight: 600;
}

.school-tag-price {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary-hover, #1d4ed8);
}

.public-school-pagination {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  margin-block-start: 16px;
  padding-block-start: 14px;
  border-top: 1px solid var(--hp-border, #e5e7eb);
}

.public-school-pagination button {
  min-inline-size: 32px;
  min-block-size: 32px;
  block-size: 32px;
  padding: 0 9px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 8px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink-secondary, #334155);
  font-size: 13px;
  font-weight: 600;
}

.public-school-pagination button:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.public-school-pagination button[aria-current="page"] {
  border-color: var(--hp-primary, #2563eb);
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
}

/* Right Partner Conversion Wing — Clean Bright Cobalt-Tinted Light Panel */
.partner-wing {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 24px;
  padding: clamp(22px, 2.8vw, 30px);
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  border-radius: 18px;
  background: linear-gradient(180deg, #eff6ff 0%, #f8fafc 100%);
  color: var(--hp-ink, #0f172a);
}

.partner-eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  margin: 0 0 10px;
  color: var(--hp-primary, #2563eb);
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.02em;
}

.partner-eyebrow svg {
  inline-size: 16px;
  block-size: 16px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.partner-wing h3 {
  margin: 0;
  color: var(--hp-ink, #0f172a);
  font-size: 21px;
  font-weight: 800;
  line-height: 1.35;
  letter-spacing: -0.02em;
}

.partner-benefits {
  display: grid;
  gap: 12px;
  margin: 18px 0 0;
  padding: 0;
  list-style: none;
}

.partner-benefits li {
  display: grid;
  grid-template-columns: 20px minmax(0, 1fr);
  gap: 10px;
  align-items: start;
  color: var(--hp-ink-secondary, #334155);
  font-size: 13px;
  line-height: 1.6;
}

.partner-benefits svg {
  inline-size: 18px;
  block-size: 18px;
  margin-block-start: 2px;
  padding: 3px;
  border-radius: 999px;
  background: #dbeafe;
  color: var(--hp-primary, #2563eb);
  fill: none;
  stroke: currentColor;
  stroke-width: 2.5;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.partner-actions {
  display: grid;
  gap: 10px;
  padding-block-start: 18px;
  border-top: 1px solid #dbeafe;
}

.partner-cta-primary {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-block-size: 42px;
  border: 1px solid var(--hp-primary, #2563eb);
  border-radius: 10px;
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
  font-weight: 700;
}

.partner-cta-primary svg {
  inline-size: 15px;
  block-size: 15px;
  fill: none;
  stroke: currentColor;
  stroke-width: 2.2;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.partner-cta-primary:hover {
  border-color: var(--hp-primary-hover, #1d4ed8);
  background: var(--hp-primary-hover, #1d4ed8);
}

.partner-cta-secondary {
  min-block-size: 40px;
  border: 1px solid var(--hp-border-strong, #cbd5e1);
  border-radius: 10px;
  background: #ffffff;
  color: var(--hp-ink, #0f172a);
}

.partner-cta-secondary:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: #f8fbff;
  color: var(--hp-primary, #2563eb);
}

.partner-cta-link {
  min-block-size: 32px;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--hp-primary, #2563eb);
  font-size: 12.5px;
  font-weight: 600;
}

.partner-cta-link:hover {
  color: var(--hp-primary-hover, #1d4ed8);
}

.partner-wing button:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

@media (max-width: 980px) {
  .enroll-layout {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 640px) {
  .form-grid {
    grid-template-columns: 1fr;
  }

  .public-enrollment,
  .enrollment-form,
  .enrolled-state,
  .partner-wing {
    padding: 18px 16px;
    border-radius: 16px;
  }

  .public-school-list {
    grid-template-columns: 1fr;
  }
}

@media (prefers-reduced-motion: reduce) {
  .public-school-card,
  button {
    transition: none;
  }

  .public-school-card:hover {
    transform: none;
  }
}
</style>
