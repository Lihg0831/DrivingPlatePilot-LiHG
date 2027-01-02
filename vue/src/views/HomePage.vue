<template>
  <div ref="homeRootRef" class="home-page">
    <a href="#top" class="skip-link">跳到主要内容</a>

    <header :class="['site-header', { 'is-scrolled': scrolled }]">
      <div class="header-inner">
        <button class="brand" type="button" aria-label="驾考直通车 · 返回首页" @click="scrollTo('top')">
          <span class="brand-mark"><BrandMark :size="20" variant="mono" /></span>
          <span class="brand-copy">
            <span class="brand-name">驾考直通车</span>
            <span class="brand-sub" aria-hidden="true">科一至科四 · 一站拿证</span>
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
            :class="['nav-ai-link', { 'is-active': activeSection === 'ai' }]"
            :aria-current="activeSection === 'ai' ? 'location' : undefined"
            @click="openAi"
          >AI 助手</button>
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

    <main class="page-content" tabindex="-1">
      <div id="top" class="hero-band">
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

      <div class="ai-band">
        <HomeAiSection
          ref="homeAiSection"
          :role-label="aiRoleLabel"
          :description="aiDescription"
          :prompts="aiPrompts"
          :authenticated="Boolean(store.token)"
          @register-student="goRegister"
          @register-coach="goCoachRegister"
          @register-school="goSchoolRegister"
          @open-workspace="openWorkspace"
          @prefill-enroll="handlePrefillEnroll"
          @inquire-school="handleInquireSchool"
          @start-smart-drill="handleStartSmartDrill"
        />
      </div>

      <div class="flow-exam-band section-constrained" data-reveal>
        <LearningFlowSection
          :persona="persona"
          @start-practice="startPractice"
          @find-school="findSchool"
          @open-lighting="openLightingSimulator"
          @ask-ai="openAiWithPrompt"
        />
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

      <div class="discovery-band section-constrained" data-reveal>
        <SchoolDiscoverySection
          :school-rank="publicState.schoolRank.items"
          :coach-rank="publicState.coachRank.items"
          :reviews="publicState.reviews.items"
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
          :school-insights="schoolInsights"
          :detail-insight="detailInsight"
          :detail-insight-loading="detailInsightLoading"
          :can-report="Boolean(store.token)"
          @open-school="openSchool"
          @close-detail="detailVisible = false"
          @inquire-school="handleInquireSchool"
          @report-review="openReviewReport"
        />
      </div>

      <div class="enroll-band section-constrained" data-reveal>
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
          :initial-school-id="initialEnrollSchoolId"
          :prefill-seq="enrollPrefillSeq"
          :prefill-school-name="selectedEnrollSchoolName"
          :submit-enrollment="submitEnrollment"
          :load-coaches="loadCoaches"
          :submit-review="submitReview"
          @login="goLogin"
          @register="goRegister"
          @find-school="findSchool"
          @register-school="goSchoolRegister"
          @register-coach="goCoachRegister"
          @open-ai="openAi"
          @open-workspace="openWorkspace"
          @open-paid-checkout="handleOpenPaidCheckout"
        />
      </div>
    </main>

    <footer class="site-footer">
      <div class="footer-brand">
        <span class="footer-mark" aria-hidden="true"><BrandMark :size="20" variant="mono" /></span>
        <span class="footer-title">驾考直通车</span>
      </div>
      <div class="footer-links">
        <button type="button" class="footer-link" @click="scrollTo('exam')">模拟考试</button>
        <button type="button" class="footer-link" @click="openAi">AI 助手</button>
        <button type="button" class="footer-link" @click="goCoachRegister">教练注册</button>
        <button type="button" class="footer-link" @click="goSchoolRegister">驾校入驻</button>
        <router-link to="/legal/privacy" class="footer-link" data-testid="footer-privacy-link">隐私政策</router-link>
        <router-link to="/legal/terms" class="footer-link" data-testid="footer-terms-link">用户协议</router-link>
      </div>
      <div class="footer-meta">
        <span class="footer-note">公开信息仅供选择参考，具体培训安排以驾校通知为准。</span>
        <span
          v-if="siteInfo.icpBeianNo || siteInfo.publicSecurityBeianNo"
          data-testid="home-beian-info"
          class="footer-beian"
        >
          <a
            v-if="siteInfo.icpBeianNo"
            href="https://beian.miit.gov.cn/"
            target="_blank"
            rel="noopener noreferrer"
            class="footer-beian-link"
          >{{ siteInfo.icpBeianNo }}</a>
          <a
            v-if="siteInfo.publicSecurityBeianNo"
            href="https://beian.mps.gov.cn/"
            target="_blank"
            rel="noopener noreferrer"
            class="footer-beian-link"
          >{{ siteInfo.publicSecurityBeianNo }}</a>
        </span>
      </div>
    </footer>

    <GuestInquiryWidget
      v-if="!store.token"
      ref="guestInquiryWidgetRef"
      :schools="publicState.schools.items"
    />

    <ContentReportDialog
      v-model:open="reportDialogOpen"
      target-type="REVIEW"
      :target-id="reportTargetId"
      :preview-text="reportPreviewText"
    />

    <PackageCheckoutDialog
      v-model:open="checkoutDialogOpen"
      :school-id="checkoutSchoolId"
      :schools="publicState.schools.items"
      @order-created="handleCheckoutOrderCreated"
    />

    <MobileBottomTabBar />
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, unref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import BrandMark from '@/components/BrandMark.vue'
import GuestInquiryWidget from '@/components/chat/GuestInquiryWidget.vue'
import MobileBottomTabBar from '@/components/mobile/MobileBottomTabBar.vue'
import ContentReportDialog from '@/components/moderation/ContentReportDialog.vue'
import PackageCheckoutDialog from '@/components/billing/PackageCheckoutDialog.vue'
import HomeHero from '@/components/home/HomeHero.vue'
import LearningFlowSection from '@/components/home/LearningFlowSection.vue'
import ExamHub from '@/components/home/ExamHub.vue'
import HomeAiSection from '@/components/home/HomeAiSection.vue'
import SchoolDiscoverySection from '@/components/home/SchoolDiscoverySection.vue'
import EnrollmentSection from '@/components/home/EnrollmentSection.vue'
import { chatOpenGuestInquiry } from '@/api/chat'
import { getSiteInfo } from '@/api/compliance'
import { useUserStore } from '@/stores/user'
import {
  coachesPublicBySchool,
  coachesPublicRankings,
  mockRecords,
  publicReviewInsight,
  publicReviewInsightsBatch,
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
const homeAiSection = ref(null)
const guestInquiryWidgetRef = ref(null)
const selectedEnrollSchoolId = ref(null)
const selectedEnrollSchoolName = ref('')
const enrollPrefillSeq = ref(0)
const initialEnrollSchoolId = computed(() => {
  const selected = Number(selectedEnrollSchoolId.value)
  if (Number.isFinite(selected) && selected > 0) return selected
  const raw = Number(route.query?.enrollSchoolId)
  return Number.isFinite(raw) && raw > 0 ? raw : null
})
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
const schoolInsights = ref({})
const detailInsight = ref(null)
const detailInsightLoading = ref(false)
const reportDialogOpen = ref(false)
const reportTargetId = ref(null)
const reportPreviewText = ref('')
const checkoutDialogOpen = ref(false)
const checkoutSchoolId = ref(null)
let autoOpenedCheckoutFromQuery = false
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
let detailInsightRequestId = 0
let schoolInsightsRequestId = 0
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
async function loadSchoolInsightsBatch(schools) {
  if (typeof publicReviewInsightsBatch !== 'function') return
  const ids = [...new Set(
    (Array.isArray(schools) ? schools : [])
      .map((s) => Number(s?.id))
      .filter((id) => Number.isFinite(id) && id > 0),
  )].slice(0, 20)
  if (!ids.length) return
  const requestId = ++schoolInsightsRequestId
  try {
    const res = await publicReviewInsightsBatch('SCHOOL', ids, { silentError: true })
    if (mounted && requestId === schoolInsightsRequestId && res && typeof res === 'object') {
      schoolInsights.value = res
    }
  } catch {
    // Public review insights are non-blocking enhancements.
  }
}
async function loadSchoolRank() {
  await loadPublicState('schoolRank', schoolsPublicRankings)
  if (mounted && publicState.schoolRank.items.length) {
    void loadSchoolInsightsBatch(publicState.schoolRank.items)
  }
}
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
    await store.loadProfile({ silentError: true, skipUnauthorizedRedirect: true })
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
function openLightingSimulator() { scrollTo('exam'); examHub.value?.openLightingSimulator?.() }
function openAiWithPrompt(promptText) {
  scrollTo('ai')
  homeAiSection.value?.prefillPrompt?.(promptText, { preventScroll: true })
}
function saveExam(payload) { focusedExam.value = payload }
function openPractice(payload) { saveExam(payload); scrollTo('exam') }
function startExam(payload) { saveExam(payload); scrollTo('exam') }
function openSimulation(payload) { saveExam(payload); scrollTo('exam') }
function findSchool() { scrollTo('schools') }
function openAi() {
  scrollTo('ai')
  homeAiSection.value?.focusInput?.({ preventScroll: true })
}
function openWorkspace(event) { store.token ? goWorkspace(event) : goLogin() }
function goLogin() {
  const targetId = initialEnrollSchoolId.value
  const redirect = targetId
    ? `/?scroll=enroll&enrollSchoolId=${encodeURIComponent(String(targetId))}`
    : '/'
  router.push({ path: '/login', query: { redirect } })
}
function goRegister() {
  const targetId = initialEnrollSchoolId.value
  if (targetId) {
    router.push({ path: '/register', query: { scroll: 'enroll', enrollSchoolId: String(targetId) } })
    return
  }
  router.push('/register')
}
function handlePrefillEnroll({ schoolId, schoolName } = {}) {
  const id = Number(schoolId)
  if (!Number.isFinite(id) || id <= 0) return
  selectedEnrollSchoolId.value = id
  const fallbackName = publicState.schools.items.find((s) => Number(s?.id) === id)?.name
    || publicState.schoolRank.items.find((s) => Number(s?.id) === id)?.name
    || ''
  selectedEnrollSchoolName.value = (typeof schoolName === 'string' && schoolName.trim()) || fallbackName
  enrollPrefillSeq.value += 1
  scrollTo('enroll')
}
function handleStartSmartDrill(payload = {}) {
  const subject = Number(payload.subject) === 4 ? '4' : '1'
  const countNum = Number(payload.questionCount)
  const count = Number.isFinite(countNum) && countNum > 0 ? String(Math.floor(countNum)) : '15'
  const query = {
    subject,
    mode: 'smart-drill',
    count,
  }
  if (typeof payload.chapter === 'string' && payload.chapter.trim()) {
    query.chapter = payload.chapter.trim()
  }
  router.push({ path: payload.routePath || '/app/mock-exam', query })
}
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
function openReviewReport(review) {
  if (!store.token || !review?.id) return
  reportTargetId.value = review.id
  reportPreviewText.value = review.content || ''
  reportDialogOpen.value = true
}
function handleOpenPaidCheckout({ schoolId = null } = {}) {
  const numId = Number(schoolId)
  const validId = Number.isFinite(numId) && numId > 0 ? numId : null
  if (!store.token) {
    const redirect = validId
      ? `/?checkoutSchoolId=${encodeURIComponent(String(validId))}`
      : '/?checkoutSchoolId=all'
    router.push({ path: '/login', query: { redirect } })
    return
  }
  if (!isStudent()) {
    ElMessage.info('请使用学员账号选班下单，或前往工作台「班型与学费」管理')
    return
  }
  checkoutSchoolId.value = validId
  checkoutDialogOpen.value = true
}
function handleCheckoutOrderCreated() {
  if (isStudent()) {
    void loadStudentState()
  }
}
function maybeAutoOpenCheckoutFromQuery() {
  if (autoOpenedCheckoutFromQuery) return
  const raw = route.query?.checkoutSchoolId
  if (raw === undefined || raw === null || raw === '') return
  if (!isStudent()) return
  autoOpenedCheckoutFromQuery = true
  const numId = Number(raw)
  checkoutSchoolId.value = Number.isFinite(numId) && numId > 0 ? numId : null
  checkoutDialogOpen.value = true
}
async function logout() {
  identityEpoch += 1
  resetPrivateState()
  selectedEnrollSchoolId.value = null
  selectedEnrollSchoolName.value = ''
  ElMessage.closeAll?.()
  if (typeof store.logout === 'function') {
    await store.logout()
  } else {
    store.clearAuth()
  }
  enrollment.value = null
  wrongBook.value = null
  latestExam.value = null
  Object.values(studentState).forEach((state) => { state.loading = false; state.error = ''; state.loaded = false })
}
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
async function loadSchoolDetailInsight(id) {
  if (typeof publicReviewInsight !== 'function') {
    detailInsight.value = null
    detailInsightLoading.value = false
    return
  }
  const requestId = ++detailInsightRequestId
  detailInsight.value = null
  detailInsightLoading.value = true
  try {
    const res = await publicReviewInsight('SCHOOL', id, { silentError: true })
    if (mounted && requestId === detailInsightRequestId && detailSchoolId.value === id) {
      detailInsight.value = res || null
    }
  } catch {
    if (mounted && requestId === detailInsightRequestId && detailSchoolId.value === id) {
      detailInsight.value = null
    }
  } finally {
    if (mounted && requestId === detailInsightRequestId && detailSchoolId.value === id) {
      detailInsightLoading.value = false
    }
  }
}
async function openSchool(id) {
  detailSchoolId.value = id; detailVisible.value = true
  void loadSchoolDetailInsight(id)
  await loadSchoolDetail(id)
}
async function handleInquireSchool({ schoolId = null, coachId = null } = {}) {
  detailVisible.value = false
  if (!store.token) {
    await guestInquiryWidgetRef.value?.openSchoolInquiry({ schoolId, coachId })
    return
  }
  if (isStudent()) {
    try {
      const conv = await chatOpenGuestInquiry({ schoolId, coachId, sendContextCard: true })
      if (conv?.id) {
        await router.push({ path: '/app/messages', query: { convId: String(conv.id) } })
      }
    } catch (err) {
      ElMessage.warning(err?.message || '暂无法发起该驾校咨询')
    }
    return
  }
  ElMessage.info('请前往工作台「消息中心」进行内部沟通')
}
async function retrySchoolDetail() {
  if (detailSchoolId.value == null) return
  void loadSchoolDetailInsight(detailSchoolId.value)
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
      if (result.refreshToken !== undefined) {
        store.setAuth(result.token, result.user, result.refreshToken)
      } else {
        store.setAuth(result.token, result.user)
      }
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
  maybeAutoOpenCheckoutFromQuery()
})

