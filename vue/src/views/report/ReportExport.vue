<template>
  <div class="space-y-6">
    <WsPageHeader
      title="报表导出"
      description="导出当前角色权限范围内的业务数据为 UTF-8 CSV 文件，可直接用 Excel 打开。"
      :badge="roleScopeBadge"
    />

    <div
      class="flex flex-wrap items-center gap-x-4 gap-y-1.5 rounded-lg border border-border bg-muted/40 px-4 py-2.5 text-xs text-muted-foreground"
    >
      <span class="inline-flex items-center gap-1.5 font-medium text-foreground">
        <ShieldCheck class="size-3.5 text-blue-600 dark:text-blue-400" aria-hidden="true" />
        <span>安全合规导出</span>
      </span>
      <span>UTF-8 编码，支持 Excel 直接查看</span>
      <span>手机号与邮箱按规范脱敏处理</span>
      <span class="tabular-nums">单次导出上限 100,000 条记录</span>
    </div>

    <OperatingBriefCard :is-admin="store.isAdmin" :is-school="store.isSchool" />

    <section
      aria-label="可导出的业务报表"
      class="grid grid-cols-1 gap-4 md:grid-cols-2 xl:grid-cols-3"
    >
      <Card
        v-for="item in items"
        :key="item.key"
        data-testid="export-card"
        class="flex flex-col justify-between gap-0 py-5 transition-colors hover:border-zinc-300 dark:hover:border-zinc-700"
      >
        <CardHeader class="px-5 pb-4">
          <div class="flex items-start justify-between gap-3">
            <div class="flex items-center gap-3 min-w-0">
              <div
                class="flex size-10 shrink-0 items-center justify-center rounded-lg"
                :class="item.iconToneClass"
              >
                <component :is="item.icon" class="size-5" aria-hidden="true" />
              </div>
              <div class="min-w-0 space-y-1">
                <div class="flex flex-wrap items-center gap-1.5">
                  <CardTitle class="text-base leading-tight">
                    {{ item.title }}
                  </CardTitle>
                  <Badge
                    v-if="item.adminOnly"
                    variant="secondary"
                    class="px-1.5 py-0 text-[11px]"
                  >
                    管理员专享
                  </Badge>
                </div>
                <Badge
                  variant="outline"
                  class="font-mono text-[11px] font-normal text-muted-foreground"
                >
                  {{ item.filename }}
                </Badge>
              </div>
            </div>
          </div>

          <CardDescription class="pt-3 leading-relaxed">
            {{ item.description }}
          </CardDescription>
        </CardHeader>

        <CardContent class="mt-auto space-y-3 px-5 pt-0">
          <div
            class="flex items-center gap-1.5 rounded-md bg-muted/50 px-2.5 py-1.5 text-xs"
            :class="lastExportedAt[item.key] ? 'text-emerald-700 dark:text-emerald-300' : 'text-muted-foreground'"
          >
            <CheckCircle2
              v-if="lastExportedAt[item.key]"
              class="size-3.5 shrink-0 text-emerald-600 dark:text-emerald-400"
              aria-hidden="true"
            />
            <FileSpreadsheet
              v-else
              class="size-3.5 shrink-0 opacity-70"
              aria-hidden="true"
            />
            <span v-if="lastExportedAt[item.key]" class="tabular-nums">
              已于 {{ lastExportedAt[item.key] }} 触发下载
            </span>
            <span v-else>UTF-8 CSV · 本次会话尚未导出</span>
          </div>

          <Button
            type="button"
            class="w-full"
            :data-testid="`export-${item.key}`"
            :data-loading="String(isExporting(item.key))"
            :disabled="isExporting(item.key)"
            @click="runExport(item)"
          >
            <Loader2
              v-if="isExporting(item.key)"
              class="size-4 animate-spin"
              aria-hidden="true"
            />
            <Download
              v-else
              class="size-4"
              aria-hidden="true"
            />
            <span>{{ isExporting(item.key) ? '正在导出...' : `导出${item.title}` }}</span>
          </Button>
        </CardContent>
      </Card>
    </section>
  </div>
</template>

