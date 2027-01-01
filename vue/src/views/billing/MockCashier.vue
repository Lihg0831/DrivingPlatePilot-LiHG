<template>
  <div class="min-h-screen bg-slate-50 text-slate-900 dark:bg-zinc-950 dark:text-zinc-100 flex flex-col items-center justify-center p-4 sm:p-6">
    <div class="w-full max-w-xl space-y-4">
      <div class="flex items-center justify-between gap-3">
        <div class="flex items-center gap-2.5">
          <span class="inline-flex size-9 items-center justify-center rounded-xl bg-blue-600 text-white shadow-xs">
            <ShieldCheck class="size-5" aria-hidden="true" />
          </span>
          <div>
            <h1 class="text-base sm:text-lg font-bold tracking-tight">驾考直通车 · 本地安全沙箱收银台</h1>
            <p class="text-xs text-slate-500 dark:text-zinc-400">HMAC-SHA256 签名校验 · 无支付宝密钥兜底调试模式</p>
          </div>
        </div>
        <Badge variant="outline" class="border-amber-300 bg-amber-50 text-amber-800 dark:border-amber-800 dark:bg-amber-950/50 dark:text-amber-300">
          LOCAL_MOCK
        </Badge>
      </div>

      <Card class="shadow-sm border-slate-200 dark:border-zinc-800">
        <CardHeader class="border-b border-slate-100 dark:border-zinc-800 pb-4">
          <CardTitle class="text-sm font-semibold flex items-center justify-between gap-2">
            <span>待支付学费账单信息</span>
            <span v-if="info?.channel" class="text-xs font-normal text-slate-500">
              终端：{{ info.channel === 'WAP_H5' ? '手机 H5 (WAP)' : '电脑网页 (PC)' }}
            </span>
          </CardTitle>
          <CardDescription class="text-xs">
            请核对班型与期次金额，选择模拟结果以完成交易联调与幂等入账验证。
          </CardDescription>
        </CardHeader>

        <CardContent class="pt-5 space-y-5">
          <div v-if="loading" class="space-y-3" aria-busy="true" data-testid="mock-cashier-loading">
            <Skeleton class="h-12 w-40 mx-auto" />
            <Skeleton class="h-24 w-full rounded-xl" />
          </div>

          <WsErrorBanner
            v-else-if="loadError"
            :message="loadError"
            :loading="loading"
            test-id="mock-cashier-error"
            @retry="loadInfo"
          />

          <template v-else-if="info">
            <div class="rounded-2xl bg-gradient-to-br from-blue-50 to-slate-50 dark:from-blue-950/30 dark:to-zinc-900 border border-blue-100 dark:border-blue-900/50 px-5 py-4 text-center space-y-1">
              <div class="text-xs text-slate-500 dark:text-zinc-400">应付金额（人民币）</div>
              <div class="text-3xl font-extrabold tabular-nums tracking-tight text-blue-600 dark:text-blue-400" data-testid="mock-cashier-amount">
                ¥{{ formatMoney(info.amount) }}
              </div>
              <div class="text-xs font-medium text-slate-700 dark:text-zinc-300">
                {{ info.packageName || '驾校培训班型' }}
                <span v-if="info.phaseTitle"> · 第 {{ info.phaseNo || 1 }} 期（{{ info.phaseTitle }}）</span>
              </div>
            </div>

            <dl class="grid grid-cols-1 sm:grid-cols-2 gap-x-4 gap-y-2.5 rounded-xl border border-slate-200 dark:border-zinc-800 bg-slate-50/70 dark:bg-zinc-900/50 p-4 text-xs">
              <div>
                <dt class="text-slate-500 dark:text-zinc-400">所属驾校</dt>
                <dd class="mt-0.5 font-medium text-slate-900 dark:text-zinc-100">{{ info.schoolName || '—' }}</dd>
              </div>
              <div>
                <dt class="text-slate-500 dark:text-zinc-400">商户交易号</dt>
                <dd class="mt-0.5 font-mono text-slate-900 dark:text-zinc-100 break-all" data-testid="mock-cashier-trade-no">
                  {{ info.outTradeNo }}
                </dd>
              </div>
              <div>
                <dt class="text-slate-500 dark:text-zinc-400">学费订单号</dt>
                <dd class="mt-0.5 font-mono text-slate-900 dark:text-zinc-100">{{ info.orderNo || '—' }}</dd>
              </div>
              <div>
                <dt class="text-slate-500 dark:text-zinc-400">账单编号 / 状态</dt>
                <dd class="mt-0.5 font-mono text-slate-900 dark:text-zinc-100">
                  {{ info.billNo || '—' }} · {{ info.txStatus || 'WAIT_BUYER_PAY' }}
                </dd>
              </div>
            </dl>

            <div
              v-if="resultNotice"
              data-testid="mock-cashier-result-notice"
              class="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-xs text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/40 dark:text-emerald-200"
            >
              {{ resultNotice }}
            </div>

            <div class="grid grid-cols-1 sm:grid-cols-2 gap-2.5 pt-1">
              <Button
                type="button"
                class="w-full"
                :disabled="submitting"
                data-testid="mock-pay-success-btn"
                @click="submitAction('SUCCESS')"
              >
                <Loader2 v-if="submitting && activeAction === 'SUCCESS'" class="size-4 animate-spin" aria-hidden="true" />
                <CheckCircle2 v-else class="size-4" aria-hidden="true" />
                <span>确认模拟支付成功</span>
              </Button>

              <Button
                type="button"
                variant="outline"
                class="w-full"
                :disabled="submitting"
                data-testid="mock-pay-pending-btn"
                @click="submitAction('PENDING')"
              >
                <Clock class="size-4" aria-hidden="true" />
                <span>模拟待支付挂起（测对账）</span>
              </Button>

              <Button
                type="button"
                variant="outline"
                class="w-full text-red-600 hover:text-red-700 hover:bg-red-50"
                :disabled="submitting"
                data-testid="mock-pay-failed-btn"
                @click="submitAction('FAILED')"
              >
                <XCircle class="size-4" aria-hidden="true" />
                <span>模拟支付失败</span>
              </Button>

              <Button
                type="button"
                variant="ghost"
                class="w-full"
                :disabled="submitting"
                data-testid="mock-pay-cancel-btn"
                @click="submitAction('CANCEL')"
              >
                <span>取消支付并返回</span>
              </Button>
            </div>
          </template>
        </CardContent>
      </Card>

      <div class="text-center">
        <Button type="button" variant="link" size="sm" @click="navigateBack">
          返回班型与学费中心
        </Button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { CheckCircle2, Clock, Loader2, ShieldCheck, XCircle } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { ensureFreshAccessToken } from '@/api/authSession'
