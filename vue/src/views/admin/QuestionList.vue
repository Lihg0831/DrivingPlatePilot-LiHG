<template>
  <div class="space-y-6">
    <WsPageHeader
      title="题库管理"
      description="维护科目一与科目四理论试题库，支持 Excel 批量导入、导出与按科目检索。"
      badge="平台题库"
    >
      <template #actions>
        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="question-seed-builtin-btn"
          :disabled="seedingBuiltin"
          @click="handleSeedBuiltin"
        >
          <Loader2 v-if="seedingBuiltin" class="size-3.5 animate-spin" aria-hidden="true" />
          <Sparkles v-else class="size-3.5" aria-hidden="true" />
          <span>{{ seedingBuiltin ? '初始化中...' : '初始化内置多车型题库' }}</span>
        </Button>

        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="question-batch-import-btn"
          @click="openBatchImportDialog"
        >
          <Upload class="size-3.5" aria-hidden="true" />
          <span>JSON/CSV 批量导入</span>
        </Button>

        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="question-audit-btn"
          @click="openAuditDrawer"
        >
          <Sparkles class="size-3.5" aria-hidden="true" />
          <span>AI 题库体检</span>
        </Button>

        <el-upload
          class="inline-flex items-center"
          :http-request="doImport"
          accept=".xls,.xlsx"
          :show-file-list="false"
          :disabled="importing"
        >
          <Button
            type="button"
            variant="outline"
            size="sm"
            data-testid="question-import-btn"
            :disabled="importing"
          >
            <Loader2 v-if="importing" class="size-3.5 animate-spin" aria-hidden="true" />
            <Upload v-else class="size-3.5" aria-hidden="true" />
            <span>{{ importing ? '导入中...' : '导入题库（Excel）' }}</span>
          </Button>
        </el-upload>

        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="question-export-btn"
          :disabled="exporting"
          @click="exportQuestions"
        >
          <Loader2 v-if="exporting" class="size-3.5 animate-spin" aria-hidden="true" />
          <Download v-else class="size-3.5" aria-hidden="true" />
          <span>{{ exporting ? '导出中...' : '导出题库' }}</span>
        </Button>

        <Button
          type="button"
          size="sm"
          data-testid="question-add-btn"
          @click="openAdd"
        >
          <Plus class="size-3.5" aria-hidden="true" />
          <span>新增题目</span>
        </Button>
      </template>
    </WsPageHeader>

    <WsFilterBar>
      <div class="flex flex-wrap items-center gap-2">
        <div role="group" aria-label="按科目筛选" class="flex flex-wrap items-center gap-1.5">
          <Button
            v-for="item in SUBJECT_FILTERS"
            :key="item.testId"
            type="button"
            size="sm"
            :variant="query.subject === item.value ? 'default' : 'outline'"
            :aria-pressed="query.subject === item.value"
            :data-testid="item.testId"
            @click="selectSubject(item.value)"
          >
            {{ item.label }}
          </Button>
        </div>

        <Select
          :model-value="query.chapter || ALL_CHAPTER_VALUE"
          @update:model-value="selectChapter"
        >
          <SelectTrigger class="h-8 w-40" data-testid="question-chapter-filter" aria-label="按章节筛选">
            <SelectValue placeholder="全部章节" />
          </SelectTrigger>
          <SelectContent>
            <SelectItem :value="ALL_CHAPTER_VALUE">全部章节</SelectItem>
            <SelectItem v-for="c in chapters" :key="c" :value="c">{{ c }}</SelectItem>
          </SelectContent>
        </Select>

        <select
          v-model="query.licenseType"
          data-testid="question-license-filter"
          aria-label="按准驾车型筛选"
          class="h-8 rounded-md border border-input bg-background px-2 text-xs text-foreground"
          @change="query.current = 1; load()"
        >
          <option value="">全部车型</option>
          <option v-for="opt in LICENSE_TYPE_OPTIONS" :key="opt.code" :value="opt.code">
            {{ opt.shortLabel }}
          </option>
        </select>

        <select
          v-model="query.regionCode"
          data-testid="question-region-filter"
          aria-label="按地区筛选"
          class="h-8 rounded-md border border-input bg-background px-2 text-xs text-foreground"
          @change="query.current = 1; load()"
        >
          <option value="">全部地区</option>
          <option v-for="opt in REGION_OPTIONS.filter((r) => r.code !== 'ALL')" :key="opt.code" :value="opt.code">
            {{ opt.label }}
          </option>
        </select>

        <select
          v-model="query.specialTopic"
          data-testid="question-topic-filter"
          aria-label="按专项筛选"
          class="h-8 rounded-md border border-input bg-background px-2 text-xs text-foreground"
          @change="query.current = 1; load()"
        >
          <option value="">全部专项</option>
          <option v-for="opt in SPECIAL_TOPIC_OPTIONS.filter((t) => t.code !== 'ALL')" :key="opt.code" :value="opt.code">
            {{ opt.label }}
          </option>
        </select>

        <form class="flex items-center gap-1.5" @submit.prevent="searchKeyword">
          <div class="relative w-44 sm:w-56">
            <Search
              class="pointer-events-none absolute top-1/2 left-2.5 size-3.5 -translate-y-1/2 text-muted-foreground"
              aria-hidden="true"
            />
            <Input
              v-model="query.keyword"
              data-testid="question-keyword-input"
              aria-label="按题干关键词搜索"
              placeholder="搜索题干关键词..."
              class="h-8 pl-8"
            />
          </div>
          <Button type="submit" size="sm" variant="outline" data-testid="question-search-btn" :disabled="loading">
            查询
          </Button>
          <Button
            v-if="query.chapter || query.keyword || query.licenseType || query.regionCode || query.specialTopic"
            type="button"
            size="sm"
            variant="ghost"
            data-testid="question-filter-reset"
            :disabled="loading"
            @click="resetFilters"
          >
            重置
          </Button>
        </form>
      </div>

      <template #actions>
        <div class="flex items-center gap-2 text-xs text-muted-foreground tabular-nums">
          <Badge variant="secondary" class="font-normal">
            {{ chapters.length }} 个章节
          </Badge>
          <span>共 {{ table.total }} 题</span>
        </div>
      </template>
    </WsFilterBar>

    <Alert
      v-if="ragSync.enabled && ragSync.pendingSyncCount > 0"
      data-testid="question-rag-sync-banner"
      class="flex flex-wrap items-center justify-between gap-3 border-sky-200 bg-sky-50/80 text-sky-900 dark:border-sky-800 dark:bg-sky-950/40 dark:text-sky-200"
    >
      <div class="flex items-center gap-2 text-xs">
        <RefreshCw class="size-4 shrink-0 text-sky-600 dark:text-sky-400" aria-hidden="true" />
        <span>
          题库有 <strong class="tabular-nums">{{ ragSync.pendingSyncCount }}</strong> 条变更尚未同步至 AI 知识库向量索引
        </span>
      </div>
      <div class="flex items-center gap-2">
        <Button
          type="button"
          size="sm"
          variant="outline"
          class="h-7 px-2.5 text-xs"
          :disabled="ragSync.syncing"
          data-testid="question-rag-sync-now-btn"
          @click="triggerRagSync"
        >
          {{ ragSync.syncing ? '同步中...' : '立即增量同步' }}
        </Button>
        <Button
          type="button"
          size="sm"
          variant="ghost"
          class="h-7 px-2 text-xs"
          data-testid="question-rag-goto-kb-btn"
          @click="goToKnowledgeBase"
        >
          前往 AI 知识库
        </Button>
      </div>
    </Alert>

    <Alert
      v-if="chapterError"
      data-testid="chapters-error"
      class="border-amber-200 bg-amber-50/80 text-amber-900 dark:border-amber-800 dark:bg-amber-950/40 dark:text-amber-200"
    >
      <AlertTriangle class="size-4 text-amber-600 dark:text-amber-400" aria-hidden="true" />
      <AlertTitle>章节提示</AlertTitle>
      <AlertDescription>{{ chapterError }}</AlertDescription>
    </Alert>

    <WsErrorBanner
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      test-id="questions-error"
      retry-test-id="questions-retry"
      @retry="load()"
    />

    <WsDataTable
      data-testid="question-table"
      aria-label="题库列表"
      min-width="700px"
      :loading="loading"
      :empty="!loading && table.records.length === 0"
      empty-title="暂无题目数据"
      empty-description="可切换科目筛选，或通过 Excel 导入与「新增题目」补充试题。"
    >
      <template #header>
        <TableRow>
          <TableHead class="w-14">ID</TableHead>
          <TableHead class="w-20">科目</TableHead>
          <TableHead class="w-16">题型</TableHead>
          <TableHead class="w-32">章节</TableHead>
          <TableHead class="min-w-44">题干</TableHead>
          <TableHead class="w-16">答案</TableHead>
          <TableHead class="w-28 text-right ws-sticky-action">操作</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="row in table.records" :key="row.id">
        <TableCell class="font-mono text-xs text-muted-foreground tabular-nums whitespace-nowrap">
          {{ row.id ?? '—' }}
        </TableCell>
        <TableCell class="whitespace-nowrap">
          <WsStatusBadge :value="row.subject" kind="subject" />
        </TableCell>
        <TableCell class="text-xs text-muted-foreground whitespace-nowrap">
          {{ formatQType(row.qType ?? row.qtype) }}
        </TableCell>
        <TableCell>
          <Badge variant="outline" class="max-w-32 truncate font-normal">
            {{ row.chapter || '未分章' }}
          </Badge>
        </TableCell>
        <TableCell class="max-w-sm text-foreground" :title="row.title || ''">
          <div class="line-clamp-2 break-words text-xs sm:text-sm leading-snug">{{ row.title || '—' }}</div>
          <div
            v-if="row.licenseTypes || row.regionCode || row.specialTopic"
            class="mt-1 flex flex-wrap items-center gap-1 text-[10.5px]"
          >
            <span v-if="row.licenseTypes" class="rounded bg-blue-50 px-1.5 py-0.5 text-blue-700 dark:bg-blue-950/50 dark:text-blue-300">
              {{ row.licenseTypes }}
            </span>
            <span v-if="row.regionCode" class="rounded bg-amber-50 px-1.5 py-0.5 text-amber-800 dark:bg-amber-950/50 dark:text-amber-300">
              {{ row.regionCode }}
            </span>
            <span v-if="row.specialTopic" class="rounded bg-emerald-50 px-1.5 py-0.5 text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300">
              {{ row.specialTopic === 'TRAFFIC_SIGN' ? '交通标志' : (row.specialTopic === 'POLICE_GESTURE' ? '交警手势' : row.specialTopic) }}
            </span>
          </div>
        </TableCell>
        <TableCell class="whitespace-nowrap">
          <Badge variant="secondary" class="font-mono font-semibold">
            {{ row.answer || '—' }}
          </Badge>
        </TableCell>
        <TableCell class="text-right ws-sticky-action whitespace-nowrap">
          <div class="inline-flex items-center justify-end gap-1">
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs"
              @click="edit(row)"
            >
              编辑
            </Button>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive"
              :disabled="deletingId === row.id"
              @click="del(row)"
            >
              {{ deletingId === row.id ? '删除中' : '删除' }}
            </Button>
          </div>
        </TableCell>
      </TableRow>

      <template #footer>
        <WsPagination
          v-model:current="query.current"
          :size="query.size"
          :total="table.total"
          :disabled="loading"
          @change="load()"
        />
      </template>
    </WsDataTable>

    <Dialog v-model:open="dlg">
      <DialogContent class="max-w-[92vw] sm:max-w-2xl max-h-[86vh] flex flex-col overflow-hidden p-0 gap-0">
        <DialogHeader class="shrink-0 px-6 pt-5 pb-3 border-b border-border">
          <DialogTitle>{{ form.id ? '编辑题目' : '新增题目' }}</DialogTitle>
          <DialogDescription>
            选择所属科目、题型与章节，并完善题干、选项及标准答案。
          </DialogDescription>
        </DialogHeader>

        <form class="flex-1 min-h-0 flex flex-col overflow-hidden" @submit.prevent="save">
          <div class="flex-1 min-h-0 overflow-y-auto px-6 py-4 space-y-4">
          <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div class="space-y-1.5">
              <Label>所属科目 <span class="text-destructive">*</span></Label>
              <div role="group" aria-label="所属科目" class="flex items-center gap-2">
                <Button
                  v-for="item in FORM_SUBJECTS"
                  :key="item.value"
                  type="button"
                  size="sm"
                  class="flex-1"
                  :variant="form.subject === item.value ? 'default' : 'outline'"
                  :aria-pressed="form.subject === item.value"
                  :data-testid="`question-subject-option-${item.value}`"
                  @click="form.subject = item.value"
                >
                  {{ item.label }}
                </Button>
              </div>
            </div>

            <div class="space-y-1.5">
              <Label>题型 <span class="text-destructive">*</span></Label>
              <div role="group" aria-label="题型" class="flex items-center gap-1.5">
                <Button
                  v-for="item in FORM_QTYPES"
                  :key="item.value"
                  type="button"
                  size="sm"
                  class="flex-1 px-2"
                  :variant="form.qType === item.value ? 'default' : 'outline'"
                  :aria-pressed="form.qType === item.value"
                  :data-testid="`question-qtype-option-${item.value}`"
                  @click="form.qType = item.value"
                >
                  {{ item.label }}
                </Button>
              </div>
            </div>

            <div class="space-y-1.5">
              <Label for="question-chapter">章节</Label>
              <Input
                id="question-chapter"
                v-model="form.chapter"
                list="question-chapter-options"
                data-testid="question-chapter-input"
                placeholder="选择已有章节或直接输入新章节"
              />
              <datalist id="question-chapter-options">
                <option v-for="c in dialogChapterOptions" :key="c" :value="c" />
              </datalist>
            </div>

            <div class="space-y-1.5">
              <Label for="question-answer">标准答案 <span class="text-destructive">*</span></Label>
              <Input
                id="question-answer"
                v-model="form.answer"
                data-testid="question-answer-input"
                placeholder="单选如 A，判断如 A/B，多选如 ABC"
              />
            </div>

            <div class="space-y-1.5 sm:col-span-2">
              <Label for="question-title">题干 <span class="text-destructive">*</span></Label>
              <Textarea
                id="question-title"
                v-model="form.title"
                data-testid="question-title-input"
                rows="3"
                placeholder="请输入完整题目描述"
              />
            </div>

            <div class="space-y-1.5">
              <Label for="question-opt-a">选项 A</Label>
              <Input id="question-opt-a" v-model="form.optionA" data-testid="question-option-a" />
            </div>
            <div class="space-y-1.5">
              <Label for="question-opt-b">选项 B</Label>
              <Input id="question-opt-b" v-model="form.optionB" data-testid="question-option-b" />
            </div>
            <div class="space-y-1.5">
              <Label for="question-opt-c">选项 C</Label>
              <Input id="question-opt-c" v-model="form.optionC" data-testid="question-option-c" placeholder="判断题可留空" />
            </div>
            <div class="space-y-1.5">
              <Label for="question-opt-d">选项 D</Label>
              <Input id="question-opt-d" v-model="form.optionD" data-testid="question-option-d" placeholder="判断题可留空" />
            </div>

            <div class="space-y-1.5">
              <Label for="question-license-types">适用准驾车型（逗号分隔）</Label>
              <Input
                id="question-license-types"
                v-model="form.licenseTypes"
                data-testid="question-license-types-input"
                placeholder="例如 C1,C2 或 A,B 或 D,E,F（留空视为 C1,C2）"
              />
            </div>

            <div class="space-y-1.5">
              <Label for="question-region-code">适用地区编码（选填）</Label>
              <select
                id="question-region-code"
                v-model="form.regionCode"
                data-testid="question-region-code-input"
                class="flex h-9 w-full rounded-md border border-input bg-background px-2.5 text-xs text-foreground"
              >
                <option value="">全国通用</option>
                <option v-for="opt in REGION_OPTIONS.filter((r) => r.code !== 'ALL')" :key="opt.code" :value="opt.code">
                  {{ opt.label }} ({{ opt.code }})
                </option>
              </select>
            </div>

            <div class="space-y-1.5 sm:col-span-2">
              <Label for="question-special-topic">专项分类（选填）</Label>
              <select
                id="question-special-topic"
                v-model="form.specialTopic"
                data-testid="question-special-topic-select"
                class="flex h-9 w-full rounded-md border border-input bg-background px-2.5 text-xs text-foreground"
              >
                <option value="">常规题（无专项）</option>
                <option value="TRAFFIC_SIGN">交通标志标线（TRAFFIC_SIGN）</option>
                <option value="POLICE_GESTURE">交警手势信号（POLICE_GESTURE）</option>
              </select>
            </div>

            <div class="space-y-1.5 sm:col-span-2">
              <Label for="question-analysis">题目解析</Label>
              <Textarea
                id="question-analysis"
                v-model="form.analysis"
                data-testid="question-analysis-input"
                rows="2"
                placeholder="可选，作答解析与法规依据"
              />
            </div>

            <div class="space-y-1.5 sm:col-span-2">
              <Label for="question-image-url">题目配图（可选）</Label>
              <Input
                id="question-image-url"
                :model-value="form.imageUrl || ''"
                data-testid="question-image-url-input"
                placeholder="可选，直接上传配图或填写静态图片地址"
                @update:model-value="(val) => (form.imageUrl = String(val || '').trim() || null)"
              />
              <MediaUploadField
                scope="QUESTION_IMAGE"
                :model-value="form.imageUrl || ''"
                accept="image/jpeg,image/png,image/webp,image/gif"
                :max-size-mb="5"
                compact
                label="上传题目配图"
                hint="支持 JPG/PNG/WEBP/GIF，不超过 5 MB"
                test-id-prefix="question-image-upload"
                @update:model-value="(url) => (form.imageUrl = url || null)"
              />
            </div>
          </div>

          <QuestionEditAiAssist
            :question-form="form"
            :dialog-open="dlg"
            :reset-key="assistResetKey"
            @apply-chapter="(value) => (form.chapter = value)"
            @apply-analysis="(value) => (form.analysis = value)"
            @apply-answer="(value) => (form.answer = value)"
          />
          </div>

          <DialogFooter class="shrink-0 border-t border-border bg-[var(--ws-surface,#ffffff)] px-6 py-3">
            <Button type="button" variant="outline" :disabled="submitting" @click="dlg = false">
              取消
            </Button>
            <Button type="submit" :disabled="submitting" data-testid="question-save-btn">
              <Loader2 v-if="submitting" class="size-4 animate-spin" aria-hidden="true" />
              <span>{{ submitting ? '保存中...' : '保存题目' }}</span>
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>

    <QuestionQualityAuditDrawer
      v-model:open="auditDrawerOpen"
      :initial-subject="query.subject"
      @edit-question="editFromAuditDrawer"
      @batch-saved="handleAuditBatchSaved"
    />

    <Dialog v-model:open="batchImportDlg">
      <DialogContent class="max-w-[92vw] sm:max-w-2xl max-h-[86vh] overflow-y-auto" data-testid="question-batch-import-dialog">
        <DialogHeader>
          <DialogTitle>JSON / CSV 批量导入题目</DialogTitle>
          <DialogDescription>
            支持批量导入多车型、地区及专项试题（单次最多 500 题，重复题干将自动跳过）。
          </DialogDescription>
        </DialogHeader>

        <div class="space-y-3 text-xs">
          <div class="flex items-center gap-2">
            <Button
              type="button"
              size="sm"
              :variant="batchImportForm.format === 'JSON' ? 'default' : 'outline'"
              data-testid="batch-import-format-json"
              @click="batchImportForm.format = 'JSON'"
            >
              JSON 格式
            </Button>
            <Button
              type="button"
              size="sm"
              :variant="batchImportForm.format === 'CSV' ? 'default' : 'outline'"
              data-testid="batch-import-format-csv"
              @click="batchImportForm.format = 'CSV'"
            >
              CSV 文本
            </Button>
          </div>

          <div class="space-y-1.5">
            <Label for="batch-import-content">
              {{ batchImportForm.format === 'JSON'
                ? 'JSON 数组（字段：subject, qType, title, optionA..D, answer, analysis, chapter, licenseTypes, regionCode, specialTopic）'
                : 'CSV 文本（首行表头：subject,qType,title,optionA,optionB,optionC,optionD,answer,analysis,imageUrl,chapter,licenseTypes,regionCode,specialTopic）' }}
            </Label>
            <Textarea
              id="batch-import-content"
              v-model="batchImportForm.content"
              data-testid="batch-import-textarea"
              rows="10"
              class="font-mono text-xs"
              :placeholder="batchImportForm.format === 'JSON'
                ? '[{&quot;subject&quot;:1,&quot;qType&quot;:1,&quot;title&quot;:&quot;示例题干&quot;,&quot;optionA&quot;:&quot;A&quot;,&quot;optionB&quot;:&quot;B&quot;,&quot;answer&quot;:&quot;A&quot;,&quot;licenseTypes&quot;:&quot;A,B&quot;}]'
                : 'subject,qType,title,optionA,optionB,optionC,optionD,answer,analysis,imageUrl,chapter,licenseTypes,regionCode,specialTopic'"
            />
          </div>
        </div>

        <DialogFooter>
          <Button type="button" variant="outline" :disabled="batchImporting" @click="batchImportDlg = false">
            取消
          </Button>
          <Button
            type="button"
            :disabled="batchImporting"
            data-testid="batch-import-submit-btn"
            @click="submitBatchImport"
          >
            <Loader2 v-if="batchImporting" class="size-4 animate-spin" aria-hidden="true" />
            <span>{{ batchImporting ? '导入中...' : '确认批量导入' }}</span>
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>

