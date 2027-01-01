<template>
  <div class="space-y-5">
    <WsPageHeader
      title="班型与学费"
      :description="pageDescription"
      :badge="roleBadge"
    >
      <template #actions>
        <div class="flex flex-wrap items-center gap-2">
          <div
            v-if="userStore.isStudent"
            class="inline-flex items-center gap-1.5 rounded-lg border border-border bg-muted/40 px-2.5 py-1 text-xs"
          >
            <span class="text-muted-foreground">支付终端</span>
            <select
              v-model="payChannel"
              aria-label="选择支付终端"
              data-testid="billing-pay-channel"
              class="bg-transparent font-medium text-foreground outline-none"
            >
              <option value="PC_PAGE">PC 网页</option>
              <option value="WAP_H5">手机 H5</option>
            </select>
          </div>

          <Button
            v-if="userStore.isStudent"
            type="button"
            size="sm"
            data-testid="billing-open-checkout-btn"
            @click="openCheckoutDialog()"
          >
            <ShoppingBag class="size-3.5" aria-hidden="true" />
            <span>选班报名下单</span>
          </Button>

          <Button
            v-if="userStore.isAdmin"
            type="button"
            variant="outline"
            size="sm"
            :disabled="reconciling"
            data-testid="admin-reconcile-btn"
            @click="handleRunReconcile"
          >
            <Loader2 v-if="reconciling" class="size-3.5 animate-spin" aria-hidden="true" />
            <RefreshCw v-else class="size-3.5" aria-hidden="true" />
            <span>{{ reconciling ? '对账中...' : '手动支付对账' }}</span>
          </Button>

          <Button
            type="button"
            variant="outline"
            size="sm"
            data-testid="billing-refresh-btn"
            @click="refreshActiveTab"
          >
            <RefreshCw class="size-3.5" aria-hidden="true" />
            <span>刷新</span>
          </Button>
        </div>
      </template>
    </WsPageHeader>

    <div
      v-if="reconcileSummary"
      data-testid="reconcile-summary-banner"
      class="rounded-xl border border-emerald-200 bg-emerald-50/80 px-4 py-3 text-xs text-emerald-900 dark:border-emerald-800 dark:bg-emerald-950/40 dark:text-emerald-200"
    >
      对账完成：核查在途交易 {{ reconcileSummary.checkedTxCount }} 笔，补单入账
      <strong>{{ reconcileSummary.compensatedCount }}</strong> 笔，关闭已失效交易
      {{ reconcileSummary.closedTxCount }} 笔，关闭过期未付订单
      {{ reconcileSummary.expiredOrdersClosedCount }} 笔（金额异常 {{ reconcileSummary.mismatchCount }} 笔）。
    </div>

    <Tabs v-model="activeTab" class="space-y-4">
      <TabsList class="flex flex-wrap h-auto gap-1 p-1">
        <TabsTrigger value="orders" data-testid="billing-tab-orders">
          {{ userStore.isStudent ? '我的订单与账单' : '学费订单与账期' }}
        </TabsTrigger>
        <TabsTrigger value="packages" data-testid="billing-tab-packages">
          {{ userStore.isStudent ? '在售班型套餐' : '班型套餐配置' }}
        </TabsTrigger>
        <TabsTrigger
          v-if="canManageBilling"
          value="templates"
          data-testid="billing-tab-templates"
        >
          电子协议模板
        </TabsTrigger>
        <TabsTrigger value="refunds" data-testid="billing-tab-refunds">
          原路退款记录
        </TabsTrigger>
        <TabsTrigger
          v-if="canManageBilling"
          value="ledger"
          data-testid="billing-tab-ledger"
        >
          校级分账台账
        </TabsTrigger>
      </TabsList>

      <!-- ================================================================== -->
      <!-- Tab 1: Orders & Bills                                              -->
      <!-- ================================================================== -->
      <TabsContent value="orders" class="space-y-4">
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
      </TabsContent>

      <!-- ================================================================== -->
      <!-- Tab 2: Training Packages                                           -->
      <!-- ================================================================== -->
      <TabsContent value="packages" class="space-y-4">
        <WsFilterBar>
          <div class="flex flex-wrap items-center gap-2">
            <select
              v-if="userStore.isAdmin || userStore.isStudent"
              v-model="packageFilter.schoolId"
              aria-label="按驾校筛选套餐"
              class="h-8 rounded-md border border-input bg-background px-2.5 text-xs"
              @change="loadPackages"
            >
              <option value="">全部驾校</option>
              <option v-for="s in schoolOptions" :key="s.id" :value="String(s.id)">
                {{ s.shortName || s.name }}
              </option>
            </select>

            <div class="flex items-center gap-1">
              <Button
                v-for="lt in ['', 'C1', 'C2']"
                :key="lt || 'ALL'"
                type="button"
                size="sm"
                class="h-8 px-2.5 text-xs"
                :variant="packageFilter.licenseType === lt ? 'default' : 'outline'"
                @click="packageFilter.licenseType = lt; loadPackages()"
              >
                {{ lt || '全部车型' }}
              </Button>
            </div>
          </div>

          <template v-if="canManageBilling" #actions>
            <Button
              type="button"
              size="sm"
              data-testid="package-create-btn"
              @click="openPackageDialog(null)"
            >
              <Plus class="size-3.5" aria-hidden="true" />
              <span>新增班型套餐</span>
            </Button>
          </template>
        </WsFilterBar>

        <WsErrorBanner
          v-if="packagesError"
          :message="packagesError"
          :loading="packagesLoading"
          test-id="packages-error"
          @retry="loadPackages"
        />

        <div v-if="packagesLoading" class="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4" aria-busy="true">
          <Skeleton v-for="idx in 3" :key="idx" class="h-44 w-full rounded-xl" />
        </div>

        <WsEmptyState
          v-else-if="packages.length === 0"
          title="暂无班型套餐"
          :description="canManageBilling ? '点击右上角「新增班型套餐」发布全款或分期驾培套餐。' : '当前暂无在售班型套餐。'"
        />

        <div v-else class="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4" data-testid="packages-grid">
          <Card
            v-for="pkg in packages"
            :key="pkg.id"
            :data-testid="`package-card-${pkg.id}`"
            class="flex flex-col justify-between shadow-xs"
          >
            <CardHeader class="pb-2">
              <div class="flex items-start justify-between gap-2">
                <div class="min-w-0 space-y-1">
                  <div class="flex flex-wrap items-center gap-1.5">
                    <CardTitle class="text-sm font-semibold">{{ pkg.name }}</CardTitle>
                    <Badge variant="secondary" class="text-[10px]">{{ pkg.licenseType }}</Badge>
                    <Badge variant="outline" class="text-[10px]">{{ trainingModeLabel(pkg.trainingMode) }}</Badge>
                  </div>
                  <CardDescription class="text-xs">
                    {{ pkg.schoolShortName || pkg.schoolName || `驾校 #${pkg.schoolId}` }} · 编码 {{ pkg.packageCode }}
                  </CardDescription>
                </div>
                <div class="text-right shrink-0">
                  <div class="text-lg font-bold tabular-nums text-blue-600 dark:text-blue-400">
                    ¥{{ formatMoney(pkg.price) }}
                  </div>
                  <div
                    v-if="pkg.originalPrice && Number(pkg.originalPrice) > Number(pkg.price)"
                    class="text-[11px] line-through tabular-nums text-muted-foreground"
                  >
                    ¥{{ formatMoney(pkg.originalPrice) }}
                  </div>
                </div>
              </div>
            </CardHeader>

            <CardContent class="space-y-2.5 text-xs">
              <p v-if="pkg.description" class="text-muted-foreground line-clamp-2">{{ pkg.description }}</p>
              <div class="flex flex-wrap items-center gap-1.5">
                <Badge
                  v-if="canManageBilling"
                  variant="outline"
                  class="text-[10px]"
                  :class="pkg.status === 'ACTIVE' ? 'border-emerald-300 text-emerald-700' : 'text-zinc-500'"
                >
                  {{ pkg.status === 'ACTIVE' ? '上架中' : '已下架' }}
                </Badge>
                <Badge v-if="pkg.allowInstallment === 1" variant="outline" class="border-amber-300 text-amber-800 text-[10px]">
                  分 {{ (pkg.installmentPlan || []).length }} 期付款
                </Badge>
                <span v-if="pkg.includedHours" class="text-muted-foreground">含 {{ pkg.includedHours }} 学时</span>
              </div>
              <div v-if="(pkg.features || []).length" class="flex flex-wrap gap-1">
                <span
                  v-for="(feat, fIdx) in pkg.features"
                  :key="fIdx"
                  class="rounded bg-muted px-1.5 py-0.5 text-[11px] text-muted-foreground"
                >
                  {{ feat }}
                </span>
              </div>

              <div class="flex flex-wrap items-center justify-end gap-1.5 pt-2 border-t border-border">
                <Button
                  v-if="userStore.isStudent"
                  type="button"
                  size="sm"
                  class="h-7 px-3 text-xs"
                  :data-testid="`package-buy-btn-${pkg.id}`"
                  @click="openCheckoutDialog(pkg.schoolId)"
                >
                  选此班型下单
                </Button>
                <template v-else-if="canManageBilling">
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    class="h-7 px-2 text-xs"
                    :data-testid="`package-edit-btn-${pkg.id}`"
                    @click="openPackageDialog(pkg)"
                  >
                    编辑
                  </Button>
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    class="h-7 px-2 text-xs"
                    :data-testid="`package-toggle-status-btn-${pkg.id}`"
                    @click="handleTogglePackageStatus(pkg)"
                  >
                    {{ pkg.status === 'ACTIVE' ? '下架' : '上架' }}
                  </Button>
                  <Button
                    type="button"
                    variant="ghost"
                    size="sm"
                    class="h-7 px-2 text-xs text-destructive"
                    :data-testid="`package-delete-btn-${pkg.id}`"
                    @click="handleDeletePackage(pkg)"
                  >
                    删除
                  </Button>
                </template>
              </div>
            </CardContent>
          </Card>
        </div>
      </TabsContent>

      <!-- ================================================================== -->
      <!-- Tab 3: Agreement Templates (SCHOOL / ADMIN)                        -->
      <!-- ================================================================== -->
      <TabsContent v-if="canManageBilling" value="templates" class="space-y-4">
        <WsFilterBar>
          <p class="text-xs text-muted-foreground">
            管理驾校自定义电子培训协议模板；未配置时自动采用平台默认标准协议模板。
          </p>
          <template #actions>
            <Button
              type="button"
              size="sm"
              data-testid="template-create-btn"
              @click="openTemplateDialog(null)"
            >
              <Plus class="size-3.5" aria-hidden="true" />
              <span>新增协议模板</span>
            </Button>
          </template>
        </WsFilterBar>

        <WsDataTable
          data-testid="templates-table"
          aria-label="电子协议模板列表"
          min-width="720px"
          :loading="templatesLoading"
          :empty="!templatesLoading && templates.length === 0"
          empty-title="暂无自定义协议模板"
          empty-description="点击「新增协议模板」可配置驾校专属电子协议条款。"
        >
          <template #header>
            <TableRow>
              <TableHead>协议标题</TableHead>
              <TableHead class="w-28">版本号</TableHead>
              <TableHead class="w-28">所属范围</TableHead>
              <TableHead class="w-24">默认</TableHead>
              <TableHead class="w-24">状态</TableHead>
              <TableHead class="w-28 text-right">操作</TableHead>
            </TableRow>
          </template>

          <TableRow v-for="tpl in templates" :key="tpl.id">
            <TableCell class="text-xs font-medium">{{ tpl.title }}</TableCell>
            <TableCell class="font-mono text-xs">{{ tpl.version }}</TableCell>
            <TableCell class="text-xs">{{ tpl.schoolId === 0 ? '平台通用' : `驾校 #${tpl.schoolId}` }}</TableCell>
            <TableCell class="text-xs">{{ tpl.isDefault === 1 ? '默认模板' : '普通' }}</TableCell>
            <TableCell class="text-xs">{{ tpl.status === 'ACTIVE' ? '启用' : '停用' }}</TableCell>
            <TableCell class="text-right">
              <Button
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2 text-xs"
                :disabled="userStore.isSchool && tpl.schoolId === 0"
                @click="openTemplateDialog(tpl)"
              >
                编辑
              </Button>
            </TableCell>
          </TableRow>
        </WsDataTable>
      </TabsContent>

      <!-- ================================================================== -->
      <!-- Tab 4: Refunds                                                     -->
      <!-- ================================================================== -->
      <TabsContent value="refunds" class="space-y-4">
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
      </TabsContent>

      <!-- ================================================================== -->
      <!-- Tab 5: School Ledger & Settlement (SCHOOL / ADMIN)                 -->
      <!-- ================================================================== -->
      <TabsContent v-if="canManageBilling" value="ledger" class="space-y-4">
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
      </TabsContent>
    </Tabs>

    <!-- Dialogs -->
    <PackageCheckoutDialog
      v-model:open="checkoutOpen"
      :school-id="checkoutSchoolId"
      :schools="schoolOptions"
      @order-created="handleOrderCreated"
    />

    <AgreementPreviewDialog
      v-model:open="agreementPreviewOpen"
      :agreement="selectedAgreement"
      :agreement-id="selectedAgreementId"
    />

    <!-- Package Create/Edit Dialog -->
    <Dialog v-if="canManageBilling" v-model:open="packageDlgOpen">
      <DialogContent class="max-w-[95vw] sm:max-w-2xl max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{{ packageForm.id ? '编辑班型套餐' : '新增班型套餐' }}</DialogTitle>
          <DialogDescription class="text-xs">
            配置班型价格、包含学时及可选分期比例（开启分期需 2–6 期且比例之和精确等于 1.00）。
          </DialogDescription>
        </DialogHeader>

        <div class="space-y-3 text-xs">
          <div class="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div v-if="userStore.isAdmin && !packageForm.id" class="space-y-1">
              <Label>所属驾校 *</Label>
              <select
                v-model="packageForm.schoolId"
                class="flex h-9 w-full rounded-md border border-input bg-background px-2.5 text-xs"
              >
                <option value="">请选择驾校</option>
                <option v-for="s in schoolOptions" :key="s.id" :value="String(s.id)">
                  {{ s.shortName || s.name }}
                </option>
              </select>
            </div>
            <div class="space-y-1">
              <Label>班型编码 *</Label>
              <Input v-model="packageForm.packageCode" placeholder="例如 C1_VIP_01" class="h-9 text-xs" />
            </div>
            <div class="space-y-1">
              <Label>班型名称 *</Label>
              <Input v-model="packageForm.name" placeholder="例如 C1 尊享 VIP 班" class="h-9 text-xs" />
            </div>
            <div class="space-y-1">
              <Label>驾照类型</Label>
              <select v-model="packageForm.licenseType" class="flex h-9 w-full rounded-md border border-input bg-background px-2.5 text-xs">
                <option value="C1">C1</option>
                <option value="C2">C2</option>
              </select>
            </div>
            <div class="space-y-1">
              <Label>培训模式</Label>
              <select v-model="packageForm.trainingMode" class="flex h-9 w-full rounded-md border border-input bg-background px-2.5 text-xs">
                <option value="STANDARD">标准班</option>
                <option value="VIP">VIP 班</option>
                <option value="EXPRESS">速成班</option>
                <option value="NIGHT">夜训班</option>
              </select>
            </div>
            <div class="space-y-1">
              <Label>现价（元）*</Label>
              <Input v-model="packageForm.price" type="number" step="0.01" placeholder="3680.00" class="h-9 text-xs" />
            </div>
            <div class="space-y-1">
              <Label>划线原价（选填）</Label>
              <Input v-model="packageForm.originalPrice" type="number" step="0.01" placeholder="4200.00" class="h-9 text-xs" />
            </div>
            <div class="space-y-1">
              <Label>包含学时（选填）</Label>
              <Input v-model="packageForm.includedHours" type="number" step="0.5" placeholder="40" class="h-9 text-xs" />
            </div>
            <div class="space-y-1">
              <Label>关联协议模板（选填）</Label>
              <select v-model="packageForm.agreementTemplateId" class="flex h-9 w-full rounded-md border border-input bg-background px-2.5 text-xs">
                <option value="">自动匹配默认模板</option>
                <option v-for="t in templates" :key="t.id" :value="String(t.id)">
                  {{ t.title }}（{{ t.version }}）
                </option>
              </select>
            </div>
          </div>

          <div class="space-y-1">
            <Label>权益标签（逗号分隔）</Label>
            <Input v-model="packageForm.featuresText" placeholder="一对一练车, 考场接送, 含科一至科四" class="h-9 text-xs" />
          </div>

          <div class="space-y-1">
            <Label>班型简介</Label>
            <Textarea v-model="packageForm.description" rows="2" maxlength="512" />
          </div>

          <label class="inline-flex items-center gap-2 cursor-pointer">
            <input v-model="packageForm.allowInstallment" type="checkbox" class="size-4 accent-blue-600" />
            <span class="font-medium">支持分期付款</span>
          </label>

          <div v-if="packageForm.allowInstallment" class="space-y-2 rounded-lg border border-border bg-muted/30 p-3">
            <div class="flex items-center justify-between">
              <span class="font-semibold">分期计划（比例之和须为 1.00）</span>
              <Button
                v-if="packageForm.installmentPlan.length < 6"
                type="button"
                variant="outline"
                size="sm"
                class="h-7 px-2 text-xs"
                @click="addInstallmentPhase"
              >
                + 添加期次
              </Button>
            </div>
            <div
              v-for="(phase, idx) in packageForm.installmentPlan"
              :key="idx"
              class="grid grid-cols-12 gap-2 items-center"
            >
              <span class="col-span-2 text-muted-foreground">第 {{ idx + 1 }} 期</span>
              <Input v-model="phase.title" placeholder="期次名称" class="col-span-4 h-8 text-xs" />
              <Input v-model="phase.ratio" type="number" step="0.01" placeholder="比例 0.40" class="col-span-3 h-8 text-xs" />
              <Input v-model="phase.dueDays" type="number" placeholder="天数" class="col-span-2 h-8 text-xs" />
              <Button
                v-if="packageForm.installmentPlan.length > 2"
                type="button"
                variant="ghost"
                size="sm"
                class="col-span-1 h-8 px-1 text-destructive"
                @click="packageForm.installmentPlan.splice(idx, 1)"
              >
                删
              </Button>
            </div>
          </div>
        </div>

        <DialogFooter>
          <Button type="button" variant="outline" size="sm" @click="packageDlgOpen = false">取消</Button>
          <Button type="button" size="sm" :disabled="packageSaving" data-testid="package-save-submit-btn" @click="savePackage">
            {{ packageSaving ? '保存中...' : '保存班型' }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

    <!-- Agreement Template Create/Edit Dialog -->
    <Dialog v-if="canManageBilling" v-model:open="templateDlgOpen">
      <DialogContent class="max-w-[95vw] sm:max-w-2xl max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{{ templateForm.id ? '编辑电子协议模板' : '新增电子协议模板' }}</DialogTitle>
          <DialogDescription class="text-xs">
            支持使用占位符 &#123;&#123;schoolName&#125;&#125;、&#123;&#123;studentName&#125;&#125;、&#123;&#123;packageName&#125;&#125;、&#123;&#123;totalAmount&#125;&#125; 等；保存时自动过滤危险脚本。
          </DialogDescription>
        </DialogHeader>

        <div class="space-y-3 text-xs">
          <div class="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div class="space-y-1">
              <Label>协议标题 *</Label>
              <Input v-model="templateForm.title" placeholder="机动车驾驶培训电子服务协议" class="h-9 text-xs" />
            </div>
            <div class="space-y-1">
              <Label>版本号 *</Label>
              <Input v-model="templateForm.version" placeholder="v1.0" class="h-9 text-xs" />
            </div>
          </div>
          <div class="space-y-1">
            <Label>协议 HTML 正文 *</Label>
            <Textarea v-model="templateForm.contentHtml" rows="8" class="font-mono text-xs" />
          </div>
          <div class="flex items-center gap-4">
            <label class="inline-flex items-center gap-2 cursor-pointer">
              <input v-model="templateForm.isDefault" type="checkbox" class="size-4 accent-blue-600" />
              <span>设为默认模板</span>
            </label>
            <select v-model="templateForm.status" class="h-8 rounded-md border border-input bg-background px-2 text-xs">
              <option value="ACTIVE">启用</option>
              <option value="INACTIVE">停用</option>
            </select>
          </div>
        </div>

        <DialogFooter>
          <Button type="button" variant="outline" size="sm" @click="templateDlgOpen = false">取消</Button>
          <Button type="button" size="sm" :disabled="templateSaving" data-testid="template-save-submit-btn" @click="saveTemplate">
            {{ templateSaving ? '保存中...' : '保存模板' }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

    <!-- Student Refund Request Dialog -->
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
          <Button type="button" size="sm" :disabled="refundSubmitting" data-testid="refund-create-submit-btn" @click="submitRefundCreate">
            {{ refundSubmitting ? '提交中...' : '提交退款申请' }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

    <!-- School/Admin Refund Review Dialog -->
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
import { computed, onActivated, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { CreditCard, FileText, Loader2, Plus, RefreshCw, ShoppingBag } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { ensureFreshAccessToken } from '@/api/authSession'
import { schoolsPublic } from '@/api/biz'
import {
  cancelRefundRequest,
  cancelTuitionOrder,
  createAgreementTemplate,
  createBillingPackage,
  createRefundRequest,
  deleteBillingPackage,
  fetchAgreementTemplates,
  fetchBillingPackages,
  fetchPublicPackages,
  fetchRefundRequests,
  fetchSchoolLedger,
  fetchSchoolLedgerSummary,
  fetchTuitionOrders,
  launchBillPayment,
  retryRefundRequest,
  reviewRefundRequest,
  runBillingReconcile,
  settleSchoolLedger,
  syncBillPaymentStatus,
  updateAgreementTemplate,
  updateBillingPackage,
  updateBillingPackageStatus,
} from '@/api/billing'
import { isHandledApiError } from '@/api/request'
import AgreementPreviewDialog from '@/components/billing/AgreementPreviewDialog.vue'
import PackageCheckoutDialog from '@/components/billing/PackageCheckoutDialog.vue'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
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
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { Textarea } from '@/components/ui/textarea'
import {
  WsDataTable,
  WsEmptyState,
  WsErrorBanner,
  WsFilterBar,
  WsPageHeader,
  WsPagination,
} from '@/components/workspace'
import { useUserStore } from '@/stores/user'

defineOptions({ name: 'WsBillingCenter' })

const ORDER_STATUS_FILTERS = [
  { value: '', label: '全部' },
  { value: 'PENDING_PAY', label: '待支付' },
  { value: 'PARTIAL_PAID', label: '分期中' },
  { value: 'PAID', label: '已付清' },
  { value: 'REFUNDING', label: '退款中' },
  { value: 'REFUNDED', label: '已退款' },
  { value: 'CANCELLED', label: '已取消' },
]

const REFUND_STATUS_FILTERS = [
  { value: '', label: '全部' },
  { value: 'PENDING', label: '待审核' },
  { value: 'REFUNDED', label: '已退款' },
  { value: 'FAILED', label: '退款失败' },
  { value: 'REJECTED', label: '已驳回' },
]

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const canManageBilling = computed(() => userStore.isAdmin || userStore.isSchool)
const roleBadge = computed(() => {
  if (userStore.isAdmin) return '平台财务治理'
  if (userStore.isSchool) return '驾校班型与台账'
  return '学员选班与账单'
})
const pageDescription = computed(() => {
  if (userStore.isAdmin) return '统筹全平台班型套餐、电子培训协议、订单对账、退款复核与校级分账结算。'
  if (userStore.isSchool) return '管理本校驾培班型、分期方案、电子协议模板、退费审核与分账收支台账。'
  return '在线选班签约、分期或全款缴费、下载电子培训协议副本及申请原路退款。'
})

function resolveDefaultPayChannel() {
  if (typeof window !== 'undefined' && window.innerWidth <= 768) {
    return 'WAP_H5'
  }
  return 'PC_PAGE'
}

const activeTab = ref('orders')
const payChannel = ref(resolveDefaultPayChannel())
const schoolOptions = ref([])

// Orders
const ordersLoading = ref(false)
const ordersError = ref('')
const orders = ref([])
const orderFilter = reactive({ status: '', schoolId: '' })
const payingBillId = ref(null)
const syncingBillId = ref(null)

// Packages
const packagesLoading = ref(false)
const packagesError = ref('')
const packages = ref([])
const packageFilter = reactive({ schoolId: '', licenseType: '' })
const packageDlgOpen = ref(false)
const packageSaving = ref(false)
const packageForm = reactive({
  id: null,
  schoolId: '',
  packageCode: '',
  name: '',
  licenseType: 'C1',
  trainingMode: 'STANDARD',
  price: '',
  originalPrice: '',
  includedHours: '',
  agreementTemplateId: '',
  featuresText: '',
  description: '',
  allowInstallment: false,
  installmentPlan: [],
  status: 'ACTIVE',
})

// Templates
const templatesLoading = ref(false)
const templates = ref([])
const templateDlgOpen = ref(false)
const templateSaving = ref(false)
const templateForm = reactive({
  id: null,
  title: '',
  version: 'v1.0',
  contentHtml: '',
  isDefault: false,
  status: 'ACTIVE',
})

// Refunds
const refundsLoading = ref(false)
const refundsError = ref('')
const refundFilter = reactive({ current: 1, size: 10, status: '' })
const refundTable = reactive({ records: [], total: 0 })
const refundCreateDlgOpen = ref(false)
const refundTargetBill = ref(null)
const refundSubmitting = ref(false)
const refundCreateForm = reactive({ refundAmount: '', reason: '' })
const refundReviewDlgOpen = ref(false)
const refundReviewTarget = ref(null)
const refundReviewing = ref(false)
const refundReviewForm = reactive({ decision: 'APPROVE', reviewRemark: '' })

// Ledger & Reconcile
const ledgerLoading = ref(false)
const ledgerSummary = ref(null)
const ledgerFilter = reactive({ current: 1, size: 10, schoolId: '', settlementStatus: '' })
const ledgerTable = reactive({ records: [], total: 0 })
const settling = ref(false)
const reconciling = ref(false)
const reconcileSummary = ref(null)

// Dialogs
const checkoutOpen = ref(false)
const checkoutSchoolId = ref(null)
const agreementPreviewOpen = ref(false)
const selectedAgreement = ref(null)
const selectedAgreementId = ref(null)

let staleTokenRefreshedOnce = false

function formatMoney(val) {
  const num = Number(val ?? 0)
  return Number.isFinite(num) ? num.toFixed(2) : '0.00'
}

function trainingModeLabel(mode) {
  return ({ STANDARD: '标准班', VIP: 'VIP 班', EXPRESS: '速成班', NIGHT: '夜训班' })[mode] || mode || '标准班'
}

function formatOrderStatus(status) {
  return ({
    PENDING_PAY: '待支付',
    PARTIAL_PAID: '分期支付中',
    PAID: '已付清',
    PARTIAL_REFUNDED: '部分退款',
    REFUNDING: '退款处理中',
    REFUNDED: '已全额退款',
    CANCELLED: '已取消',
    CLOSED: '已关闭',
  })[status] || status || '—'
}

function orderStatusBadgeClass(status) {
  if (status === 'PAID') return 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/60 dark:text-emerald-200'
  if (status === 'PARTIAL_PAID' || status === 'PENDING_PAY') return 'border-blue-200 bg-blue-50 text-blue-700 dark:border-blue-800 dark:bg-blue-950/60 dark:text-blue-200'
  if (status === 'REFUNDING' || status === 'PARTIAL_REFUNDED') return 'border-amber-200 bg-amber-50 text-amber-800'
  return 'border-zinc-200 bg-zinc-100 text-zinc-700'
}

function formatBillStatus(status) {
  return ({
    UNPAID: '待支付',
    PAYING: '支付中',
    PAID: '已支付',
    PARTIAL_REFUNDED: '部分退款',
    REFUNDED: '已退款',
    CLOSED: '已关闭',
  })[status] || status || '—'
}

function billStatusBadgeClass(status) {
  if (status === 'PAID') return 'border-emerald-200 bg-emerald-50 text-emerald-800'
  if (status === 'UNPAID' || status === 'PAYING') return 'border-amber-200 bg-amber-50 text-amber-800'
  return 'border-zinc-200 bg-zinc-100 text-zinc-600'
}

function formatRefundStatus(status) {
  return ({
    PENDING: '待审核',
    APPROVED: '已同意',
    REFUNDING: '退款中',
    REFUNDED: '已退款',
    REJECTED: '已驳回',
    FAILED: '退款失败',
    CANCELLED: '已撤销',
  })[status] || status || '—'
}

function refundStatusBadgeClass(status) {
  if (status === 'REFUNDED') return 'border-emerald-200 bg-emerald-50 text-emerald-800'
  if (status === 'PENDING' || status === 'REFUNDING') return 'border-amber-200 bg-amber-50 text-amber-800'
  if (status === 'FAILED' || status === 'REJECTED') return 'border-red-200 bg-red-50 text-red-700'
  return 'border-zinc-200 bg-zinc-100 text-zinc-600'
}

function canPayBill(order, bill) {
  if (!order || !bill) return false
  if (order.status !== 'PENDING_PAY' && order.status !== 'PARTIAL_PAID') return false
  if (bill.status !== 'UNPAID' && bill.status !== 'PAYING') return false
  const phase = Number(bill.phaseNo || 1)
  if (phase <= 1) return true
  const prev = (order.bills || []).find((b) => Number(b.phaseNo) === phase - 1)
  return prev?.status === 'PAID'
}

function refundableAmountOf(bill) {
  return Math.max(0, Number(bill?.paidAmount || 0) - Number(bill?.refundedAmount || 0))
}

function canRefundBill(bill) {
  return (bill?.status === 'PAID' || bill?.status === 'PARTIAL_REFUNDED') && refundableAmountOf(bill) > 0
}

async function refreshJwtIfAutoEnrolled(orderList) {
  if (staleTokenRefreshedOnce) return
  if (!userStore.token || !userStore.isStudent || userStore.user?.schoolId) return
  const hasAutoEnrolled = Array.isArray(orderList) && orderList.some((o) => Number(o?.autoEnrolled) === 1)
  if (!hasAutoEnrolled) return
  staleTokenRefreshedOnce = true
  await ensureFreshAccessToken({ forceRefresh: true })
  await userStore.loadProfile?.()
}

async function loadSchoolsIfNeeded() {
  if (schoolOptions.value.length > 0) return
  try {
    const res = await schoolsPublic()
    schoolOptions.value = Array.isArray(res) ? res : []
  } catch {
    schoolOptions.value = []
  }
}

async function loadOrders() {
  ordersLoading.value = true
  ordersError.value = ''
  try {
    const params = {}
    if (orderFilter.status) params.status = orderFilter.status
    if (userStore.isAdmin && orderFilter.schoolId) params.schoolId = Number(orderFilter.schoolId)
    const list = await fetchTuitionOrders(params)
    orders.value = Array.isArray(list) ? list : []
    await refreshJwtIfAutoEnrolled(orders.value)
  } catch (err) {
    ordersError.value = err?.message || '学费订单加载失败，请重试'
  } finally {
    ordersLoading.value = false
  }
}

async function loadPackages() {
  packagesLoading.value = true
  packagesError.value = ''
  try {
    const params = {}
    if (packageFilter.schoolId) params.schoolId = Number(packageFilter.schoolId)
    if (packageFilter.licenseType) params.licenseType = packageFilter.licenseType
    const list = canManageBilling.value
      ? await fetchBillingPackages(params)
      : await fetchPublicPackages(params)
    packages.value = Array.isArray(list) ? list : []
  } catch (err) {
    packagesError.value = err?.message || '班型套餐加载失败，请重试'
  } finally {
    packagesLoading.value = false
  }
}

async function loadTemplates() {
  if (!canManageBilling.value) return
  templatesLoading.value = true
  try {
    const list = await fetchAgreementTemplates()
    templates.value = Array.isArray(list) ? list : []
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '协议模板加载失败')
  } finally {
    templatesLoading.value = false
  }
}

async function loadRefunds() {
  refundsLoading.value = true
  refundsError.value = ''
  try {
    const params = { current: refundFilter.current, size: refundFilter.size }
    if (refundFilter.status) params.status = refundFilter.status
    const page = await fetchRefundRequests(params)
    refundTable.records = Array.isArray(page?.records) ? page.records : []
    refundTable.total = Number(page?.total || 0)
  } catch (err) {
    refundsError.value = err?.message || '退款列表加载失败'
  } finally {
    refundsLoading.value = false
  }
}

async function loadLedger() {
  if (!canManageBilling.value) return
  ledgerLoading.value = true
  try {
    const summaryParams = {}
    const listParams = { current: ledgerFilter.current, size: ledgerFilter.size }
    if (userStore.isAdmin && ledgerFilter.schoolId) {
      summaryParams.schoolId = Number(ledgerFilter.schoolId)
      listParams.schoolId = Number(ledgerFilter.schoolId)
    }
    if (ledgerFilter.settlementStatus) listParams.settlementStatus = ledgerFilter.settlementStatus
    const [summaryRes, pageRes] = await Promise.all([
      fetchSchoolLedgerSummary(summaryParams),
      fetchSchoolLedger(listParams),
    ])
    ledgerSummary.value = summaryRes || null
    ledgerTable.records = Array.isArray(pageRes?.records) ? pageRes.records : []
    ledgerTable.total = Number(pageRes?.total || 0)
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '台账加载失败')
  } finally {
    ledgerLoading.value = false
  }
}

function submitPaymentFormHtml(html) {
  const parser = new DOMParser()
  const doc = parser.parseFromString(String(html || ''), 'text/html')
  const parsedForm = doc.querySelector('form')
  if (!parsedForm) return false
  const clone = document.importNode(parsedForm, true)
  clone.style.display = 'none'
  document.body.appendChild(clone)
  clone.submit()
  return true
}

async function handlePayBill(bill) {
  if (!bill?.id || payingBillId.value) return
  payingBillId.value = bill.id
  try {
    const launch = await launchBillPayment(bill.id, {
      channel: payChannel.value,
      returnUrl: `/app/billing?billId=${bill.id}`,
    })
    const actionType = launch?.payActionType || launch?.launchType
    const targetUrl = launch?.payUrl || launch?.redirectUrl
    const html = launch?.formHtml
    if ((actionType === 'MOCK_CASHIER' || actionType === 'REDIRECT_URL') && targetUrl) {
      if (targetUrl.startsWith('/')) {
        await router.push(targetUrl)
      } else {
        window.location.assign(targetUrl)
      }
      return
    }
    if ((actionType === 'HTML_FORM' || actionType === 'FORM_HTML') && html) {
      if (submitPaymentFormHtml(html)) {
        return
      }
    }
    ElMessage.info('支付单已发起，如未跳转请点击同步状态')
    await loadOrders()
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '发起支付失败')
  } finally {
    payingBillId.value = null
  }
}

async function handleSyncBill(billId) {
  if (!billId || syncingBillId.value) return
  syncingBillId.value = billId
  try {
    const res = await syncBillPaymentStatus(billId)
    if (Number(res?.autoEnrolled) === 1 && userStore.isStudent && !userStore.user?.schoolId && userStore.token) {
      staleTokenRefreshedOnce = true
      await ensureFreshAccessToken({ forceRefresh: true })
      await userStore.loadProfile?.()
    }
    ElMessage.success(res?.synced ? '已同步最新支付结果' : '状态已刷新')
    await loadOrders()
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '同步支付状态失败')
  } finally {
    syncingBillId.value = null
  }
}

