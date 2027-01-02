<template>
  <div class="space-y-4">
    <WsFilterBar>
      <div class="flex flex-wrap items-center gap-1.5">
        <Button
          v-for="item in ORDER_STATUS_FILTERS"
          :key="item.value || 'ALL'"
          type="button"
          size="sm"
          class="h-8 px-2.5 text-xs"
          :variant="orderFilter.status === item.value ? 'default' : 'outline'"
          @click="orderFilter.status = item.value; loadOrders()"
        >
          {{ item.label }}
        </Button>
      </div>
      <template v-if="userStore.isAdmin" #actions>
        <select
          v-model="orderFilter.schoolId"
          aria-label="按驾校筛选订单"
          class="h-8 rounded-md border border-input bg-background px-2.5 text-xs"
          @change="loadOrders"
        >
          <option value="">全部驾校</option>
          <option v-for="s in schoolOptions" :key="s.id" :value="String(s.id)">
            {{ s.shortName || s.name }}
          </option>
        </select>
      </template>
    </WsFilterBar>

    <WsErrorBanner
      v-if="ordersError"
      :message="ordersError"
      :loading="ordersLoading"
      test-id="orders-error"
      @retry="loadOrders"
    />

    <div v-if="ordersLoading" class="space-y-3" aria-busy="true">
      <Skeleton v-for="idx in 3" :key="idx" class="h-32 w-full rounded-xl" />
    </div>

    <WsEmptyState
      v-else-if="orders.length === 0"
      title="暂无学费订单"
      :description="userStore.isStudent ? '点击右上角「选班报名下单」选择心仪驾校班型并完成电子签约。' : '当前筛选条件下暂无学费订单。'"
    >
      <template v-if="userStore.isStudent" #action>
        <Button type="button" size="sm" @click="openCheckoutDialog()">
          选班报名下单
        </Button>
      </template>
    </WsEmptyState>

    <div v-else class="space-y-4" data-testid="orders-list">
      <Card
        v-for="order in orders"
        :key="order.id"
        :data-testid="`order-card-${order.id}`"
        class="overflow-hidden shadow-xs"
      >
        <CardHeader class="border-b border-border bg-muted/25 px-4 py-3">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div class="flex flex-wrap items-center gap-2 min-w-0">
              <span class="font-mono text-xs font-semibold text-foreground">{{ order.orderNo }}</span>
              <Badge variant="outline" class="text-[11px]" :class="orderStatusBadgeClass(order.status)">
                {{ formatOrderStatus(order.status) }}
              </Badge>
              <Badge v-if="order.autoEnrolled === 1" variant="secondary" class="text-[11px] text-emerald-700">
                已自动建档
              </Badge>
              <Badge v-if="order.insuranceSelected === 1" variant="outline" class="border-blue-300 bg-blue-50 text-[11px] text-blue-700">
                含不过包赔考试险
              </Badge>
              <span class="text-xs text-muted-foreground">
                {{ order.schoolName || `驾校 #${order.schoolId}` }} · {{ order.packageName }}（{{ order.licenseType }}）
              </span>
            </div>

            <div class="flex flex-wrap items-center gap-2 text-xs">
              <span class="tabular-nums text-muted-foreground">
                总额 <strong class="text-foreground">¥{{ formatMoney(order.totalAmount) }}</strong>
                · 已付 <strong class="text-emerald-700 dark:text-emerald-400">¥{{ formatMoney(order.paidAmount) }}</strong>
                <template v-if="Number(order.refundedAmount || 0) > 0">
                  · 已退 <strong class="text-amber-700">¥{{ formatMoney(order.refundedAmount) }}</strong>
                </template>
              </span>

              <Button
                v-if="order.agreementId"
                type="button"
                variant="outline"
                size="sm"
                class="h-7 px-2.5 text-xs"
                :data-testid="`order-agreement-btn-${order.id}`"
                @click="openAgreementPreview(order)"
              >
                <FileText class="size-3.5" aria-hidden="true" />
                <span>电子协议</span>
              </Button>

              <Button
                v-if="userStore.isStudent && order.status === 'PENDING_PAY' && Number(order.paidAmount || 0) === 0"
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2.5 text-xs text-destructive hover:bg-destructive/10"
                :data-testid="`order-cancel-btn-${order.id}`"
                @click="handleCancelOrder(order)"
              >
                取消订单
              </Button>
            </div>
          </div>
        </CardHeader>

        <CardContent class="p-0">
          <div class="divide-y divide-border">
            <div
              v-for="bill in order.bills || []"
              :key="bill.id"
              :data-testid="`bill-row-${bill.id}`"
              class="flex flex-wrap items-center justify-between gap-3 px-4 py-2.5 text-xs"
            >
              <div class="flex flex-wrap items-center gap-2.5 min-w-0">
                <span class="font-medium text-foreground">
                  第 {{ bill.phaseNo }} 期 · {{ bill.phaseTitle }}
                </span>
                <span class="font-mono text-[11px] text-muted-foreground">{{ bill.billNo }}</span>
                <Badge variant="outline" class="text-[11px]" :class="billStatusBadgeClass(bill.status)">
                  {{ formatBillStatus(bill.status) }}
                </Badge>
                <span v-if="bill.dueDate" class="text-muted-foreground">
                  截止 {{ bill.dueDate }}
                </span>
                <span v-if="bill.paidAt" class="text-muted-foreground tabular-nums">
                  支付于 {{ bill.paidAt }}
                </span>
              </div>

              <div class="flex flex-wrap items-center gap-2 shrink-0">
                <span class="font-semibold tabular-nums text-foreground">
                  ¥{{ formatMoney(bill.amount) }}
                </span>

                <Button
                  v-if="userStore.isStudent && canPayBill(order, bill)"
                  type="button"
                  size="sm"
                  class="h-7 px-2.5 text-xs"
                  :disabled="payingBillId === bill.id"
                  :data-testid="`bill-pay-btn-${bill.id}`"
                  @click="handlePayBill(bill)"
                >
                  <Loader2 v-if="payingBillId === bill.id" class="size-3 animate-spin" aria-hidden="true" />
                  <CreditCard v-else class="size-3" aria-hidden="true" />
                  <span>立即支付</span>
                </Button>

                <Button
                  v-if="bill.status === 'PAYING' || (bill.status === 'UNPAID' && order.status !== 'CANCELLED' && order.status !== 'CLOSED')"
                  type="button"
                  variant="outline"
                  size="sm"
                  class="h-7 px-2 text-xs"
                  :disabled="syncingBillId === bill.id"
                  :data-testid="`bill-sync-btn-${bill.id}`"
                  @click="handleSyncBill(bill.id)"
                >
                  <RefreshCw class="size-3" :class="{ 'animate-spin': syncingBillId === bill.id }" aria-hidden="true" />
                  <span>同步状态</span>
                </Button>

                <Button
                  v-if="userStore.isStudent && canRefundBill(bill)"
                  type="button"
                  variant="outline"
                  size="sm"
                  class="h-7 px-2 text-xs text-amber-700 border-amber-300 hover:bg-amber-50"
                  :data-testid="`bill-refund-btn-${bill.id}`"
                  @click="openRefundDialog(order, bill)"
                >
                  申请退款
                </Button>
              </div>
            </div>
          </div>
        </CardContent>
      </Card>
    </div>

    <ExamInsuranceCard
      v-if="userStore.isStudent"
      :show-offer="false"
    />

    <Dialog v-if="userStore.isStudent" v-model:open="refundCreateDlgOpen">
      <DialogContent class="max-w-[92vw] sm:max-w-md">
        <DialogHeader>
          <DialogTitle>申请原路退款</DialogTitle>
          <DialogDescription class="text-xs">
            提交后由驾校或平台管理员审核，通过后原路退回原支付宝账户。
          </DialogDescription>
        </DialogHeader>
        <div v-if="refundTargetBill" class="space-y-3 text-xs">
          <div class="rounded-lg border border-border bg-muted/40 p-3 space-y-1">
            <div>账单：{{ refundTargetBill.billNo }}（第 {{ refundTargetBill.phaseNo }} 期）</div>
            <div>剩余可退金额：<strong class="tabular-nums">¥{{ formatMoney(refundableAmountOf(refundTargetBill)) }}</strong></div>
          </div>
          <div class="space-y-1">
            <Label>申请退款金额（元）</Label>
            <Input v-model="refundCreateForm.refundAmount" type="number" step="0.01" class="h-9 text-xs" />
          </div>
          <div class="space-y-1">
            <Label>退款原因 *</Label>
            <Textarea v-model="refundCreateForm.reason" rows="3" maxlength="512" placeholder="请填写退款原因（至少 2 字）" />
          </div>
        </div>
        <DialogFooter>
          <Button type="button" variant="outline" size="sm" @click="refundCreateDlgOpen = false">取消</Button>
          <Button
            type="button"
            size="sm"
            :disabled="refundSubmitting"
            data-testid="refund-create-submit-btn"
            @click="submitRefundCreate"
          >
            {{ refundSubmitting ? '提交中...' : '提交退款申请' }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>

<script setup>
import { CreditCard, FileText, Loader2, RefreshCw } from 'lucide-vue-next'
import ExamInsuranceCard from '@/components/billing/ExamInsuranceCard.vue'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader } from '@/components/ui/card'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Skeleton } from '@/components/ui/skeleton'
import { Textarea } from '@/components/ui/textarea'
import { WsEmptyState, WsErrorBanner, WsFilterBar } from '@/components/workspace'
import {
  ORDER_STATUS_FILTERS,
  billStatusBadgeClass,
  canPayBill,
  canRefundBill,
  formatBillStatus,
  formatMoney,
  formatOrderStatus,
  orderStatusBadgeClass,
  refundableAmountOf,
} from '../useBillingState'

const props = defineProps({
  state: { type: Object, required: true },
})

const {
  userStore,
  schoolOptions,
  ordersLoading,
  ordersError,
  orders,
  orderFilter,
  payingBillId,
  syncingBillId,
  refundCreateDlgOpen,
  refundTargetBill,
  refundSubmitting,
  refundCreateForm,
  loadOrders,
  handlePayBill,
  handleSyncBill,
  handleCancelOrder,
  openCheckoutDialog,
  openAgreementPreview,
  openRefundDialog,
  submitRefundCreate,
} = props.state
</script>