<script setup>
import { computed, getCurrentInstance, nextTick, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref, watch } from 'vue'
import { AlertTriangle, Download, Loader2, Plus, RefreshCw, Search, Sparkles, Upload } from 'lucide-vue-next'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ragIndexAsync, ragStatus } from '@/api/ai'
import {
  questionChapters,
  questionCreate,
  questionDelete,
  questionImport,
  questionsPage,
  questionUpdate,
  reportExportQuestions,
} from '@/api/biz'
import { questionAiDetail } from '@/api/copilot'
import { batchImportQuestions, seedBuiltinQuestions } from '@/api/studyPlus'
import { isHandledApiError } from '@/api/request'
import {
  LICENSE_TYPE_OPTIONS,
  REGION_OPTIONS,
  SPECIAL_TOPIC_OPTIONS,
} from '@/features/exam/signAndGestureCatalog'
import QuestionEditAiAssist from '@/components/admin/QuestionEditAiAssist.vue'
import QuestionQualityAuditDrawer from '@/components/admin/QuestionQualityAuditDrawer.vue'
import MediaUploadField from '@/components/common/MediaUploadField.vue'
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert'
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
import { Textarea } from '@/components/ui/textarea'
import {
  WsDataTable,
  WsErrorBanner,
  WsFilterBar,
  WsPageHeader,
  WsPagination,
  WsStatusBadge,
} from '@/components/workspace'
import { downloadBlob } from '@/utils/download'