async function handleCancelOrder(order) {
  try {
    await cancelTuitionOrder(order.id)
    ElMessage.success('订单已取消')
    await loadOrders()
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '取消订单失败')
  }
}

function openCheckoutDialog(schoolId = null) {
  checkoutSchoolId.value = schoolId
  checkoutOpen.value = true
}

function handleOrderCreated() {
  activeTab.value = 'orders'
  void loadOrders()
}

function openAgreementPreview(order) {
  selectedAgreement.value = order?.agreement || null
  selectedAgreementId.value = order?.agreementId || null
  agreementPreviewOpen.value = true
}

// Package CRUD
function openPackageDialog(pkg) {
  if (pkg) {
    Object.assign(packageForm, {
      id: pkg.id,
      schoolId: pkg.schoolId ? String(pkg.schoolId) : '',
      packageCode: pkg.packageCode || '',
      name: pkg.name || '',
      licenseType: pkg.licenseType || 'C1',
      trainingMode: pkg.trainingMode || 'STANDARD',
      price: pkg.price != null ? String(pkg.price) : '',
      originalPrice: pkg.originalPrice != null ? String(pkg.originalPrice) : '',
      includedHours: pkg.includedHours != null ? String(pkg.includedHours) : '',
      agreementTemplateId: pkg.agreementTemplateId ? String(pkg.agreementTemplateId) : '',
      featuresText: Array.isArray(pkg.features) ? pkg.features.join(', ') : '',
      description: pkg.description || '',
      allowInstallment: pkg.allowInstallment === 1,
      status: pkg.status || 'ACTIVE',
      installmentPlan: Array.isArray(pkg.installmentPlan) && pkg.installmentPlan.length >= 2
        ? pkg.installmentPlan.map((p) => ({
            phaseNo: p.phaseNo,
            title: p.title,
            ratio: String(p.ratio),
            dueDays: String(p.dueDays ?? 0),
          }))
        : [
            { phaseNo: 1, title: '第1期定金', ratio: '0.40', dueDays: '0' },
            { phaseNo: 2, title: '第2期尾款', ratio: '0.60', dueDays: '30' },
          ],
    })
  } else {
    Object.assign(packageForm, {
      id: null,
      schoolId: '',
      packageCode: '',
      name: '',
      licenseType: 'C1',
      trainingMode: 'STANDARD',
      price: '',
      originalPrice: '',
      includedHours: '',
      agreementTemplateId: '',
      featuresText: '',
      description: '',
      allowInstallment: false,
      status: 'ACTIVE',
      installmentPlan: [
        { phaseNo: 1, title: '第1期定金', ratio: '0.40', dueDays: '0' },
        { phaseNo: 2, title: '第2期尾款', ratio: '0.60', dueDays: '30' },
      ],
    })
  }
  if (canManageBilling.value && templates.value.length === 0) void loadTemplates()
  packageDlgOpen.value = true
}

