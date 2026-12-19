<template>
  <div ref="homeRootRef" class="home-page">
    <a href="#top" class="skip-link">跳到主要内容</a>

    <header :class="['site-header', { 'is-scrolled': scrolled }]">
      <div class="header-inner">
        <button class="brand" type="button" aria-label="返回首页" @click="scrollTo('top')">
          <span class="brand-mark"><BrandMark :size="19" /></span>
          <span class="brand-copy">
            <span class="brand-name">驾考一点通</span>
            <span class="brand-tag" aria-hidden="true">AI 驾培</span>
          </span>
        </button>

        <nav class="site-nav" aria-label="首页导航">
          <button
            type="button"
            :class="{ 'is-active': activeSection === 'top' }"
            :aria-current="activeSection === 'top' ? 'location' : undefined"
            @click="scrollTo('top')"
          >首页</button>
          <button
            type="button"
            :class="{ 'is-active': activeSection === 'flow' }"
            :aria-current="activeSection === 'flow' ? 'location' : undefined"
            @click="scrollTo('flow')"
          >学车流程</button>
          <button
            type="button"
            :class="{ 'is-active': activeSection === 'exam' }"
            :aria-current="activeSection === 'exam' ? 'location' : undefined"
            @click="scrollTo('exam')"
          >模拟考试</button>
          <button
            type="button"
            :class="['nav-ai-link', { 'is-active': activeSection === 'ai' }]"
            :aria-current="activeSection === 'ai' ? 'location' : undefined"
            @click="scrollTo('ai')"
          >AI 助手</button>
          <button
            type="button"
            :class="{ 'is-active': activeSection === 'schools' }"
            :aria-current="activeSection === 'schools' ? 'location' : undefined"
            @click="scrollTo('schools')"
          >驾校榜单</button>
          <button
            type="button"
            :class="{ 'is-active': activeSection === 'enroll' }"
            :aria-current="activeSection === 'enroll' ? 'location' : undefined"
            @click="scrollTo('enroll')"
          >{{ isStudent() ? '我的报名' : '报名入口' }}</button>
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

    <main id="top" class="page-content" tabindex="-1">
      <div class="hero-band">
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
      </div>

      <div class="lane-divider" aria-hidden="true">
        <span class="lane-dash"></span>
      </div>

      <div class="flow-exam-band" data-reveal>
        <LearningFlowSection :persona="persona" />
        <div class="exam-column">
          <ExamHub
            ref="examHub"
            :persona="persona"
            :identity-key="examIdentityKey"
            @open-practice="openPractice"
            @start-practice="startExam"
            @open-simulation="openSimulation"
            @start-simulation="startExam"
          />
          <div
            v-if="focusedExam"
            data-testid="focused-exam"
            class="focused-exam-state"
            :data-mode="focusedExam.mode"
            :data-subject="focusedExam.subject"
            aria-live="polite"
          >已选择{{ focusedExam.mode === 'WRONG_BOOK' ? '错题' : '模拟' }}模式</div>
        </div>
      </div>

      <div class="ai-band" data-reveal>
        <HomeAiSection
          :role-label="aiRoleLabel"
          :description="aiDescription"
          :prompts="aiPrompts"
          :authenticated="Boolean(store.token)"
          @register-student="goRegister"
          @register-coach="goCoachRegister"
          @register-school="goSchoolRegister"
          @open-workspace="openWorkspace"
        />
      </div>

      <div class="discovery-band" data-reveal>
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
      </div>

      <div class="enroll-band" data-reveal>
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
          @register-school="goSchoolRegister"
          @register-coach="goCoachRegister"
          @open-ai="openAi"
        />
      </div>
    </main>

    <footer class="site-footer">
      <div class="footer-brand">
        <span class="footer-mark" aria-hidden="true"><BrandMark :size="16" /></span>
        <span class="footer-title">驾考一点通</span>
      </div>
      <div class="footer-links">
        <button type="button" class="footer-link" @click="scrollTo('exam')">模拟考试</button>
        <button type="button" class="footer-link" @click="scrollTo('ai')">AI 助手</button>
        <button type="button" class="footer-link" @click="goCoachRegister">教练注册</button>
        <button type="button" class="footer-link" @click="goSchoolRegister">驾校入驻</button>
      </div>
      <span class="footer-note">公开信息仅供选择参考，具体培训安排以驾校通知为准。</span>
    </footer>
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
import { useHomeMotion } from '@/features/home/useHomeMotion'
import { useWorkspacePortal } from '@/features/portal/useWorkspacePortal'

