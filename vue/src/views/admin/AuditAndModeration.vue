<template>
  <div class="space-y-6">
    <WsPageHeader
      title="审计与风控"
      :description="pageDescription"
      :badge="store.isAdmin ? '全平台治理' : '本校只读监管'"
    >
      <template #actions>
        <Button
          v-if="store.isAdmin"
          type="button"
          variant="outline"
          size="sm"
          data-testid="pii-backfill-btn"
          :disabled="backfilling"
          @click="backfillConfirmOpen = true"
        >
          <Loader2 v-if="backfilling" class="size-3.5 animate-spin" aria-hidden="true" />
          <LockKeyhole v-else class="size-3.5" aria-hidden="true" />
          <span>{{ backfilling ? '迁移中...' : '存量身份证加密迁移' }}</span>
        </Button>

        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="security-refresh-btn"
          :disabled="activeTabLoading"
          @click="refreshActiveTab"
        >
          <RefreshCw
            class="size-3.5"
            :class="{ 'animate-spin': activeTabLoading }"
            aria-hidden="true"
          />
          <span>刷新</span>
        </Button>
      </template>
    </WsPageHeader>

    <div
      v-if="backfillSummary"
      data-testid="pii-backfill-summary"
      class="rounded-xl border border-emerald-200 bg-emerald-50/80 px-4 py-3 text-xs text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/40 dark:text-emerald-200"
    >
      {{ backfillSummary }}
    </div>

    <Tabs v-model="activeTab" class="space-y-4">
      <TabsList :class="store.isAdmin ? 'grid w-full max-w-2xl grid-cols-4' : 'grid w-full max-w-xl grid-cols-3'">
        <TabsTrigger value="audit" data-testid="tab-audit-logs">
          {{ store.isAdmin ? '操作审计日志' : '操作审计日志（本校）' }}
        </TabsTrigger>
        <TabsTrigger value="reports" data-testid="tab-content-reports">
          {{ store.isAdmin ? '内容举报处理' : '本校内容举报' }}
        </TabsTrigger>
        <TabsTrigger value="appeals" data-testid="tab-review-appeals">
          {{ store.isAdmin ? '评价申诉复核' : '本校评价申诉' }}
        </TabsTrigger>
        <TabsTrigger v-if="store.isAdmin" value="legal" data-testid="tab-legal-documents">
          合规协议管理
        </TabsTrigger>
      </TabsList>

      <!-- Tab 1: 操作审计日志 -->
      <TabsContent value="audit" class="space-y-4">
        <WsFilterBar>
          <div class="flex flex-wrap items-center gap-2">
            <Select
              :model-value="auditQuery.module || ALL_VALUE"
              @update:model-value="handleAuditModuleChange($event)"
            >
              <SelectTrigger class="h-8 w-36 text-xs" data-testid="audit-module-select">
                <SelectValue>{{ auditModuleLabel(auditQuery.module) }}</SelectValue>
              </SelectTrigger>
              <SelectContent>
                <SelectItem :value="ALL_VALUE">全部模块</SelectItem>
                <SelectItem v-for="m in AUDIT_MODULES" :key="m.value" :value="m.value">
                  {{ m.label }}
                </SelectItem>
              </SelectContent>
            </Select>

            <div role="group" aria-label="按结果筛选" class="flex items-center gap-1">
              <Button
                v-for="item in RESULT_FILTERS"
                :key="item.value || 'ALL'"
                type="button"
                size="sm"
                class="h-8 px-2.5 text-xs"
                :variant="auditQuery.result === item.value ? 'default' : 'outline'"
                :data-testid="`audit-result-${item.value || 'ALL'}`"
                @click="selectAuditResult(item.value)"
              >
                {{ item.label }}
              </Button>
            </div>
          </div>

          <template #actions>
            <form class="flex flex-wrap items-center gap-2" @submit.prevent="searchAuditLogs">
              <Input
                v-model="auditQuery.operatorUsername"
                data-testid="audit-operator-input"
                aria-label="按操作人账号筛选"
                placeholder="操作人用户名..."
                class="h-8 w-40 text-xs"
              />
              <Button type="submit" variant="outline" size="sm" data-testid="audit-search-btn" :disabled="auditLoading">
                查询
              </Button>
              <Button
                v-if="hasAuditFilter"
                type="button"
                variant="ghost"
                size="sm"
                data-testid="audit-reset-btn"
                @click="resetAuditFilters"
              >
                重置
              </Button>
            </form>
          </template>
        </WsFilterBar>

        <WsErrorBanner
          v-if="auditError"
          :message="auditError"
          :loading="auditLoading"
          test-id="audit-error"
          retry-test-id="audit-retry"
          @retry="loadAuditLogs()"
        />

        <WsDataTable
          data-testid="audit-table"
          aria-label="操作审计日志列表"
          min-width="820px"
          :loading="auditLoading"
          :empty="!auditLoading && auditTable.records.length === 0"
          empty-title="暂无操作审计日志"
          empty-description="敏感管理写操作完成后将自动脱敏留痕并在此展示。"
        >
          <template #header>
            <TableRow>
              <TableHead class="w-36">时间</TableHead>
              <TableHead class="w-32">操作人</TableHead>
              <TableHead class="w-24">模块</TableHead>
              <TableHead class="w-36">动作与对象</TableHead>
              <TableHead class="min-w-52">脱敏摘要</TableHead>
              <TableHead class="w-20">结果</TableHead>
              <TableHead class="w-28">来源 IP</TableHead>
            </TableRow>
          </template>

          <TableRow v-for="row in auditTable.records" :key="row.id">
            <TableCell class="text-xs text-muted-foreground tabular-nums whitespace-nowrap">
              {{ row.createTime || '—' }}
            </TableCell>
            <TableCell>
              <div class="flex flex-col">
                <span class="text-xs font-medium text-foreground">{{ row.operatorUsername || '系统' }}</span>
                <span class="text-[11px] text-muted-foreground">{{ formatRole(row.operatorRole) }}</span>
              </div>
            </TableCell>
            <TableCell class="whitespace-nowrap">
              <span class="inline-flex items-center rounded-md border border-border bg-[var(--ws-surface-muted,#f8fafc)] px-2 py-0.5 text-[11px] font-medium">
                {{ auditModuleLabel(row.module) }}
              </span>
            </TableCell>
            <TableCell>
              <div class="flex flex-col text-xs">
                <span class="font-medium text-foreground">{{ auditActionLabel(row.action) }}</span>
                <span v-if="row.resourceType || row.resourceId" class="font-mono text-[11px] text-muted-foreground">
                  {{ [row.resourceType, row.resourceId].filter(Boolean).join(' #') }}
                </span>
              </div>
            </TableCell>
            <TableCell class="max-w-72">
              <div class="text-xs text-foreground break-words">{{ row.summary || '—' }}</div>
              <div v-if="row.errorMessage" class="mt-0.5 text-[11px] text-destructive break-words">
                失败原因：{{ row.errorMessage }}
              </div>
            </TableCell>
            <TableCell class="whitespace-nowrap">
              <span
                class="inline-flex items-center rounded-md border px-2 py-0.5 text-[11px] font-medium"
                :class="row.result === 'SUCCESS'
                  ? 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/70 dark:text-emerald-200'
                  : 'border-red-200 bg-red-50 text-red-700 dark:border-red-800 dark:bg-red-950/70 dark:text-red-200'"
              >
                {{ row.result === 'SUCCESS' ? '成功' : '失败' }}
              </span>
            </TableCell>
            <TableCell class="font-mono text-xs text-muted-foreground whitespace-nowrap">
              {{ row.clientIp || '—' }}
            </TableCell>
          </TableRow>

          <template #footer>
            <WsPagination
              v-model:current="auditQuery.current"
              :size="auditQuery.size"
              :total="auditTable.total"
              :disabled="auditLoading"
              @change="loadAuditLogs()"
            />
          </template>
        </WsDataTable>
      </TabsContent>

      <!-- Tab 2: 内容举报处理 / 本校内容举报 -->
      <TabsContent value="reports" class="space-y-4">
        <div
          v-if="!store.isAdmin"
          data-testid="school-report-readonly-notice"
          class="rounded-xl border border-blue-200 bg-blue-50/70 px-4 py-2.5 text-xs text-blue-800 dark:border-blue-800 dark:bg-blue-950/40 dark:text-blue-200"
        >
          当前为驾校只读监管视图：您可查看与本校相关的用户内容举报及平台审核进度；为保障口碑公正，评价与消息屏蔽处置由平台管理员统一复核执行。
        </div>

        <WsFilterBar>
          <div class="flex flex-wrap items-center gap-2">
            <div role="group" aria-label="按处置状态筛选" class="flex flex-wrap items-center gap-1.5">
              <Button
                v-for="item in REPORT_STATUS_FILTERS"
                :key="item.value || 'ALL'"
                type="button"
                size="sm"
                :variant="reportQuery.status === item.value ? 'default' : 'outline'"
                :data-testid="`report-status-${item.value || 'ALL'}`"
                @click="selectReportStatus(item.value)"
              >
                {{ item.label }}
              </Button>
            </div>

            <div role="group" aria-label="按内容类型筛选" class="flex items-center gap-1">
              <Button
                v-for="item in REPORT_TYPE_FILTERS"
                :key="item.value || 'ALL'"
                type="button"
                size="sm"
                class="h-7 px-2.5 text-xs"
                :variant="reportQuery.targetType === item.value ? 'secondary' : 'ghost'"
                :data-testid="`report-type-${item.value || 'ALL'}`"
                @click="selectReportType(item.value)"
              >
                {{ item.label }}
              </Button>
            </div>
          </div>
        </WsFilterBar>

        <WsErrorBanner
          v-if="reportError"
          :message="reportError"
          :loading="reportLoading"
          test-id="reports-error"
          retry-test-id="reports-retry"
          @retry="loadReports()"
        />

        <WsDataTable
          data-testid="reports-table"
          aria-label="内容举报列表"
          min-width="820px"
          :loading="reportLoading"
          :empty="!reportLoading && reportTable.records.length === 0"
          empty-title="暂无内容举报记录"
          empty-description="用户举报公开评价或聊天消息后将进入此处待复核队列。"
        >
          <template #header>
            <TableRow>
              <TableHead class="w-28">举报类型 / 原因</TableHead>
              <TableHead class="min-w-60">原文快照与说明</TableHead>
              <TableHead class="w-28">举报人 / 驾校</TableHead>
              <TableHead class="w-24">状态</TableHead>
              <TableHead class="w-36">处置备注 / 时间</TableHead>
              <TableHead v-if="store.isAdmin" class="w-36 text-right ws-sticky-action">处置操作</TableHead>
            </TableRow>
          </template>

          <TableRow v-for="row in reportTable.records" :key="row.id">
            <TableCell>
              <div class="flex flex-col gap-1 items-start">
                <span class="inline-flex items-center rounded border border-border bg-[var(--ws-surface-muted,#f8fafc)] px-1.5 py-0.5 text-[11px] font-medium">
                  {{ formatTargetType(row.targetType) }} #{{ row.targetId }}
                </span>
                <span class="text-xs font-medium text-amber-700 dark:text-amber-300">
                  {{ formatReasonCode(row.reasonCode) }}
                </span>
              </div>
            </TableCell>
            <TableCell class="max-w-80">
              <div class="rounded-lg border border-border/70 bg-[var(--ws-surface-muted,#f8fafc)] px-2.5 py-1.5 text-xs text-foreground break-words">
                {{ row.contentSnapshot || '（原文快照为空）' }}
              </div>
              <p v-if="row.detail" class="mt-1 text-[11.5px] text-muted-foreground break-words">
                补充说明：{{ row.detail }}
              </p>
            </TableCell>
            <TableCell class="text-xs">
              <div class="font-medium text-foreground">{{ row.reporterName || `用户 #${row.reporterUserId}` }}</div>
              <div class="text-[11px] text-muted-foreground">
                {{ row.schoolName || (row.targetSchoolId ? `驾校 #${row.targetSchoolId}` : '全平台') }}
              </div>
              <div class="text-[10.5px] text-muted-foreground tabular-nums">{{ row.createTime || '' }}</div>
            </TableCell>
            <TableCell class="whitespace-nowrap">
              <span
                :data-testid="`report-status-badge-${row.id}`"
                class="inline-flex items-center rounded-md border px-2 py-0.5 text-[11px] font-medium"
                :class="reportStatusClass(row.status)"
              >
                {{ formatReportStatus(row.status) }}
              </span>
            </TableCell>
            <TableCell class="text-xs text-muted-foreground">
              <div v-if="row.handleRemark" class="text-foreground break-words">{{ row.handleRemark }}</div>
              <div v-if="row.handledAt" class="text-[11px] tabular-nums">{{ row.handledAt }}</div>
              <span v-if="!row.handleRemark && !row.handledAt">—</span>
            </TableCell>
            <TableCell v-if="store.isAdmin" class="text-right ws-sticky-action whitespace-nowrap">
              <div v-if="row.status === 'PENDING'" class="inline-flex items-center justify-end gap-1">
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive"
                  :data-testid="`report-hide-btn-${row.id}`"
                  @click="openHandleDialog(row, 'RESOLVED_HIDDEN')"
                >
                  通过并屏蔽
                </Button>
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  class="h-7 px-2 text-xs text-muted-foreground hover:text-foreground"
                  :data-testid="`report-reject-btn-${row.id}`"
                  @click="openHandleDialog(row, 'REJECTED')"
                >
                  驳回举报
                </Button>
              </div>
              <span v-else class="text-xs text-muted-foreground">已处置</span>
            </TableCell>
          </TableRow>

          <template #footer>
            <WsPagination
              v-model:current="reportQuery.current"
              :size="reportQuery.size"
              :total="reportTable.total"
              :disabled="reportLoading"
              @change="loadReports()"
            />
          </template>
        </WsDataTable>
      </TabsContent>

      <!-- Tab 3: 评价申诉复核（切 Tab 懒加载；仅 ADMIN 可裁决，SCHOOL 只读查看进度） -->
      <TabsContent value="appeals" class="space-y-4">
        <div
          v-if="!store.isAdmin"
          data-testid="school-appeal-readonly-notice"
          class="rounded-xl border border-blue-200 bg-blue-50/70 px-4 py-2.5 text-xs text-blue-800 dark:border-blue-800 dark:bg-blue-950/40 dark:text-blue-200"
        >
          当前为驾校只读视图：您可在此追踪本校提交的评价申诉复核进度与平台裁决结果；是否屏蔽评价由平台管理员统一独立裁决。
        </div>

        <WsFilterBar>
          <div role="group" aria-label="按申诉状态筛选" class="flex flex-wrap items-center gap-1.5">
            <Button
              v-for="item in APPEAL_STATUS_FILTERS"
              :key="item.value || 'ALL'"
              type="button"
              size="sm"
              :variant="appealQuery.status === item.value ? 'default' : 'outline'"
              :data-testid="`appeal-status-${item.value || 'ALL'}`"
              @click="selectAppealStatus(item.value)"
            >
              {{ item.label }}
            </Button>
          </div>
        </WsFilterBar>

        <WsErrorBanner
          v-if="appealError"
          :message="appealError"
          :loading="appealLoading"
          test-id="appeals-error"
          retry-test-id="appeals-retry"
          @retry="loadAppeals()"
        />

        <WsDataTable
          data-testid="appeals-table"
          aria-label="评价申诉复核列表"
          min-width="860px"
          :loading="appealLoading"
          :empty="!appealLoading && appealTable.records.length === 0"
          empty-title="暂无评价申诉记录"
          empty-description="驾校对疑似不实或恶意评价提起申诉后，将在此队列中由平台管理员独立复核。"
        >
          <template #header>
            <TableRow>
              <TableHead class="w-28">申诉对象</TableHead>
              <TableHead class="min-w-60">评价快照与申诉理由</TableHead>
              <TableHead class="w-24">佐证材料</TableHead>
              <TableHead class="w-28">申诉驾校</TableHead>
              <TableHead class="w-28">状态</TableHead>
              <TableHead class="w-36">裁决说明 / 时间</TableHead>
              <TableHead v-if="store.isAdmin" class="w-40 text-right ws-sticky-action">裁决操作</TableHead>
            </TableRow>
          </template>

          <TableRow v-for="row in appealTable.records" :key="row.id">
            <TableCell class="text-xs">
              <div class="font-medium text-foreground">
                {{ row.reviewType === 'STAGE_REVIEW' ? '阶段评价' : '结业总评' }} #{{ row.reviewId }}
              </div>
              <div v-if="row.reviewSchoolStars || row.reviewCoachStars" class="text-[11px] text-muted-foreground">
                驾校 {{ row.reviewSchoolStars ?? '—' }}★ / 教练 {{ row.reviewCoachStars ?? '—' }}★
              </div>
            </TableCell>
            <TableCell class="max-w-80">
              <div class="rounded-lg border border-border/70 bg-[var(--ws-surface-muted,#f8fafc)] px-2.5 py-1.5 text-xs text-foreground break-words">
                {{ row.reviewContentSnapshot || '（原评价无文字）' }}
              </div>
              <p class="mt-1 text-[11.5px] text-muted-foreground break-words">
                申诉理由：{{ row.reason }}
              </p>
            </TableCell>
            <TableCell class="text-xs whitespace-nowrap">
              <a
                v-if="row.evidenceUrl"
                :href="row.evidenceUrl"
                target="_blank"
                rel="noopener noreferrer"
                :data-testid="`appeal-evidence-link-${row.id}`"
                class="text-primary underline"
              >
                查看佐证图
              </a>
              <span v-else class="text-muted-foreground">无附图</span>
            </TableCell>
            <TableCell class="text-xs">
              <div class="font-medium text-foreground">{{ row.schoolName || `驾校 #${row.schoolId}` }}</div>
              <div class="text-[10.5px] text-muted-foreground tabular-nums">{{ row.createTime || '' }}</div>
            </TableCell>
            <TableCell class="whitespace-nowrap">
              <span
                :data-testid="`appeal-status-badge-${row.id}`"
                class="inline-flex items-center rounded-md border px-2 py-0.5 text-[11px] font-medium"
                :class="appealStatusClass(row.status)"
              >
                {{ formatAppealStatus(row.status) }}
              </span>
            </TableCell>
            <TableCell class="text-xs text-muted-foreground">
              <div v-if="row.handleRemark" class="text-foreground break-words">{{ row.handleRemark }}</div>
              <div v-if="row.handledAt" class="text-[11px] tabular-nums">{{ row.handledAt }}</div>
              <span v-if="!row.handleRemark && !row.handledAt">—</span>
            </TableCell>
            <TableCell v-if="store.isAdmin" class="text-right ws-sticky-action whitespace-nowrap">
              <div v-if="row.status === 'PENDING'" class="inline-flex items-center justify-end gap-1">
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive"
                  :data-testid="`appeal-uphold-btn-${row.id}`"
                  @click="openAppealHandleDialog(row, 'UPHELD_HIDDEN')"
                >
                  裁决成立并屏蔽
                </Button>
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  class="h-7 px-2 text-xs text-muted-foreground hover:text-foreground"
                  :data-testid="`appeal-reject-btn-${row.id}`"
                  @click="openAppealHandleDialog(row, 'REJECTED')"
                >
                  裁决驳回
                </Button>
              </div>
              <span v-else class="text-xs text-muted-foreground">已裁决</span>
            </TableCell>
          </TableRow>

          <template #footer>
            <WsPagination
              v-model:current="appealQuery.current"
              :size="appealQuery.size"
              :total="appealTable.total"
              :disabled="appealLoading"
              @change="loadAppeals()"
            />
          </template>
        </WsDataTable>
      </TabsContent>

      <!-- Tab 4: 合规协议版本管理（仅 ADMIN 懒加载） -->
      <TabsContent v-if="store.isAdmin" value="legal" class="space-y-4">
        <LegalDocumentsTab v-if="activeTab === 'legal'" ref="legalDocsTabRef" />
      </TabsContent>
    </Tabs>

    <!-- 管理员裁决评价申诉弹窗 -->
    <Dialog v-if="store.isAdmin" v-model:open="appealHandleDlg">
      <DialogContent class="max-w-[92vw] sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>
            {{ appealHandleForm.decision === 'UPHELD_HIDDEN' ? '确认裁决申诉成立并屏蔽评价' : '确认驳回该评价申诉' }}
          </DialogTitle>
          <DialogDescription>
            {{
              appealHandleForm.decision === 'UPHELD_HIDDEN'
                ? '成立后将屏蔽目标评价，同步驱逐 4 个公开榜单/评价缓存并后台刷新 AI 口碑洞察。'
                : '驳回后将维持原评价公开展示，裁决说明会同步通知申诉驾校并写入审计日志。'
            }}
          </DialogDescription>
        </DialogHeader>

        <div v-if="appealHandleTarget" class="space-y-3">
          <div class="rounded-lg border border-border bg-[var(--ws-surface-muted,#f8fafc)] p-3 text-xs space-y-1">
            <div class="font-medium text-muted-foreground">
              {{ appealHandleTarget.schoolName || `驾校 #${appealHandleTarget.schoolId}` }} · 评价 #{{ appealHandleTarget.reviewId }}
            </div>
            <div class="text-foreground break-words">原评：{{ appealHandleTarget.reviewContentSnapshot || '—' }}</div>
            <div class="text-muted-foreground break-words">申诉理由：{{ appealHandleTarget.reason }}</div>
          </div>

          <div class="space-y-1.5">
            <Label for="appeal-handle-remark">裁决说明</Label>
            <Textarea
              id="appeal-handle-remark"
              v-model="appealHandleForm.handleRemark"
              data-testid="appeal-handle-remark-input"
              rows="3"
              maxlength="255"
              placeholder="请填写简明裁决依据（记录至审计日志并通知申诉驾校）"
            />
          </div>
        </div>

        <DialogFooter>
          <Button type="button" variant="outline" :disabled="appealHandleSubmitting" @click="appealHandleDlg = false">
            取消
          </Button>
          <Button
            type="button"
            :variant="appealHandleForm.decision === 'UPHELD_HIDDEN' ? 'destructive' : 'default'"
            :disabled="appealHandleSubmitting"
            data-testid="appeal-handle-submit-btn"
            @click="submitHandleAppeal"
          >
            <Loader2 v-if="appealHandleSubmitting" class="size-4 animate-spin" aria-hidden="true" />
            <span>{{ appealHandleSubmitting ? '提交中...' : '确认裁决' }}</span>
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

    <!-- 管理员处置举报弹窗 -->
    <Dialog v-if="store.isAdmin" v-model:open="handleDlg">
      <DialogContent class="max-w-[92vw] sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>
            {{ handleForm.decision === 'RESOLVED_HIDDEN' ? '确认通过举报并屏蔽违规内容' : '确认驳回该举报' }}
          </DialogTitle>
          <DialogDescription>
            {{
              handleForm.decision === 'RESOLVED_HIDDEN'
                ? '屏蔽评价将同步从公开榜单、评价趋势与口碑洞察中剔除；屏蔽聊天消息将即时撤回并广播至会话成员。'
                : '驳回举报后原内容保持可见，处置记录将写入平台操作审计日志。'
            }}
          </DialogDescription>
        </DialogHeader>

        <div v-if="handleTarget" class="space-y-3">
          <div class="rounded-lg border border-border bg-[var(--ws-surface-muted,#f8fafc)] p-3 text-xs space-y-1">
            <div class="font-medium text-muted-foreground">
              {{ formatTargetType(handleTarget.targetType) }} #{{ handleTarget.targetId }} · {{ formatReasonCode(handleTarget.reasonCode) }}
            </div>
            <div class="text-foreground break-words">{{ handleTarget.contentSnapshot || '—' }}</div>
          </div>

          <div class="space-y-1.5">
            <Label for="report-handle-remark">处置说明</Label>
            <Textarea
              id="report-handle-remark"
              v-model="handleForm.handleRemark"
              data-testid="report-handle-remark-input"
              rows="3"
              maxlength="255"
              placeholder="请填写简明处置结论（记录至审计日志）"
            />
          </div>
        </div>

        <DialogFooter>
          <Button type="button" variant="outline" :disabled="handleSubmitting" @click="handleDlg = false">
            取消
          </Button>
          <Button
            type="button"
            :variant="handleForm.decision === 'RESOLVED_HIDDEN' ? 'destructive' : 'default'"
            :disabled="handleSubmitting"
            data-testid="report-handle-submit-btn"
            @click="submitHandleReport"
          >
            <Loader2 v-if="handleSubmitting" class="size-4 animate-spin" aria-hidden="true" />
            <span>{{ handleSubmitting ? '提交中...' : '确认提交' }}</span>
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

    <WsConfirmDialog
      v-if="store.isAdmin"
      :open="backfillConfirmOpen"
      title="执行存量身份证 AES-GCM 加密迁移"
      description="将批量扫描尚未加密的历史学员/报名身份证记录（单次上限 500 行），加密写入密文与盲索引列并将旧列覆写为前 4 后 4 脱敏值。该操作幂等且可重复执行，是否立即运行？"
      confirm-text="立即迁移"
      cancel-text="取消"
      :loading="backfilling"
      @update:open="(val) => { if (!backfilling) backfillConfirmOpen = Boolean(val) }"
      @confirm="runPiiBackfill"
    />
  </div>
