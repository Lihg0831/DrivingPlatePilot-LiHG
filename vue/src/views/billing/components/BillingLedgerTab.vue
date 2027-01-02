<template>
  <div class="space-y-4">
    <div v-if="ledgerSummary" class="grid grid-cols-2 lg:grid-cols-4 gap-3" data-testid="ledger-summary-cards">
      <Card class="p-4 shadow-xs">
        <div class="text-xs text-muted-foreground">累计学费入账</div>
        <div class="mt-1 text-lg font-bold tabular-nums text-foreground">
          ¥{{ formatMoney(ledgerSummary.totalGrossIncome) }}
        </div>
      </Card>
      <Card class="p-4 shadow-xs">
        <div class="text-xs text-muted-foreground">累计退款冲减</div>
        <div class="mt-1 text-lg font-bold tabular-nums text-amber-700 dark:text-amber-400">
          ¥{{ formatMoney(ledgerSummary.totalRefundDeduct) }}
        </div>
      </Card>
      <Card class="p-4 shadow-xs">
        <div class="text-xs text-muted-foreground">待结算净额（{{ ledgerSummary.pendingCount }} 笔）</div>
        <div class="mt-1 text-lg font-bold tabular-nums text-blue-600 dark:text-blue-400">
          ¥{{ formatMoney(ledgerSummary.pendingSettlementAmount) }}
        </div>
      </Card>
      <Card class="p-4 shadow-xs">
        <div class="text-xs text-muted-foreground">已结算净额（{{ ledgerSummary.settledCount }} 笔）</div>
        <div class="mt-1 text-lg font-bold tabular-nums text-emerald-700 dark:text-emerald-400">
          ¥{{ formatMoney(ledgerSummary.settledAmount) }}
        </div>
      </Card>
    </div>

    <Card v-if="userStore.isAdmin && ledgerSummary?.schoolSummaries?.length" class="shadow-xs">
      <CardHeader class="pb-2">
        <CardTitle class="text-sm font-semibold">各驾校待结算汇总（管理员结算确认）</CardTitle>
      </CardHeader>
      <CardContent class="divide-y divide-border p-0">
        <div
          v-for="item in ledgerSummary.schoolSummaries"
          :key="item.schoolId"
          class="flex flex-wrap items-center justify-between gap-2 px-4 py-2.5 text-xs"
        >
          <div>
            <span class="font-semibold text-foreground">{{ item.schoolName || `驾校 #${item.schoolId}` }}</span>
            <span class="ml-2 text-muted-foreground tabular-nums">
              入账 ¥{{ formatMoney(item.totalIncome) }} · 退款 ¥{{ formatMoney(item.totalRefund) }} · 待结算
              <strong class="text-blue-600">¥{{ formatMoney(item.pendingAmount) }}</strong>（{{ item.pendingCount }} 笔）
            </span>
          </div>
          <Button
            v-if="Number(item.pendingAmount) > 0"
            type="button"
            size="sm"
            class="h-7 px-2.5 text-xs"
            :disabled="settling"
            :data-testid="`ledger-settle-school-btn-${item.schoolId}`"
            @click="handleSettleSchool(item.schoolId)"
          >
            结算本校待结流水
          </Button>
        </div>
      </CardContent>
    </Card>

    <WsFilterBar>
      <div class="flex flex-wrap items-center gap-2">
        <select
          v-if="userStore.isAdmin"
          v-model="ledgerFilter.schoolId"
          aria-label="按驾校筛选台账"
          class="h-8 rounded-md border border-input bg-background px-2.5 text-xs"
          @change="ledgerFilter.current = 1; loadLedger()"
        >
          <option value="">全部驾校</option>
          <option v-for="s in schoolOptions" :key="s.id" :value="String(s.id)">
            {{ s.shortName || s.name }}
          </option>
        </select>

        <Button
          v-for="st in ['', 'PENDING_SETTLEMENT', 'SETTLED']"
          :key="st || 'ALL'"
          type="button"
          size="sm"
          class="h-8 px-2.5 text-xs"
          :variant="ledgerFilter.settlementStatus === st ? 'default' : 'outline'"
          @click="ledgerFilter.settlementStatus = st; ledgerFilter.current = 1; loadLedger()"
        >
          {{ st === 'PENDING_SETTLEMENT' ? '待结算' : (st === 'SETTLED' ? '已结算' : '全部状态') }}
        </Button>
      </div>
    </WsFilterBar>

    <WsDataTable
      data-testid="ledger-table"
      aria-label="校级分账流水列表"
      min-width="860px"
      :loading="ledgerLoading"
      :empty="!ledgerLoading && ledgerTable.records.length === 0"
      empty-title="暂无分账流水"
      empty-description="学员支付成功或原路退款完成后，系统将自动生成对应分账流水。"
    >
      <template #header>
        <TableRow>
          <TableHead class="w-36">流水号 / 类型</TableHead>
          <TableHead class="w-32">驾校 / 订单</TableHead>
          <TableHead class="w-24">毛额</TableHead>
          <TableHead class="w-24">平台费</TableHead>
          <TableHead class="w-24">驾校净额</TableHead>
          <TableHead class="w-28">结算状态</TableHead>
          <TableHead class="w-36">批次号 / 时间</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="row in ledgerTable.records" :key="row.id">
        <TableCell class="text-xs">
          <div class="font-mono font-medium">{{ row.ledgerNo }}</div>
          <span class="text-[11px]" :class="row.entryType === 'TUITION_INCOME' ? 'text-emerald-700' : 'text-amber-700'">
            {{ row.entryType === 'TUITION_INCOME' ? '学费收入' : '退款冲减' }}
          </span>
        </TableCell>
        <TableCell class="text-xs">
          <div>{{ row.schoolName || `驾校 #${row.schoolId}` }}</div>
          <div class="font-mono text-[11px] text-muted-foreground">{{ row.orderNo || `订单 #${row.orderId}` }}</div>
        </TableCell>
        <TableCell class="text-xs font-mono tabular-nums">¥{{ formatMoney(row.grossAmount) }}</TableCell>
        <TableCell class="text-xs font-mono tabular-nums">¥{{ formatMoney(row.platformFeeAmount) }}</TableCell>
        <TableCell class="text-xs font-semibold font-mono tabular-nums">¥{{ formatMoney(row.schoolNetAmount) }}</TableCell>
        <TableCell class="text-xs whitespace-nowrap">
          <Badge
            variant="outline"
            class="text-[11px]"
            :class="row.settlementStatus === 'SETTLED' ? 'border-emerald-300 text-emerald-700' : 'border-blue-300 text-blue-700'"
          >
            {{ row.settlementStatus === 'SETTLED' ? '已结算' : '待结算' }}
          </Badge>
        </TableCell>
        <TableCell class="text-xs text-muted-foreground">
          <div v-if="row.settlementBatchNo" class="font-mono text-[11px]">{{ row.settlementBatchNo }}</div>
          <div class="tabular-nums text-[11px]">{{ row.settledAt || row.createTime || '—' }}</div>
        </TableCell>
      </TableRow>

      <template #footer>
        <WsPagination
          v-model:current="ledgerFilter.current"
          :size="ledgerFilter.size"
          :total="ledgerTable.total"
          :disabled="ledgerLoading"
          @change="loadLedger"
        />
      </template>
    </WsDataTable>
  </div>
</template>

<script setup>
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import { WsDataTable, WsFilterBar, WsPagination } from '@/components/workspace'
import { formatMoney } from '../useBillingState'

const props = defineProps({
  state: { type: Object, required: true },
})

const {
  userStore,
  schoolOptions,
  ledgerLoading,
  ledgerSummary,
  ledgerFilter,
  ledgerTable,
  settling,
  loadLedger,
  handleSettleSchool,
} = props.state
</script>
