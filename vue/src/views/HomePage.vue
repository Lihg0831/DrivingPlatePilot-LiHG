<template>
  <div class="home-page">
    <header class="site-header">
      <div class="header-inner">
        <button class="brand" type="button" aria-label="返回首页" @click="scrollTo('top')"><span class="brand-mark"><BrandMark :size="20" /></span><span>驾考一点通</span></button>
        <nav class="site-nav" aria-label="首页导航">
          <button type="button" @click="scrollTo('top')">首页</button>
          <button type="button" @click="scrollTo('flow')">学车流程</button>
          <button type="button" @click="scrollTo('exam')">模拟考试</button>
          <button type="button" @click="scrollTo('ai')">AI 助手</button>
          <button type="button" @click="scrollTo('schools')">驾校榜单</button>
          <button type="button" @click="scrollTo('enroll')">{{ isStudent() ? '我的报名' : '报名入口' }}</button>
        </nav>
        <div class="header-actions">
          <template v-if="!store.token">
            <button type="button" class="quiet-action" @click="goLogin">登录</button>
            <button type="button" class="small-primary" @click="goRegister">注册</button>
            <button type="button" class="quiet-action school-entry" @click="goSchoolRegister">驾校入驻</button>
          </template>
          <template v-else>
            <span class="identity">{{ persona.displayName }} · {{ roleLabel }}</span>
            <button type="button" class="small-primary" @click="goWorkspace">工作台</button>
            <button type="button" class="quiet-action" @click="logout">退出</button>
          </template>
        </div>
      </div>
    </header>

    <main id="top" class="page-content">
      <HomeHero
        :persona="persona"
        :stats="stats"
        :stats-loading="statsLoading"
        :student-enrollment-loading="heroStudentEnrollmentLoading"
        :student-enrollment-error="studentState.enrollment.error"
        :student-wrong-book-loading="heroStudentWrongBookLoading"
        :student-wrong-book-error="studentState.wrongBook.error"
        :retry-wrong-book="loadWrongBook"
        :student-records-loading="heroStudentRecordsLoading"
        :student-records-error="studentState.records.error"
        :retry-records="loadRecords"
        @start-practice="startPractice"
        @find-school="findSchool"
        @open-workspace="openWorkspace"
        @open-ai="openAi"
      />
      <LearningFlowSection :persona="persona" />
      <ExamHub ref="examHub" :persona="persona" :identity-key="examIdentityKey" @open-practice="openPractice" @start-practice="startExam" @open-simulation="openSimulation" @start-simulation="startExam" />
      <div v-if="focusedExam" data-testid="focused-exam" class="focused-exam-state" :data-mode="focusedExam.mode" :data-subject="focusedExam.subject" aria-live="polite">已选择{{ focusedExam.mode === 'WRONG_BOOK' ? '错题' : '模拟' }}模式</div>
      <HomeAiSection :role-label="aiRoleLabel" :description="aiDescription" :prompts="aiPrompts" />
      <SchoolDiscoverySection
        :school-rank="publicState.schoolRank.items"
        :coach-rank="publicState.coachRank.items"
        :reviews="publicState.reviews.items"
        :review-rotation-interval-ms="1250"
        :school-loading="publicState.schoolRank.loading"
        :coach-loading="publicState.coachRank.loading"
        :review-loading="publicState.reviews.loading"
        :school-error="publicState.schoolRank.error"
        :coach-error="publicState.coachRank.error"
        :review-error="publicState.reviews.error"
        :retry-schools="loadSchoolRank"
        :retry-coaches="loadCoachRank"
         :retry-reviews="loadReviews"
         :retry-school-detail="retrySchoolDetail"
         :school-detail="schoolDetail"
        :detail-visible="detailVisible"
        :detail-loading="detailLoading"
        :detail-error="detailError"
        @open-school="openSchool"
        @close-detail="detailVisible = false"
      />
      <EnrollmentSection
        :persona="persona"
        :enrollment="enrollment"
        :schools="publicState.schools"
        :coaches="coachState.items"
        :coach-loading="coachState.loading"
        :coach-error="coachState.error"
        :student-loading="studentLoading"
        :student-error="studentState.enrollment.error"
        :retry-student="retryStudentEnrollment"
        :retry-schools="loadSchools"
        :submitting="enrollSubmitting"
        :review-submitting="reviewSubmitting"
        :identity-reset-key="identityResetKey"
        :submit-enrollment="submitEnrollment"
        :load-coaches="loadCoaches"
        :submit-review="submitReview"
        @login="goLogin"
        @find-school="findSchool"
      />
    </main>

    <footer class="site-footer"><span>驾考一点通</span><span>公开信息仅供选择参考，具体培训安排以驾校通知为准。</span></footer>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, unref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import BrandMark from '@/components/BrandMark.vue'