</template>

<script setup>
import { computed, defineAsyncComponent, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref, watch } from 'vue'
import { Loader2, LockKeyhole, RefreshCw } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import {
  backfillPiiIdCards,
  fetchAuditLogs,
  fetchContentReports,
  handleContentReport,
} from '@/api/security'
import { fetchReviewAppeals, handleReviewAppeal } from '@/api/reviewOps'
import { isHandledApiError } from '@/api/request'
import { Button } from '@/components/ui/button'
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
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { Textarea } from '@/components/ui/textarea'
import {
  WsConfirmDialog,
  WsDataTable,
  WsErrorBanner,
  WsFilterBar,
  WsPageHeader,
  WsPagination,
} from '@/components/workspace'
import { useUserStore } from '@/stores/user'
import { formatRole } from '@/utils/labelMaps'

const LegalDocumentsTab = defineAsyncComponent(() => import('@/components/compliance/LegalDocumentsTab.vue'))

defineOptions({ name: 'WsAuditAndModeration' })

const ALL_VALUE = '__ALL__'

const AUDIT_MODULES = [
  { value: 'AUTH', label: '认证安全' },
  { value: 'SCHOOL', label: '驾校入驻' },
  { value: 'USER', label: '账号管理' },
  { value: 'EXAM', label: '报考考务' },
  { value: 'QUESTION', label: '题库管理' },
  { value: 'MODEL_CONFIG', label: '模型配置' },
  { value: 'REPORT', label: '报表导出' },
  { value: 'MODERATION', label: '内容风控' },
  { value: 'SECURITY', label: '数据加密' },
  { value: 'STORAGE', label: '文件存储' },
  { value: 'TEACHING', label: '教务排班' },
  { value: 'VEHICLE', label: '车队管理' },
  { value: 'STUDENT_OPS', label: '学籍异动' },
  { value: 'REVIEW', label: '口碑评价' },
  { value: 'BILLING', label: '班型与账单' },
  { value: 'NOTIFICATION', label: '站外提醒' },
  { value: 'AI_FINOPS', label: 'AI 成本路由' },
  { value: 'EVAL_ARENA', label: '黄金评测竞技场' },
  { value: 'LIFECYCLE', label: '数据生命周期' },
  { value: 'SMS', label: '短信通道' },
  { value: 'OCR', label: '证件识别' },
  { value: 'INSURANCE', label: '考试保障险' },
  { value: 'COMPLIANCE', label: '合规中心' },
  { value: 'SANDBOX', label: '演示沙箱' },
]

