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
            @click="handleHeaderRefresh"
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
        <TabsTrigger
          v-if="userStore.isAdmin"
          value="insurance-admin"
          data-testid="tab-insurance-admin"
        >
          保险理赔与校准
        </TabsTrigger>
      </TabsList>

      <TabsContent value="orders">
        <BillingOrdersTab :state="state" />
      </TabsContent>

      <TabsContent value="packages">
        <BillingPackagesTab :state="state" />
      </TabsContent>

      <TabsContent v-if="canManageBilling" value="templates">
        <BillingTemplatesTab :state="state" />
      </TabsContent>

      <TabsContent value="refunds">
        <BillingRefundsTab :state="state" />
      </TabsContent>

      <TabsContent v-if="canManageBilling" value="ledger">
        <BillingLedgerTab :state="state" />
      </TabsContent>

      <TabsContent v-if="userStore.isAdmin" value="insurance-admin">
        <InsuranceAdminPanel v-if="activeTab === 'insurance-admin'" ref="insuranceAdminPanelRef" />
      </TabsContent>
    </Tabs>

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
  </div>
</template>

<script setup>
import { defineAsyncComponent, onActivated, onMounted, ref } from 'vue'
import { Loader2, RefreshCw, ShoppingBag } from 'lucide-vue-next'
import AgreementPreviewDialog from '@/components/billing/AgreementPreviewDialog.vue'
import PackageCheckoutDialog from '@/components/billing/PackageCheckoutDialog.vue'
import { Button } from '@/components/ui/button'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { WsPageHeader } from '@/components/workspace'
import BillingLedgerTab from './components/BillingLedgerTab.vue'
import BillingOrdersTab from './components/BillingOrdersTab.vue'
import BillingPackagesTab from './components/BillingPackagesTab.vue'
import BillingRefundsTab from './components/BillingRefundsTab.vue'
import BillingTemplatesTab from './components/BillingTemplatesTab.vue'
import { useBillingState } from './useBillingState'

const InsuranceAdminPanel = defineAsyncComponent(() => import('@/components/billing/InsuranceAdminPanel.vue'))

defineOptions({ name: 'WsBillingCenter' })

const insuranceAdminPanelRef = ref(null)

const state = useBillingState()
const {
  userStore,
  canManageBilling,
  roleBadge,
  pageDescription,
  activeTab,
  payChannel,
  schoolOptions,
  reconciling,
  reconcileSummary,
  checkoutOpen,
  checkoutSchoolId,
  agreementPreviewOpen,
  selectedAgreement,
  selectedAgreementId,
  refreshActiveTab,
  loadOrders,
  loadPackages,
  loadTemplates,
  loadRefunds,
  loadLedger,
  openCheckoutDialog,
  handleOrderCreated,
  handleRunReconcile,
  initBillingCenter,
} = state

function handleHeaderRefresh() {
  if (activeTab.value === 'insurance-admin') {
    void insuranceAdminPanelRef.value?.loadAll?.()
    return
  }
  refreshActiveTab()
}

onMounted(async () => {
  await initBillingCenter()
})

onActivated(() => {
  void loadOrders()
})

defineExpose({
  activeTab,
  payChannel,
  refreshActiveTab,
  loadOrders,
  loadPackages,
  loadTemplates,
  loadRefunds,
  loadLedger,
})
</script>
