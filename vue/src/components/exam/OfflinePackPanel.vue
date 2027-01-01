<template>
  <section
    data-testid="offline-pack-panel"
    aria-label="离线刷题包与错题增量同步"
    class="rounded-2xl border border-border bg-card p-4 sm:p-5 text-card-foreground shadow-2xs space-y-4"
  >
    <div class="flex flex-wrap items-start justify-between gap-2">
      <div class="space-y-1">
        <div class="flex flex-wrap items-center gap-2">
          <h3 class="text-sm sm:text-base font-bold text-foreground flex items-center gap-1.5">
            <HardDriveDownload class="size-4 text-primary" aria-hidden="true" />
            <span>PWA 离线刷题包</span>
          </h3>
          <span
            data-testid="offline-network-badge"
            class="inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-[11px] font-semibold"
            :class="isOnline
              ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/45 dark:text-emerald-300'
              : 'bg-amber-50 text-amber-800 dark:bg-amber-950/45 dark:text-amber-300'"
          >
            <Wifi v-if="isOnline" class="size-3" aria-hidden="true" />
            <WifiOff v-else class="size-3" aria-hidden="true" />
            <span>{{ isOnline ? '在线可同步' : '离线模式' }}</span>
          </span>
        </div>
        <p class="text-xs text-muted-foreground">
          按「科目 + 车型 + 地区」缓存题库至本地 IndexedDB，无网也能刷题并暂存错题。
        </p>
      </div>

      <button
        type="button"
        data-testid="download-offline-pack-btn"
        :disabled="downloading || !isOnline"
        class="inline-flex min-h-[40px] items-center gap-1.5 rounded-xl bg-primary px-3.5 text-xs font-semibold text-primary-foreground hover:opacity-95 disabled:opacity-50 cursor-pointer disabled:cursor-not-allowed"
        @click="handleDownload"
      >
        <Download class="size-3.5" aria-hidden="true" />
        <span>{{ downloading ? '缓存中…' : `缓存 ${subjectLabel} · ${licenseType}` }}</span>
      </button>
    </div>

    <div
      v-if="statusMessage"
      data-testid="offline-pack-status"
      class="rounded-xl border px-3 py-2 text-xs"
      :class="statusIsError
        ? 'border-rose-200 bg-rose-50/80 text-rose-800 dark:border-rose-800/60 dark:bg-rose-950/35 dark:text-rose-200'
        : 'border-emerald-200 bg-emerald-50/80 text-emerald-800 dark:border-emerald-800/60 dark:bg-emerald-950/35 dark:text-emerald-200'"
    >
      {{ statusMessage }}
    </div>

    <!-- Pending wrong items sync bar -->
    <div
      data-testid="pending-wrong-sync-bar"
      class="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border/80 bg-muted/35 px-3.5 py-2.5 text-xs"
    >
      <div class="space-y-0.5">
        <div class="font-semibold text-foreground">
          待同步离线错题：<span data-testid="pending-wrong-count" class="tabular-nums text-primary">{{ pendingWrongItems.length }}</span> 题
        </div>
        <div class="text-[11px] text-muted-foreground">
          当前分区：{{ identityKey }}（切换账号严格隔离，不串库）
        </div>
      </div>

      <button
        type="button"
        data-testid="sync-offline-wrong-btn"
        :disabled="syncing || !isOnline || !canSyncToServer || pendingWrongItems.length === 0"
        class="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border border-primary/40 bg-primary/10 px-3 text-xs font-semibold text-primary hover:bg-primary/15 disabled:opacity-45 cursor-pointer disabled:cursor-not-allowed"
        @click="handleSyncPending"
      >
        <RefreshCw class="size-3.5" :class="{ 'animate-spin': syncing }" aria-hidden="true" />
        <span>{{ syncing ? '同步中…' : (canSyncToServer ? '同步至云端错题本' : '登录后同步') }}</span>
      </button>
    </div>

    <!-- Cached packs list -->
    <div v-if="cachedPacks.length > 0" class="space-y-2">
      <div class="text-xs font-semibold text-foreground">已缓存离线题包（{{ cachedPacks.length }}）</div>
      <div class="grid grid-cols-1 gap-2 sm:grid-cols-2">
        <div
          v-for="pack in cachedPacks"
          :key="pack.packKey"
          :data-testid="`cached-pack-${pack.packKey}`"
          class="flex items-center justify-between gap-2 rounded-xl border border-border bg-background/80 p-3 text-xs"
        >
          <div class="min-w-0 space-y-0.5">
            <div class="font-semibold text-foreground truncate">
              科目{{ pack.subject }} · {{ pack.licenseType }} · {{ regionLabel(pack.regionCode) }}
            </div>
            <div class="text-[11px] text-muted-foreground tabular-nums">
              共 {{ pack.total ?? pack.questions?.length ?? 0 }} 题
            </div>
          </div>

          <div class="flex items-center gap-1.5 shrink-0">
            <button
              type="button"
              :data-testid="`practice-pack-${pack.packKey}`"
              class="inline-flex min-h-[34px] items-center rounded-lg bg-primary/10 px-2.5 text-xs font-semibold text-primary hover:bg-primary/20 cursor-pointer"
              @click="$emit('practice-pack', pack)"
            >
              开练
            </button>
            <button
              type="button"
              :data-testid="`delete-pack-${pack.packKey}`"
              aria-label="删除离线题包"
              class="inline-flex size-8 items-center justify-center rounded-lg border border-border text-muted-foreground hover:text-destructive hover:border-destructive/40 cursor-pointer"
              @click="handleDeletePack(pack.packKey)"
            >
              <Trash2 class="size-3.5" aria-hidden="true" />
            </button>
          </div>
        </div>
      </div>
    </div>

    <p v-else data-testid="offline-packs-empty" class="text-xs text-muted-foreground">
      暂未缓存离线刷题包，点击右上角即可按当前筛选条件下载。
    </p>
  </section>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { Download, HardDriveDownload, RefreshCw, Trash2, Wifi, WifiOff } from 'lucide-vue-next'
