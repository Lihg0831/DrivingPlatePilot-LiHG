import { computed, onActivated, onDeactivated, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { downloadExamRegistrationIcs } from '@/api/externalNotify'
import {
  examRegCreate,
  examRegOfficialBooking,
  examRegPage,
  examRegReadiness,
  examRegStatus,
  officialExamScheduleInfo,
  reportExportExamRegs,
  venuesPage,
} from '@/api/biz'
import { isHandledApiError } from '@/api/request'
import router from '@/router'
import { useUserStore } from '@/stores/user'
import { downloadBlob } from '@/utils/download'
import {
  getOfficialInfoCache,
  setOfficialInfoCache,
} from '@/utils/officialInfoCache'

export const COACH_STATUS_FILTERS = [
  { value: '', label: '全部', testId: 'coach-status-ALL' },
  { value: 'SUBMITTED', label: '已提交', testId: 'coach-status-SUBMITTED' },
  { value: 'APPROVED', label: '已通过', testId: 'coach-status-APPROVED' },
  { value: 'REJECTED', label: '已拒绝', testId: 'coach-status-REJECTED' },
  { value: 'PASSED', label: '考试通过', testId: 'coach-status-PASSED' },
  { value: 'FAILED', label: '考试未通过', testId: 'coach-status-FAILED' },
]

export const SUBJECT_OPTIONS = [
  { value: 'SUBJECT1', label: '科目一' },
  { value: 'SUBJECT2', label: '科目二' },
  { value: 'SUBJECT3', label: '科目三' },
  { value: 'SUBJECT4', label: '科目四' },
]

const TERMINAL_STATUSES = new Set(['REJECTED', 'PASSED', 'FAILED'])
const AUDIT_CLOSED_STATUSES = new Set(['APPROVED', 'REJECTED', 'PASSED', 'FAILED'])

const OFFICIAL_BOOKING_LABELS = {
  NOT_BOOKED: '待 12123 预约',
  BOOKED: '12123 已提交',
  CONFIRMED: '12123 已受理',
  CANCELLED: '12123 已取消',
}

export function resolveDefaultExamSubject(stage) {
  const num = Number(stage)
  if (num === 1) return 'SUBJECT1'
  if (num === 2) return 'SUBJECT2'
  if (num === 3) return 'SUBJECT3'
  if (num === 4) return 'SUBJECT4'
  return 'SUBJECT2'
}

function createEmptyForm(stage) {
  return {
    venueName: '',
    examSubject: resolveDefaultExamSubject(stage),
    examDate: '',
    remark: '',
  }
}

function matchesVenueSubject(venue, subject) {
  const name = String(venue?.name || '')
  if (subject === 'SUBJECT2' && name.includes('科目三') && !name.includes('科目二')) {
    return false
  }
  if (subject === 'SUBJECT3' && name.includes('科目二') && !name.includes('科目三')) {
    return false
  }
  return true
}

export function useExamRegistrations() {
  const store = useUserStore()
  const loading = ref(false)
  const refreshing = ref(false)
  const exporting = ref(false)
  const listError = ref('')
  const infoLoading = ref(false)
  const officialExpanded = ref(false)
  const query = reactive({ current: 1, size: 10 })
  const table = reactive({ records: [], total: 0 })
  const filteredRecords = ref([])
  const dlg = ref(false)
  const venueOpts = ref([])
  const venueKeyword = ref('')
  const venueError = ref('')
  const venuesLoading = ref(false)
  const venuesLoaded = ref(false)
  const saveLoading = ref(false)
  const lastRefreshAt = ref(null)
  const coachFilter = reactive({ status: '', studentName: '', examSubject: '' })
  const form = reactive(createEmptyForm(store.user?.learningStage))
  const statusUpdating = reactive({})
  const icsDownloadingIds = reactive(new Set())
  const readinessSubject = ref(resolveDefaultExamSubject(store.user?.learningStage))
  const readiness = ref(null)
  const readinessLoading = ref(false)
  const readinessError = ref('')
  const officialSyncDlg = reactive({ open: false, row: null, saving: false })
  const resultDlg = reactive({ open: false, row: null, status: 'PASSED', score: '' })
  const confirmDlg = reactive({
    open: false,
    row: null,
    status: '',
    title: '',
    description: '',
    confirmText: '确认',
    variant: 'default',
  })

  let refreshTimer = null
  let coachKeywordTimer = null
  let disposed = false
  let hasLoadedOnce = false
  let latestLoadId = 0
  let officialRequestId = 0
  let readinessRequestId = 0
  let venuesRequestId = 0
  let registrationContextId = 0
  const statusRequestIds = {}

  const official = reactive({
    title: '',
    description: '',
    officialPageUrl: '',
    remoteReachable: null,
  })

  const displayRecords = computed(() => table.records)

  const hasActiveCoachFilter = computed(() => Boolean(
    coachFilter.status || coachFilter.studentName?.trim() || coachFilter.examSubject,
  ))

  const filteredVenues = computed(() => {
    const kw = venueKeyword.value.trim().toLowerCase()
    const bySubject = venueOpts.value.filter((v) => matchesVenueSubject(v, form.examSubject))
    const pool = bySubject.length ? bySubject : venueOpts.value
    if (!kw) return pool
    return pool.filter((v) => String(v?.name || '').toLowerCase().includes(kw))
  })

  watch(
    () => form.examSubject,
    () => {
      if (form.venueName && !filteredVenues.value.some((v) => v?.name === form.venueName)) {
        form.venueName = ''
      }
    },
  )

  const roleScopeBadge = computed(() => {
    if (store.isStudent) return '我的报考'
    if (store.isCoach) return '带教报考'
    if (store.isSchool) return '本校范围'
    return '全平台范围'
  })

  const pageDescription = computed(() => {
    if (store.isCoach) {
      return '实时查看本人名下学员的报考记录与审核状态（页面可见时约每 30 秒自动刷新）。'
    }
    if (store.isStudent) {
      return '提交个人考场报考记录并追踪审核进度；考试日期请结合上方 12123 官方公布能力合理填报。'
    }
    return '集中审核驾校内部考场报考申请并支持一键导出报考明细。'
  })

  const emptyStateCopy = computed(() => {
    if (store.isCoach && hasActiveCoachFilter.value) {
      return {
        title: '暂无匹配报考记录',
        description: '当前筛选条件下未找到匹配记录，可调整或清空筛选条件后重试。',
      }
    }
    if (store.isCoach) {
      return {
        title: '暂无学员报考记录',
        description: '名下学员提交考场报考后将自动汇总展示（每 30 秒自动刷新）。',
      }
    }
    if (store.isStudent) {
      return {
        title: '暂无报考记录',
        description: '点击右上角「提交报考」填报考试科目与计划日期。',
      }
    }
    return {
      title: '暂无考场报考记录',
      description: '待学员提交报考申请后，可在此集中完成审核或导出台账。',
    }
  })

  const lastRefreshText = computed(() => {
    if (!lastRefreshAt.value) return '—'
    return lastRefreshAt.value.toLocaleTimeString('zh-CN', {
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
    })
  })

  function isTerminalStatus(row) {
    return TERMINAL_STATUSES.has(String(row?.status || '').toUpperCase())
  }

  function isAuditClosed(row) {
    return AUDIT_CLOSED_STATUSES.has(String(row?.status || '').toUpperCase())
  }

  function isApprovedStatus(row) {
    return String(row?.status || '').toUpperCase() === 'APPROVED'
  }

  function canExportExamIcs(row) {
    return Boolean(row?.id) && isApprovedStatus(row) && Boolean(row?.examDate)
  }

  async function exportExamIcs(row) {
    if (!row?.id || icsDownloadingIds.has(row.id)) return
    icsDownloadingIds.add(row.id)
    try {
      const blob = await downloadExamRegistrationIcs(row.id)
      if (disposed) return
      downloadBlob(blob, `exam-${row.id}.ics`)
      ElMessage.success('已导出考试日历日程（.ics）')
    } catch (err) {
      if (!disposed && !isHandledApiError(err)) {
        ElMessage.error(err?.message || '导出考试日历失败，请稍后重试')
      }
    } finally {
      icsDownloadingIds.delete(row.id)
    }
  }

  function showOfficialSyncMeta(row) {
    if (!row) return false
    return isApprovedStatus(row) || Boolean(row.officialBookingStatus && row.officialBookingStatus !== 'NOT_BOOKED')
  }

  function formatOfficialBookingStatus(status) {
    const key = String(status || 'NOT_BOOKED').toUpperCase()
    return OFFICIAL_BOOKING_LABELS[key] || OFFICIAL_BOOKING_LABELS.NOT_BOOKED
  }

  function officialSyncPillClass(status) {
    const key = String(status || 'NOT_BOOKED').toUpperCase()
    const base = 'inline-flex items-center rounded px-1.5 py-0.5 text-[10.5px] font-medium'
    if (key === 'CONFIRMED') {
      return `${base} bg-emerald-500/15 text-emerald-700 dark:text-emerald-300`
    }
    if (key === 'BOOKED') {
      return `${base} bg-blue-500/15 text-blue-700 dark:text-blue-300`
    }
    if (key === 'CANCELLED') {
      return `${base} bg-muted text-muted-foreground`
    }
    return `${base} bg-amber-500/15 text-amber-700 dark:text-amber-300`
  }

  async function loadReadiness({ subject = readinessSubject.value } = {}) {
    if (!store.isStudent || disposed || typeof examRegReadiness !== 'function') return
    const reqId = ++readinessRequestId
    readinessLoading.value = true
    readinessError.value = ''
    try {
      const data = await examRegReadiness(subject)
      if (!disposed && reqId === readinessRequestId) {
        readiness.value = data || null
      }
    } catch (e) {
      if (!disposed && reqId === readinessRequestId) {
        readinessError.value = e?.message || '考前资格自检加载失败'
      }
    } finally {
      if (!disposed && reqId === readinessRequestId) {
        readinessLoading.value = false
      }
    }
  }

  function selectReadinessSubject(subject) {
    readinessSubject.value = subject
    void loadReadiness({ subject })
  }

  function goMockExam(subjectNum) {
    router?.push?.({ path: '/app/mock-exam', query: { subject: String(subjectNum === 4 ? 4 : 1) } })
  }

  function openOfficialSyncDlg(row) {
    if (!row || !isApprovedStatus(row)) return
    officialSyncDlg.row = row
    officialSyncDlg.open = true
  }

  async function saveOfficialBooking(payload) {
    if (!payload?.id || officialSyncDlg.saving || typeof examRegOfficialBooking !== 'function') return
    officialSyncDlg.saving = true
    try {
      await examRegOfficialBooking(payload.id, {
        officialBookingStatus: payload.officialBookingStatus,
        officialReceiptNo: payload.officialReceiptNo || '',
      })
      if (disposed) return
      ElMessage.success('已保存交管 12123 约考进度')
      officialSyncDlg.open = false
      officialSyncDlg.row = null
      await load()
      void loadReadiness()
    } catch (e) {
      if (!disposed && !isHandledApiError(e)) {
        ElMessage.error(e?.message || '保存 12123 约考进度失败')
      }
    } finally {
      if (!disposed) {
        officialSyncDlg.saving = false
      }
    }
  }

  function canTransitionStatus(row, targetStatus) {
    const current = String(row?.status || '').toUpperCase()
    const target = String(targetStatus || '').toUpperCase()
    if (!current) return true
    if (current === 'SUBMITTED') return target === 'APPROVED' || target === 'REJECTED'
    if (current === 'APPROVED') return target === 'PASSED' || target === 'FAILED'
    return false
  }

  function openResultDlg(row, initialStatus = 'PASSED') {
    resultDlg.row = row
    resultDlg.status = initialStatus
    resultDlg.score = row?.examScore != null ? String(row.examScore) : ''
    resultDlg.open = true
  }

  function handleResultDlgOpen(nextOpen) {
    resultDlg.open = Boolean(nextOpen)
    if (!resultDlg.open) {
      resultDlg.row = null
      resultDlg.score = ''
    }
  }

  async function submitResultDlg() {
    if (!resultDlg.row) return
    const scoreRaw = String(resultDlg.score ?? '').trim()
    let parsedScore
    if (scoreRaw !== '') {
      const n = Number(scoreRaw)
      if (!Number.isInteger(n) || n < 0 || n > 100) {
        ElMessage.warning('考试成绩需为 0 到 100 的整数')
        return
      }
      parsedScore = n
    }
    const targetRow = resultDlg.row
    const targetStatus = resultDlg.status
    handleResultDlgOpen(false)
    await setS(targetRow, targetStatus, parsedScore)
  }

  function applyCoachFilter() {
    filteredRecords.value = [...table.records]
  }

  function selectCoachStatus(status) {
    coachFilter.status = status
    query.current = 1
    void load()
  }

  function submitCoachKeyword() {
    if (coachKeywordTimer) {
      clearTimeout(coachKeywordTimer)
      coachKeywordTimer = null
    }
    query.current = 1
    void load()
  }

  function scheduleCoachKeywordSearch() {
    if (coachKeywordTimer) clearTimeout(coachKeywordTimer)
    coachKeywordTimer = setTimeout(() => {
      coachKeywordTimer = null
      query.current = 1
      void load()
    }, 260)
  }

  function resetCoachFilter() {
    if (coachKeywordTimer) {
      clearTimeout(coachKeywordTimer)
      coachKeywordTimer = null
    }
    coachFilter.status = ''
    coachFilter.studentName = ''
    coachFilter.examSubject = ''
    query.current = 1
    void load()
  }

  function openOfficial() {
    if (!official.officialPageUrl) return
    window.open(official.officialPageUrl, '_blank', 'noopener,noreferrer')
  }

  async function loadOfficial({ force = false } = {}) {
    if (store.isCoach || disposed) return
    const cached = getOfficialInfoCache()
    if (!force && cached) {
      Object.assign(official, cached)
      infoLoading.value = false
      return
    }
    const requestId = ++officialRequestId
    infoLoading.value = true
    try {
      const data = await officialExamScheduleInfo()
      if (!disposed && requestId === officialRequestId) {
        const normalized = {
          title: data?.title || '12123 官方考试能力 / 时间查询',
          description: data?.description || '',
          officialPageUrl: data?.officialPageUrl || '',
          remoteReachable: data?.remoteReachable ?? null,
        }
        setOfficialInfoCache(normalized)
        Object.assign(official, normalized)
      }
    } catch {
      if (!disposed && requestId === officialRequestId) {
        official.title = '12123 官方考试能力 / 时间查询'
        official.description =
          '暂时无法获取官方链接配置，请联系管理员检查后端 ydt.integration.official-exam-schedule-url。'
        official.officialPageUrl = ''
        official.remoteReachable = false
      }
    } finally {
      if (!disposed && requestId === officialRequestId) {
        infoLoading.value = false
      }
    }
  }

  async function load({ background = false } = {}) {
    if (disposed) return
    const loadId = ++latestLoadId
    if (background) {
      refreshing.value = true
    } else {
      loading.value = true
    }
    try {
      const params = { current: query.current, size: query.size }
      if (!store.isStudent) {
        if (coachFilter.status) params.status = coachFilter.status
        if (coachFilter.examSubject) params.examSubject = coachFilter.examSubject
        const kw = coachFilter.studentName?.trim()
        if (kw) params.keyword = kw
      }
      const res = await examRegPage(params)
      if (!disposed && loadId === latestLoadId) {
        table.records = Array.isArray(res?.records) ? res.records : []
        table.total = Number(res?.total || 0)
        hasLoadedOnce = true
        listError.value = ''
        lastRefreshAt.value = new Date()
        if (store.isCoach) {
          applyCoachFilter()
        }
      }
    } catch (e) {
      if (!disposed && loadId === latestLoadId && !background) {
        listError.value = e?.message || '报考记录加载失败'
      }
    } finally {
      if (!disposed && loadId === latestLoadId) {
        loading.value = false
        refreshing.value = false
      }
    }
  }

  async function openDlg(preset) {
    registrationContextId += 1
    saveLoading.value = false
    venueKeyword.value = ''
    const base = createEmptyForm(store.user?.learningStage)
    if (preset && typeof preset === 'object' && !('target' in preset)) {
      if (preset.examSubject) base.examSubject = preset.examSubject
      if (preset.suggestedDate) base.examDate = preset.suggestedDate
    }
    Object.assign(form, base)
    dlg.value = true
    if (!venuesLoaded.value) {
      await loadVenues()
    }
  }

  function onDlgClose() {
    registrationContextId += 1
    venuesLoading.value = false
    saveLoading.value = false
  }

  function handleDlgOpenChange(nextOpen) {
    dlg.value = Boolean(nextOpen)
    if (!nextOpen) {
      onDlgClose()
    }
  }

  async function loadVenues({ force = false } = {}) {
    if (disposed) return
    if (!force && venuesLoaded.value && !venueError.value) return
    const requestId = ++venuesRequestId
    const contextId = registrationContextId
    venuesLoading.value = true
    venueError.value = ''
    try {
      const res = await venuesPage({ current: 1, size: 200 })
      if (!disposed && contextId === registrationContextId && requestId === venuesRequestId) {
        venueOpts.value = Array.isArray(res?.records) ? res.records : []
        venuesLoaded.value = true
      }
    } catch (e) {
      if (!disposed && contextId === registrationContextId && requestId === venuesRequestId) {
        venueError.value = e?.message || '考场列表加载失败'
      }
    } finally {
      if (!disposed && contextId === registrationContextId && requestId === venuesRequestId) {
        venuesLoading.value = false
      }
    }
  }

  async function retryVenues() {
    await loadVenues({ force: true })
  }

  async function save() {
    if (saveLoading.value) return
    if (!form.venueName) {
      ElMessage.warning('请选择考场')
      return
    }
    const contextId = registrationContextId
    saveLoading.value = true
    try {
      await examRegCreate(form)
      if (disposed || contextId !== registrationContextId) return
      ElMessage.success('已提交')
      handleDlgOpenChange(false)
      void load()
      void loadReadiness()
    } catch (e) {
      if (!disposed && contextId === registrationContextId && !isHandledApiError(e)) {
        ElMessage.error(e?.message || '提交失败')
      }
    } finally {
      if (!disposed && contextId === registrationContextId) {
        saveLoading.value = false
      }
    }
  }

  function requestStatusChange(row, status) {
    if (!row || row.id == null || !canTransitionStatus(row, status) || statusUpdating[row.id]) return
    const who = row.studentNickname || '该学员'
    const subjMap = { SUBJECT1: '科目一', SUBJECT2: '科目二', SUBJECT3: '科目三', SUBJECT4: '科目四' }
    const subj = subjMap[row.examSubject] || row.examSubject || '考试'
    const meta = {
      APPROVED: {
        title: '确认审核通过该报考申请？',
        description: `同意「${who}」报考 ${subj}（${row.examDate || ''} · ${row.venueName || ''}）。`,
        confirmText: '确认通过',
        variant: 'default',
      },
      REJECTED: {
        title: '确认拒绝该报考申请？',
        description: `拒绝「${who}」的 ${subj} 报考申请后，学员需重新提交报考。`,
        confirmText: '确认拒绝',
        variant: 'destructive',
      },
      PASSED: {
        title: '确认标记为「考试通过」？',
        description: `将「${who}」的 ${subj} 标记为考试通过，系统会自动推进该学员的学习阶段（不可自动回退）。`,
        confirmText: '确认考试通过',
        variant: 'default',
      },
      FAILED: {
        title: '确认标记为「考试未通过」？',
        description: `将「${who}」的 ${subj} 标记为未通过，并同步纳入补考预警关注。`,
        confirmText: '确认未通过',
        variant: 'destructive',
      },
    }[status]
    confirmDlg.row = row
    confirmDlg.status = status
    confirmDlg.title = meta?.title || '确认操作'
    confirmDlg.description = meta?.description || '确定执行该状态变更吗？'
    confirmDlg.confirmText = meta?.confirmText || '确认'
    confirmDlg.variant = meta?.variant || 'default'
    confirmDlg.open = true
  }

  async function confirmStatusChange() {
    const targetRow = confirmDlg.row
    const targetStatus = confirmDlg.status
    confirmDlg.open = false
    if (targetRow && targetStatus) {
      await setS(targetRow, targetStatus)
    }
  }

  async function setS(row, status, examScore) {
    const recordId = row?.id
    if (recordId == null || !canTransitionStatus(row, status) || statusUpdating[recordId]) return
    const requestId = (statusRequestIds[recordId] || 0) + 1
    statusRequestIds[recordId] = requestId
    statusUpdating[recordId] = true
    try {
      if (examScore !== undefined && examScore !== null && examScore !== '') {
        await examRegStatus(recordId, status, examScore)
      } else {
        await examRegStatus(recordId, status)
      }
    } catch (e) {
      if (!disposed && requestId === statusRequestIds[recordId]) {
        delete statusUpdating[recordId]
        if (!isHandledApiError(e)) {
          ElMessage.error(e?.message || '状态更新失败')
        }
      }
      return
    }
    if (disposed || requestId !== statusRequestIds[recordId]) return
    delete statusUpdating[recordId]
    ElMessage.success('已更新')
    await load()
  }

  function startAutoRefresh() {
    if (!store.isCoach) return
    stopAutoRefresh()
    refreshTimer = setInterval(() => {
      if (document.visibilityState === 'visible') {
        void load({ background: true })
      }
    }, 30000)
  }

  function stopAutoRefresh() {
    if (refreshTimer) {
      clearInterval(refreshTimer)
      refreshTimer = null
    }
    if (coachKeywordTimer) {
      clearTimeout(coachKeywordTimer)
      coachKeywordTimer = null
    }
  }

  async function exportExamRegs() {
    if (exporting.value) return
    exporting.value = true
    try {
      const blob = await reportExportExamRegs()
      if (disposed) return
      downloadBlob(blob, 'exam_registrations.csv')
      ElMessage.success('导出已开始')
    } catch (e) {
      if (!disposed && !isHandledApiError(e)) {
        ElMessage.error(e?.message || '导出失败')
      }
    } finally {
      if (!disposed) {
        exporting.value = false
      }
    }
  }

  onMounted(() => {
    disposed = false
    if (store.isCoach) {
      query.size = 50
    }
    void loadOfficial()
    void load()
    if (store.isStudent) {
      void loadReadiness()
    }
    startAutoRefresh()
  })

  onActivated(() => {
    if (!disposed) {
      startAutoRefresh()
      if (hasLoadedOnce && !listError.value) {
        void load({ background: true })
      }
    }
  })

  onDeactivated(() => {
    stopAutoRefresh()
    if (dlg.value) {
      handleDlgOpenChange(false)
    }
    if (officialSyncDlg.open) {
      officialSyncDlg.open = false
    }
  })

  onUnmounted(() => {
    disposed = true
    latestLoadId += 1
    officialRequestId += 1
    readinessRequestId += 1
    venuesRequestId += 1
    stopAutoRefresh()
  })

  return {
    store,
    loading,
    refreshing,
    exporting,
    listError,
    infoLoading,
    officialExpanded,
    query,
    table,
    filteredRecords,
    dlg,
    venueOpts,
    venueKeyword,
    filteredVenues,
    venueError,
    venuesLoading,
    venuesLoaded,
    saveLoading,
    lastRefreshAt,
    lastRefreshText,
    coachFilter,
    hasActiveCoachFilter,
    form,
    statusUpdating,
    icsDownloadingIds,
    readinessSubject,
    readiness,
    readinessLoading,
    readinessError,
    officialSyncDlg,
    resultDlg,
    confirmDlg,
    official,
    displayRecords,
    roleScopeBadge,
    pageDescription,
    emptyStateCopy,
    isTerminalStatus,
    isAuditClosed,
    isApprovedStatus,
    canExportExamIcs,
    exportExamIcs,
    showOfficialSyncMeta,
    formatOfficialBookingStatus,
    officialSyncPillClass,
    loadReadiness,
    selectReadinessSubject,
    goMockExam,
    openOfficialSyncDlg,
    saveOfficialBooking,
    openResultDlg,
    handleResultDlgOpen,
    submitResultDlg,
    applyCoachFilter,
    selectCoachStatus,
    submitCoachKeyword,
    scheduleCoachKeywordSearch,
    resetCoachFilter,
    openOfficial,
    loadOfficial,
    load,
    openDlg,
    onDlgClose,
    handleDlgOpenChange,
    loadVenues,
    retryVenues,
    save,
    requestStatusChange,
    confirmStatusChange,
    setS,
    exportExamRegs,
  }
}