defineOptions({ name: 'WsQuestionList' })

const ALL_CHAPTER_VALUE = '__ALL__'

const SUBJECT_FILTERS = [
  { value: null, label: '全部', testId: 'subject-filter-ALL' },
  { value: 1, label: '科目一', testId: 'subject-filter-1' },
  { value: 4, label: '科目四', testId: 'subject-filter-4' },
]

const FORM_SUBJECTS = [
  { value: 1, label: '科目一' },
  { value: 4, label: '科目四' },
]

const FORM_QTYPES = [
  { value: 1, label: '单选题' },
  { value: 2, label: '判断题' },
  { value: 3, label: '多选题' },
]

const QTYPE_LABELS = {
  1: '单选',
  2: '判断',
  3: '多选',
}

function createEmptyForm() {
  return {
    id: null,
    subject: 1,
    qType: 1,
    title: '',
    optionA: '',
    optionB: '',
    optionC: '',
    optionD: '',
    answer: '',
    analysis: '',
    chapter: '',
    imageUrl: null,
    licenseTypes: '',
    regionCode: '',
    specialTopic: '',
  }
}

function getSubjectCacheKey(subject) {
  return subject == null ? 'ALL' : String(subject)
}

function formatQType(qType) {
  return QTYPE_LABELS[Number(qType)] || '—'
}

