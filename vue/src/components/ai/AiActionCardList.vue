<template>
  <div v-if="visibleCards.length" class="ac-list" data-testid="ai-action-card-list">
    <section
      v-for="entry in visibleCards"
      :key="entry.key"
      data-testid="ai-action-card"
      :data-card-type="entry.card.type"
      class="ac-card"
    >
      <!-- 1. SCHOOL_COMPARE -->
      <template v-if="entry.card.type === 'SCHOOL_COMPARE'">
        <header class="ac-header">
          <div>
            <span class="ac-kicker">选校横向对比</span>
            <h4 class="ac-title">{{ entry.card.title || '推荐驾校横向对比' }}</h4>
            <p v-if="entry.card.subtitle" class="ac-subtitle">{{ entry.card.subtitle }}</p>
          </div>
        </header>

        <div class="ac-school-grid">
          <article
            v-for="school in sliceSchools(entry.card.schools)"
            :key="school.schoolId ?? school.name"
            class="ac-school-item"
          >
            <div class="ac-school-head">
              <strong class="ac-school-name">{{ school.name || '未命名驾校' }}</strong>
              <span v-if="school.city" class="ac-school-city">{{ school.city }}</span>
            </div>

            <div class="ac-school-metrics">
              <span class="ac-school-rating">
                ★ {{ formatDecimal(school.ratingAvg) }}
                <small v-if="school.ratingCount != null">({{ school.ratingCount }}条)</small>
              </span>
              <span v-if="school.priceC1 != null" class="ac-price-chip">C1 ¥{{ school.priceC1 }}</span>
              <span v-if="school.priceC2 != null" class="ac-price-chip">C2 ¥{{ school.priceC2 }}</span>
            </div>

            <div
              v-if="hasSchoolTags(school)"
              class="ac-tag-row"
            >
              <span
                v-for="pro in sliceTags(school.pros, 2)"
                :key="`pro-${pro}`"
                class="ac-tag ac-tag--pro"
              >{{ pro }}</span>
              <span
                v-for="con in sliceTags(school.cons, 2)"
                :key="`con-${con}`"
                class="ac-tag ac-tag--con"
              >{{ con }}</span>
            </div>

            <p v-if="school.summary" class="ac-school-summary">{{ school.summary }}</p>

            <div class="ac-school-actions">
              <button
                type="button"
                class="ac-btn ac-btn--primary"
                :data-testid="`action-prefill-enroll-${school.schoolId}`"
                @click="handlePrefillEnroll(school)"
              >
                一键预填报名
              </button>
              <button
                type="button"
                class="ac-btn ac-btn--ghost"
                :data-testid="`action-inquire-school-${school.schoolId}`"
                @click="handleInquireSchool(school)"
              >
                在线咨询
              </button>
            </div>
          </article>
        </div>
      </template>

      <!-- 2. APPOINTMENT_PREFILL -->
      <template v-else-if="entry.card.type === 'APPOINTMENT_PREFILL'">
        <header class="ac-header">
          <div>
            <span class="ac-kicker">练车预约副驾驶</span>
            <h4 class="ac-title">{{ entry.card.title || '练车预约确认卡' }}</h4>
            <p v-if="entry.card.subtitle" class="ac-subtitle">{{ entry.card.subtitle }}</p>
          </div>
          <span v-if="entry.card.schoolName" class="ac-school-pill">{{ entry.card.schoolName }}</span>
        </header>

        <!-- Confirmed green receipt -->
        <div
          v-if="getConfirmedReceipt(entry.index)"
          data-testid="appt-confirmed-receipt"
          class="ac-appt-receipt"
        >
          <div class="ac-receipt-badge">✓ 已确认预约</div>
          <dl class="ac-receipt-grid">
            <div>
              <dt>带教教练</dt>
              <dd>{{ getConfirmedReceipt(entry.index).coachName || '已选教练' }}</dd>
            </div>
            <div>
              <dt>训练科目</dt>
              <dd>{{ subjectLabel(getConfirmedReceipt(entry.index).subjectType) }}</dd>
            </div>
            <div>
              <dt>预约时间</dt>
              <dd>{{ getConfirmedReceipt(entry.index).appointmentTime }}</dd>
            </div>
            <div v-if="getConfirmedReceipt(entry.index).remark">
              <dt>备注</dt>
              <dd>{{ getConfirmedReceipt(entry.index).remark }}</dd>
            </div>
          </dl>
        </div>

        <!-- Expired read-only state -->
        <div
          v-else-if="isAppointmentExpired(entry.card)"
          data-testid="appt-expired-card"
          class="ac-appt-expired"
        >
          <span class="ac-expired-badge">历史预约建议（已过期）</span>
          <p class="ac-expired-meta">
            {{ entry.card.defaultCoachName || '教练待定' }} · {{ subjectLabel(entry.card.defaultSubjectType) }} · {{ entry.card.suggestedTime }}
          </p>
        </div>

        <!-- Interactive prefill form -->
        <div v-else class="ac-appt-form">
          <div
            v-if="entry.card.hasConflict || entry.card.conflictReason"
            data-testid="appt-conflict-notice"
            class="ac-conflict-banner"
            role="status"
          >
            {{ entry.card.conflictReason || '建议时段可能存在预约冲突，请优先选择下方空闲候选时段' }}
          </div>

          <div class="ac-form-grid">
            <label class="ac-field">
              <span>选择教练</span>
              <select
                v-model="ensureFormState(entry.index, entry.card).coachId"
                data-testid="appt-coach-select"
                class="ac-control"
                :disabled="ensureFormState(entry.index, entry.card).submitting"
              >
                <option
                  v-for="coach in coachOptionsFor(entry.card)"
                  :key="coach.coachId"
                  :value="String(coach.coachId)"
                >
                  {{ coach.name }}{{ coach.isBound ? '（绑定教练）' : '' }}
                </option>
              </select>
            </label>

            <div class="ac-field">
              <span>训练科目</span>
              <div class="ac-subject-group" role="group" aria-label="选择练车科目">
                <button
                  type="button"
                  data-testid="appt-subject-SUBJECT2"
                  :class="['ac-seg-btn', { 'is-active': ensureFormState(entry.index, entry.card).subjectType === 'SUBJECT2' }]"
                  :disabled="ensureFormState(entry.index, entry.card).submitting"
                  @click="ensureFormState(entry.index, entry.card).subjectType = 'SUBJECT2'"
                >
                  科目二
                </button>
                <button
                  type="button"
                  data-testid="appt-subject-SUBJECT3"
                  :class="['ac-seg-btn', { 'is-active': ensureFormState(entry.index, entry.card).subjectType === 'SUBJECT3' }]"
                  :disabled="ensureFormState(entry.index, entry.card).submitting"
                  @click="ensureFormState(entry.index, entry.card).subjectType = 'SUBJECT3'"
                >
                  科目三
                </button>
              </div>
            </div>
          </div>

          <div v-if="candidateSlotsFor(entry.card).length" class="ac-slots-wrap">
            <span class="ac-field-label">推荐空闲时段</span>
            <div class="ac-slots">
              <button
                v-for="slot in candidateSlotsFor(entry.card)"
                :key="slot"
                type="button"
                data-testid="appt-slot-chip"
                :class="['ac-slot-chip', { 'is-selected': ensureFormState(entry.index, entry.card).appointmentTime === slot }]"
                :disabled="ensureFormState(entry.index, entry.card).submitting"
                @click="selectCandidateSlot(entry.index, entry.card, slot)"
              >
                {{ formatSlotLabel(slot) }}
              </button>
            </div>
          </div>

          <div class="ac-form-grid">
            <label class="ac-field">
              <span>预约时间</span>
              <input
                type="datetime-local"
                data-testid="appt-time-input"
                class="ac-control"
                :value="toDatetimeLocalValue(ensureFormState(entry.index, entry.card).appointmentTime)"
                :disabled="ensureFormState(entry.index, entry.card).submitting"
                @input="handleTimeInput(entry.index, entry.card, $event.target.value)"
              />
            </label>

            <label class="ac-field">
              <span>预约备注</span>
              <input
                v-model="ensureFormState(entry.index, entry.card).remark"
                type="text"
                maxlength="120"
                data-testid="appt-remark-input"
                class="ac-control"
                placeholder="例如：倒车入库加强练习"
                :disabled="ensureFormState(entry.index, entry.card).submitting"
              />
            </label>
          </div>

          <p
            v-if="ensureFormState(entry.index, entry.card).error"
            data-testid="appt-submit-error"
            class="ac-error"
            role="alert"
          >
            {{ ensureFormState(entry.index, entry.card).error }}
          </p>

          <div class="ac-form-footer">
            <button
              type="button"
              class="ac-btn ac-btn--primary"
              data-testid="appt-confirm-btn"
              :disabled="ensureFormState(entry.index, entry.card).submitting"
              @click="submitAppointment(entry.index, entry.card)"
            >
              {{ ensureFormState(entry.index, entry.card).submitting ? '提交中...' : '确认预约' }}
            </button>
          </div>
        </div>
      </template>

      <!-- 3. SMART_DRILL_LAUNCH -->
      <template v-else-if="entry.card.type === 'SMART_DRILL_LAUNCH'">
        <div class="ac-drill-row">
          <div class="ac-drill-copy">
            <span class="ac-kicker">AI 靶向举一反三</span>
            <h4 class="ac-title">{{ entry.card.title || '薄弱专题靶向特训' }}</h4>
            <p v-if="entry.card.subtitle" class="ac-subtitle">{{ entry.card.subtitle }}</p>
            <div class="ac-drill-meta">
              <span class="ac-meta-pill">{{ Number(entry.card.subject) === 4 ? '科目四' : '科目一' }}</span>
              <span class="ac-meta-pill">{{ entry.card.chapter || '综合薄弱考点' }}</span>
              <span class="ac-meta-pill">{{ normalizeDrillCount(entry.card.questionCount) }} 题</span>
            </div>
          </div>
          <button
            type="button"
            class="ac-btn ac-btn--primary ac-drill-cta"
            data-testid="action-start-smart-drill"
            @click="handleStartSmartDrill(entry.card)"
          >
            {{ entry.card.buttonLabel || '去开启 AI 靶向特训' }}
          </button>
        </div>
      </template>
    </section>
  </div>