const router = useRouter()
const route = useRoute()
const store = useUserStore()
const homeRootRef = ref(null)
const examHub = ref(null)
const { activeSection, scrolled, setActiveSection } = useHomeMotion(homeRootRef)
const { launchWorkspace } = useWorkspacePortal()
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
  const reducedMotion = typeof window !== 'undefined' && typeof window.matchMedia === 'function' && window.matchMedia('(prefers-reduced-motion: reduce)').matches
  setActiveSection(id, { lockMs: reducedMotion ? 0 : 900 })
  const element = document.getElementById(id)
  if (!element?.scrollIntoView) return
  element.scrollIntoView({ behavior: reducedMotion ? 'auto' : 'smooth', block: 'start' })
}
function startPractice(payload) { scrollTo('exam'); examHub.value?.openPractice(payload?.subject || 1, payload) }
function saveExam(payload) { focusedExam.value = payload }
function openPractice(payload) { saveExam(payload); scrollTo('exam') }
function startExam(payload) { saveExam(payload); scrollTo('exam') }
function openSimulation(payload) { saveExam(payload); scrollTo('exam') }
function findSchool() { scrollTo('schools') }
function openAi() { scrollTo('ai') }
function openWorkspace(event) { store.token ? goWorkspace(event) : goLogin() }
function goLogin() { router.push({ path: '/login', query: { redirect: '/' } }) }
function goRegister() { router.push('/register') }
function goCoachRegister() { router.push('/register/coach') }
function goSchoolRegister() { router.push('/register/school') }
function goWorkspace(event) {
  return launchWorkspace({
    event,
    roleCode: store.user?.roleCode,
    targetPath: defaultWorkspacePath(store.user?.roleCode),
    router,
    authenticated: Boolean(store.token),
  })
}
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
.home-page {
  --hp-canvas: #faf7f0;
  --hp-canvas-deep: #f2ece0;
  --hp-surface: #fffdf9;
  --hp-surface-soft: #f5efe2;
  --hp-ink: #17231e;
  --hp-ink-secondary: #485850;
  --hp-ink-muted: #62716a;
  --hp-border: #e2d9c8;
  --hp-border-strong: #cfc3ad;
  --hp-green: #0e6b4b;
  --hp-green-vivid: #158f64;
  --hp-green-tint: #eaf7f1;
  --hp-green-line: #b5dfcc;
  --hp-amber: #f5b027;
  --hp-amber-text: #8a5600;
  --hp-amber-tint: #fff6df;
  --hp-amber-line: #f0d188;
  --hp-coral: #e45e32;
  --hp-coral-tint: #fff1eb;
  --hp-coral-line: #f8c6b4;
  --hp-asphalt: #14241e;
  --hp-asphalt-soft: #1d332b;
  --hp-danger: #c94a4a;
  --hp-shadow-sm: 0 2px 10px rgba(23, 35, 30, 0.045);
  --hp-shadow-md: 0 14px 36px rgba(23, 35, 30, 0.08);
  --hp-shadow-lg: 0 22px 54px rgba(14, 107, 75, 0.14);
  --hp-ease: cubic-bezier(0.22, 1, 0.36, 1);

  position: relative;
  min-block-size: 100dvh;
  background-color: var(--hp-canvas);
  background-image:
    radial-gradient(circle at 12% 4%, rgba(245, 176, 39, 0.12), transparent 34%),
    radial-gradient(circle at 88% 8%, rgba(21, 143, 100, 0.11), transparent 38%),
    radial-gradient(rgba(23, 35, 30, 0.045) 1px, transparent 1px);
  background-size: 100% 720px, 100% 720px, 26px 26px;
  background-repeat: no-repeat, no-repeat, repeat;
  color: var(--hp-ink);
  font-feature-settings: "tnum" 1;
}

.skip-link:where(:not(:focus-within, :active)) {
  position: absolute;
  clip-path: inset(50%);
  overflow: hidden;
  inline-size: 1px;
  block-size: 1px;
  margin: -1px;
  padding: 0;
  border: 0;
  white-space: nowrap;
}

.skip-link:focus-visible {
  position: fixed;
  z-index: 100;
  inset-block-start: 14px;
  inset-inline-start: 14px;
  padding: 10px 16px;
  border-radius: 10px;
  background: var(--hp-green);
  color: #fff;
  font-weight: 700;
  outline: 3px solid var(--hp-amber);
  outline-offset: 2px;
}

.site-header {
  position: sticky;
  z-index: 30;
  inset-block-start: 0;
  padding-block: 14px 6px;
  transition: padding-block 260ms var(--hp-ease);
}

.site-header.is-scrolled {
  padding-block: 10px 6px;
}