const loading = ref(false)
const refreshing = ref(false)
const loadError = ref('')
const chapterError = ref('')
const submitting = ref(false)
const importing = ref(false)
const batchImportDlg = ref(false)
const batchImporting = ref(false)
const seedingBuiltin = ref(false)
const batchImportForm = reactive({ format: 'JSON', content: '' })
const exporting = ref(false)
const deletingId = ref(null)
const query = reactive({
  current: 1,
  size: 10,
  subject: null,
  chapter: '',
  keyword: '',
  licenseType: '',
  regionCode: '',
  specialTopic: '',
})
const table = reactive({ records: [], total: 0 })
const dlg = ref(false)
const auditDrawerOpen = ref(false)
const assistResetKey = ref(0)
const form = reactive(createEmptyForm())
const chapters = ref([])

const instance = getCurrentInstance()
const ragSync = reactive({
  enabled: false,
  pendingSyncCount: 0,
  syncing: false,
})

const chapterCache = new Map()
let latestLoadId = 0
let editFromAuditSeq = 0
let pendingForegroundLoads = 0
let pendingBackgroundLoads = 0
let hasLoadedOnce = false
let disposed = false

const dialogChapterOptions = computed(() => {
  const key = getSubjectCacheKey(form.subject)
  return chapterCache.get(key) ?? chapters.value
})