const siteInfo = reactive({ icpBeianNo: '', publicSecurityBeianNo: '' })

async function loadSiteInfoSafely() {
  if (typeof getSiteInfo !== 'function') return
  try {
    const info = await getSiteInfo()
    if (info && typeof info === 'object') {
      siteInfo.icpBeianNo = typeof info.icpBeianNo === 'string' ? info.icpBeianNo : ''
      siteInfo.publicSecurityBeianNo = typeof info.publicSecurityBeianNo === 'string' ? info.publicSecurityBeianNo : ''
    }
  } catch {
    // ignore site-info unavailability in offline or mocked environments
  }
}

onMounted(async () => {
  void loadSiteInfoSafely()
  const publicLoad = Promise.all([loadSchools(), loadSchoolRank(), loadCoachRank(), loadReviews()])
  const restored = await restoreIdentity()
  identityReady = true
  const restoredIdentity = captureIdentity()
  const studentLoad = restored && restoredIdentity.user && isStudent() ? (() => { lastStudentLoadSignature = restoredIdentity.signature; return loadStudentState() })() : null
  await publicLoad
  if (studentLoad) await studentLoad
  maybeAutoOpenCheckoutFromQuery()
  await nextTick()
  if (route.query.scroll === 'enroll' || route.query.enrollSchoolId) scrollTo('enroll')
})
onBeforeUnmount(() => { mounted = false; identityEpoch += 1; stopIdentityWatch() })
</script>

