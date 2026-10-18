<template>
  <section id="enroll" class="home-section" aria-labelledby="enroll-title">
    <div class="section-heading"><p class="eyebrow">MY ENROLLMENT</p><h2 id="enroll-title">报名与评价</h2></div>
    <div v-if="kind !== 'STUDENT'" class="public-enrollment">
      <template v-if="kind === 'GUEST'">
        <h3>注册保存学习记录</h3>
        <p>登录后可保存错题、成绩和报名状态，选择驾校后再开始稳定学习。</p>
        <div class="section-actions"><button type="button" class="primary-action" @click="emit('login')">登录 / 注册</button><button type="button" class="secondary-action" @click="emit('find-school')">找驾校</button></div>
      </template>
      <template v-else>
        <h3>报名驾校，开始完整学车流程</h3>
        <p>学员可以在这里提交报名信息；教练和驾校账号请使用各自工作台管理业务。</p>
        <button type="button" class="secondary-action" @click="emit('find-school')">浏览驾校榜单</button>
      </template>
      <div class="public-school-feedback" aria-live="polite">
        <div v-if="schoolLoading" class="public-school-state state-loading state-skeleton" data-testid="public-school-loading"><span></span><span></span><p>公开驾校加载中...</p></div>
        <div v-else-if="schoolError" class="public-school-state state-error" data-testid="public-school-error">公开驾校加载失败：{{ schoolError }} <button type="button" class="text-button" data-testid="retry-public-schools" @click="retrySchools">重试</button></div>
        <div v-else-if="!schoolItems.length" class="public-school-state state-empty" data-testid="public-school-empty">暂无公开驾校 <button type="button" class="text-button" data-testid="retry-public-schools" @click="retrySchools">重新加载</button></div>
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
    <div v-else-if="studentError" class="state-error" data-testid="student-state-error">学习状态加载失败：{{ studentError }} <button type="button" class="text-button" data-testid="retry-student" @click="props.retryStudent?.()">重试</button></div>
    <div v-else-if="studentLoading || !enrollment" class="state-loading state-skeleton" data-testid="student-state-loading"><span></span><span></span><span></span><p>正在加载你的学习状态...</p></div>
    <div v-else-if="!enrollment.enrolled && schoolError" class="state-error" data-testid="schools-state-error">学校列表加载失败：{{ schoolError }} <button type="button" class="text-button" data-testid="retry-schools" @click="retrySchools">重试</button></div>
    <div v-else-if="!enrollment.enrolled && schoolLoading" class="state-loading state-skeleton"><span></span><span></span><span></span><p>正在加载驾校列表...</p></div>
    <div v-else-if="!enrollment.enrolled" class="enrollment-form"><h3>提交报名信息</h3><div class="form-grid"><label>选择驾校<el-select v-model="form.schoolId" placeholder="请选择" @change="handleSchoolChange"><el-option v-for="school in schoolItems" :key="school.id" :label="school.name" :value="school.id" /></el-select></label><label>选择教练<el-select v-model="form.coachId" placeholder="请先选择驾校" :disabled="!form.schoolId || coachLoading"><el-option v-for="coach in coaches" :key="coach.coachId || coach.id" :label="coach.coachName || coach.nickname || coach.name" :value="coach.coachId || coach.id" /></el-select></label><label>手机号<el-input v-model="form.phone" placeholder="11 位手机号" /></label><label>邮箱<el-input v-model="form.email" placeholder="name@example.com" /></label></div><p v-if="formError" class="form-error" role="alert">{{ formError }}</p><p v-if="coachError" class="form-error" role="alert">教练加载失败：{{ coachError }} <button type="button" class="text-button" @click="handleSchoolChange(form.schoolId)">重试</button></p><button type="button" class="primary-action" data-testid="submit-enrollment" :disabled="enrollmentSubmitting" @click="handleSubmit">{{ enrollmentSubmitting ? '提交中...' : '提交报名' }}</button></div>
    <div v-else class="enrolled-state"><div class="enrollment-details"><h3>{{ enrollment.schoolName || '已报名驾校' }}</h3><p>教练：{{ enrollment.coachName || '—' }}</p><p>报名时间：{{ enrollment.enrollTime || enrollment.enrollDate || enrollment.createTime || '—' }}</p><p>手机：{{ enrollment.phone || '—' }} · 邮箱：{{ enrollment.email || '—' }}</p></div><div v-if="enrollment.reviewSubmitted || enrollment.reviewed" class="review-complete">评价已完成，感谢你的反馈。</div><div v-else-if="enrollment.canSubmitReview" class="review-form"><h3>评价驾校与教练</h3><div class="rating-row"><label>驾校评分<el-rate v-model="review.schoolStars" :max="5" @change="(value) => review.schoolStars = value" /></label><label>教练评分<el-rate v-model="review.coachStars" :max="5" @change="(value) => review.coachStars = value" /></label></div><label class="review-content-label">文字评价<textarea v-model="review.content" maxlength="500" placeholder="请输入对驾校和教练的评价（可选）"></textarea></label><p v-if="reviewError" class="form-error" role="alert">{{ reviewError }}</p><button type="button" class="primary-action" data-testid="submit-review" :disabled="reviewSubmittingState" @click="handleReview">{{ reviewSubmittingState ? '提交中...' : '提交评价' }}</button></div></div>
  </section>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'