.header-inner {
  display: flex;
  align-items: center;
  gap: 20px;
  inline-size: min(1240px, calc(100% - 40px));
  min-block-size: 64px;
  margin-inline: auto;
  padding: 8px 14px 8px 16px;
  border: 1px solid rgba(226, 217, 200, 0.92);
  border-radius: 18px;
  background: rgba(255, 253, 249, 0.86);
  backdrop-filter: blur(14px);
  box-shadow: var(--hp-shadow-sm);
  transition: box-shadow 260ms var(--hp-ease), border-color 260ms var(--hp-ease), background-color 260ms var(--hp-ease);
}

.site-header.is-scrolled .header-inner {
  border-color: var(--hp-border-strong);
  background: rgba(255, 253, 249, 0.95);
  box-shadow: var(--hp-shadow-md);
}

.brand {
  display: inline-flex;
  align-items: center;
  flex: none;
  gap: 10px;
  padding: 2px 4px 2px 0;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: var(--hp-ink);
  cursor: pointer;
  font: inherit;
}

.brand-mark {
  display: grid;
  place-items: center;
  inline-size: 34px;
  block-size: 34px;
  border-radius: 10px;
  background: linear-gradient(145deg, var(--hp-green-vivid), var(--hp-green));
  color: #fff;
  box-shadow: 0 6px 14px rgba(14, 107, 75, 0.24);
  transition: transform 220ms var(--hp-ease);
}

.brand:hover .brand-mark {
  transform: translateY(-1px) rotate(-3deg);
}

.brand-copy {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.brand-name {
  font-size: 15px;
  font-weight: 800;
  letter-spacing: -0.01em;
}

.brand-tag {
  padding: 2px 7px;
  border: 1px solid var(--hp-amber-line);
  border-radius: 999px;
  background: var(--hp-amber-tint);
  color: var(--hp-amber-text);
  font-size: 11px;
  font-weight: 800;
  line-height: 1.4;
}

.site-nav {
  display: flex;
  flex: 1;
  align-items: center;
  justify-content: center;
  gap: 4px;
  min-inline-size: 0;
  overflow-x: auto;
  scrollbar-width: none;
}

.site-nav::-webkit-scrollbar {
  display: none;
}

.site-nav button {
  position: relative;
  min-block-size: 36px;
  padding: 0 13px;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--hp-ink-secondary);
  cursor: pointer;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  transition: color 200ms var(--hp-ease), background-color 200ms var(--hp-ease);
}

.site-nav button:hover {
  background: var(--hp-surface-soft);
  color: var(--hp-ink);
}

.site-nav button.is-active {
  background: var(--hp-green-tint);
  color: var(--hp-green);
  font-weight: 700;
}

.site-nav .nav-ai-link:not(.is-active) {
  color: var(--hp-green);
}

.header-actions {
  display: flex;
  align-items: center;
  flex: none;
  gap: 8px;
}

.quiet-action {
  min-block-size: 36px;
  padding: 0 11px;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: var(--hp-ink-secondary);
  cursor: pointer;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  transition: color 180ms var(--hp-ease), background-color 180ms var(--hp-ease), border-color 180ms var(--hp-ease);
}

.quiet-action:hover {
  background: var(--hp-surface-soft);
  color: var(--hp-ink);
}

.school-entry {
  padding: 0 13px;
  border: 1px solid var(--hp-green-line);
  border-radius: 999px;
  background: var(--hp-green-tint);
  color: var(--hp-green);
  font-weight: 700;
}

.school-entry:hover {
  border-color: var(--hp-green);
  background: var(--hp-green);
  color: #fff;
}

.small-primary {
  min-block-size: 36px;
  padding: 0 16px;
  border: 1px solid var(--hp-green);
  border-radius: 10px;
  background: var(--hp-green);
  color: #fff;
  cursor: pointer;
  font: inherit;
  font-size: 13px;
  font-weight: 700;
  white-space: nowrap;
  transition: background-color 180ms var(--hp-ease), border-color 180ms var(--hp-ease), transform 180ms var(--hp-ease);
}

.small-primary:hover {
  border-color: var(--hp-green-vivid);
  background: var(--hp-green-vivid);
  transform: translateY(-1px);
}