import HomeHero from '@/components/home/HomeHero.vue'
import LearningFlowSection from '@/components/home/LearningFlowSection.vue'
import ExamHub from '@/components/home/ExamHub.vue'
import HomeAiSection from '@/components/home/HomeAiSection.vue'
import SchoolDiscoverySection from '@/components/home/SchoolDiscoverySection.vue'
import EnrollmentSection from '@/components/home/EnrollmentSection.vue'
import { useUserStore } from '@/stores/user'
import {
  coachesPublicBySchool,
  coachesPublicRankings,
  mockRecords,
  reviewsPublicRecent,
  schoolPublicDetail,
  schoolsPublic,
  schoolsPublicRankings,
  studentEnroll,
  studentEnrollment,
  studentReview,
  wrongBookPage,
} from '@/api/biz'
import { defaultWorkspacePath } from '@/router'
import { buildHomePersona, buildPublicStats } from '@/features/home/homeData'

const router = useRouter()
const route = useRoute()
const store = useUserStore()
const examHub = ref(null)
const enrollment = ref(null)
const wrongBook = ref(null)
const latestExam = ref(null)
const studentState = reactive({
  enrollment: { loading: false, error: '', loaded: false },
  wrongBook: { loading: false, error: '', loaded: false },
  records: { loading: false, error: '', loaded: false },
})
const studentLoading = computed(() => studentState.enrollment.loading)
const heroStudentEnrollmentLoading = computed(() => {
  return isStudent() && !studentState.enrollment.loaded && !studentState.enrollment.error
})
const heroStudentWrongBookLoading = computed(() => {
  return isStudent() && !studentState.wrongBook.loaded && !studentState.wrongBook.error
})
const heroStudentRecordsLoading = computed(() => {
  return isStudent() && !studentState.records.loaded && !studentState.records.error
})
const focusedExam = ref(null)
const schoolDetail = ref(null)
const detailSchoolId = ref(null)
const detailVisible = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
const enrollSubmitting = ref(false)
const reviewSubmitting = ref(false)
const coachState = reactive({ items: [], loading: false, error: '' })
const publicState = reactive({
  schools: { items: [], loading: true, error: '' },
  schoolRank: { items: [], loading: true, error: '' },
  coachRank: { items: [], loading: true, error: '' },
  reviews: { items: [], loading: true, error: '' },
})
const publicRequestIds = { schools: 0, schoolRank: 0, coachRank: 0, reviews: 0 }
const studentRequestIds = { enrollment: 0, wrongBook: 0, records: 0 }
let detailRequestId = 0
let coachRequestId = 0
let identityEpoch = 0
let mounted = true
let identityReady = false
let lastStudentLoadSignature = ''
let profileRequestId = 0
let profileContext = null
let enrollmentSubmitId = 0
let activeEnrollmentSubmit = null
let reviewSubmitId = 0
let activeReviewSubmit = null
const identityResetKey = ref(0)
let suppressIdentityWatch = false
let acceptedIdentity = { ...captureIdentity(), isStudent: isStudent() }

