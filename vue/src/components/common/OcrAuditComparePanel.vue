<template>
  <div class="space-y-3" data-testid="ocr-audit-compare-panel">
    <div v-if="loading" class="rounded-lg border border-border bg-muted/30 p-4 text-xs text-muted-foreground">
      正在加载证件与 OCR 审核对比数据...
    </div>

    <div
      v-else-if="hasContent"
      class="grid grid-cols-1 gap-4"
      :class="displayImages.length && items.length ? 'lg:grid-cols-2' : ''"
    >
      <!-- 左侧：不可选中防去除水印证件原图 -->
      <div v-if="displayImages.length" class="space-y-2.5">
        <div
          v-for="(img, idx) in displayImages"
          :key="`${img.fileId || 'fb'}-${idx}-${img.url}`"
          class="rounded-xl border border-border bg-white dark:bg-slate-950 p-2 space-y-1.5"
        >
          <div class="flex items-center justify-between gap-2 text-[11px] text-muted-foreground">
            <span>{{ img.label || '证件原图' }}</span>
            <button
              type="button"
              data-testid="ocr-compare-zoom-btn"
              class="font-medium text-primary hover:underline cursor-pointer"
              @click="openZoom(img.url)"
            >
              查看大图
            </button>
          </div>
          <div
            class="relative overflow-hidden rounded-lg border border-border/80 bg-slate-50 dark:bg-slate-900 select-none cursor-zoom-in"
            data-testid="ocr-watermark-container"
            @click="openZoom(img.url)"
          >
            <img
              :src="img.url"
              :alt="img.label || '资质证件'"
              draggable="false"
              class="max-h-56 w-full object-contain pointer-events-none select-none"
            />
            <!-- 前端纯 CSS + SVG 不可选中对角水印叠层（零 AWT） -->
            <div
              aria-hidden="true"
              data-testid="ocr-watermark-overlay"
              class="pointer-events-none absolute inset-0 z-10 overflow-hidden select-none opacity-45"
              :style="watermarkTileStyle"
            >
              <svg class="h-full w-full" xmlns="http://www.w3.org/2000/svg">
                <defs>
                  <pattern
                    :id="`${patternId}-${idx}`"
                    width="220"
                    height="110"
                    patternUnits="userSpaceOnUse"
                    patternTransform="rotate(-24)"
                  >
                    <text
                      x="10"
                      y="52"
                      fill="rgba(15, 23, 42, 0.38)"
                      font-size="11"
                      font-weight="600"
                      font-family="sans-serif"
                    >
                      {{ watermarkText }}
                    </text>
                  </pattern>
                </defs>
                <rect width="100%" height="100%" :fill="`url(#${patternId}-${idx})`" />
              </svg>
            </div>
          </div>
        </div>
      </div>

      <!-- 右侧：OCR 提取值 vs 填报值差异对比表 -->
      <div v-if="items.length" class="rounded-xl border border-border bg-[var(--ws-surface-muted,#f8fafc)] p-3 space-y-2.5">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div class="text-xs font-semibold text-foreground">
            OCR 提取与填报核验对比
          </div>
          <div class="flex items-center gap-1.5">
            <span
              v-if="compareData?.avgConfidence != null"
              class="text-[11px] text-muted-foreground tabular-nums"
            >
              均置信度 {{ Number(compareData.avgConfidence).toFixed(1) }}%
            </span>
            <span
              v-if="compareData?.ocrTaskId != null"
              data-testid="ocr-compare-diff-summary"
              class="inline-flex items-center rounded-md border px-2 py-0.5 text-[10.5px] font-semibold"
              :class="hasAnyDoubt
                ? 'border-amber-300 bg-amber-50 text-amber-800 dark:border-amber-700 dark:bg-amber-950/60 dark:text-amber-200'
                : 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/60 dark:text-emerald-200'"
            >
              {{ hasAnyDoubt ? '存在存疑差异' : '一致' }}
            </span>
          </div>
        </div>

        <div class="divide-y divide-border/70 rounded-lg border border-border/70 bg-background">
          <div
            v-for="item in items"
            :key="item.fieldKey"
            :data-testid="`ocr-compare-row-${item.fieldKey}`"
            class="grid grid-cols-12 items-center gap-2 px-2.5 py-2 text-xs"
            :class="item.matched === false
              ? 'bg-amber-50/70 dark:bg-amber-950/35'
              : ''"
          >
            <div class="col-span-4 min-w-0">
              <div class="font-medium text-foreground truncate">{{ item.label }}</div>
              <div
                v-if="item.confidence != null"
                class="text-[10.5px] tabular-nums"
                :class="item.needsReview ? 'text-amber-700 font-semibold dark:text-amber-300' : 'text-muted-foreground'"
              >
                置信度 {{ Number(item.confidence).toFixed(1) }}%
              </div>
            </div>
            <div class="col-span-3 min-w-0 break-all">
              <div class="text-[10px] text-muted-foreground">OCR 识别</div>
              <div class="text-foreground">{{ item.ocrValue || '—' }}</div>
            </div>
            <div class="col-span-3 min-w-0 break-all">
              <div class="text-[10px] text-muted-foreground">填报值</div>
              <div class="font-medium text-foreground">{{ item.submittedValue || '—' }}</div>
            </div>
            <div class="col-span-2 flex justify-end">
              <span
                :data-testid="`ocr-compare-status-${item.fieldKey}`"
                class="inline-flex items-center rounded px-1.5 py-0.5 text-[10.5px] font-semibold whitespace-nowrap"
                :class="badgeClass(item)"
              >
                {{ item.statusLabel }}
              </span>
            </div>
          </div>
        </div>
      </div>
    </div>

    <Teleport v-if="zoomUrl && canTeleport" to="body">
      <div
        data-ws-portal
        data-testid="ocr-compare-lightbox"
        role="dialog"
        aria-modal="true"
        aria-label="带水印证件大图预览"
        class="fixed inset-0 z-[2750] flex items-center justify-center bg-slate-950/85 p-4 select-none"
        @click.self="zoomUrl = ''"
      >
        <div class="relative max-w-[92vw] max-h-[88vh] overflow-hidden rounded-xl bg-white">
          <img
            :src="zoomUrl"
            alt="带水印证件大图"
            draggable="false"
            class="max-w-[90vw] max-h-[84vh] object-contain pointer-events-none select-none"
          />
          <div
            aria-hidden="true"
            class="pointer-events-none absolute inset-0 z-10 overflow-hidden select-none opacity-45"
          >
            <svg class="h-full w-full" xmlns="http://www.w3.org/2000/svg">
              <defs>
                <pattern
                  :id="`${patternId}-zoom`"
                  width="220"
                  height="110"
                  patternUnits="userSpaceOnUse"
                  patternTransform="rotate(-24)"
                >
                  <text
                    x="10"
                    y="52"
                    fill="rgba(15, 23, 42, 0.38)"
                    font-size="11"
                    font-weight="600"
                    font-family="sans-serif"
                  >
                    {{ watermarkText }}
                  </text>
                </pattern>
              </defs>
              <rect width="100%" height="100%" :fill="`url(#${patternId}-zoom)`" />
            </svg>
          </div>
          <button
            type="button"
            aria-label="关闭大图预览"
            class="absolute top-2 right-2 z-20 size-8 rounded-full bg-slate-900/90 text-white text-sm font-bold shadow-lg hover:bg-slate-800 cursor-pointer"
            @click="zoomUrl = ''"
          >
            ✕
          </button>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { fetchOcrAuditCompare } from '@/api/ocr'

