<template>
  <div class="space-y-2">
    <input
      ref="fileInputRef"
      type="file"
      class="hidden"
      :accept="accept"
      :disabled="disabled || uploading"
      :data-testid="`${testIdPrefix}-input`"
      @change="handleFileChange"
    />

    <div class="flex flex-wrap items-center gap-2.5">
      <button
        type="button"
        :data-testid="`${testIdPrefix}-trigger`"
        :disabled="disabled || uploading"
        class="inline-flex items-center gap-1.5 rounded-lg border border-[var(--ws-border,#cbd5e1)] bg-[var(--ws-surface,#ffffff)] px-3 text-xs font-medium text-[var(--ws-ink,#0f172a)] transition-colors hover:bg-[var(--ws-surface-muted,#f8fafc)] disabled:cursor-not-allowed disabled:opacity-50 cursor-pointer"
        :class="compact ? 'h-8 py-1' : 'h-9 py-1.5'"
        @click="openFilePicker"
      >
        <span aria-hidden="true">{{ uploading ? '⏳' : '📷' }}</span>
        <span>{{ uploading ? '上传中...' : label }}</span>
      </button>

      <div
        v-if="resolvedPreview"
        class="inline-flex items-center gap-2 rounded-lg border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface-muted,#f8fafc)] p-1 pr-2"
      >
        <button
          type="button"
          class="overflow-hidden rounded-md border border-[var(--ws-border,#e2e8f0)] bg-white cursor-zoom-in"
          aria-label="预览已上传图片"
          @click="lightboxOpen = true"
        >
          <img
            :src="resolvedPreview"
            :alt="label"
            :data-testid="`${testIdPrefix}-preview`"
            class="h-10 w-10 object-cover block"
          />
        </button>
        <button
          type="button"
          :data-testid="`${testIdPrefix}-clear`"
          :disabled="disabled || uploading"
          class="rounded px-1.5 py-0.5 text-[11px] font-medium text-rose-600 hover:bg-rose-50 dark:text-rose-400 dark:hover:bg-rose-950/40 cursor-pointer disabled:opacity-50"
          @click="clearFile"
        >
          移除
        </button>
      </div>
    </div>

    <p v-if="hint && !errorMsg" class="text-[11.5px] text-[var(--ws-ink-muted,#64748b)]">
      {{ hint }}
    </p>
    <p
      v-if="errorMsg"
      :data-testid="`${testIdPrefix}-error`"
      role="alert"
      class="text-[11.5px] font-medium text-rose-600 dark:text-rose-400"
    >
      {{ errorMsg }}
    </p>

    <Teleport v-if="lightboxOpen && canTeleport" to="body">
      <div
        data-ws-portal
        :data-testid="`${testIdPrefix}-lightbox`"
        role="dialog"
        aria-modal="true"
        aria-label="图片大图预览"
        class="fixed inset-0 z-[2700] flex items-center justify-center bg-slate-950/80 p-4"
        @click.self="lightboxOpen = false"
      >
        <div class="relative max-w-[92vw] max-h-[88vh]">
          <img
            :src="resolvedPreview"
            :alt="label"
            class="max-w-[90vw] max-h-[84vh] rounded-xl object-contain shadow-2xl bg-white"
          />
          <button
            type="button"
            aria-label="关闭大图预览"
            class="absolute -top-3 -right-3 size-8 rounded-full bg-slate-900/90 text-white text-sm font-bold shadow-lg hover:bg-slate-800 cursor-pointer"
            @click="lightboxOpen = false"
          >
            ✕
          </button>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'

const props = defineProps({
  scope: { type: String, default: 'AVATAR' },
  onboarding: { type: Boolean, default: false },
  modelValue: { type: [String, Number], default: '' },
  valueMode: { type: String, default: 'url' }, // 'url' | 'fileId'
  previewUrl: { type: String, default: '' },
  accept: { type: String, default: 'image/jpeg,image/png,image/webp' },
  maxSizeMb: { type: Number, default: 5 },
  label: { type: String, default: '上传图片' },
  hint: { type: String, default: '' },
  disabled: { type: Boolean, default: false },
  compact: { type: Boolean, default: false },
  testIdPrefix: { type: String, default: 'media-upload' },
})

const emit = defineEmits(['update:modelValue', 'update:previewUrl', 'uploaded', 'cleared'])