<style scoped>
.home-page {
  --hp-canvas: #f7f8fa;
  --hp-surface: #ffffff;
  --hp-surface-soft: #f3f5f8;
  --hp-ink: #0f172a;
  --hp-ink-secondary: #334155;
  --hp-ink-muted: #526074;
  --hp-border: #e5e7eb;
  --hp-border-strong: #cbd5e1;
  --hp-border-control: #94a3b8;
  --hp-primary: #2563eb;
  --hp-primary-hover: #1d4ed8;
  --hp-primary-tint: #eff6ff;
  --hp-primary-line: #bfdbfe;
  --hp-success: #047857;
  --hp-success-tint: #ecfdf5;
  --hp-success-line: #a7f3d0;
  --hp-warning: #b45309;
  --hp-warning-star: #d97706;
  --hp-warning-tint: #fffbeb;
  --hp-warning-line: #fde68a;
  --hp-danger: #b91c1c;
  --hp-danger-tint: #fef2f2;
  --hp-danger-line: #fecaca;
  --hp-shadow-xs: 0 1px 2px rgba(15, 23, 42, 0.04);
  --hp-shadow-sm: 0 4px 16px rgba(15, 23, 42, 0.05);
  --hp-shadow-md: 0 12px 32px rgba(15, 23, 42, 0.08);
  --hp-ease: cubic-bezier(0.22, 1, 0.36, 1);

  position: relative;
  min-block-size: 100dvh;
  background-color: var(--hp-canvas);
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
  inset-block-start: 12px;
  inset-inline-start: 12px;
  padding: 10px 16px;
  border-radius: 10px;
  background: var(--hp-primary);
  color: #ffffff;
  font-weight: 700;
  outline: 2px solid var(--hp-ink);
  outline-offset: 2px;
}