const AUDIT_ACTION_LABELS = {
  SCHOOL_AUDIT_APPROVE: '审核通过驾校',
  SCHOOL_AUDIT_REJECT: '驳回驾校入驻',
  SCHOOL_AUDIT: '审核驾校入驻',
  COACH_AUDIT_APPROVE: '审核通过教练',
  COACH_AUDIT_REJECT: '驳回教练入驻',
  COACH_AUDIT: '审核教练入驻',
  INVITE_CODE_CREATE: '生成教练邀请码',
  INVITE_CODE_REVOKE: '作废教练邀请码',
  USER_STATUS_CHANGE: '启停用户账号',
  EXAM_RESULT_UPDATE: '更新报考结果',
  EXAM_POLICY_UPDATE: '更新驾校162学时策略',
  LEARNING_PERMIT_UPDATE: '校准学习驾驶证明',
  QUESTION_CREATE: '新增题库题目',
  QUESTION_DELETE: '删除题库题目',
  QUESTION_UPDATE: '修改题库题目',
  QUESTION_IMPORT: '批量导入题库',
  QUESTION_BATCH_IMPORT: 'JSON/CSV 批量导入题库',
  QUESTION_SEED_BUILTIN: '初始化内置多车型题库',
  MODEL_CONFIG_SAVE: '变更 Agent 模型配置',
  REPORT_EXPORT: '导出业务报表',
  PASSWORD_RESET: '邮箱重置密码',
  PASSWORD_CHANGE: '修改登录密码',
  CONTENT_REPORT_HANDLE: '处置内容举报',
  PII_BACKFILL: '存量身份证加密迁移',
  FILE_DELETE: '删除媒体文件',
  COACH_SCHEDULE_UPDATE: '更新教练周排班',
  COACH_LEAVE_REVIEW: '审批教练请假',
  VEHICLE_CREATE: '新增教练车',
  VEHICLE_UPDATE: '更新教练车信息',
  VEHICLE_STATUS_CHANGE: '变更教练车状态',
  VEHICLE_DELETE: '删除教练车',
  STUDENT_TRANSFER_HANDLE: '审批学员异动',
  SCHOOL_REVIEW_REPLY: '驾校回复评价',
  REVIEW_APPEAL_CREATE: '驾校提起评价申诉',
  REVIEW_APPEAL_HANDLE: '裁决评价申诉',
  PACKAGE_CREATE: '创建班型套餐',
  PACKAGE_UPDATE: '更新班型套餐',
  PACKAGE_STATUS: '切换班型套餐状态',
  PACKAGE_DELETE: '删除班型套餐',
  AGREEMENT_TEMPLATE_CREATE: '创建电子协议模板',
  AGREEMENT_TEMPLATE_UPDATE: '更新电子协议模板',
  TUITION_ORDER_CREATE: '创建学费订单',
  TUITION_ORDER_CANCEL: '取消学费订单',
  PAYMENT_LAUNCH: '发起账单支付',
  PAYMENT_SYNC_STATUS: '同步账单支付状态',
  PAYMENT_RECONCILE_RUN: '执行支付对账',
  REFUND_CREATE: '提交退款申请',
  REFUND_REVIEW: '审核退款申请',
  REFUND_RETRY: '重试失败退款',
  REFUND_CANCEL: '撤销退款申请',
  LEDGER_SETTLE: '结算驾校分账台账',
  EXTERNAL_REMINDER_PREF_UPDATE: '更新站外提醒配置',
  EXTERNAL_REMINDER_SCAN: '执行站外提醒扫描',
  FINOPS_CONFIG_UPDATE: '更新 AI 成本路由策略',
  FINOPS_PRICING_UPSERT: '保存模型 Token 单价',
  FINOPS_PRICING_DELETE: '删除模型自定义单价',
  EVAL_ARENA_START: '发起黄金评测竞技场任务',
  TABLE_LIFECYCLE_RUN: '执行高频表归档清理',
  SMS_OTP_SEND: '发送短信验证码',
  SMS_LOGIN: '短信验证码登录',
  PHONE_BIND: '短信验证绑定手机',
  OCR_RECOGNIZE: '证件 OCR 智能识别',
  OCR_AUDIT_COMPARE: '查看证件 OCR 审核比对',
  POLICY_ISSUE: '签发考试险保单',
  CLAIM_SUBMIT: '提交考试险理赔',
  CLAIM_REVIEW: '审核考试险理赔',
  LEGAL_DOC_PUBLISH: '发布合规协议新版本',
  CONSENT_SUBMIT: '记录用户协议同意流水',
  DATA_EXPORT_CREATE: '导出个人脱敏数据',
  ACCOUNT_DELETION_REQUEST: '申请账号注销',
  ACCOUNT_DELETION_CANCEL: '撤销账号注销申请',
  ACCOUNT_DELETION_EXECUTE: '执行到期账号匿名化',
  SANDBOX_RESET: '重置演示沙箱',
  SANDBOX_SEED_DEMO: '初始化演示套餐与样本',
}