</template>

<script setup>
import { computed, reactive, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { appointmentCreate } from '@/api/biz'
import { isHandledApiError } from '@/api/request'

const CONFIRMED_STORAGE_KEY = 'ydt.ai.appt.confirmed.v1'
const MAX_CONFIRMED_RECORDS = 100
const SUPPORTED_TYPES = new Set(['SCHOOL_COMPARE', 'APPOINTMENT_PREFILL', 'SMART_DRILL_LAUNCH'])

const props = defineProps({
  cards: {
    type: Array,
    default: () => [],
  },
  messageId: {
    type: [String, Number],
    default: '',
  },
  userId: {
    type: [String, Number],
    default: null,
  },
})

const emit = defineEmits(['prefill-enroll', 'inquire-school', 'start-smart-drill'])

const formStates = reactive({})
const confirmedMap = reactive({})

const visibleCards = computed(() => {
  if (!Array.isArray(props.cards)) return []
  return props.cards
    .filter((card) => card && typeof card === 'object' && SUPPORTED_TYPES.has(card.type))
    .slice(0, 2)
    .map((card, index) => ({
      card,
      index,
      key: `${card.type}-${index}`,
    }))
})

function storageScopeKey(index, msgId = props.messageId) {
  const userPart = props.userId !== null && props.userId !== undefined && props.userId !== ''
    ? String(props.userId)
    : 'anon'
  const messagePart = msgId !== null && msgId !== undefined && msgId !== ''
    ? String(msgId)
    : 'msg'
  return `${userPart}:${messagePart}:${index}`
}

function readConfirmedStore() {
  try {
    const raw = localStorage.getItem(CONFIRMED_STORAGE_KEY)
    const parsed = raw ? JSON.parse(raw) : {}
    return parsed && typeof parsed === 'object' ? parsed : {}
  } catch {
    return {}
  }
}

function writeConfirmedRecord(key, receipt) {
  try {
    const store = readConfirmedStore()
    store[key] = receipt
    const keys = Object.keys(store)
    if (keys.length > MAX_CONFIRMED_RECORDS) {
      keys.slice(0, keys.length - MAX_CONFIRMED_RECORDS).forEach((oldKey) => {
        delete store[oldKey]
      })
    }
    localStorage.setItem(CONFIRMED_STORAGE_KEY, JSON.stringify(store))
  } catch {
    // Ignore storage quota / private mode failures.
  }
}

function normalizeUserScope(val) {
  return val !== null && val !== undefined && val !== '' ? String(val) : 'anon'
}

function normalizeMessageScope(val) {
  return val !== null && val !== undefined && val !== '' ? String(val) : 'msg'
}

function clearLocalCardState() {
  Object.keys(confirmedMap).forEach((k) => { delete confirmedMap[k] })
  Object.keys(formStates).forEach((k) => { delete formStates[k] })
}

function hydrateConfirmedFromStorage({ migrateTemporary = false } = {}) {
  const store = readConfirmedStore()
  visibleCards.value.forEach(({ card, index }) => {
    if (card.type !== 'APPOINTMENT_PREFILL') return
    const key = storageScopeKey(index)
    if (migrateTemporary && confirmedMap[index]) {
      writeConfirmedRecord(key, confirmedMap[index])
      return
    }
    if (store[key] && typeof store[key] === 'object') {
      confirmedMap[index] = store[key]
    }
  })
}

watch(
  [() => props.userId, () => props.messageId, () => visibleCards.value.length],
  ([nextUserId, nextMessageId], prev) => {
    if (!prev) {
      hydrateConfirmedFromStorage({ migrateTemporary: false })
      return
    }
    const [prevUserId, prevMessageId] = prev
    const sameUser = normalizeUserScope(nextUserId) === normalizeUserScope(prevUserId)
    const prevMsg = normalizeMessageScope(prevMessageId)
    const nextMsg = normalizeMessageScope(nextMessageId)
    const isTempUpgrade = sameUser
      && prevMsg.startsWith('temporary-')
      && nextMsg !== 'msg'
      && !nextMsg.startsWith('temporary-')
    if (!sameUser || (!isTempUpgrade && nextMsg !== prevMsg)) {
      clearLocalCardState()
    }
    hydrateConfirmedFromStorage({ migrateTemporary: isTempUpgrade })
  },
  { immediate: true },
)

function getConfirmedReceipt(index) {
  return confirmedMap[index] || null
}

function parseLocalDateTime(value) {
  if (typeof value !== 'string' || !value.trim()) return null
  const match = /^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2}))?/.exec(value.trim())
  if (!match) return null
  const [, y, m, d, hh, mm, ss] = match
  const date = new Date(Number(y), Number(m) - 1, Number(d), Number(hh), Number(mm), Number(ss || 0))
  return Number.isNaN(date.getTime()) ? null : date
}

