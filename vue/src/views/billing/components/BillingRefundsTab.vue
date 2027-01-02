<template>
  <div class="space-y-4">
    <WsFilterBar>
      <div class="flex flex-wrap items-center gap-1.5">
        <Button
          v-for="item in REFUND_STATUS_FILTERS"
          :key="item.value || 'ALL'"
          type="button"
          size="sm"
          class="h-8 px-2.5 text-xs"
          :variant="refundFilter.status === item.value ? 'default' : 'outline'"
          @click="refundFilter.status = item.value; refundFilter.current = 1; loadRefunds()"
        >
          {{ item.label }}
        </Button>
      </div>
    </WsFilterBar>

    <WsErrorBanner
      v-if="refundsError"
      :message="refundsError"
      :loading="refundsLoading"
      test-id="refunds-error"
      @retry="loadRefunds"
    />

    <WsDataTable
      data-testid="refunds-table"
      aria-label="原路退款申请列表"
      min-width="860px"
      :loading="refundsLoading"
      :empty="!refundsLoading && refundTable.records.length === 0"
      empty-title="暂无退款记录"
      empty-description="已支付账单申请原路退款或退学自动触发退款后将展示在此处。"
    >
      <template #header>
        <TableRow>
          <TableHead class="w-36">退款单号 / 订单</TableHead>
          <TableHead class="w-32">学员 / 驾校</TableHead>
          <TableHead class="w-24">退款金额</TableHead>
          <TableHead class="min-w-48">退款原因与说明</TableHead>
          <TableHead class="w-24">状态</TableHead>
          <TableHead class="w-36 text-right ws-sticky-action">操作</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="row in refundTable.records" :key="row.id">
        <TableCell class="text-xs">
          <div class="font-mono font-medium">{{ row.refundNo }}</div>
          <div class="font-mono text-[11px] text-muted-foreground">{{ row.orderNo || `订单 #${row.orderId}` }}</div>
          <div v-if="row.phaseTitle" class="text-[11px] text-muted-foreground">第 {{ row.phaseNo }} 期 · {{ row.phaseTitle }}</div>
        </TableCell>
        <TableCell class="text-xs">
          <div class="font-medium">{{ row.studentName || `学员 #${row.studentUserId}` }}</div>
          <div class="text-[11px] text-muted-foreground">{{ row.schoolName || `驾校 #${row.schoolId}` }}</div>
        </TableCell>
        <TableCell class="text-xs font-semibold tabular-nums">
          ¥{{ formatMoney(row.refundAmount) }}
        </TableCell>
        <TableCell class="text-xs max-w-64">
          <div class="break-words">{{ row.reason }}</div>
          <div v-if="row.reviewRemark" class="mt-0.5 text-[11px] text-muted-foreground">
            审核说明：{{ row.reviewRemark }}
          </div>
          <div v-if="row.failureReason" class="mt-0.5 text-[11px] text-destructive">
            失败原因：{{ row.failureReason }}
          </div>
        </TableCell>
        <TableCell class="whitespace-nowrap">
          <Badge variant="outline" class="text-[11px]" :class="refundStatusBadgeClass(row.status)">
            {{ formatRefundStatus(row.status) }}
          </Badge>
        </TableCell>
        <TableCell class="text-right ws-sticky-action whitespace-nowrap">
          <div class="inline-flex items-center gap-1">
            <Button
              v-if="userStore.isStudent && row.status === 'PENDING'"
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-destructive"
              :data-testid="`refund-cancel-btn-${row.id}`"
              @click="handleCancelRefund(row.id)"
            >
              撤销
            </Button>
            <template v-if="canManageBilling">
              <Button
                v-if="row.status === 'PENDING'"
                type="button"
                variant="outline"
                size="sm"
                class="h-7 px-2 text-xs text-emerald-700"
                :data-testid="`refund-approve-btn-${row.id}`"
                @click="openRefundReviewDialog(row, 'APPROVE')"
              >
                同意退款
              </Button>
              <Button
                v-if="row.status === 'PENDING'"
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2 text-xs text-destructive"
                :data-testid="`refund-reject-btn-${row.id}`"
                @click="openRefundReviewDialog(row, 'REJECT')"
              >
                驳回
              </Button>
              <Button
                v-if="row.status === 'FAILED'"
                type="button"
                variant="outline"
                size="sm"
                class="h-7 px-2 text-xs"
                :data-testid="`refund-retry-btn-${row.id}`"
                @click="handleRetryRefund(row.id)"
              >
                重试退款
              </Button>
            </template>
          </div>
        </TableCell>
      </TableRow>

      <template #footer>
        <WsPagination
          v-model:current="refundFilter.current"
          :size="refundFilter.size"
          :total="refundTable.total"
          :disabled="refundsLoading"
          @change="loadRefunds"
        />
      </template>
    </WsDataTable>

    <Dialog v-if="canManageBilling" v-model:open="refundReviewDlgOpen">
      <DialogContent class="max-w-[92vw] sm:max-w-md">
        <DialogHeader>
          <DialogTitle>{{ refundReviewForm.decision === 'APPROVE' ? '确认同意原路退款' : '确认驳回退款申请' }}</DialogTitle>
          <DialogDescription class="text-xs">
            {{
              refundReviewForm.decision === 'APPROVE'
                ? '确认后将立即调用支付网关执行原路退款并同步冲减校级分账台账。'
                : '驳回后将通知学员并写入审计日志。'
            }}
          </DialogDescription>
        </DialogHeader>
        <div class="space-y-2 text-xs">
          <Label>审核说明</Label>
          <Textarea v-model="refundReviewForm.reviewRemark" rows="3" maxlength="255" placeholder="请填写审核意见（选填）" />
        </div>
        <DialogFooter>
          <Button type="button" variant="outline" size="sm" @click="refundReviewDlgOpen = false">取消</Button>
          <Button
            type="button"
            size="sm"
            :variant="refundReviewForm.decision === 'REJECT' ? 'destructive' : 'default'"
            :disabled="refundReviewing"
            data-testid="refund-review-submit-btn"
            @click="submitRefundReview"
          >
            {{ refundReviewing ? '处理中...' : '确认提交' }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>

<script setup>
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Label } from '@/components/ui/label'
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import { Textarea } from '@/components/ui/textarea'
import { WsDataTable, WsErrorBanner, WsFilterBar, WsPagination } from '@/components/workspace'
import {
  REFUND_STATUS_FILTERS,
  formatMoney,
  formatRefundStatus,
  refundStatusBadgeClass,
} from '../useBillingState'

const props = defineProps({
  state: { type: Object, required: true },
})

const {
  userStore,
  canManageBilling,
  refundsLoading,
  refundsError,
  refundFilter,
  refundTable,
  refundReviewDlgOpen,
  refundReviewing,
  refundReviewForm,
  loadRefunds,
  openRefundReviewDialog,
  submitRefundReview,
  handleRetryRefund,
  handleCancelRefund,
} = props.state
</script>