.identity {
  max-inline-size: 164px;
  padding: 4px 10px;
  overflow: hidden;
  border: 1px solid var(--hp-border);
  border-radius: 999px;
  background: var(--hp-surface-soft);
  color: var(--hp-ink-secondary);
  font-size: 12px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.site-nav button:focus-visible,
.brand:focus-visible,
.header-actions button:focus-visible,
.footer-link:focus-visible {
  outline: 3px solid var(--hp-green);
  outline-offset: 2px;
}

.page-content {
  inline-size: min(1240px, calc(100% - 40px));
  margin-inline: auto;
  padding-block-end: 84px;
}

.page-content:focus {
  outline: none;
}

.hero-band {
  padding-block: 18px 28px;
}

.lane-divider {
  display: flex;
  align-items: center;
  justify-content: center;
  padding-block: 18px 34px;
}

.lane-dash {
  display: block;
  inline-size: min(100%, 420px);
  block-size: 3px;
  border-radius: 999px;
  background-image: repeating-linear-gradient(
    to right,
    rgba(245, 176, 39, 0.72) 0 18px,
    transparent 18px 34px
  );
  opacity: 0.75;
}

.flow-exam-band {
  display: grid;
  grid-template-columns: minmax(0, 5fr) minmax(0, 7fr);
  gap: 28px;
  align-items: stretch;
  padding-block: 8px 20px;
}

.exam-column {
  display: flex;
  flex-direction: column;
  min-inline-size: 0;
}

.focused-exam-state {
  margin-block-start: 12px;
  align-self: flex-start;
  padding: 6px 12px;
  border: 1px solid var(--hp-green-line);
  border-radius: 999px;
  background: var(--hp-green-tint);
  color: var(--hp-green);
  font-size: 12px;
  font-weight: 700;
}

.ai-band {
  margin-block-start: 64px;
}

.discovery-band {
  margin-block-start: 72px;
}

.enroll-band {
  margin-block-start: 72px;
}

/* Progressive scroll-reveal: visible by default when JS or reduced-motion opts out */
.home-page.motion-ready [data-reveal] {
  opacity: 0;
  transform: translateY(22px);
  transition: opacity 640ms var(--hp-ease), transform 640ms var(--hp-ease);
}

.home-page.motion-ready [data-reveal].is-revealed {
  opacity: 1;
  transform: translateY(0);
}

.site-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 16px 24px;
  inline-size: min(1240px, calc(100% - 40px));
  margin-inline: auto;
  padding-block: 30px 44px;
  border-top: 1px solid var(--hp-border);
  color: var(--hp-ink-muted);
  font-size: 12px;
}

.footer-brand {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: var(--hp-ink);
  font-weight: 800;
}

.footer-mark {
  display: grid;
  place-items: center;
  inline-size: 26px;
  block-size: 26px;
  border-radius: 8px;
  background: var(--hp-green);
  color: #fff;
}

.footer-links {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
}

.footer-link {
  min-block-size: 28px;
  padding: 0 4px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--hp-ink-secondary);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  transition: color 180ms var(--hp-ease);
}

.footer-link:hover {
  color: var(--hp-green);
}

.footer-note {
  color: var(--hp-ink-muted);
}

@media (max-width: 1020px) {
  .flow-exam-band {
    grid-template-columns: 1fr;
    gap: 24px;
  }

  .ai-band,
  .discovery-band,
  .enroll-band {
    margin-block-start: 48px;
  }
}

@media (max-width: 760px) {
  .header-inner,
  .page-content,
  .site-footer {
    inline-size: min(100% - 24px, 640px);
  }

  .site-header {
    padding-block: 8px 4px;
  }

  .header-inner {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    gap: 8px;
    padding: 10px 12px;
    border-radius: 14px;
  }

  .brand-tag,
  .identity {
    display: none;
  }

  .site-nav {
    grid-column: 1 / -1;
    grid-row: 2;
    flex-wrap: wrap;
    justify-content: flex-start;
    overflow-x: visible;
    gap: 4px;
    padding-block-start: 6px;
    border-top: 1px solid rgba(226, 217, 200, 0.7);
  }

  .site-nav button {
    min-block-size: 32px;
    padding: 0 9px;
    font-size: 12px;
  }

  .header-actions {
    grid-column: 2;
    grid-row: 1;
    gap: 4px;
  }

  .school-entry {
    display: inline-flex;
    padding: 0 8px;
    font-size: 12px;
  }

  .page-content {
    padding-block-end: 56px;
  }

  .site-footer {
    display: grid;
    gap: 12px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .site-header,
  .header-inner,
  .brand-mark,
  .site-nav button,
  .quiet-action,
  .small-primary,
  .footer-link,
  .home-page.motion-ready [data-reveal] {
    transition: none;
  }

  .header-inner {
    backdrop-filter: none;
  }

  .home-page.motion-ready [data-reveal] {
    opacity: 1;
    transform: none;
  }

  * {
    scroll-behavior: auto !important;
  }
}
</style>