function normalizeCanonicalDateTime(value) {
  if (typeof value !== 'string' || !value.trim()) return ''
  const match = /^(\d{4}-\d{2}-\d{2})[T ](\d{2}:\d{2})(?::(\d{2}))?/.exec(value.trim())
  if (!match) return value.trim()
  return `${match[1]} ${match[2]}:${match[3] || '00'}`
}

function toDatetimeLocalValue(value) {
  const canonical = normalizeCanonicalDateTime(value)
  if (!canonical) return ''
  const match = /^(\d{4}-\d{2}-\d{2}) (\d{2}:\d{2})/.exec(canonical)
  return match ? `${match[1]}T${match[2]}` : ''
}

function isAppointmentExpired(card) {
  const parsed = parseLocalDateTime(card?.suggestedTime)
  if (!parsed) return false
  return parsed.getTime() < Date.now()
}

function coachOptionsFor(card) {
  const list = Array.isArray(card?.coaches)
    ? card.coaches.filter((c) => c && c.coachId != null)
    : []
  if (list.length) return list
  if (card?.defaultCoachId != null) {
    return [{ coachId: card.defaultCoachId, name: card.defaultCoachName || '指定教练', isBound: true }]
  }
  return []
}

function candidateSlotsFor(card) {
  if (!Array.isArray(card?.candidateSlots)) return []
  return card.candidateSlots
    .filter((slot) => typeof slot === 'string' && slot.trim())
    .map((slot) => normalizeCanonicalDateTime(slot))
    .slice(0, 3)
}

