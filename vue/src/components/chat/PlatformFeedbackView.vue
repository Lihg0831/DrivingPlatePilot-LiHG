<template>
  <div class="flex-1 min-h-0 flex flex-col bg-[var(--ws-canvas,#f1f5f9)]/55 h-full">
    <!-- Top Header -->
    <header class="px-5 py-3.5 border-b border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] flex items-center justify-between gap-3 shrink-0">
      <div>
        <h2 class="text-sm font-bold text-[var(--ws-ink,#0f172a)]">
          {{ isAdmin ? '平台反馈收件箱' : '平台服务通知' }}
        </h2>
        <p class="text-[11.5px] text-slate-500 mt-0.5">
          {{ isAdmin ? '集中接收学员、教练、驾校发送的结构化个人反馈，回复后将实时推送至对方通知卡片' : '像微信服务通知一样向平台管理员提交个人化反馈，实时查收官方处理结果与回复' }}
        </p>
      </div>
      <div class="flex items-center gap-2">
        <button
          type="button"
          class="px-2.5 py-1.5 rounded-lg border border-[var(--ws-border,#e2e8f0)] text-xs font-medium hover:bg-slate-50 cursor-pointer"
          @click="loadList"
        >刷新</button>
        <button
          v-if="!isAdmin"
          type="button"
          data-testid="feedback-open-create-btn"
          class="px-3.5 py-1.5 rounded-lg bg-blue-600 hover:bg-blue-700 text-white text-xs font-semibold cursor-pointer"
          @click="openCreateDialog"
        >＋ 发起平台反馈</button>
      </div>
    </header>

    <!-- Admin Filter Bar -->
    <div
      v-if="isAdmin"
      class="px-5 py-2.5 border-b border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)]/90 flex flex-wrap items-center gap-2 text-xs shrink-0"
    >
      <select v-model="filters.role" class="h-8 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-2 bg-transparent" @change="loadList">
        <option value="ALL">全部角色</option>
        <option value="STUDENT">学员</option>
        <option value="COACH">教练</option>
        <option value="SCHOOL">驾校</option>
      </select>
      <select v-model="filters.urgency" class="h-8 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-2 bg-transparent" @change="loadList">
        <option value="ALL">全部紧急度</option>
        <option value="URGENT">紧急申诉</option>
        <option value="NORMAL">影响使用</option>
        <option value="INFO">普通建议</option>
      </select>
      <select v-model="filters.status" class="h-8 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-2 bg-transparent" @change="loadList">
        <option value="ALL">全部状态</option>
        <option value="SUBMITTED">待查看</option>
        <option value="IN_PROGRESS">处理中</option>
        <option value="REPLIED">已回复</option>
        <option value="RESOLVED">已解决</option>
      </select>
    </div>

    <!-- Split Content: Left Service Notification Card Stream / Right Detail Thread -->
    <div class="flex-1 min-h-0 flex overflow-hidden">
      <!-- Card Stream -->
      <div
        class="w-full md:w-[380px] shrink-0 overflow-y-auto p-4 space-y-3 border-r border-[var(--ws-border,#e2e8f0)] chat-scroller"
        :class="detail ? 'hidden md:block' : 'block'"
      >
        <div v-if="loading && !items.length" class="py-12 text-center text-xs text-slate-400">加载反馈通知中...</div>
        <div v-else-if="!items.length" class="py-12 text-center text-xs text-slate-400">
          {{ isAdmin ? '当前筛选条件下暂无平台反馈' : '暂无平台反馈通知，点击右上角「发起平台反馈」向管理员反馈意见' }}
        </div>

        <button
          v-for="item in items"
          :key="item.id"
          type="button"
          :data-testid="`feedback-card-${item.id}`"
          class="w-full text-left rounded-2xl border bg-[var(--ws-surface,#ffffff)] p-3.5 shadow-xs transition-all cursor-pointer space-y-2"
          :class="selectedId === item.id
            ? 'border-blue-400 ring-2 ring-blue-100 dark:ring-blue-900/50'
            : 'border-[var(--ws-border,#e2e8f0)] hover:border-blue-300'"
          @click="openDetail(item.id)"
        >
          <div class="flex items-center justify-between gap-2">
            <div class="flex items-center gap-1.5 min-w-0">
              <span v-if="item.unread" class="size-2 rounded-full bg-rose-500 shrink-0" aria-label="未读" />
              <span class="rounded px-1.5 py-0.5 text-[10px] font-semibold bg-blue-50 text-blue-700 dark:bg-blue-950/60 dark:text-blue-300 shrink-0">
                {{ item.categoryLabel || item.category }}
              </span>
              <span
                v-if="item.urgency === 'URGENT'"
                class="rounded px-1.5 py-0.5 text-[10px] font-semibold bg-rose-50 text-rose-600 shrink-0"
              >紧急</span>
            </div>
            <span class="rounded-full px-2 py-0.5 text-[10.5px] font-semibold shrink-0" :class="statusClass(item.status)">
              {{ statusLabel(item.status) }}
            </span>
          </div>

          <div class="font-semibold text-[13px] text-[var(--ws-ink,#0f172a)] truncate">{{ item.title }}</div>

          <div v-if="isAdmin" class="flex flex-wrap items-center gap-1.5 text-[11px] text-slate-500">
            <span>{{ item.submitterName }}</span>
            <span>· {{ roleLabel(item.submitterRole) }}</span>
            <span v-if="item.contextSnapshot?.schoolName && item.contextSnapshot.schoolName !== item.submitterName">· {{ item.contextSnapshot.schoolName }}</span>
          </div>

          <p class="text-xs text-slate-600 dark:text-slate-300 line-clamp-2">{{ item.contentPreview }}</p>

          <div
            v-if="item.latestReplyPreview"
            class="rounded-lg bg-slate-50 dark:bg-slate-900/60 px-2.5 py-1.5 text-[11.5px] text-slate-600 dark:text-slate-300 border-l-2 border-blue-500 truncate"
          >
            最新回复：{{ item.latestReplyPreview }}
          </div>

          <div class="text-[10.5px] text-slate-400 flex justify-between">
            <span>单号 #{{ item.id }}</span>
            <span>{{ String(item.createTime || '').slice(0, 16) }}</span>
          </div>
        </button>
      </div>

      <!-- Detail & Reply Thread -->
      <div
        class="flex-1 min-w-0 flex-col bg-[var(--ws-surface,#ffffff)]"
        :class="detail ? 'flex' : 'hidden md:flex'"
      >
        <div v-if="!detail" class="flex-1 grid place-items-center text-xs text-slate-400">
          请选择左侧一条平台反馈通知查看详情与处理记录
        </div>

        <template v-else>
          <div class="p-5 border-b border-[var(--ws-border,#e2e8f0)] space-y-2.5 shrink-0">
            <button
              type="button"
              data-testid="feedback-mobile-back"
              class="md:hidden inline-flex items-center gap-1 text-xs font-medium text-blue-600 hover:underline cursor-pointer mb-1"
              @click="detail = null; selectedId = null"
            >
              ← 返回反馈列表
            </button>
            <div class="flex items-start justify-between gap-3">
              <div>
                <div class="flex items-center gap-2">
                  <span class="rounded px-2 py-0.5 text-[11px] font-semibold bg-blue-50 text-blue-700">{{ detail.categoryLabel }}</span>
                  <span class="rounded-full px-2.5 py-0.5 text-[11px] font-semibold" :class="statusClass(detail.status)">
                    {{ statusLabel(detail.status) }}
                  </span>
                </div>
                <h3 class="text-base font-bold mt-2">{{ detail.title }}</h3>
              </div>
              <button
                v-if="detail.status !== 'RESOLVED'"
                type="button"
                class="px-3 py-1.5 rounded-lg border border-emerald-300 text-emerald-700 hover:bg-emerald-50 text-xs font-semibold cursor-pointer shrink-0"
                @click="handleResolve"
              >✓ 标记已解决</button>
            </div>

            <!-- Personalized Redacted Profile Context Snapshot -->
            <div v-if="detail.contextSnapshot && Object.keys(detail.contextSnapshot).length" class="flex flex-wrap gap-2 text-[11px] text-slate-600 dark:text-slate-300 bg-slate-50 dark:bg-slate-900/50 rounded-xl px-3 py-2">
              <span>提交人：<strong>{{ detail.submitterName }}</strong>（{{ roleLabel(detail.submitterRole) }}）</span>
              <span v-if="detail.contextSnapshot.schoolName">所属驾校：<strong>{{ detail.contextSnapshot.schoolName }}</strong></span>
              <span v-if="detail.contextSnapshot.learningStage">学车阶段：<strong>科{{ detail.contextSnapshot.learningStage }}</strong></span>
              <span v-if="detail.contextSnapshot.specialty">擅长科目：<strong>{{ detail.contextSnapshot.specialty }}</strong></span>
              <span v-if="detail.contextSnapshot.city">所在城市：<strong>{{ detail.contextSnapshot.city }}</strong></span>
            </div>

            <p class="text-[13px] leading-relaxed whitespace-pre-wrap text-[var(--ws-ink,#0f172a)] pt-1">
              {{ detail.content }}
            </p>
          </div>

          <!-- Official Replies & Follow-ups -->
          <div class="flex-1 min-h-0 overflow-y-auto p-5 space-y-3 chat-scroller">
            <div v-if="!detail.replies?.length" class="py-6 text-center text-xs text-slate-400">
              {{ isAdmin ? '尚未回复，请在下方发送官方处理通知' : '平台管理员已收到通知，正在处理中' }}
            </div>

            <div
              v-for="r in detail.replies"
              :key="r.id"
              class="rounded-2xl p-3.5 border text-xs space-y-1.5"
              :class="r.senderRole === 'ADMIN'
                ? 'bg-blue-50/70 dark:bg-blue-950/30 border-blue-200 dark:border-blue-900'
                : 'bg-slate-50 dark:bg-slate-900/50 border-slate-200 dark:border-slate-800'"
            >
              <div class="flex items-center justify-between text-[11px]">
                <span class="font-bold" :class="r.senderRole === 'ADMIN' ? 'text-blue-700 dark:text-blue-300' : 'text-slate-700 dark:text-slate-200'">
                  {{ r.senderRole === 'ADMIN' ? '🛡️ 平台官方回复' : `${r.senderName}（补充说明）` }}
                </span>
                <span class="text-slate-400">{{ String(r.createTime || '').slice(0, 16) }}</span>
              </div>
              <p class="text-[13px] leading-relaxed whitespace-pre-wrap">{{ r.content }}</p>
            </div>
          </div>

          <!-- Reply Box -->
          <div class="p-4 border-t border-[var(--ws-border,#e2e8f0)] space-y-2 shrink-0">
            <div v-if="isAdmin" class="flex items-center gap-2 text-xs">
              <span class="text-slate-500">回复后流转状态：</span>
              <select v-model="replyTargetStatus" class="h-7 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-2 bg-transparent">
                <option value="REPLIED">已回复</option>
                <option value="IN_PROGRESS">处理中</option>
                <option value="RESOLVED">已解决</option>
              </select>
            </div>
            <div class="flex items-end gap-2">
              <textarea
                v-model="replyContent"
                rows="2"
                :placeholder="isAdmin ? '输入官方回复通知，将实时推送给提交人...' : '如需补充说明请在此输入，提交后将再次通知管理员...'"
                class="flex-1 resize-none rounded-xl border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface-muted,#f8fafc)] px-3 py-2 text-xs outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
              />
              <button
                type="button"
                class="h-10 px-4 rounded-xl bg-blue-600 hover:bg-blue-700 text-white text-xs font-semibold disabled:opacity-50 cursor-pointer shrink-0"
                :disabled="!replyContent.trim() || replying"
                @click="handleSendReply"
              >{{ isAdmin ? '发送官方回复' : '提交补充' }}</button>
            </div>
          </div>
        </template>
      </div>
    </div>

    <!-- Create Personalized Feedback Modal -->
    <div
      v-if="createOpen"
      class="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/45 p-4"
      role="dialog"
      aria-modal="true"
      aria-label="发起平台个人化反馈"
      @click.self="createOpen = false"
    >
      <div class="w-full max-w-lg rounded-2xl border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] shadow-2xl overflow-hidden">
        <div class="px-5 py-3.5 border-b border-[var(--ws-border,#e2e8f0)] flex items-center justify-between">
          <h3 class="text-sm font-bold">发起平台个人化反馈通知</h3>
          <button type="button" class="text-slate-400 hover:text-slate-700 cursor-pointer" @click="createOpen = false">✕</button>
        </div>
        <div class="p-5 space-y-3.5 text-xs">
          <div class="grid grid-cols-2 gap-3">
            <label class="space-y-1 block">
              <span class="font-semibold text-slate-600">反馈分类</span>
              <select v-model="form.category" class="w-full h-9 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-2.5 bg-transparent">
                <option v-for="c in categories" :key="c.code" :value="c.code">{{ c.label }}</option>
              </select>
            </label>
            <label class="space-y-1 block">
              <span class="font-semibold text-slate-600">紧急程度</span>
              <select v-model="form.urgency" class="w-full h-9 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-2.5 bg-transparent">
                <option value="INFO">普通建议</option>
                <option value="NORMAL">影响使用</option>
                <option value="URGENT">紧急申诉</option>
              </select>
            </label>
          </div>
          <label class="space-y-1 block">
            <span class="font-semibold text-slate-600">反馈标题</span>
            <input
              v-model="form.title"
              type="text"
              maxlength="100"
              placeholder="一句话概括您遇到的问题或建议"
              class="w-full h-9 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-3 outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
            />
          </label>
          <label class="space-y-1 block">
            <span class="font-semibold text-slate-600">详细描述（系统将自动附带您的脱敏角色与驾校信息）</span>
            <textarea
              v-model="form.content"
              rows="4"
              maxlength="1000"
              placeholder="请详细描述具体场景、问题细节或诉求..."
              class="w-full rounded-lg border border-[var(--ws-border,#e2e8f0)] p-3 outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
            />
          </label>
        </div>
        <div class="px-5 py-3.5 border-t border-[var(--ws-border,#e2e8f0)] flex justify-end gap-2">
          <button type="button" class="px-3.5 py-1.5 rounded-lg border text-xs cursor-pointer" @click="createOpen = false">取消</button>
          <button
            type="button"
            class="px-4 py-1.5 rounded-lg bg-blue-600 hover:bg-blue-700 text-white text-xs font-semibold disabled:opacity-50 cursor-pointer"
            :disabled="!form.title.trim() || !form.content.trim() || submitting"
            @click="submitFeedback"
          >{{ submitting ? '提交中...' : '发送反馈通知' }}</button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  feedbackAddReply,
  feedbackCategories,
  feedbackDetail,
  feedbackListAdmin,
  feedbackListMine,
  feedbackResolve,
  feedbackSubmit,
} from '@/api/feedback'
import { useUserStore } from '@/stores/user'
import { useChatStore } from '@/stores/chat'