const persona = computed(() => buildHomePersona({ token: store.token, user: store.user, enrollment: enrollment.value, wrongBook: wrongBook.value, latestExam: latestExam.value }))
const roleCode = computed(() => store.user?.roleCode || 'GUEST')
const roleLabel = computed(() => ({ GUEST: '游客', STUDENT: '学员', COACH: '教练', SCHOOL: '驾校', ADMIN: '管理员' })[roleCode.value] || '用户')
const aiRoleLabel = computed(() => roleLabel.value)
const aiDescription = computed(() => ({
  GUEST: '可咨询公开驾考知识、报名流程和公开服务信息，不读取任何个人数据。',
  STUDENT: '围绕本人学习进度、错题和考试准备提供建议。',
  COACH: '围绕当前驾校和负责学员范围提供教学建议。',
  SCHOOL: '围绕本驾校培训运营提供建议。',
  ADMIN: '围绕平台规则、公开运营统计和系统治理提供建议。',
})[roleCode.value] || '可咨询公开驾考知识、报名流程和公开服务信息。')
const aiPrompts = computed(() => ({
  GUEST: ['科目一交通标志怎么记？', '报名驾校需要哪些材料？', '科目四考试重点有哪些？', '如何选择驾校？'],
  STUDENT: ['根据我的学习阶段安排复习？', '考试前如何快速复习？', '科目二练车如何安排？', '预约练车一般提前多久？'],
  COACH: ['如何为学员安排科目二训练？', '如何识别学员的理论薄弱点？'],
  SCHOOL: ['如何提升学员理论通过率？', '驾校培训流程如何优化？'],
  ADMIN: ['平台如何设计驾考业务权限？', '如何排查考试数据异常？'],
})[roleCode.value] || [])
const stats = computed(() => buildPublicStats({ schools: publicState.schools.items, coachRank: publicState.coachRank.items, reviews: publicState.reviews.items }))
const statsLoading = computed(() => publicState.schools.loading || publicState.schoolRank.loading || publicState.coachRank.loading || publicState.reviews.loading)

