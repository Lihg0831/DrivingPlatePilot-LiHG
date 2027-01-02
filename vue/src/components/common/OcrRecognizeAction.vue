<template>
  <div class="space-y-2.5">
    <div class="flex flex-wrap items-start gap-2.5">
      <div class="flex-1 min-w-[200px]">
        <MediaUploadField
          :scope="scope"
          :onboarding="onboarding"
          value-mode="fileId"
          :model-value="currentFileId ?? ''"
          :preview-url="currentPreviewUrl"
          accept="image/jpeg,image/png,image/webp"
          :max-size-mb="5"
          compact
          :label="uploadLabel"
          :hint="hint"
          :disabled="disabled || recognizing"
          :test-id-prefix="uploadTestIdPrefix"
          @uploaded="handleUploaded"
          @cleared="handleCleared"
        />
      </div>

      <button
        type="button"
        :data-testid="`${testIdPrefix}-ocr-btn`"
        :disabled="disabled || recognizing || !currentFileId"
        class="inline-flex h-8 shrink-0 items-center gap-1.5 rounded-lg border border-blue-200 bg-blue-50 px-3 text-xs font-semibold text-blue-700 transition-colors hover:bg-blue-100 disabled:cursor-not-allowed disabled:opacity-50 dark:border-blue-800 dark:bg-blue-950/50 dark:text-blue-300 dark:hover:bg-blue-900/60 cursor-pointer"
        @click="triggerRecognize"
      >
        <span aria-hidden="true">{{ recognizing ? '⏳' : '✨' }}</span>
        <span>{{ recognizing ? '识别中...' : label }}</span>
      </button>
    </div>

    <p
      v-if="errorMsg"
      :data-testid="`${testIdPrefix}-ocr-error`"
      role="alert"
      class="text-[11.5px] font-medium text-rose-600 dark:text-rose-400"
    >
      {{ errorMsg }}
    </p>

    <div
      v-if="result"
      :data-testid="`${testIdPrefix}-ocr-result`"
      class="rounded-xl border p-3 space-y-2 text-xs"
      :class="result.hasLowConfidence
        ? 'border-amber-300 bg-amber-50/70 dark:border-amber-700 dark:bg-amber-950/30'
        : 'border-emerald-200 bg-emerald-50/60 dark:border-emerald-800 dark:bg-emerald-950/25'"
    >
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div class="flex items-center gap-1.5 font-semibold text-foreground">
          <span>OCR 识别已回填表单</span>
          <span
            class="inline-flex items-center rounded px-1.5 py-0.5 text-[10.5px] font-medium"
            :class="result.degradedMock
              ? 'bg-slate-200/80 text-slate-700 dark:bg-slate-800 dark:text-slate-300'
              : 'bg-blue-100 text-blue-700 dark:bg-blue-900/60 dark:text-blue-300'"
          >
            {{ result.degradedMock ? '本地演示识别' : '云端 OCR' }}
          </span>
        </div>
        <span class="text-[11px] text-muted-foreground tabular-nums">
          平均置信度 {{ formatConfidence(result.avgConfidence) }}
        </span>
      </div>

      <p
        v-if="result.hasLowConfidence"
        :data-testid="`${testIdPrefix}-ocr-review-banner`"
        class="rounded-lg border border-amber-300 bg-amber-100/80 px-2.5 py-1.5 text-[11.5px] font-medium text-amber-900 dark:border-amber-700 dark:bg-amber-950/60 dark:text-amber-200"
      >
        以下标黄字段置信度低于 85%，请人工核对无误后再提交确认。
      </p>

      <div class="grid grid-cols-1 gap-1.5 sm:grid-cols-2">
        <div
          v-for="(field, key) in result.fields"
          :key="key"
          :data-testid="`${testIdPrefix}-ocr-field-${key}`"
          class="flex items-center justify-between gap-2 rounded-lg border px-2.5 py-1.5"
          :class="field.needsReview
            ? 'border-amber-400 bg-amber-100/70 text-amber-950 dark:border-amber-600 dark:bg-amber-950/60 dark:text-amber-100'
            : 'border-border/70 bg-background/80 text-foreground'"
        >
          <div class="min-w-0">
            <div class="text-[10.5px] text-muted-foreground">{{ field.label || key }}</div>
            <div class="truncate font-medium">{{ field.value || '—' }}</div>
          </div>
          <div class="flex shrink-0 flex-col items-end gap-0.5">
            <span
              class="text-[10.5px] font-semibold tabular-nums"
              :class="field.needsReview ? 'text-amber-800 dark:text-amber-300' : 'text-emerald-700 dark:text-emerald-300'"
            >
              {{ formatConfidence(field.confidence) }}
            </span>
            <span
              v-if="field.needsReview"
              :data-testid="`${testIdPrefix}-ocr-review-${key}`"
              class="rounded bg-amber-500/20 px-1 py-0.2 text-[10px] font-bold text-amber-900 dark:text-amber-200"
            >
              需人工复核
            </span>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import MediaUploadField from './MediaUploadField.vue'