const props = defineProps({
  initialFeedbackId: { type: Number, default: null },
})

const userStore = useUserStore()
const chatStore = useChatStore()

const isAdmin = computed(() => String(userStore.user?.roleCode || '').toUpperCase() === 'ADMIN')

const loading = ref(false)
const items = ref([])
const selectedId = ref(null)
const detail = ref(null)
const categories = ref([])
const createOpen = ref(false)
const submitting = ref(false)
const replying = ref(false)
const replyContent = ref('')
const replyTargetStatus = ref('REPLIED')

const filters = reactive({ role: 'ALL', urgency: 'ALL', status: 'ALL' })
const form = reactive({ category: '', urgency: 'NORMAL', title: '', content: '' })

onMounted(async () => {
  if (!isAdmin.value) {
    try {
      const cats = await feedbackCategories()
      categories.value = Array.isArray(cats) ? cats : []
      if (categories.value.length) form.category = categories.value[0].code
    } catch {
      // ignore
    }
  }
  await loadList()
  if (props.initialFeedbackId) {
    await openDetail(props.initialFeedbackId)
  } else if (items.value.length) {
    await openDetail(items.value[0].id)
  }
})

watch(() => props.initialFeedbackId, (id) => {
  if (id) void openDetail(id)
})

watch(() => chatStore.latestFeedbackNotify, () => {
  void loadList()
  if (selectedId.value) void openDetail(selectedId.value)
})