async function loadChaptersForLoad(subject, subjectKey, loadId, { silent = false } = {}) {
  if (chapterCache.has(subjectKey)) {
    if (!disposed && loadId === latestLoadId) {
      chapters.value = chapterCache.get(subjectKey)
      chapterError.value = ''
    }
    return
  }

  try {
    const ch = await questionChapters({ subject })
    const normalized = Array.isArray(ch) ? ch : []
    chapterCache.set(subjectKey, normalized)
    if (!disposed && loadId === latestLoadId) {
      chapters.value = normalized
      chapterError.value = ''
    }
  } catch {
    if (!disposed && loadId === latestLoadId) {
      chapterError.value = '章节加载失败，题目列表仍可用'
      if (!silent) {
        ElMessage.warning(chapterError.value)
      }
    }
  }
}

async function load({ background = false } = {}) {
  const loadId = ++latestLoadId
  const subject = query.subject
  const subjectKey = getSubjectCacheKey(subject)
  const params = { current: query.current, size: query.size }
  if (subject != null) params.subject = subject
  if (query.chapter) params.chapter = query.chapter
  if (query.licenseType) params.licenseType = query.licenseType
  if (query.regionCode) params.regionCode = query.regionCode
  if (query.specialTopic) params.specialTopic = query.specialTopic
  const kw = String(query.keyword || '').trim()
  if (kw) params.keyword = kw

  if (background) {
    pendingBackgroundLoads += 1
    refreshing.value = true
  } else {
    pendingForegroundLoads += 1
    loading.value = true
    loadError.value = ''
  }

  try {
    const chaptersPromise = loadChaptersForLoad(subject, subjectKey, loadId, { silent: background })
    const pagePromise = questionsPage(params)
    const [, res] = await Promise.all([chaptersPromise, pagePromise])

    if (!disposed && loadId === latestLoadId) {
      table.records = Array.isArray(res?.records) ? res.records : []
      table.total = Number(res?.total || 0)
      hasLoadedOnce = true
      loadError.value = ''
    }
  } catch (e) {
    if (!disposed && loadId === latestLoadId && !background) {
      loadError.value = e?.message || '题目列表加载失败，请重试'
    }
  } finally {
    if (background) {
      pendingBackgroundLoads = Math.max(0, pendingBackgroundLoads - 1)
      if (!disposed && pendingBackgroundLoads === 0) refreshing.value = false
    } else {
      pendingForegroundLoads = Math.max(0, pendingForegroundLoads - 1)
      if (!disposed && pendingForegroundLoads === 0) loading.value = false
    }
  }
}