const APPEAL_STATUS_FILTERS = [
  { value: '', label: '全部状态' },
  { value: 'PENDING', label: '待复核' },
  { value: 'UPHELD_HIDDEN', label: '已成立屏蔽' },
  { value: 'REJECTED', label: '已驳回' },
]

const RESULT_FILTERS = [
  { value: '', label: '全部结果' },
  { value: 'SUCCESS', label: '成功' },
  { value: 'FAILED', label: '失败' },
]

const REPORT_STATUS_FILTERS = [
  { value: '', label: '全部状态' },
  { value: 'PENDING', label: '待处理' },
  { value: 'RESOLVED_HIDDEN', label: '已屏蔽' },
  { value: 'REJECTED', label: '已驳回' },
]

const REPORT_TYPE_FILTERS = [
  { value: '', label: '全部类型' },
  { value: 'REVIEW', label: '公开评价' },
  { value: 'CHAT_MESSAGE', label: '聊天消息' },
]

const REASON_LABELS = {
  FRAUD_SOLICITATION: '涉诈 / 包过违规引流',
  ABUSE: '辱骂 / 人身攻击',
  SPAM: '垃圾广告 / 刷屏',
  FALSE_INFO: '虚假不实信息',
  OTHER: '其他违规内容',
}

const store = useUserStore()
const activeTab = ref('audit')