import { downloadOfflinePack, syncOfflineProgress } from '@/api/studyPlus'
import { normalizeRegionLabel } from '@/features/exam/signAndGestureCatalog'
import { usePwaOffline } from '@/features/pwa/usePwaOffline'
import {
  clearPendingWrongItems,
  deleteOfflinePack,
  listOfflinePacks,
  listPendingWrongItems,
  saveOfflinePack,
} from '@/utils/offlineDb'

const props = defineProps({
  subject: { type: [Number, String], default: 1 },
  licenseType: { type: String, default: 'C1' },
  regionCode: { type: String, default: 'ALL' },
  identityKey: { type: String, default: 'GUEST' },
  canSyncToServer: { type: Boolean, default: false },
})

const emit = defineEmits(['practice-pack', 'pack-downloaded', 'synced'])

const { isOnline } = usePwaOffline()

const cachedPacks = ref([])
const pendingWrongItems = ref([])
const downloading = ref(false)
const syncing = ref(false)
const statusMessage = ref('')
const statusIsError = ref(false)

const subjectLabel = computed(() => (Number(props.subject) === 4 ? '科目四' : '科目一'))

function regionLabel(code) {
  return normalizeRegionLabel(code)
}

async function refreshLocalState() {
  cachedPacks.value = await listOfflinePacks()
  pendingWrongItems.value = await listPendingWrongItems(props.identityKey)
}

async function handleDownload() {
  downloading.value = true
  statusMessage.value = ''
  statusIsError.value = false
  try {
    const pack = await downloadOfflinePack({
      subject: Number(props.subject) === 4 ? 4 : 1,
      licenseType: props.licenseType || 'C1',
      regionCode: props.regionCode || 'ALL',
    })
    const saved = await saveOfflinePack(pack)
    await refreshLocalState()
    statusMessage.value = `已成功缓存 ${saved.total || saved.questions?.length || 0} 道离线题`
    emit('pack-downloaded', saved)
  } catch (err) {
    statusIsError.value = true
    statusMessage.value = err?.message || '离线刷题包下载失败，请稍后重试'
  } finally {
    downloading.value = false
  }
}

async function handleDeletePack(packKey) {
  await deleteOfflinePack(packKey)
  await refreshLocalState()
}

function formatShanghaiDate(date = new Date()) {
  try {
    const formatted = new Intl.DateTimeFormat('en-CA', {
      timeZone: 'Asia/Shanghai',
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
    }).format(date)
    if (/^\d{4}-\d{2}-\d{2}$/.test(formatted)) {
      return formatted
    }
  } catch {
    // fallback to UTC+8 arithmetic below
  }
  const cstDate = new Date(date.getTime() + 8 * 60 * 60 * 1000)
  return cstDate.toISOString().slice(0, 10)
}

async function handleSyncPending() {
  if (!pendingWrongItems.value.length) return
  syncing.value = true
  statusMessage.value = ''
  statusIsError.value = false
  try {
    const items = pendingWrongItems.value.map((item) => ({
      questionId: item.questionId,
      userAnswer: item.userAnswer,
    }))
    const res = await syncOfflineProgress({
      checkinDate: formatShanghaiDate(new Date()),
      questionsAttempted: items.length,
      studyMinutes: Math.max(1, Math.round(items.length * 0.5)),
      wrongItems: items,
    })
    await clearPendingWrongItems(
      props.identityKey,
      items.map((i) => i.questionId),
    )
    await refreshLocalState()
    statusMessage.value = `已增量同步 ${res?.syncedWrongCount ?? items.length} 道错题至云端`
    emit('synced', res)
  } catch (err) {
    statusIsError.value = true
    statusMessage.value = err?.message || '错题同步失败，请稍后重试'
  } finally {
    syncing.value = false
  }
}

watch(() => props.identityKey, () => {
  refreshLocalState()
})

onMounted(() => {
  refreshLocalState()
})

defineExpose({
  cachedPacks,
  pendingWrongItems,
  refreshLocalState,
  handleDownload,
  handleSyncPending,
})
</script>