function selectSubject(subject) {
  query.subject = subject
  query.chapter = ''
  query.current = 1
  void load()
}

function selectChapter(value) {
  query.chapter = value === ALL_CHAPTER_VALUE ? '' : String(value || '')
  query.current = 1
  void load()
}

function searchKeyword() {
  query.current = 1
  void load()
}

function resetFilters() {
  query.chapter = ''
  query.keyword = ''
  query.licenseType = ''
  query.regionCode = ''
  query.specialTopic = ''
  query.current = 1
  void load()
}

function openAdd() {
  editFromAuditSeq += 1
  assistResetKey.value += 1
  Object.assign(form, createEmptyForm())
  if (query.subject === 1 || query.subject === 4) {
    form.subject = query.subject
  }
  dlg.value = true
}

function edit(row) {
  editFromAuditSeq += 1
  assistResetKey.value += 1
  Object.assign(form, createEmptyForm(), {
    id: row?.id ?? null,
    subject: row?.subject ?? 1,
    qType: row?.qType ?? row?.qtype ?? 1,
    title: row?.title ?? '',
    optionA: row?.optionA ?? '',
    optionB: row?.optionB ?? '',
    optionC: row?.optionC ?? '',
    optionD: row?.optionD ?? '',
    answer: row?.answer ?? '',
    analysis: row?.analysis ?? '',
    chapter: row?.chapter ?? '',
    imageUrl: row?.imageUrl ?? null,
    licenseTypes: row?.licenseTypes ?? '',
    regionCode: row?.regionCode ?? '',
    specialTopic: row?.specialTopic ?? '',
  })
  dlg.value = true
}