const auditLoading = ref(false)
const auditError = ref('')
const auditQuery = reactive({ current: 1, size: 10, module: '', operatorUsername: '', result: '' })
const auditTable = reactive({ records: [], total: 0 })

const reportLoading = ref(false)
const reportError = ref('')
const reportQuery = reactive({ current: 1, size: 10, status: '', targetType: '' })
const reportTable = reactive({ records: [], total: 0 })

const handleDlg = ref(false)
const handleTarget = ref(null)
const handleSubmitting = ref(false)
const handleForm = reactive({ decision: 'RESOLVED_HIDDEN', handleRemark: '' })

const appealLoading = ref(false)
const appealError = ref('')
const appealQuery = reactive({ current: 1, size: 10, status: '' })
const appealTable = reactive({ records: [], total: 0 })
const appealHandleDlg = ref(false)
const appealHandleTarget = ref(null)
const appealHandleSubmitting = ref(false)
const appealHandleForm = reactive({ decision: 'UPHELD_HIDDEN', handleRemark: '' })

const backfillConfirmOpen = ref(false)
const backfilling = ref(false)
const backfillSummary = ref('')
const legalDocsTabRef = ref(null)

let latestAuditLoadId = 0
let latestReportLoadId = 0
let latestAppealLoadId = 0
let reportsLoadedOnce = false
let appealsLoadedOnce = false
let disposed = false