.site-header {
  position: sticky;
  z-index: 30;
  inset-block-start: 0;
  border-bottom: 1px solid var(--hp-border);
  background: rgba(255, 255, 255, 0.92);
  backdrop-filter: blur(12px);
  transition: box-shadow 200ms var(--hp-ease), background-color 200ms var(--hp-ease);
}

.site-header.is-scrolled {
  background: rgba(255, 255, 255, 0.98);
  box-shadow: 0 2px 12px rgba(15, 23, 42, 0.05);
}

.header-inner {
  display: flex;
  align-items: center;
  gap: 20px;
  inline-size: min(1560px, calc(100% - 48px));
  min-block-size: 56px;
  margin-inline: auto;
  padding-block: 6px;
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
  display: inline-grid;
  place-items: center;
  inline-size: 32px;
  block-size: 32px;
  border-radius: 9px;
  background: var(--hp-primary);
  color: #ffffff;
  transition: background-color 180ms var(--hp-ease);
}

.brand:hover .brand-mark {
  background: var(--hp-primary-hover);
}

.brand-copy {
  display: inline-flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 1px;
  line-height: 1.15;
}

.brand-name {
  font-size: 15.5px;
  font-weight: 800;
  letter-spacing: -0.02em;
  color: var(--hp-ink);
}