function addInstallmentPhase() {
  if (packageForm.installmentPlan.length >= 6) return
  packageForm.installmentPlan.push({
    phaseNo: packageForm.installmentPlan.length + 1,
    title: `第${packageForm.installmentPlan.length + 1}期`,
    ratio: '0.20',
    dueDays: String(packageForm.installmentPlan.length * 15),
  })
}

async function savePackage() {
  if (packageSaving.value) return
  packageSaving.value = true
  try {
    const features = packageForm.featuresText
      .split(/[,，\n]/)
      .map((s) => s.trim())
      .filter(Boolean)
    const payload = {
      schoolId: userStore.isAdmin && packageForm.schoolId ? Number(packageForm.schoolId) : undefined,
      packageCode: packageForm.packageCode.trim(),
      name: packageForm.name.trim(),
      licenseType: packageForm.licenseType,
      trainingMode: packageForm.trainingMode,
      price: Number(packageForm.price),
      originalPrice: packageForm.originalPrice ? Number(packageForm.originalPrice) : null,
      includedHours: packageForm.includedHours ? Number(packageForm.includedHours) : null,
      agreementTemplateId: packageForm.agreementTemplateId ? Number(packageForm.agreementTemplateId) : null,
      features,
      description: packageForm.description.trim() || null,
      allowInstallment: packageForm.allowInstallment ? 1 : 0,
      installmentPlan: packageForm.allowInstallment
        ? packageForm.installmentPlan.map((p, idx) => ({
            phaseNo: idx + 1,
            title: String(p.title || `第${idx + 1}期`).trim(),
            ratio: Number(p.ratio),
            dueDays: Number(p.dueDays || 0),
          }))
        : null,
      status: packageForm.status || 'ACTIVE',
    }
    if (packageForm.id) {
      await updateBillingPackage(packageForm.id, payload)
      ElMessage.success('班型套餐已更新')
    } else {
      await createBillingPackage(payload)
      ElMessage.success('班型套餐已创建')
    }
    packageDlgOpen.value = false
    await loadPackages()
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '保存班型失败')
  } finally {
    packageSaving.value = false
  }
}

