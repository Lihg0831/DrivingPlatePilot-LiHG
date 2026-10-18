<template>
  <el-card>
    <template #header>报表导出</template>
    <p class="tip">导出当前角色权限范围内的数据为 CSV（UTF-8）。{{ scopeTip }}</p>
    <div class="export-actions">
      <el-button
        v-for="item in items"
        :key="item.key"
        type="primary"
        :data-testid="`export-${item.key}`"
        :loading="isExporting(item.key)"
        :disabled="isExporting(item.key)"
        @click="runExport(item)"
      >导出{{ item.label }}</el-button>
    </div>
  </el-card>
</template>

<script setup>
import { computed, reactive } from 'vue'
import { ElMessage } from 'element-plus'
import {
  reportExportEnrollments,
  reportExportAppointments,
  reportExportTrainings,
  reportExportExamRegs,
  reportExportUsers,
  reportExportQuestions,
} from '@/api/biz'
import { downloadBlob } from '@/utils/download'
import { useUserStore } from '@/stores/user'

const store = useUserStore()
/** 正在导出的 key 集合：同一个导出在途时忽略重复点击，避免同一份文件下载两次。 */
const exporting = reactive(new Set())

/**
 * 与后端 ReportController 的 @PreAuthorize 一一对应：招生/预约/培训/报考/账号对
 * ADMIN 与 SCHOOL 开放（SCHOOL 由服务端按 schoolId 限定本校），题库仅全局 ADMIN 可导。
 */
const EXPORTS = [
  { key: 'enrollments', label: '招生', filename: 'enrollments.csv', request: reportExportEnrollments },
  { key: 'appointments', label: '预约', filename: 'appointments.csv', request: reportExportAppointments },
  { key: 'trainings', label: '培训', filename: 'trainings.csv', request: reportExportTrainings },
  { key: 'exam-regs', label: '报考', filename: 'exam_registrations.csv', request: reportExportExamRegs },
  { key: 'users', label: '账号', filename: 'users.csv', request: reportExportUsers },
  { key: 'questions', label: '题库', filename: 'questions.csv', request: reportExportQuestions, adminOnly: true },
]

const items = computed(() => EXPORTS.filter((item) => !item.adminOnly || store.isAdmin))
const scopeTip = computed(() => (store.isAdmin ? '管理员可导出全平台数据。' : '驾校账号仅能导出本校数据。'))

function isExporting(key) {
  return exporting.has(key)
}

async function runExport(item) {
  if (isExporting(item.key)) {
    return
  }
  exporting.add(item.key)
  try {
    const blob = await item.request()
    downloadBlob(blob, item.filename)
    ElMessage.success('导出已开始')
  } catch (e) {
    ElMessage.error(e?.message || '导出失败')
  } finally {
    exporting.delete(item.key)
  }
}
</script>

<style scoped>
.tip {
  color: #606266;
  margin-bottom: 16px;
}

.export-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}
</style>