async function loadList() {
  loading.value = true
  try {
    const res = isAdmin.value
      ? await feedbackListAdmin({ ...filters, current: 1, size: 30 })
      : await feedbackListMine({ current: 1, size: 30 })
    items.value = Array.isArray(res?.records) ? res.records : []
  } catch {
    items.value = []
  } finally {
    loading.value = false
  }
}

async function openDetail(id) {
  selectedId.value = id
  try {
    detail.value = await feedbackDetail(id)
    items.value = items.value.map((it) => (it.id === id ? { ...it, unread: false } : it))
    void chatStore.refreshFeedbackUnread()
  } catch {
    detail.value = null
  }
}

function openCreateDialog() {
  form.title = ''
  form.content = ''
  form.urgency = 'NORMAL'
  if (categories.value.length && !form.category) form.category = categories.value[0].code
  createOpen.value = true
}

async function submitFeedback() {
  submitting.value = true
  try {
    const created = await feedbackSubmit({ ...form })
    createOpen.value = false
    ElMessage.success('反馈通知已发送至平台管理员')
    await loadList()
    if (created?.id) await openDetail(created.id)
  } catch {
    // Handled by interceptor
  } finally {
    submitting.value = false
  }
}

async function handleSendReply() {
  if (!detail.value?.id || !replyContent.value.trim()) return
  replying.value = true
  try {
    detail.value = await feedbackAddReply(detail.value.id, {
      content: replyContent.value.trim(),
      targetStatus: isAdmin.value ? replyTargetStatus.value : null,
    })
    replyContent.value = ''
    ElMessage.success(isAdmin.value ? '官方回复通知已发送' : '补充说明已提交')
    await loadList()
  } catch {
    // Handled by interceptor
  } finally {
    replying.value = false
  }
}

async function handleResolve() {
  if (!detail.value?.id) return
  try {
    detail.value = await feedbackResolve(detail.value.id)
    ElMessage.success('已标记为已解决')
    await loadList()
  } catch {
    // Handled by interceptor
  }
}

function roleLabel(role) {
  return { STUDENT: '学员', COACH: '教练', SCHOOL: '驾校', ADMIN: '管理员' }[role] || role || ''
}

function statusLabel(status) {
  return { SUBMITTED: '待查看', IN_PROGRESS: '处理中', REPLIED: '已回复', RESOLVED: '已解决' }[status] || status
}

function statusClass(status) {
  if (status === 'RESOLVED') return 'bg-emerald-50 text-emerald-700'
  if (status === 'REPLIED') return 'bg-blue-50 text-blue-700'
  if (status === 'IN_PROGRESS') return 'bg-amber-50 text-amber-700'
  return 'bg-slate-100 text-slate-600'
}
</script>