.brand-sub {
  color: var(--hp-ink-muted);
  font-size: 11px;
  font-weight: 600;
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
  min-block-size: 34px;
  padding: 0 13px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--hp-ink-secondary);
  cursor: pointer;
  font: inherit;
  font-size: 13.5px;
  font-weight: 600;
  white-space: nowrap;
  transition: color 180ms var(--hp-ease), background-color 180ms var(--hp-ease);
}

.site-nav button:hover {
  background: var(--hp-surface-soft);
  color: var(--hp-ink);
}

.site-nav button.is-active {
  background: var(--hp-primary-tint);
  color: var(--hp-primary);
  font-weight: 700;
}

.site-nav .nav-ai-link:not(.is-active) {
  color: var(--hp-primary);
}

.header-actions {
  display: flex;
  align-items: center;
  flex: none;
  gap: 8px;
}

.quiet-action {
  min-block-size: 34px;
  padding: 0 11px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--hp-ink-secondary);
  cursor: pointer;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  transition: color 160ms var(--hp-ease), background-color 160ms var(--hp-ease), border-color 160ms var(--hp-ease);
}

.quiet-action:hover {
  background: var(--hp-surface-soft);
  color: var(--hp-ink);
}

.school-entry {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 0 12px;
  border: 1px solid var(--hp-border-strong);
  border-radius: 8px;
  background: var(--hp-surface);
  color: var(--hp-ink-secondary);
  font-weight: 600;
}