import { recognizeOcr } from '@/api/ocr'

const props = defineProps({
  docType: { type: String, required: true },
  scope: { type: String, default: 'QUALIFICATION_DOC' },
  onboarding: { type: Boolean, default: false },
  fileId: { type: [Number, String], default: null },
  bindToken: { type: String, default: '' },
  previewUrl: { type: String, default: '' },
  label: { type: String, default: '智能识别自动填表' },
  uploadLabel: { type: String, default: '上传证件照片' },
  hint: { type: String, default: '支持 JPG/PNG/WEBP，不超过 5 MB' },
  disabled: { type: Boolean, default: false },
  testIdPrefix: { type: String, default: 'ocr-action' },
  uploadTestIdPrefix: { type: String, default: 'ocr-upload' },
})

const emit = defineEmits(['uploaded', 'cleared', 'recognized'])

const internalFileId = ref(null)
const internalBindToken = ref('')
const internalPreviewUrl = ref('')
const recognizing = ref(false)
const errorMsg = ref('')
const result = ref(null)

const currentFileId = computed(() => props.fileId ?? internalFileId.value)
const currentBindToken = computed(() => props.bindToken || internalBindToken.value)
const currentPreviewUrl = computed(() => props.previewUrl || internalPreviewUrl.value)

watch(
  () => props.fileId,
  (val) => {
    if (!val) {
      internalFileId.value = null
      result.value = null
    }
  },
)

function formatConfidence(val) {
  const num = Number(val)
  if (!Number.isFinite(num)) return '—'
  return `${num.toFixed(1)}%`
}

function handleUploaded(vo) {
  internalFileId.value = vo?.fileId ?? null
  internalBindToken.value = vo?.bindToken || ''
  internalPreviewUrl.value = vo?.previewUrl || vo?.url || ''
  errorMsg.value = ''
  result.value = null
  emit('uploaded', vo)
}

function handleCleared() {
  internalFileId.value = null
  internalBindToken.value = ''
  internalPreviewUrl.value = ''
  errorMsg.value = ''
  result.value = null
  emit('cleared')
}

async function triggerRecognize() {
  if (props.disabled || recognizing.value || !currentFileId.value) return
  errorMsg.value = ''
  recognizing.value = true
  try {
    const payload = {
      docType: props.docType,
      mediaFileId: Number(currentFileId.value),
    }
    if (props.onboarding && currentBindToken.value) {
      payload.onboardingBindToken = currentBindToken.value
    }
    const vo = await recognizeOcr(payload)
    result.value = vo
    emit('recognized', {
      ...vo,
      fileId: currentFileId.value,
      bindToken: currentBindToken.value,
      previewUrl: currentPreviewUrl.value,
    })
  } catch (err) {
    errorMsg.value = err?.displayMessage || err?.message || '证件识别失败，请手动填写核对'
  } finally {
    recognizing.value = false
  }
}

defineExpose({
  triggerRecognize,
  result,
  recognizing,
  errorMsg,
})
</script>