const activeTabLoading = computed(() => {
  if (activeTab.value === 'reports') return reportLoading.value
  if (activeTab.value === 'appeals') return appealLoading.value
  return auditLoading.value
})

const pageDescription = computed(() =>
  store.isAdmin
    ? '统一审计全平台敏感管理写操作、复核处置用户内容举报，并按需执行存量身份证加密迁移。'
    : '查看本校敏感管理操作留痕以及与本校相关的内容举报平台复核进展（只读）。',
)

const hasAuditFilter = computed(() =>
  Boolean(auditQuery.module || auditQuery.operatorUsername.trim() || auditQuery.result),
)

function auditModuleLabel(mod) {
  if (!mod) return '全部模块'
  const match = AUDIT_MODULES.find((m) => m.value === String(mod).toUpperCase())
  return match ? match.label : mod
}

function auditActionLabel(action) {
  if (!action) return '—'
  return AUDIT_ACTION_LABELS[String(action).toUpperCase()] || action
}

function formatTargetType(type) {
  if (type === 'REVIEW') return '公开评价'
  if (type === 'CHAT_MESSAGE') return '聊天消息'
  return type || '未知类型'
}

function formatReasonCode(code) {
  return REASON_LABELS[String(code || '').toUpperCase()] || code || '其他'
}