function openAuditDrawer() {
  auditDrawerOpen.value = true
}

async function editFromAuditDrawer({ id, snapshot }) {
  const seq = ++editFromAuditSeq
  auditDrawerOpen.value = false
  await nextTick()
  if (disposed || seq !== editFromAuditSeq) return

  let targetRow = snapshot || null
  if (id != null && typeof questionAiDetail === 'function') {
    try {
      const fresh = await questionAiDetail(id, { silentError: true })
      if (disposed || seq !== editFromAuditSeq) return
      if (fresh && typeof fresh === 'object') {
        targetRow = fresh
      }
    } catch (err) {
      if (disposed || seq !== editFromAuditSeq) return
      if (Number(err?.code) === 404 || Number(err?.response?.status) === 404) {
        ElMessage.warning?.('该题目已不存在，请刷新列表')
        return
      }
      // Fall back to snapshot for transient non-404 errors
    }
  }
  if (disposed || seq !== editFromAuditSeq || !targetRow) return
  edit(targetRow)
}

async function handleAuditBatchSaved() {
  if (disposed) return
  chapterCache.clear()
  await load()
  void refreshRagPendingSync()
}

watch(dlg, (isOpen) => {
  if (!isOpen) {
    assistResetKey.value += 1
  }
})

async function save() {
  if (submitting.value) return
  submitting.value = true
  try {
    if (form.id) {
      await questionUpdate(form.id, form)
    } else {
      await questionCreate(form)
    }
    if (disposed) return
    chapterCache.clear()
    ElMessage.success('已保存')
    dlg.value = false
    await load()
    void refreshRagPendingSync()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '保存失败')
    }
  } finally {
    submitting.value = false
  }
}

async function del(row) {
  try {
    await ElMessageBox.confirm(
      `确认删除题目「${row?.title ? String(row.title).slice(0, 30) : `#${row?.id}`}」吗？删除后无法恢复。`,
      '删除确认',
      { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  if (disposed || deletingId.value != null) return
  deletingId.value = row.id
  try {
    await questionDelete(row.id)
    if (disposed) return
    chapterCache.clear()
    ElMessage.success('已删除')
    await load()
    void refreshRagPendingSync()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '删除失败')
    }
  } finally {
    deletingId.value = null
  }
}

async function doImport({ file, onSuccess, onError }) {
  if (importing.value) return
  importing.value = true
  try {
    const fd = new FormData()
    fd.append('file', file.raw || file)
    // 让浏览器自动生成 multipart boundary，避免后端解析失败
    await questionImport(fd)
    if (disposed) return
    chapterCache.clear()
    ElMessage.success('导入成功')
    await load()
    void refreshRagPendingSync()
    onSuccess && onSuccess()
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '导入失败')
    }
    onError && onError(err)
  } finally {
    importing.value = false
  }
}