function storeValue(value) { return unref(value) }
function currentToken() { return storeValue(store.token) }
function currentUser() { return storeValue(store.user) }
function currentStudentFlag() { return Boolean(storeValue(store.isStudent)) }
function userSignature(user = currentUser()) {
  if (!user) return ''
  return ['id', 'userId', 'username', 'nickname', 'roleCode'].map((key) => `${key}:${user[key] ?? ''}`).join('|')
}
function identitySignature() {
  const user = currentUser()
  return `${currentToken() || ''}::${userSignature(user)}::${isStudent() ? 'STUDENT' : 'OTHER'}`
}
const examIdentityKey = computed(() => identitySignature())
function captureIdentity() {
  return { token: currentToken(), user: currentUser(), signature: identitySignature(), isStudent: isStudent() }
}
function isStudent() {
  const user = currentUser()
  return Boolean(currentToken() && (user?.roleCode === 'STUDENT' || currentStudentFlag()))
}
function normalizeList(value) {
  if (Array.isArray(value)) return value
  if (Array.isArray(value?.records)) return value.records
  if (Array.isArray(value?.list)) return value.list
  return []
}
function errorMessage(error) { return error?.message || '暂时无法加载，请稍后重试' }
async function loadPublicState(key, request) {
  const state = publicState[key]
  const requestId = ++publicRequestIds[key]
  state.loading = true
  state.error = ''
  try {
    const items = normalizeList(await request())
    if (requestId === publicRequestIds[key]) state.items = items
  } catch (error) {
    if (requestId === publicRequestIds[key]) { state.items = []; state.error = errorMessage(error) }
  } finally {
    if (requestId === publicRequestIds[key]) state.loading = false
  }
}
function loadSchools() { return loadPublicState('schools', schoolsPublic) }
function loadSchoolRank() { return loadPublicState('schoolRank', schoolsPublicRankings) }
function loadCoachRank() { return loadPublicState('coachRank', coachesPublicRankings) }
function loadReviews() { return loadPublicState('reviews', () => reviewsPublicRecent(15)) }
function recordsFrom(value) { return normalizeList(value) }
async function loadStudentState() {
  if (!isStudent()) return
  await Promise.allSettled([loadEnrollment(), loadWrongBook(), loadRecords()])
}
function captureStudentRequest(key) {
  return {
    requestId: ++studentRequestIds[key],
    epoch: identityEpoch,
    token: currentToken(),
    signature: identitySignature(),
  }
}
function isCurrentStudentRequest(key, context) {
  return mounted && context.epoch === identityEpoch && context.requestId === studentRequestIds[key] && isStudent() && currentToken() === context.token && identitySignature() === context.signature
}
async function loadEnrollment() {
  if (!isStudent()) return
  const context = captureStudentRequest('enrollment')
  const state = studentState.enrollment
  state.loading = true
  state.error = ''
  state.loaded = false
  try {
    const result = await studentEnrollment()
    if (isCurrentStudentRequest('enrollment', context)) { enrollment.value = result || { enrolled: false }; state.loaded = true }
  } catch (error) {
    if (isCurrentStudentRequest('enrollment', context)) { enrollment.value = null; state.error = errorMessage(error) }
  } finally {
    if (isCurrentStudentRequest('enrollment', context)) state.loading = false
  }
}
async function loadWrongBook() {
  if (!isStudent()) return
  const context = captureStudentRequest('wrongBook')
  const state = studentState.wrongBook
  state.loading = true
  state.error = ''
  state.loaded = false
  try {
    const result = await wrongBookPage({ current: 1, size: 1 })
    if (isCurrentStudentRequest('wrongBook', context)) { wrongBook.value = result; state.loaded = true }
  } catch (error) {
    if (isCurrentStudentRequest('wrongBook', context)) { wrongBook.value = null; state.error = errorMessage(error) }
  } finally {
    if (isCurrentStudentRequest('wrongBook', context)) state.loading = false
  }
}
async function loadRecords() {
  if (!isStudent()) return
  const context = captureStudentRequest('records')
  const state = studentState.records
  state.loading = true
  state.error = ''
  state.loaded = false
  try {
    const result = recordsFrom(await mockRecords({ current: 1, size: 1 }))[0] || null
    if (isCurrentStudentRequest('records', context)) { latestExam.value = result; state.loaded = true }
  } catch (error) {
    if (isCurrentStudentRequest('records', context)) { latestExam.value = null; state.error = errorMessage(error) }
  } finally {
    if (isCurrentStudentRequest('records', context)) state.loading = false
  }
}
async function retryStudentEnrollment() {
  if (!isStudent()) return
  await loadEnrollment()
}
async function restoreIdentity() {
  if (!currentToken() || currentUser()) return true
  const context = { requestId: ++profileRequestId, epoch: identityEpoch, token: currentToken(), signature: identitySignature(), replacementSnapshot: null, invalidated: false, profileSettled: false }
  profileContext = context
  try {
    await store.loadProfile()
  } catch { /* clear the invalid session below */ }
  context.profileSettled = true

  const current = captureIdentity()
  const invalidated = context.invalidated || context.requestId !== profileRequestId || context.epoch !== identityEpoch || current.token !== context.token
  if (invalidated) {
    suppressIdentityWatch = true
    try {
      if (!current.token) {
        store.user = null
        if (!('$id' in store) && 'isStudent' in store) store.isStudent = false
      } else if (context.replacementSnapshot?.token === current.token) {
        store.user = context.replacementSnapshot.user
        if (!('$id' in store) && 'isStudent' in store) store.isStudent = context.replacementSnapshot.isStudent
      }
    } finally {
      suppressIdentityWatch = false
      acceptedIdentity = captureIdentity()
    }
    if (profileContext === context) profileContext = null
    return Boolean(currentToken() && currentUser())
  }

  if (mounted && current.user && current.token === context.token) {
    acceptedIdentity = current
    if (profileContext === context) profileContext = null
    return true
  }

  const stillCurrent = mounted && context.requestId === profileRequestId && context.epoch === identityEpoch && current.token === context.token
  if (stillCurrent) store.clearAuth()
  if (profileContext === context) profileContext = null
  return false
}
function scrollTo(id) {
  const element = document.getElementById(id)
  if (!element?.scrollIntoView) return
  const reducedMotion = typeof window !== 'undefined' && typeof window.matchMedia === 'function' && window.matchMedia('(prefers-reduced-motion: reduce)').matches
  element.scrollIntoView({ behavior: reducedMotion ? 'auto' : 'smooth', block: 'start' })
}
function startPractice(payload) { scrollTo('exam'); examHub.value?.openPractice(payload?.subject || 1, payload) }
function saveExam(payload) { focusedExam.value = payload }
function openPractice(payload) { saveExam(payload); scrollTo('exam') }
function startExam(payload) { saveExam(payload); scrollTo('exam') }
function openSimulation(payload) { saveExam(payload); scrollTo('exam') }
function findSchool() { scrollTo('schools') }
function openAi() { scrollTo('ai') }
function openWorkspace() { store.token ? goWorkspace() : goLogin() }
function goLogin() { router.push({ path: '/login', query: { redirect: '/' } }) }
function goRegister() { router.push('/register') }
function goSchoolRegister() { router.push('/register/school') }
function goWorkspace() { router.push(defaultWorkspacePath(store.user?.roleCode)) }
function logout() { identityEpoch += 1; resetPrivateState(); store.clearAuth(); enrollment.value = null; wrongBook.value = null; latestExam.value = null; Object.values(studentState).forEach((state) => { state.loading = false; state.error = ''; state.loaded = false }) }
async function loadSchoolDetail(id) {
  const requestId = ++detailRequestId
  detailLoading.value = true; detailError.value = ''
  try {
    const detail = await schoolPublicDetail(id)
    if (requestId === detailRequestId && detailSchoolId.value === id) schoolDetail.value = detail
  } catch (error) {
    if (requestId === detailRequestId && detailSchoolId.value === id) { schoolDetail.value = null; detailError.value = errorMessage(error) }
  } finally {
    if (requestId === detailRequestId && detailSchoolId.value === id) detailLoading.value = false
  }
}
async function openSchool(id) {
  detailSchoolId.value = id; detailVisible.value = true
  await loadSchoolDetail(id)
}
async function retrySchoolDetail() {
  if (detailSchoolId.value == null) return
  await loadSchoolDetail(detailSchoolId.value)
}
async function loadCoaches(schoolId) {
  const requestId = ++coachRequestId
  coachState.items = []; coachState.error = ''
  if (!schoolId) { coachState.loading = false; return }
  coachState.loading = true
  try {
    const items = normalizeList(await coachesPublicBySchool(schoolId))
    if (requestId === coachRequestId) coachState.items = items
  } catch (error) {
    if (requestId === coachRequestId) coachState.error = errorMessage(error)
  } finally {
    if (requestId === coachRequestId) coachState.loading = false
  }
}
async function submitEnrollment(payload) {
  if (enrollSubmitting.value) return
  const context = { requestId: ++enrollmentSubmitId, epoch: identityEpoch, token: currentToken(), signature: identitySignature() }
  activeEnrollmentSubmit = context
  enrollSubmitting.value = true
  try {
    const result = await studentEnroll(payload)
    const current = mounted && context.requestId === enrollmentSubmitId && context.epoch === identityEpoch && currentToken() === context.token && identitySignature() === context.signature
    if (!current) return
    if (result?.token && store.setAuth) {
      store.setAuth(result.token, result.user)
      await nextTick()
    } else if (await restoreIdentity()) {
      await loadStudentState()
    }
  } finally {
    if (mounted && activeEnrollmentSubmit === context) {
      enrollSubmitting.value = false
      activeEnrollmentSubmit = null
    }
  }
}
async function submitReview(payload) {
  if (reviewSubmitting.value) return
  const context = { requestId: ++reviewSubmitId, epoch: identityEpoch, token: currentToken(), signature: identitySignature() }
  activeReviewSubmit = context
  reviewSubmitting.value = true
  try {
    await studentReview(payload)
    const current = mounted && context.requestId === reviewSubmitId && context.epoch === identityEpoch && currentToken() === context.token && identitySignature() === context.signature
    if (!current) return
    await loadStudentState()
    if (!(mounted && context.requestId === reviewSubmitId && context.epoch === identityEpoch && currentToken() === context.token && identitySignature() === context.signature)) return
    await loadReviews()
  } finally {
    if (mounted && activeReviewSubmit === context) {
      reviewSubmitting.value = false
      activeReviewSubmit = null
    }
  }
}