function formatReportStatus(status) {
  if (status === 'PENDING') return '待处理'
  if (status === 'RESOLVED_HIDDEN') return '已屏蔽'
  if (status === 'REJECTED') return '已驳回'
  return status || '—'
}

function reportStatusClass(status) {
  if (status === 'PENDING') {
    return 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-800 dark:bg-amber-950/70 dark:text-amber-200'
  }
  if (status === 'RESOLVED_HIDDEN') {
    return 'border-red-200 bg-red-50 text-red-700 dark:border-red-800 dark:bg-red-950/70 dark:text-red-200'
  }
  return 'border-zinc-200 bg-zinc-100 text-zinc-700 dark:border-zinc-700 dark:bg-zinc-800 dark:text-zinc-200'
}

async function loadAuditLogs() {
  const loadId = ++latestAuditLoadId
  auditLoading.value = true
  auditError.value = ''
  try {
    const params = { current: auditQuery.current, size: auditQuery.size }
    if (auditQuery.module) params.module = auditQuery.module
    if (auditQuery.result) params.result = auditQuery.result
    const op = auditQuery.operatorUsername.trim()
    if (op) params.operatorUsername = op
    const res = await fetchAuditLogs(params)
    if (!disposed && loadId === latestAuditLoadId) {
      auditTable.records = Array.isArray(res?.records) ? res.records : []
      auditTable.total = Number(res?.total || 0)
    }
  } catch (e) {
    if (!disposed && loadId === latestAuditLoadId) {
      auditError.value = e?.message || '审计日志加载失败，请重试'
    }
  } finally {
    if (!disposed && loadId === latestAuditLoadId) {
      auditLoading.value = false
    }
  }
}

async function loadReports() {
  const loadId = ++latestReportLoadId
  reportLoading.value = true
  reportError.value = ''
  try {
    const params = { current: reportQuery.current, size: reportQuery.size }
    if (reportQuery.status) params.status = reportQuery.status
    if (reportQuery.targetType) params.targetType = reportQuery.targetType
    const res = await fetchContentReports(params)
    if (!disposed && loadId === latestReportLoadId) {
      reportTable.records = Array.isArray(res?.records) ? res.records : []
      reportTable.total = Number(res?.total || 0)
      reportsLoadedOnce = true
    }
  } catch (e) {
    if (!disposed && loadId === latestReportLoadId) {
      reportError.value = e?.message || '内容举报列表加载失败，请重试'
    }
  } finally {
    if (!disposed && loadId === latestReportLoadId) {
      reportLoading.value = false
    }
  }
}

function handleAuditModuleChange(val) {
  auditQuery.module = val === ALL_VALUE ? '' : val
  auditQuery.current = 1
  void loadAuditLogs()
}

function selectAuditResult(val) {
  auditQuery.result = val
  auditQuery.current = 1
  void loadAuditLogs()
}

function searchAuditLogs() {
  auditQuery.current = 1
  void loadAuditLogs()
}

function resetAuditFilters() {
  auditQuery.module = ''
  auditQuery.operatorUsername = ''
  auditQuery.result = ''
  auditQuery.current = 1
  void loadAuditLogs()
}

function selectReportStatus(val) {
  reportQuery.status = val
  reportQuery.current = 1
  void loadReports()
}

function selectReportType(val) {
  reportQuery.targetType = val
  reportQuery.current = 1
  void loadReports()
}

function refreshActiveTab() {
  if (activeTab.value === 'reports') {
    void loadReports()
  } else if (activeTab.value === 'appeals') {
    void loadAppeals()
  } else if (activeTab.value === 'legal') {
    legalDocsTabRef.value?.loadDocuments?.()
  } else {
    void loadAuditLogs()
  }
}