function ensureFormState(index, card) {
  if (!formStates[index]) {
    const coaches = coachOptionsFor(card)
    const defaultCoachId = card?.defaultCoachId ?? coaches[0]?.coachId ?? ''
    const defaultSubject = card?.defaultSubjectType === 'SUBJECT3' ? 'SUBJECT3' : 'SUBJECT2'
    const slots = candidateSlotsFor(card)
    const defaultTime = normalizeCanonicalDateTime(
      card?.hasConflict && slots.length ? slots[0] : (card?.suggestedTime || slots[0] || ''),
    )
    formStates[index] = {
      coachId: defaultCoachId !== '' && defaultCoachId != null ? String(defaultCoachId) : '',
      subjectType: defaultSubject,
      appointmentTime: defaultTime,
      remark: typeof card?.defaultRemark === 'string' ? card.defaultRemark : '首页 AI 助手快捷预约',
      submitting: false,
      error: '',
    }
  }
  return formStates[index]
}

function selectCandidateSlot(index, card, slot) {
  const state = ensureFormState(index, card)
  state.appointmentTime = normalizeCanonicalDateTime(slot)
  state.error = ''
}

function handleTimeInput(index, card, rawValue) {
  const state = ensureFormState(index, card)
  state.appointmentTime = normalizeCanonicalDateTime(rawValue)
  state.error = ''
}