function resetPrivateState() {
  Object.keys(studentRequestIds).forEach((key) => { studentRequestIds[key] += 1 })
  enrollmentSubmitId += 1
  reviewSubmitId += 1
  activeEnrollmentSubmit = null
  activeReviewSubmit = null
  enrollSubmitting.value = false
  reviewSubmitting.value = false
  identityResetKey.value += 1
  enrollment.value = null; wrongBook.value = null; latestExam.value = null
  Object.values(studentState).forEach((state) => { state.loading = false; state.error = ''; state.loaded = false })
}

const stopIdentityWatch = watch(identitySignature, (signature) => {
  if (suppressIdentityWatch) {
    acceptedIdentity = captureIdentity()
    return
  }
  const next = captureIdentity()
  if (signature === acceptedIdentity.signature) return
  if (profileContext?.profileSettled) {
    const replacement = profileContext.replacementSnapshot
    if (replacement && (next.token !== replacement.token || userSignature(next.user) !== userSignature(replacement.user))) return
  }
  if (profileContext && !profileContext.profileSettled) {
    const replacement = profileContext.replacementSnapshot
    if (!replacement || next.token !== replacement.token || (!replacement.user && next.user)) {
      profileContext.replacementSnapshot = next
      profileContext.invalidated = true
    }
  }
  acceptedIdentity = next
  identityEpoch += 1
  profileRequestId += 1
  lastStudentLoadSignature = ''
  resetPrivateState()
  if (identityReady && isStudent() && lastStudentLoadSignature !== next.signature) {
    lastStudentLoadSignature = next.signature
    void loadStudentState()
  }
})