function formatAppealStatus(status) {
  if (status === 'PENDING') return '待复核'
  if (status === 'UPHELD_HIDDEN') return '已成立屏蔽'
  if (status === 'REJECTED') return '已驳回'
  return status || '—'
}

function appealStatusClass(status) {
  if (status === 'PENDING') {
    return 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-800 dark:bg-amber-950/70 dark:text-amber-200'
  }
  if (status === 'UPHELD_HIDDEN') {
    return 'border-red-200 bg-red-50 text-red-700 dark:border-red-800 dark:bg-red-950/70 dark:text-red-200'
  }
  return 'border-zinc-200 bg-zinc-100 text-zinc-700 dark:border-zinc-700 dark:bg-zinc-800 dark:text-zinc-200'
}

async function loadAppeals() {
  const loadId = ++latestAppealLoadId
  appealLoading.value = true
  appealError.value = ''
  try {
    const params = { current: appealQuery.current, size: appealQuery.size }
    if (appealQuery.status) params.status = appealQuery.status
    const res = await fetchReviewAppeals(params)
    if (!disposed && loadId === latestAppealLoadId) {
      appealTable.records = Array.isArray(res?.records) ? res.records : []
      appealTable.total = Number(res?.total || 0)
      appealsLoadedOnce = true
    }
  } catch (e) {
    if (!disposed && loadId === latestAppealLoadId) {
      appealError.value = e?.message || '评价申诉列表加载失败，请重试'
    }
  } finally {
    if (!disposed && loadId === latestAppealLoadId) {
      appealLoading.value = false
    }
  }
}

function selectAppealStatus(val) {
  appealQuery.status = val
  appealQuery.current = 1
  void loadAppeals()
}

function openAppealHandleDialog(row, decision) {
  if (!store.isAdmin || !row) return
  appealHandleTarget.value = row
  appealHandleForm.decision = decision
  appealHandleForm.handleRemark = ''
  appealHandleDlg.value = true
}

async function submitHandleAppeal() {
  const target = appealHandleTarget.value
  if (!store.isAdmin || !target || appealHandleSubmitting.value) return
  appealHandleSubmitting.value = true
  try {
    await handleReviewAppeal(target.id, {
      decision: appealHandleForm.decision,
      handleRemark: appealHandleForm.handleRemark.trim() || undefined,
    })
    if (disposed) return
    ElMessage.success(appealHandleForm.decision === 'UPHELD_HIDDEN' ? '已裁决成立并屏蔽目标评价' : '已驳回该评价申诉')
    appealHandleDlg.value = false
    appealHandleTarget.value = null
    await loadAppeals()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '评价申诉裁决失败')
    }
  } finally {
    appealHandleSubmitting.value = false
  }
}

function openHandleDialog(row, decision) {
  if (!store.isAdmin || !row) return
  handleTarget.value = row
  handleForm.decision = decision
  handleForm.handleRemark = ''
  handleDlg.value = true
}

async function submitHandleReport() {
  const target = handleTarget.value
  if (!store.isAdmin || !target || handleSubmitting.value) return
  handleSubmitting.value = true
  try {
    await handleContentReport(target.id, {
      decision: handleForm.decision,
      handleRemark: handleForm.handleRemark.trim() || undefined,
    })
    if (disposed) return
    ElMessage.success(handleForm.decision === 'RESOLVED_HIDDEN' ? '已屏蔽违规内容并留存审计' : '已驳回该举报')
    handleDlg.value = false
    handleTarget.value = null
    await loadReports()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '举报处置失败')
    }
  } finally {
    handleSubmitting.value = false
  }
}

async function runPiiBackfill() {
  if (!store.isAdmin || backfilling.value) return
  backfilling.value = true
  try {
    const res = await backfillPiiIdCards({ limit: 500 })
    if (disposed) return
    backfillConfirmOpen.value = false
    const total = Number(res?.totalMigrated ?? 0)
    const stuMigrated = Number(res?.studentsMigrated ?? 0)
    const enrMigrated = Number(res?.enrollmentsMigrated ?? 0)
    const moreHint = res?.hasMore ? '仍有剩余明文行，可再次点击继续迁移。' : '存量记录已全部迁移完成。'
    backfillSummary.value = `本次迁移完成：共加密迁移 ${total} 条（学员表 ${stuMigrated} 条、报名表 ${enrMigrated} 条）。${moreHint}`
    ElMessage.success(`已加密迁移 ${total} 条存量身份证记录`)
    if (activeTab.value === 'audit') {
      void loadAuditLogs()
    }
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '存量身份证加密迁移失败')
    }
  } finally {
    backfilling.value = false
  }
}

watch(activeTab, (tab) => {
  if (tab === 'reports' && !reportsLoadedOnce) {
    void loadReports()
  } else if (tab === 'appeals' && !appealsLoadedOnce) {
    void loadAppeals()
  }
})

onMounted(() => {
  disposed = false
  void loadAuditLogs()
})

onActivated(() => {
  if (!disposed) {
    refreshActiveTab()
  }
})

onDeactivated(() => {
  handleDlg.value = false
  appealHandleDlg.value = false
  backfillConfirmOpen.value = false
})

onBeforeUnmount(() => {
  disposed = true
  latestAuditLoadId += 1
  latestReportLoadId += 1
  latestAppealLoadId += 1
})

defineExpose({
  activeTab,
  auditQuery,
  auditTable,
  reportQuery,
  reportTable,
  handleDlg,
  handleForm,
  loadAuditLogs,
  loadReports,
  openHandleDialog,
  submitHandleReport,
  runPiiBackfill,
  appealQuery,
  appealTable,
  appealHandleDlg,
  appealHandleForm,
  loadAppeals,
  openAppealHandleDialog,
  submitHandleAppeal,
})
</script>