async function exportQuestions() {
  if (exporting.value) return
  exporting.value = true
  try {
    const blob = await reportExportQuestions()
    if (disposed) return
    downloadBlob(blob, 'questions.csv')
    ElMessage.success('导出已开始')
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '导出失败')
    }
  } finally {
    exporting.value = false
  }
}

function openBatchImportDialog() {
  batchImportForm.format = 'JSON'
  batchImportForm.content = ''
  batchImportDlg.value = true
}

async function submitBatchImport() {
  if (batchImporting.value) return
  const raw = String(batchImportForm.content || '').trim()
  if (!raw) {
    ElMessage.warning('请输入待导入的 JSON 或 CSV 内容')
    return
  }
  let payload
  if (batchImportForm.format === 'JSON') {
    let parsed
    try {
      parsed = JSON.parse(raw)
    } catch {
      ElMessage.error('JSON 格式解析失败，请检查语法')
      return
    }
    const items = Array.isArray(parsed) ? parsed : parsed?.items
    if (!Array.isArray(items) || items.length === 0) {
      ElMessage.warning('JSON 中未找到题目数组')
      return
    }
    payload = { format: 'JSON', items }
  } else {
    payload = { format: 'CSV', csvContent: raw }
  }

  batchImporting.value = true
  try {
    const res = await batchImportQuestions(payload)
    if (disposed) return
    chapterCache.clear()
    batchImportDlg.value = false
    ElMessage.success(`批量导入完成：成功 ${res?.importedCount ?? 0} 题，跳过 ${res?.skippedCount ?? 0} 题`)
    await load()
    void refreshRagPendingSync()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '批量导入失败')
    }
  } finally {
    batchImporting.value = false
  }
}

async function handleSeedBuiltin() {
  if (seedingBuiltin.value) return
  seedingBuiltin.value = true
  try {
    const res = await seedBuiltinQuestions()
    if (disposed) return
    chapterCache.clear()
    ElMessage.success(`内置多车型题库已就绪：新增 ${res?.insertedCount ?? 0} 题，跳过 ${res?.skippedCount ?? 0} 题`)
    await load()
    void refreshRagPendingSync()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '初始化内置题库失败')
    }
  } finally {
    seedingBuiltin.value = false
  }
}

async function refreshRagPendingSync() {
  if (typeof ragStatus !== 'function') return
  try {
    const data = await ragStatus({ silentError: true, skipUnauthorizedRedirect: true })
    if (disposed || !data || typeof data !== 'object') return
    ragSync.enabled = Boolean(data.enabled)
    ragSync.pendingSyncCount = Number(data.questionStats?.pendingSyncCount || 0)
  } catch {
    if (!disposed) {
      ragSync.enabled = false
      ragSync.pendingSyncCount = 0
    }
  }
}

async function triggerRagSync() {
  if (ragSync.syncing || typeof ragIndexAsync !== 'function') return
  ragSync.syncing = true
  try {
    await ragIndexAsync({ subject: null, rebuild: false })
    if (disposed) return
    ElMessage.success('已启动题库异步增量同步，可在 AI 知识库查看实时进度')
    ragSync.pendingSyncCount = 0
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '触发知识库同步失败')
    }
  } finally {
    if (!disposed) ragSync.syncing = false
  }
}

function goToKnowledgeBase() {
  const router = instance?.appContext?.config?.globalProperties?.$router
  router?.push?.('/app/knowledge-base')
}

onMounted(() => {
  disposed = false
  void load()
  void refreshRagPendingSync()
})

onActivated(() => {
  if (!disposed && hasLoadedOnce && !loadError.value) {
    void load({ background: true })
    void refreshRagPendingSync()
  }
})

onDeactivated(() => {
  editFromAuditSeq += 1
  dlg.value = false
  auditDrawerOpen.value = false
  assistResetKey.value += 1
})

onBeforeUnmount(() => {
  disposed = true
  latestLoadId += 1
  editFromAuditSeq += 1
})

defineExpose({
  openAdd,
  edit,
  openAuditDrawer,
  editFromAuditDrawer,
  save,
  del,
  doImport,
  exportQuestions,
  selectSubject,
  dlg,
  auditDrawerOpen,
  form,
  chapters,
  submitting,
  importing,
  deletingId,
  table,
  loading,
  loadError,
  chapterError,
  query,
  load,
})
</script>