async function handleTogglePackageStatus(pkg) {
  const nextStatus = pkg.status === 'ACTIVE' ? 'INACTIVE' : 'ACTIVE'
  try {
    await updateBillingPackageStatus(pkg.id, nextStatus)
    ElMessage.success(nextStatus === 'ACTIVE' ? '班型已上架' : '班型已下架')
    await loadPackages()
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '切换状态失败')
  }
}

async function handleDeletePackage(pkg) {
  try {
    await deleteBillingPackage(pkg.id)
    ElMessage.success('班型已删除')
    await loadPackages()
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '删除班型失败')
  }
}

// Templates CRUD
function openTemplateDialog(tpl) {
  if (tpl) {
    Object.assign(templateForm, {
      id: tpl.id,
      title: tpl.title || '',
      version: tpl.version || 'v1.0',
      contentHtml: tpl.contentHtml || '',
      isDefault: tpl.isDefault === 1,
      status: tpl.status || 'ACTIVE',
    })
  } else {
    Object.assign(templateForm, {
      id: null,
      title: '机动车驾驶培训电子服务协议',
      version: 'v1.0',
      contentHtml: '<div><h1>{{title}}</h1><p>甲方：{{schoolName}} 乙方：{{studentName}}</p><p>班型：{{packageName}} 总金额：¥{{totalAmount}}</p></div>',
      isDefault: true,
      status: 'ACTIVE',
    })
  }
  templateDlgOpen.value = true
}