import { confirmMockCashier, fetchMockCashierInfo } from '@/api/billing'
import { isHandledApiError } from '@/api/request'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Skeleton } from '@/components/ui/skeleton'
import { WsErrorBanner } from '@/components/workspace'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const loading = ref(true)
const loadError = ref('')
const info = ref(null)
const submitting = ref(false)
const activeAction = ref('')
const resultNotice = ref('')

const signedParams = computed(() => ({
  outTradeNo: String(route.query?.outTradeNo || ''),
  amount: String(route.query?.amount || ''),
  channel: String(route.query?.channel || 'PC_PAGE'),
  exp: Number(route.query?.exp || 0),
  sig: String(route.query?.sig || ''),
}))

function formatMoney(val) {
  const num = Number(val ?? 0)
  return Number.isFinite(num) ? num.toFixed(2) : '0.00'
}

function resolveBackPath(rawReturnUrl) {
  if (typeof rawReturnUrl === 'string' && rawReturnUrl.trim()) {
    const trimmed = rawReturnUrl.trim()
    if (trimmed.startsWith('/app/') && !trimmed.startsWith('//')) {
      return trimmed
    }
    try {
      const parsed = new URL(trimmed, window.location.origin)
      if (parsed.origin === window.location.origin && parsed.pathname.startsWith('/app/')) {
        return `${parsed.pathname}${parsed.search}`
      }
    } catch {
      // fallback below
    }
  }
  return '/app/billing'
}

async function navigateBack(rawReturnUrl) {
  const target = resolveBackPath(rawReturnUrl || info.value?.returnUrl)
  await router.push(target)
}

async function loadInfo() {
  const q = signedParams.value
  if (!q.outTradeNo || !q.amount || !q.exp || !q.sig) {
    loading.value = false
    loadError.value = '收银台签名参数缺失，请从账单中心重新发起支付。'
    return
  }
  loading.value = true
  loadError.value = ''
  try {
    info.value = await fetchMockCashierInfo(q)
  } catch (err) {
    loadError.value = err?.message || '模拟收银台验签失败或交易已失效'
  } finally {
    loading.value = false
  }
}

async function submitAction(result) {
  if (submitting.value || !info.value) return
  const q = signedParams.value
  submitting.value = true
  activeAction.value = result
  resultNotice.value = ''
  try {
    const res = await confirmMockCashier({
      outTradeNo: q.outTradeNo,
      amount: Number(q.amount),
      channel: q.channel,
      exp: q.exp,
      sig: q.sig,
      result,
    })

    if (result === 'SUCCESS') {
      if (userStore.token) {
        await ensureFreshAccessToken({ forceRefresh: true })
        await userStore.loadProfile?.()
      }
      ElMessage.success('模拟支付成功，学费已入账')
      await navigateBack(res?.returnUrl)
      return
    }

    if (result === 'PENDING') {
      resultNotice.value = '交易已保持待支付挂起状态，可返回账单中心点击「同步状态」或由管理员运行对账补单。'
      ElMessage.info('已置为待支付挂起状态')
      await loadInfo()
      return
    }

    ElMessage.warning(result === 'FAILED' ? '已模拟支付失败，账单仍可重新支付' : '已取消本次支付')
    await navigateBack(res?.returnUrl)
  } catch (err) {
    if (!isHandledApiError(err)) {
      ElMessage.error(err?.message || '模拟收银台提交失败')
    }
  } finally {
    submitting.value = false
    activeAction.value = ''
  }
}

onMounted(() => {
  void loadInfo()
})
</script>
