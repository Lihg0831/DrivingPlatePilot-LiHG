<template>
  <div class="min-h-screen bg-slate-50 text-slate-900">
    <header class="border-b border-slate-200 bg-white">
      <div class="mx-auto flex max-w-4xl items-center justify-between gap-4 px-5 py-3.5">
        <div class="flex items-center gap-2.5">
          <BrandMark :size="24" />
          <div>
            <div class="text-sm font-bold text-slate-900">驾考直通车 · 合规与法律中心</div>
            <div class="text-[11px] text-slate-500">个人信息保护与平台服务规则公开查阅</div>
          </div>
        </div>
        <div class="flex items-center gap-2">
          <router-link
            to="/"
            class="rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-100"
          >
            返回首页
          </router-link>
          <router-link
            to="/login"
            class="rounded-lg bg-blue-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-blue-700"
          >
            登录工作台
          </router-link>
        </div>
      </div>
    </header>

    <main class="mx-auto max-w-4xl px-5 py-8 space-y-6">
      <div class="flex flex-wrap items-center gap-2">
        <button
          v-for="tab in DOC_TABS"
          :key="tab.docType"
          type="button"
          :data-testid="`legal-tab-${tab.docType}`"
          class="rounded-lg border px-3.5 py-2 text-xs font-semibold transition-colors cursor-pointer"
          :class="activeType === tab.docType
            ? 'border-blue-600 bg-blue-600 text-white'
            : 'border-slate-200 bg-white text-slate-700 hover:bg-slate-100'"
          @click="switchDocType(tab.docType)"
        >
          {{ tab.label }}
        </button>
      </div>

      <div v-if="loading" class="rounded-xl border border-slate-200 bg-white p-8 text-center text-sm text-slate-500">
        正在加载合规文本…
      </div>

      <div v-else-if="loadError" class="rounded-xl border border-red-200 bg-red-50 p-6 text-sm text-red-700">
        {{ loadError }}
      </div>

      <article
        v-else-if="activeDocument"
        data-testid="legal-document-article"
        class="rounded-2xl border border-slate-200 bg-white p-6 sm:p-8 shadow-xs space-y-4"
      >
        <div class="flex flex-wrap items-baseline justify-between gap-2 border-b border-slate-200 pb-4">
          <div>
            <h1 class="text-xl font-bold text-slate-900">{{ activeDocument.title }}</h1>
            <p class="mt-1 text-xs text-slate-500">
              当前版本：<span class="font-mono font-semibold text-slate-700">{{ activeDocument.version }}</span>
              <span v-if="activeDocument.effectiveAt"> · 生效时间：{{ activeDocument.effectiveAt }}</span>
              <span v-if="activeDocument.builtInFallback"> · 标准兜底文本</span>
            </p>
          </div>
          <span
            v-if="activeDocument.isMajor"
            class="inline-flex items-center rounded-full border border-blue-200 bg-blue-50 px-2.5 py-0.5 text-[11px] font-medium text-blue-700"
          >
            核心约束协议
          </span>
        </div>

        <div class="space-y-2 text-sm leading-7 text-slate-700 whitespace-pre-wrap">
          {{ activeDocument.contentMd }}
        </div>
      </article>
    </main>
  </div>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import BrandMark from '@/components/BrandMark.vue'
import { getCurrentLegalDocuments } from '@/api/compliance'

const DOC_TABS = [
  { docType: 'PRIVACY_POLICY', label: '隐私政策', routePath: '/legal/privacy' },
  { docType: 'TERMS_OF_SERVICE', label: '用户服务协议', routePath: '/legal/terms' },
  { docType: 'THIRD_PARTY_SHARING', label: '第三方数据共享清单', routePath: '/legal/privacy' },
]

const route = useRoute()
const router = useRouter()

const loading = ref(false)
const loadError = ref('')
const documents = ref([])
const activeType = ref(resolveInitialDocType(route.path))

function resolveInitialDocType(path) {
  if (typeof path === 'string' && path.includes('/legal/terms')) {
    return 'TERMS_OF_SERVICE'
  }
  return 'PRIVACY_POLICY'
}

const activeDocument = computed(() =>
  documents.value.find((d) => d.docType === activeType.value) || documents.value[0] || null,
)

function switchDocType(docType) {
  activeType.value = docType
  if (docType === 'TERMS_OF_SERVICE' && route.path !== '/legal/terms') {
    void router.replace('/legal/terms')
  } else if (docType === 'PRIVACY_POLICY' && route.path !== '/legal/privacy') {
    void router.replace('/legal/privacy')
  }
}

async function loadDocuments() {
  loading.value = true
  loadError.value = ''
  try {
    const res = await getCurrentLegalDocuments()
    documents.value = Array.isArray(res) ? res : []
  } catch (err) {
    loadError.value = err?.message || '合规协议加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

watch(() => route.path, (newPath) => {
  if (activeType.value !== 'THIRD_PARTY_SHARING') {
    activeType.value = resolveInitialDocType(newPath)
  }
})

onMounted(() => {
  void loadDocuments()
})
</script>