async function saveTemplate() {
  if (templateSaving.value) return
  templateSaving.value = true
  try {
    const payload = {
      title: templateForm.title.trim(),
      version: templateForm.version.trim(),
      contentHtml: templateForm.contentHtml,
      isDefault: templateForm.isDefault ? 1 : 0,
      status: templateForm.status,
    }
    if (templateForm.id) {
      await updateAgreementTemplate(templateForm.id, payload)
      ElMessage.success('协议模板已更新')
    } else {
      await createAgreementTemplate(payload)
      ElMessage.success('协议模板已创建')
    }
    templateDlgOpen.value = false
    await loadTemplates()
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '保存协议模板失败')
  } finally {
    templateSaving.value = false
  }
}

// Refunds
function openRefundDialog(order, bill) {
  refundTargetBill.value = bill
  refundCreateForm.refundAmount = String(refundableAmountOf(bill).toFixed(2))
  refundCreateForm.reason = ''
  refundCreateDlgOpen.value = true
}

async function submitRefundCreate() {
  if (!refundTargetBill.value || refundSubmitting.value) return
  refundSubmitting.value = true
  try {
    await createRefundRequest({
      billId: refundTargetBill.value.id,
      refundAmount: refundCreateForm.refundAmount ? Number(refundCreateForm.refundAmount) : undefined,
      reason: refundCreateForm.reason.trim(),
    })
    ElMessage.success('退款申请已提交，请等待审核')
    refundCreateDlgOpen.value = false
    activeTab.value = 'refunds'
    await Promise.all([loadOrders(), loadRefunds()])
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '提交退款申请失败')
  } finally {
    refundSubmitting.value = false
  }
}

