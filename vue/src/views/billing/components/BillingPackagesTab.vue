<template>
  <div class="space-y-4">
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
        <div class="flex flex-wrap items-center gap-2">
          <Button
            v-if="userStore.isAdmin && sandboxEnabled"
            type="button"
            variant="outline"
            size="sm"
            :disabled="seedingDemo"
            data-testid="admin-seed-demo-packages-btn"
            @click="handleSeedDemoPackages"
          >
            <Loader2 v-if="seedingDemo" class="size-3.5 animate-spin" aria-hidden="true" />
            <Sparkles v-else class="size-3.5 text-primary" aria-hidden="true" />
            <span>{{ seedingDemo ? '初始化中...' : '一键初始化演示套餐' }}</span>
          </Button>
          <Button
            type="button"
            size="sm"
            data-testid="package-create-btn"
            @click="openPackageDialog(null)"
          >
            <Plus class="size-3.5" aria-hidden="true" />
            <span>新增班型套餐</span>
          </Button>
        </div>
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
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { Loader2, Plus, Sparkles } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { seedDemoPackages } from '@/api/sandbox'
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
import { Textarea } from '@/components/ui/textarea'
import { WsEmptyState, WsErrorBanner, WsFilterBar } from '@/components/workspace'
import { formatMoney, trainingModeLabel } from '../useBillingState'

const props = defineProps({
  state: { type: Object, required: true },
})

const {
  userStore,
  canManageBilling,
  schoolOptions,
  packagesLoading,
  packagesError,
  packages,
  packageFilter,
  packageDlgOpen,
  packageSaving,
  packageForm,
  templates,
  loadPackages,
  openCheckoutDialog,
  openPackageDialog,
  addInstallmentPhase,
  savePackage,
  handleTogglePackageStatus,
  handleDeletePackage,
} = props.state

const seedingDemo = ref(false)

const sandboxEnabled = computed(() =>
  Boolean(
    import.meta.env.DEV
    || import.meta.env.VITE_SANDBOX_ENABLED === 'true'
    || (typeof document !== 'undefined' && document.querySelector('[data-testid="sandbox-role-bar"]')),
  ),
)

async function handleSeedDemoPackages() {
  if (seedingDemo.value) return
  seedingDemo.value = true
  try {
    const res = await seedDemoPackages(true, { silentError: true })
    ElMessage.success(res?.message || '已完成演示套餐与评测基线初始化')
    await loadPackages()
  } catch (err) {
    ElMessage.warning(err?.displayMessage || err?.message || '仅 dev/demo 沙箱且开启演示模式时可执行初始化')
  } finally {
    seedingDemo.value = false
  }
}
</script>