.school-entry:hover {
  border-color: var(--hp-primary-line);
  background: var(--hp-primary-tint);
  color: var(--hp-primary);
}

.small-primary {
  min-block-size: 34px;
  padding: 0 15px;
  border: 1px solid var(--hp-primary);
  border-radius: 8px;
  background: var(--hp-primary);
  color: #ffffff;
  cursor: pointer;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  transition: background-color 160ms var(--hp-ease), border-color 160ms var(--hp-ease);
}

.small-primary:hover {
  border-color: var(--hp-primary-hover);
  background: var(--hp-primary-hover);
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
  outline: 2px solid var(--hp-primary);
  outline-offset: 2px;
}

.page-content {
  inline-size: min(1560px, calc(100% - 48px));
  margin-inline: auto;
  padding-block: 14px 72px;
}

.page-content:focus {
  outline: none;
}

.hero-band {
  margin-block-end: 12px;
}

.ai-band {
  margin-block-start: 0;
}

.section-constrained {
  inline-size: min(1440px, 100%);
  margin-inline: auto;
}

.flow-exam-band {
  display: grid;
  grid-template-columns: 1fr;
  gap: 36px;
  align-items: stretch;
  margin-block-start: 48px;
}

.exam-column {
  display: flex;
  flex-direction: column;
  min-inline-size: 0;
}

.focused-exam-state {
  margin-block-start: 12px;
  align-self: flex-start;
  padding: 5px 12px;
  border: 1px solid var(--hp-primary-line);
  border-radius: 999px;
  background: var(--hp-primary-tint);
  color: var(--hp-primary);
  font-size: 12px;
  font-weight: 600;
}

.discovery-band {
  margin-block-start: 56px;
}

.enroll-band {
  margin-block-start: 56px;
}

/* Progressive scroll-reveal: visible by default when JS or reduced-motion opts out */
.home-page.motion-ready [data-reveal] {
  opacity: 0;
  transform: translateY(18px);
  transition: opacity 520ms var(--hp-ease), transform 520ms var(--hp-ease);
}

.home-page.motion-ready [data-reveal].is-revealed {
  opacity: 1;
  transform: none;
}

.site-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 16px 24px;
  inline-size: min(1440px, calc(100% - 48px));
  margin-inline: auto;
  padding-block: 28px 96px;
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
  display: inline-grid;
  place-items: center;
  inline-size: 24px;
  block-size: 24px;
  color: var(--hp-primary);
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
  transition: color 160ms var(--hp-ease);
}

.footer-link:hover {
  color: var(--hp-primary);
}

.footer-note {
  color: var(--hp-ink-muted);
}

.footer-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 14px;
}

.footer-beian {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.footer-beian-link {
  color: var(--hp-ink-muted);
  text-decoration: none;
}

.footer-beian-link:hover {
  color: var(--hp-primary);
  text-decoration: underline;
}

@media (max-width: 1020px) {
  .flow-exam-band {
    grid-template-columns: 1fr;
    gap: 20px;
    margin-block-start: 40px;
  }

  .discovery-band,
  .enroll-band {
    margin-block-start: 44px;
  }
}

@media (max-width: 760px) {
  .home-page {
    overflow-x: clip;
    padding-bottom: calc(68px + env(safe-area-inset-bottom));
  }

  .header-inner,
  .page-content,
  .site-footer {
    inline-size: calc(100% - 20px);
  }

  .header-inner {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    gap: 8px;
    padding-block: 8px;
  }

  .brand-sub,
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
    border-top: 1px solid var(--hp-border);
  }

  .site-nav button {
    min-block-size: 30px;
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
    padding-block: 10px 32px;
  }

  .site-footer {
    display: grid;
    gap: 12px;
    padding-block: 24px calc(84px + env(safe-area-inset-bottom));
  }
}

@media (prefers-reduced-motion: reduce) {
  .site-header,
  .brand-mark,
  .site-nav button,
  .quiet-action,
  .small-primary,
  .footer-link,
  .home-page.motion-ready [data-reveal] {
    transition: none;
  }

  .site-header {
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