function openRefundReviewDialog(row, decision) {
  refundReviewTarget.value = row
  refundReviewForm.decision = decision
  refundReviewForm.reviewRemark = ''
  refundReviewDlgOpen.value = true
}

async function submitRefundReview() {
  if (!refundReviewTarget.value || refundReviewing.value) return
  refundReviewing.value = true
  try {
    await reviewRefundRequest(refundReviewTarget.value.id, {
      decision: refundReviewForm.decision,
      reviewRemark: refundReviewForm.reviewRemark.trim() || undefined,
    })
    ElMessage.success(refundReviewForm.decision === 'APPROVE' ? '退款处理已完成' : '已驳回退款申请')
    refundReviewDlgOpen.value = false
    await Promise.all([loadRefunds(), loadOrders()])
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '退款审核失败')
  } finally {
    refundReviewing.value = false
  }
}

async function handleRetryRefund(id) {
  try {
    await retryRefundRequest(id)
    ElMessage.success('已重新发起原路退款')
    await loadRefunds()
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '重试退款失败')
  }
}

async function handleCancelRefund(id) {
  try {
    await cancelRefundRequest(id)
    ElMessage.success('已撤销退款申请')
    await loadRefunds()
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '撤销退款申请失败')
  }
}

// Ledger & Reconcile
async function handleSettleSchool(schoolId) {
  if (settling.value) return
  settling.value = true
  try {
    const res = await settleSchoolLedger({ schoolId })
    ElMessage.success(`结算成功，批次号 ${res?.settlementBatchNo || ''}`)
    await loadLedger()
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '分账结算失败')
  } finally {
    settling.value = false
  }
}