function formatSlotLabel(slot) {
  const match = /^\d{4}-(\d{2}-\d{2}) (\d{2}:\d{2})/.exec(slot)
  return match ? `${match[1]} ${match[2]}` : slot
}

function subjectLabel(code) {
  return code === 'SUBJECT3' ? '科目三' : '科目二'
}

function formatDecimal(val) {
  const num = Number(val)
  if (!Number.isFinite(num) || num <= 0) return '暂无'
  return String(Math.round((num + Number.EPSILON) * 100) / 100)
}

function sliceSchools(schools) {
  return Array.isArray(schools) ? schools.filter((s) => s && typeof s === 'object').slice(0, 3) : []
}

function sliceTags(tags, limit = 2) {
  if (!Array.isArray(tags)) return []
  return tags
    .filter((tag) => typeof tag === 'string' && tag.trim())
    .map((tag) => tag.trim())
    .slice(0, limit)
}

function hasSchoolTags(school) {
  return sliceTags(school?.pros, 2).length > 0 || sliceTags(school?.cons, 2).length > 0
}

function normalizeDrillCount(count) {
  const num = Number(count)
  if (!Number.isFinite(num) || num <= 0) return 15
  return Math.min(20, Math.max(10, Math.floor(num)))
}

function handlePrefillEnroll(school) {
  if (!school || school.schoolId == null) return
  emit('prefill-enroll', {
    schoolId: Number(school.schoolId),
    schoolName: school.name || '',
  })
}

function handleInquireSchool(school) {
  if (!school || school.schoolId == null) return
  emit('inquire-school', {
    schoolId: Number(school.schoolId),
    coachId: null,
  })
}

function handleStartSmartDrill(card) {
  emit('start-smart-drill', {
    subject: Number(card?.subject) === 4 ? 4 : 1,
    mode: 'smart-drill',
    chapter: typeof card?.chapter === 'string' && card.chapter.trim() ? card.chapter.trim() : null,
    questionCount: normalizeDrillCount(card?.questionCount),
    routePath: card?.routePath || '/app/mock-exam',
  })
}