onMounted(async () => {
  const publicLoad = Promise.all([loadSchools(), loadSchoolRank(), loadCoachRank(), loadReviews()])
  const restored = await restoreIdentity()
  identityReady = true
  const restoredIdentity = captureIdentity()
  const studentLoad = restored && restoredIdentity.user && isStudent() ? (() => { lastStudentLoadSignature = restoredIdentity.signature; return loadStudentState() })() : null
  await publicLoad
  if (studentLoad) await studentLoad
  await nextTick()
  if (route.query.scroll === 'enroll') scrollTo('enroll')
})
onBeforeUnmount(() => { mounted = false; identityEpoch += 1; stopIdentityWatch() })
</script>

<style scoped>
.home-page { min-height: 100vh; background: var(--ydt-page); color: var(--ydt-ink); }.site-header { position: sticky; z-index: 10; top: 0; border-bottom: 1px solid rgba(219, 229, 237, .92); background: rgba(244, 247, 250, .96); backdrop-filter: blur(10px); }.header-inner, .page-content, .site-footer { width: min(1180px, calc(100% - 40px)); margin: 0 auto; }.header-inner { display: flex; align-items: center; gap: 26px; min-height: 68px; }.brand { display: inline-flex; align-items: center; flex: none; gap: 9px; padding: 0; border: 0; background: transparent; color: var(--ydt-navy); cursor: pointer; font: inherit; font-weight: 800; }.brand-mark { display: grid; place-items: center; width: 30px; height: 30px; border-radius: 6px; background: var(--ydt-navy); color: #fff; }.site-nav { display: flex; flex: 1; gap: 3px; min-width: 0; overflow-x: auto; scrollbar-width: none; }.site-nav::-webkit-scrollbar { display: none; }.site-nav button, .quiet-action { min-height: 34px; padding: 0 9px; border: 0; background: transparent; color: var(--ydt-text-secondary); cursor: pointer; font: inherit; font-size: 13px; white-space: nowrap; }.site-nav button:hover, .quiet-action:hover { color: var(--ydt-blue); }.header-actions { display: flex; align-items: center; flex: none; gap: 8px; }.small-primary { min-height: 36px; padding: 0 13px; border: 1px solid var(--ydt-navy); border-radius: 6px; background: var(--ydt-navy); color: #fff; cursor: pointer; font: inherit; font-size: 13px; font-weight: 700; }.identity { max-width: 150px; overflow: hidden; color: var(--ydt-text-secondary); font-size: 12px; text-overflow: ellipsis; white-space: nowrap; }.page-content { padding-bottom: 40px; }.site-footer { display: flex; justify-content: space-between; gap: 16px; padding: 26px 0 36px; border-top: 1px solid var(--ydt-border); color: var(--ydt-muted); font-size: 12px; }.site-nav button:focus-visible, .brand:focus-visible, .header-actions button:focus-visible { outline: 3px solid var(--ydt-blue); outline-offset: 3px; }
@media (max-width: 760px) { .header-inner, .page-content, .site-footer { width: min(100% - 24px, 620px); }.header-inner { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 8px; padding: 8px 0; }.site-nav { grid-column: 1 / -1; grid-row: 2; }.header-actions { grid-column: 2; grid-row: 1; }.school-entry, .identity { display: none; }.site-footer { display: grid; } }
@media (prefers-reduced-motion: reduce) { .site-header { backdrop-filter: none; } * { scroll-behavior: auto !important; } }
</style>