async function handleRunReconcile() {
  if (reconciling.value) return
  reconciling.value = true
  try {
    reconcileSummary.value = await runBillingReconcile()
    ElMessage.success('支付对账已执行完成')
    await loadOrders()
  } catch (err) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || '支付对账执行失败')
  } finally {
    reconciling.value = false
  }
}

function refreshActiveTab() {
  if (activeTab.value === 'packages') return void loadPackages()
  if (activeTab.value === 'templates') return void loadTemplates()
  if (activeTab.value === 'refunds') return void loadRefunds()
  if (activeTab.value === 'ledger') return void loadLedger()
  return void loadOrders()
}

watch(activeTab, () => {
  refreshActiveTab()
})

async function handleAlipayReturnIfPresent() {
  const hasReturnParams = Boolean(route.query?.out_trade_no || route.query?.trade_no)
  const billIdParam = Number(route.query?.billId)
  if (!hasReturnParams && !(Number.isFinite(billIdParam) && billIdParam > 0)) {
    return
  }
  if (Number.isFinite(billIdParam) && billIdParam > 0) {
    try {
      await syncBillPaymentStatus(billIdParam)
    } catch {
      // ignore if already settled or unauthorized
    }
  }
  if (hasReturnParams && userStore.token) {
    staleTokenRefreshedOnce = true
    await ensureFreshAccessToken({ forceRefresh: true })
    await userStore.loadProfile?.()
  }
}

onMounted(async () => {
  void loadSchoolsIfNeeded()
  await handleAlipayReturnIfPresent()
  await loadOrders()
})

onActivated(() => {
  void loadOrders()
})
</script>