async function submitAppointment(index, card) {
  const state = ensureFormState(index, card)
  if (state.submitting) return
  state.error = ''

  const coachIdNum = Number(state.coachId)
  if (!Number.isFinite(coachIdNum) || coachIdNum <= 0) {
    state.error = '请选择带教教练'
    return
  }
  const canonicalTime = normalizeCanonicalDateTime(state.appointmentTime)
  const parsedTime = parseLocalDateTime(canonicalTime)
  if (!parsedTime) {
    state.error = '请选择有效的预约时间'
    return
  }
  if (parsedTime.getTime() <= Date.now()) {
    state.error = '预约时间必须晚于当前时间'
    return
  }
  const subjectType = state.subjectType === 'SUBJECT3' ? 'SUBJECT3' : 'SUBJECT2'
  const remark = typeof state.remark === 'string' ? state.remark.trim() : ''

  if (typeof appointmentCreate !== 'function') {
    state.error = '预约服务暂不可用'
    return
  }

  state.submitting = true
  try {
    await appointmentCreate({
      coachId: coachIdNum,
      subjectType,
      appointmentTime: canonicalTime,
      remark,
    })
    const matchedCoach = coachOptionsFor(card).find((c) => Number(c.coachId) === coachIdNum)
    const receipt = {
      coachId: coachIdNum,
      coachName: matchedCoach?.name || card?.defaultCoachName || '带教教练',
      subjectType,
      appointmentTime: canonicalTime,
      remark,
      confirmedAt: new Date().toISOString(),
    }
    confirmedMap[index] = receipt
    writeConfirmedRecord(storageScopeKey(index), receipt)
    ElMessage?.success?.('练车预约已确认')
  } catch (err) {
    state.error = err?.displayMessage || err?.message || '预约提交失败，请调整时间后重试'
    if (!isHandledApiError(err)) {
      ElMessage?.error?.(state.error)
    }
  } finally {
    state.submitting = false
  }
}
</script>

<style scoped>
.ac-list {
  display: grid;
  gap: 10px;
  margin-top: 10px;
}