const props = defineProps({
  targetType: { type: String, required: true },
  targetId: { type: [Number, String], default: null },
  fallbackImageUrl: { type: String, default: '' },
  active: { type: Boolean, default: true },
})

const loading = ref(false)
const compareData = ref(null)
const zoomUrl = ref('')
const canTeleport = typeof document !== 'undefined' && !!document.body
const patternId = `ocr-wm-${Math.random().toString(36).slice(2, 9)}`

let latestReqId = 0

const displayImages = computed(() => {
  const imgs = Array.isArray(compareData.value?.images) ? compareData.value.images : []
  if (imgs.length > 0) return imgs
  if (props.fallbackImageUrl) {
    return [{ label: '资质证件附件', fileId: null, url: props.fallbackImageUrl }]
  }
  return []
})

const items = computed(() => (Array.isArray(compareData.value?.items) ? compareData.value.items : []))
const hasContent = computed(() => displayImages.value.length > 0 || items.value.length > 0)
const hasAnyDoubt = computed(() =>
  Number(compareData.value?.extractedDiffFlag) === 1
  || items.value.some((i) => i.matched === false || i.needsReview),
)

const watermarkText = computed(() => {
  const reviewer = compareData.value?.reviewerLabel || '平台审核'
  const at = compareData.value?.reviewedAt || ''
  return at ? `仅限审核 · ${reviewer} · ${at}` : `仅限平台审核 · ${reviewer}`
})

const watermarkTileStyle = computed(() => ({
  backgroundImage: 'repeating-linear-gradient(-24deg, rgba(15,23,42,0.03) 0px, rgba(15,23,42,0.03) 1px, transparent 1px, transparent 28px)',
}))

function badgeClass(item) {
  if (item.matched === true) {
    return 'bg-emerald-100 text-emerald-800 dark:bg-emerald-950/70 dark:text-emerald-300'
  }
  if (item.matched === false) {
    return 'bg-amber-200/80 text-amber-950 dark:bg-amber-900/70 dark:text-amber-200'
  }
  return 'bg-muted text-muted-foreground'
}

function openZoom(url) {
  if (url) zoomUrl.value = url
}

async function loadCompare() {
  if (!props.active || !props.targetId) {
    compareData.value = null
    return
  }
  const reqId = ++latestReqId
  loading.value = true
  try {
    const res = await fetchOcrAuditCompare(props.targetType, props.targetId, {
      silentError: true,
      skipUnauthorizedRedirect: true,
    })
    if (reqId === latestReqId) {
      compareData.value = res || null
    }
  } catch {
    if (reqId === latestReqId) {
      compareData.value = null
    }
  } finally {
    if (reqId === latestReqId) {
      loading.value = false
    }
  }
}

watch(
  () => [props.active, props.targetType, props.targetId],
  () => {
    void loadCompare()
  },
  { immediate: true },
)
</script>