<script setup>
import { computed, reactive } from 'vue'
import {
  CalendarClock,
  CheckCircle2,
  ClipboardCheck,
  Database,
  Download,
  FileCheck2,
  FileSpreadsheet,
  Loader2,
  ShieldCheck,
  UserCog,
  UserPlus,
} from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import {
  reportExportAppointments,
  reportExportEnrollments,
  reportExportExamRegs,
  reportExportQuestions,
  reportExportTrainings,
  reportExportUsers,
} from '@/api/biz'
import { isHandledApiError } from '@/api/request'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import OperatingBriefCard from '@/components/report/OperatingBriefCard.vue'
import { WsPageHeader } from '@/components/workspace'
import { useUserStore } from '@/stores/user'
import { downloadBlob } from '@/utils/download'

defineOptions({ name: 'WsReportExport' })

const store = useUserStore()
/** 正在导出的 key 集合：同一个导出在途时忽略重复点击，避免同一份文件下载两次。 */
const exporting = reactive(new Set())
const lastExportedAt = reactive({})

/**
 * 与后端 ReportController 的 @PreAuthorize 一一对应：招生/预约/培训/报考/账号对
 * ADMIN 与 SCHOOL 开放（SCHOOL 由服务端按 schoolId 限定本校），题库仅全局 ADMIN 可导。
 */
const EXPORTS = [
  {
    key: 'enrollments',
    title: '招生报表',
    filename: 'enrollments.csv',
    description: '包含报名编号、驾校、学员姓名、脱敏手机号、审核状态、来源渠道与创建时间。',
    icon: UserPlus,
    iconToneClass: 'bg-blue-50 text-blue-700 dark:bg-blue-950/70 dark:text-blue-300',
    request: reportExportEnrollments,
  },
  {
    key: 'appointments',
    title: '练车预约',
    filename: 'appointments.csv',
    description: '包含预约编号、驾校、学员、教练、培训科目、预约时段、预约状态与备注。',
    icon: CalendarClock,
    iconToneClass: 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/70 dark:text-emerald-300',
    request: reportExportAppointments,
  },
  {
    key: 'trainings',
    title: '培训签到',
    filename: 'trainings.csv',
    description: '包含关联预约、学员、教练、科目、培训日期、签到时间、学时、评分与培训内容。',
    icon: ClipboardCheck,
    iconToneClass: 'bg-blue-50 text-blue-700 dark:bg-blue-950/70 dark:text-blue-300',
    request: reportExportTrainings,
  },
  {
    key: 'exam-regs',
    title: '考场报考',
    filename: 'exam_registrations.csv',
    description: '包含驾校、学员、考场编号、报考科目、考试日期、审核状态与备注信息。',
    icon: FileCheck2,
    iconToneClass: 'bg-amber-50 text-amber-800 dark:bg-amber-950/70 dark:text-amber-300',
    request: reportExportExamRegs,
  },
  {
    key: 'users',
    title: '账号名录',
    filename: 'users.csv',
    description: '包含账号编号、用户名、昵称、脱敏手机与邮箱、角色编码、所属驾校及启停状态。',
    icon: UserCog,
    iconToneClass: 'bg-muted text-zinc-700 dark:text-zinc-300',
    request: reportExportUsers,
  },
  {
    key: 'questions',
    title: '题库数据',
    filename: 'questions.csv',
    description: '全平台理论试题库（含科目、题型、题干、选项 A–D、标准答案、解析与章节）。',
    icon: Database,
    iconToneClass: 'bg-violet-50 text-violet-700 dark:bg-violet-950/70 dark:text-violet-300',
    request: reportExportQuestions,
    adminOnly: true,
  },
]

const items = computed(() => EXPORTS.filter((item) => !item.adminOnly || store.isAdmin))
const roleScopeBadge = computed(() => (store.isAdmin ? '全平台范围' : '本校范围'))

function isExporting(key) {
  return exporting.has(key)
}

function formatClockTime(date) {
  const pad = (n) => String(n).padStart(2, '0')
  return `${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

async function runExport(item) {
  if (isExporting(item.key)) {
    return
  }
  exporting.add(item.key)
  try {
    const blob = await item.request()
    downloadBlob(blob, item.filename)
    lastExportedAt[item.key] = formatClockTime(new Date())
    ElMessage.success('导出已开始')
  } catch (e) {
    if (!isHandledApiError(e)) {
      ElMessage.error(e?.message || '导出失败')
    }
  } finally {
    exporting.delete(item.key)
  }
}
</script>