const fileInputRef = ref(null)
const uploading = ref(false)
const errorMsg = ref('')
const internalPreview = ref('')
const lightboxOpen = ref(false)
const canTeleport = typeof document !== 'undefined' && !!document.body

function isSafeImageSrc(val) {
  const s = String(val || '').trim()
  return /^(https?:\/\/|\/(?!\/))/i.test(s)
}

const resolvedPreview = computed(() => {
  if (isSafeImageSrc(internalPreview.value)) return internalPreview.value
  if (isSafeImageSrc(props.previewUrl)) return props.previewUrl
  if (props.valueMode === 'url' && isSafeImageSrc(props.modelValue)) return String(props.modelValue).trim()
  return ''
})

watch(
  () => [props.modelValue, props.previewUrl],
  ([val, prev]) => {
    if (!val && !prev) {
      internalPreview.value = ''
    } else if (isSafeImageSrc(prev)) {
      internalPreview.value = prev
    } else if (props.valueMode === 'url' && isSafeImageSrc(val)) {
      internalPreview.value = String(val).trim()
    }
  },
)

function handleKeydown(event) {
  if (lightboxOpen.value && event.key === 'Escape') {
    event.preventDefault()
    lightboxOpen.value = false
  }
}

watch(lightboxOpen, (open) => {
  if (typeof window === 'undefined') return
  if (open) window.addEventListener('keydown', handleKeydown)
  else window.removeEventListener('keydown', handleKeydown)
})

onBeforeUnmount(() => {
  if (typeof window !== 'undefined') {
    window.removeEventListener('keydown', handleKeydown)
  }
})

function openFilePicker() {
  if (props.disabled || uploading.value) return
  errorMsg.value = ''
  fileInputRef.value?.click()
}

function isAcceptedFile(file) {
  const mime = String(file?.type || '').toLowerCase()
  const name = String(file?.name || '').toLowerCase()
  if (mime === 'image/svg+xml' || name.endsWith('.svg') || mime === 'text/html' || name.endsWith('.html')) {
    return false
  }
  const tokens = String(props.accept || '')
    .split(',')
    .map((s) => s.trim().toLowerCase())
    .filter(Boolean)
  if (!tokens.length) return true
  return tokens.some((tok) => {
    if (tok.startsWith('.')) return name.endsWith(tok)
    if (tok.endsWith('/*')) return mime.startsWith(tok.slice(0, -1))
    if (mime) return mime === tok
    // Fallback by extension if browser omits file.type
    if (tok === 'image/jpeg') return name.endsWith('.jpg') || name.endsWith('.jpeg')
    if (tok === 'image/png') return name.endsWith('.png')
    if (tok === 'image/webp') return name.endsWith('.webp')
    if (tok === 'image/gif') return name.endsWith('.gif')
    return false
  })
}

async function handleFileChange(event) {
  const input = event?.target
  const file = input?.files?.[0]
  if (!file) return

  errorMsg.value = ''
  if (!isAcceptedFile(file)) {
    errorMsg.value = '不支持的文件格式，请上传受支持的图片文件'
    if (input) input.value = ''
    return
  }
  const maxBytes = props.maxSizeMb * 1024 * 1024
  if (file.size > maxBytes) {
    errorMsg.value = `文件大小不能超过 ${props.maxSizeMb} MB`
    if (input) input.value = ''
    return
  }

  uploading.value = true
  try {
    const { uploadMediaFile, uploadOnboardingFile } = await import('@/api/storage')
    const res = props.onboarding
      ? await uploadOnboardingFile(file)
      : await uploadMediaFile(file, props.scope)
    const nextPreview = res?.previewUrl || res?.url || ''
    const nextVal = props.valueMode === 'fileId'
      ? (res?.fileId ?? '')
      : (res?.url || res?.previewUrl || '')
    internalPreview.value = nextPreview
    emit('update:modelValue', nextVal)
    emit('update:previewUrl', nextPreview)
    emit('uploaded', res)
  } catch (err) {
    errorMsg.value = err?.displayMessage || err?.message || '上传失败，请稍后重试'
  } finally {
    uploading.value = false
    if (input) input.value = ''
  }
}

function clearFile() {
  internalPreview.value = ''
  errorMsg.value = ''
  emit('update:modelValue', '')
  emit('update:previewUrl', '')
  emit('cleared')
}
</script>