const props = defineProps({
  persona: { type: Object, default: () => ({ kind: 'GUEST' }) }, enrollment: { type: Object, default: null }, schools: { type: [Array, Object], default: () => [] }, coaches: { type: Array, default: () => [] }, coachLoading: Boolean, coachError: { type: String, default: '' }, studentLoading: Boolean, studentError: { type: String, default: '' }, retryStudent: { type: Function, default: null }, retrySchools: { type: Function, default: null }, submitting: Boolean, reviewSubmitting: Boolean, identityResetKey: { type: [Number, String], default: 0 },
  submitEnrollment: { type: Function, default: null }, loadCoaches: { type: Function, default: null }, submitReview: { type: Function, default: null },
})
const emit = defineEmits(['login', 'find-school', 'school-change'])
const kind = computed(() => props.persona?.kind || 'GUEST')
const schoolItems = computed(() => Array.isArray(props.schools) ? props.schools : props.schools?.items || [])
const schoolLoading = computed(() => !Array.isArray(props.schools) && Boolean(props.schools?.loading))
const schoolError = computed(() => !Array.isArray(props.schools) ? props.schools?.error || '' : '')
const PUBLIC_SCHOOL_PAGE_SIZE = 6
const schoolPage = ref(1)
const publicSchoolPageCount = computed(() => Math.max(1, Math.ceil(schoolItems.value.length / PUBLIC_SCHOOL_PAGE_SIZE)))
const visiblePublicSchools = computed(() => schoolItems.value.slice((schoolPage.value - 1) * PUBLIC_SCHOOL_PAGE_SIZE, schoolPage.value * PUBLIC_SCHOOL_PAGE_SIZE))
// 价格/电话默认折叠，按驾校（而不是格子位置）记住展开状态；翻页时收回，避免看到上一页残留的展开卡片。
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
const form = reactive({ schoolId: null, coachId: null, phone: '', email: '' })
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
  const payload = { schoolId: form.schoolId, coachId: form.coachId, phone: form.phone.trim(), email: form.email.trim() }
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
.home-section { padding: 76px 0; }.section-heading { margin-bottom: 24px; }.eyebrow { margin: 0 0 8px; color: var(--ydt-blue); font-size: 12px; font-weight: 800; letter-spacing: .08em; } h2 { margin: 0; color: var(--ydt-navy); font-size: 32px; }.public-enrollment, .enrollment-form, .enrolled-state { max-width: 780px; padding: 24px; border: 1px solid var(--ydt-border); border-radius: 8px; background: var(--ydt-surface); }.public-enrollment h3, .enrollment-form h3, .enrollment-details h3, .review-form h3 { margin: 0; color: var(--ydt-ink); }.public-enrollment p { max-width: 620px; margin: 10px 0 20px; color: var(--ydt-muted); }.section-actions, .rating-row { display: flex; flex-wrap: wrap; gap: 12px; } button { min-height: 40px; padding: 0 16px; border-radius: 6px; cursor: pointer; font: inherit; font-weight: 700; } button:focus-visible { outline: 3px solid var(--ydt-blue); outline-offset: 3px; }.primary-action { border: 1px solid var(--ydt-navy); background: var(--ydt-navy); color: #fff; }.secondary-action { border: 1px solid var(--ydt-blue); background: #fff; color: var(--ydt-blue); }.form-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; margin: 20px 0; }.form-grid label, .rating-row label { display: grid; gap: 6px; color: var(--ydt-text-secondary); font-size: 13px; font-weight: 700; }.form-grid :deep(.el-input), .form-grid :deep(.el-select) { width: 100%; }.form-error { margin: 0 0 12px; color: var(--ydt-danger); }.text-button { min-height: 24px; padding: 0; border: 0; background: transparent; color: var(--ydt-blue); font-size: 12px; }.enrollment-details { padding-bottom: 18px; border-bottom: 1px solid var(--ydt-border); }.enrollment-details p { margin: 7px 0 0; color: var(--ydt-text-secondary); }.review-form { padding-top: 20px; }.rating-row { margin: 16px 0; }.review-complete { margin-top: 18px; color: #168468; font-weight: 700; }
  .state-loading, .state-error { max-width: 780px; padding: 24px; border: 1px solid var(--ydt-border); border-radius: 8px; background: var(--ydt-surface); }.state-error { color: var(--ydt-danger); }.state-skeleton { display: grid; gap: 10px; }.state-skeleton span { display: block; width: 100%; height: 14px; border-radius: 4px; background: var(--ydt-surface-muted); animation: ydt-skeleton-pulse 1.4s ease-in-out infinite; }.state-skeleton span:nth-child(2) { width: 82%; }.state-skeleton span:nth-child(3) { width: 58%; }.state-skeleton p { margin: 4px 0 0; color: var(--ydt-muted); }
  @keyframes ydt-skeleton-pulse { 0%, 100% { opacity: .55; } 50% { opacity: 1; } }
  @media (prefers-reduced-motion: reduce) { .state-skeleton span { animation: none; } }
  .public-school-block { margin-top: 22px; }
  .public-enrollment .public-school-caption { display: flex; align-items: baseline; gap: 6px; max-width: none; margin: 0; color: var(--ydt-muted); font-size: 12px; font-weight: 700; letter-spacing: .04em; }
  .public-enrollment .public-school-caption strong { color: var(--ydt-blue); font-size: 14px; font-weight: 800; }
  .public-school-list { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; margin: 12px 0 0; padding: 0; list-style: none; }
  .public-school-card { display: grid; grid-template-columns: 40px minmax(0, 1fr); gap: 12px; align-items: start; padding: 14px 16px; border: 1px solid var(--ydt-border); border-radius: 8px; background: var(--ydt-surface); transition: border-color .18s ease, box-shadow .18s ease; }
  .public-school-card:hover { border-color: var(--ydt-blue); box-shadow: 0 6px 18px rgba(15, 23, 42, .07); }
  .school-badge { display: grid; place-items: center; width: 40px; height: 40px; border-radius: 8px; background: var(--ydt-navy); color: #fff; font-size: 17px; font-weight: 800; }
  .school-body { min-width: 0; }
  .school-name { display: block; color: var(--ydt-navy); font-size: 15px; overflow-wrap: anywhere; }
  .public-enrollment .public-school-meta, .public-enrollment .public-school-address { max-width: none; margin: 6px 0 0; font-size: 12px; overflow-wrap: anywhere; }
  .public-enrollment .public-school-meta { color: var(--ydt-muted); }
  .public-enrollment .public-school-address { padding-left: 9px; border-left: 2px solid var(--ydt-border); color: var(--ydt-text-secondary); }
  .school-tags { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 8px; }
  .school-facts-toggle { display: inline-flex; align-items: center; gap: 6px; min-height: 28px; margin-top: 10px; padding: 0; border: 0; border-radius: 4px; background: transparent; color: var(--ydt-blue); font-size: 12px; font-weight: 700; }
  .school-facts-toggle:focus-visible { outline: 3px solid var(--ydt-blue); outline-offset: 2px; }
  .school-facts-caret { font-size: 10px; line-height: 1; }
  .school-tag { padding: 3px 9px; border: 1px solid var(--ydt-border); border-radius: 999px; background: var(--ydt-page); color: var(--ydt-text-secondary); font-size: 12px; font-weight: 700; }
  .school-tag-price { border-color: #f5dfad; background: #fffaf0; color: #a16207; }
  .public-school-pagination { display: flex; align-items: center; justify-content: center; gap: 6px; margin-top: 18px; padding-top: 14px; border-top: 1px solid #eef2f5; }
  .public-school-pagination button { min-width: 32px; min-height: 32px; height: 32px; padding: 0 9px; border: 1px solid var(--ydt-border); border-radius: 6px; background: var(--ydt-surface); color: var(--ydt-text-secondary); font-size: 13px; font-weight: 700; }
  .public-school-pagination button:hover { border-color: var(--ydt-blue); color: var(--ydt-blue); background: #f3f7ff; }
  .public-school-pagination button[aria-current="page"] { border-color: var(--ydt-navy); background: var(--ydt-navy); color: #fff; }
  .public-school-pagination button:focus-visible { outline: 3px solid var(--ydt-blue); outline-offset: 2px; }
  @media (max-width: 640px) { .form-grid { grid-template-columns: 1fr; } .public-enrollment, .enrollment-form, .enrolled-state { padding: 18px; } .public-school-list { grid-template-columns: 1fr; } }
  @media (prefers-reduced-motion: reduce) { .public-school-card { transition: none; } }
</style>