.ac-card {
  display: grid;
  gap: 12px;
  padding: 14px 16px;
  border: 1px solid var(--hp-border, #e2e8f0);
  border-radius: 12px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink, #0f172a);
}

.ac-header {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px 12px;
}

.ac-kicker {
  display: inline-block;
  margin-bottom: 3px;
  color: var(--hp-primary, #2563eb);
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.02em;
}

.ac-title {
  margin: 0;
  font-size: 14.5px;
  font-weight: 800;
  color: var(--hp-ink, #0f172a);
}

.ac-subtitle {
  margin: 3px 0 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
  line-height: 1.5;
}

.ac-school-pill {
  padding: 3px 10px;
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  border-radius: 999px;
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
  font-size: 11.5px;
  font-weight: 600;
}

.ac-school-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  gap: 10px;
}

.ac-school-item {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 10px;
  background: var(--hp-surface-soft, #f8fafc);
}

.ac-school-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}

.ac-school-name {
  font-size: 13.5px;
  font-weight: 700;
  color: var(--hp-ink, #0f172a);
}

.ac-school-city {
  flex: none;
  color: var(--hp-ink-muted, #64748b);
  font-size: 11.5px;
}

.ac-school-metrics {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: 12px;
}

.ac-school-rating {
  color: var(--hp-warning-star, #d97706);
  font-weight: 700;
}

.ac-school-rating small {
  color: var(--hp-ink-muted, #64748b);
  font-weight: 500;
}

.ac-price-chip {
  padding: 2px 7px;
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  border-radius: 999px;
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary-hover, #1d4ed8);
  font-size: 11.5px;
  font-weight: 600;
}

.ac-tag-row {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.ac-tag {
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
}

.ac-tag--pro {
  border: 1px solid var(--hp-success-line, #a7f3d0);
  background: var(--hp-success-tint, #ecfdf5);
  color: var(--hp-success, #047857);
}

.ac-tag--con {
  border: 1px solid var(--hp-warning-line, #fde68a);
  background: var(--hp-warning-tint, #fffbeb);
  color: var(--hp-warning, #b45309);
}

.ac-school-summary {
  margin: 0;
  flex: 1;
  color: var(--hp-ink-secondary, #334155);
  font-size: 12px;
  line-height: 1.5;
}

.ac-school-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 2px;
}

.ac-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 32px;
  padding: 0 12px;
  border-radius: 8px;
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  transition: background-color 150ms ease, border-color 150ms ease, color 150ms ease;
}

.ac-btn:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.ac-btn--primary {
  border: 1px solid var(--hp-primary, #2563eb);
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
}

.ac-btn--primary:hover:not(:disabled) {
  border-color: var(--hp-primary-hover, #1d4ed8);
  background: var(--hp-primary-hover, #1d4ed8);
}

.ac-btn--ghost {
  border: 1px solid var(--hp-border-strong, #cbd5e1);
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink-secondary, #334155);
}

.ac-btn--ghost:hover:not(:disabled) {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.ac-appt-receipt {
  padding: 12px 14px;
  border: 1px solid var(--hp-success-line, #a7f3d0);
  border-radius: 10px;
  background: var(--hp-success-tint, #ecfdf5);
}

.ac-receipt-badge {
  color: var(--hp-success, #047857);
  font-size: 13px;
  font-weight: 800;
  margin-bottom: 8px;
}

.ac-receipt-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 8px 12px;
  margin: 0;
}

.ac-receipt-grid dt {
  color: var(--hp-ink-muted, #64748b);
  font-size: 11px;
}

.ac-receipt-grid dd {
  margin: 2px 0 0;
  color: var(--hp-ink, #0f172a);
  font-size: 12.5px;
  font-weight: 600;
}

.ac-appt-expired {
  padding: 10px 12px;
  border: 1px dashed var(--hp-border-strong, #cbd5e1);
  border-radius: 10px;
  background: var(--hp-surface-soft, #f8fafc);
}

.ac-expired-badge {
  display: inline-block;
  padding: 2px 8px;
  border-radius: 999px;
  background: #e2e8f0;
  color: #475569;
  font-size: 11.5px;
  font-weight: 700;
}

.ac-expired-meta {
  margin: 6px 0 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
}

.ac-appt-form {
  display: grid;
  gap: 10px;
}

.ac-conflict-banner {
  padding: 8px 10px;
  border: 1px solid var(--hp-warning-line, #fde68a);
  border-radius: 8px;
  background: var(--hp-warning-tint, #fffbeb);
  color: var(--hp-warning, #b45309);
  font-size: 12px;
  font-weight: 600;
}

.ac-form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.ac-field {
  display: grid;
  gap: 4px;
  min-width: 0;
  font-size: 12px;
  font-weight: 600;
  color: var(--hp-ink-secondary, #334155);
}

.ac-field-label {
  display: block;
  margin-bottom: 5px;
  font-size: 12px;
  font-weight: 600;
  color: var(--hp-ink-secondary, #334155);
}

.ac-control {
  min-height: 34px;
  width: 100%;
  padding: 4px 10px;
  border: 1px solid var(--hp-border-strong, #cbd5e1);
  border-radius: 8px;
  background: #ffffff;
  color: var(--hp-ink, #0f172a);
  font: inherit;
  font-size: 12.5px;
  box-sizing: border-box;
}

.ac-subject-group {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px;
}

.ac-seg-btn {
  min-height: 34px;
  border: 1px solid var(--hp-border-strong, #cbd5e1);
  border-radius: 8px;
  background: #ffffff;
  color: var(--hp-ink-secondary, #334155);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
}

.ac-seg-btn.is-active {
  border-color: var(--hp-primary, #2563eb);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.ac-slots {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.ac-slot-chip {
  min-height: 28px;
  padding: 0 10px;
  border: 1px solid var(--hp-border-strong, #cbd5e1);
  border-radius: 999px;
  background: #ffffff;
  color: var(--hp-ink-secondary, #334155);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
}

.ac-slot-chip.is-selected {
  border-color: var(--hp-primary, #2563eb);
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
}

.ac-error {
  margin: 0;
  color: var(--hp-danger, #b91c1c);
  font-size: 12px;
  font-weight: 600;
}

.ac-form-footer {
  display: flex;
  justify-content: flex-end;
}

.ac-drill-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.ac-drill-copy {
  min-width: 0;
  flex: 1 1 220px;
}

.ac-drill-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
}

.ac-meta-pill {
  padding: 2px 9px;
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  border-radius: 999px;
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary-hover, #1d4ed8);
  font-size: 11.5px;
  font-weight: 600;
}

.ac-drill-cta {
  flex: none;
}

@media (max-width: 640px) {
  .ac-form-grid {
    grid-template-columns: 1fr;
  }
}
</style>
