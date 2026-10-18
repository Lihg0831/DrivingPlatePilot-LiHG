<template>
  <el-card>
    <template #header>错题本</template>
    <el-table :data="table.records" v-loading="loading" border>
      <el-table-column prop="wrong.questionId" label="题目ID" width="90" />
      <el-table-column prop="wrong.wrongTimes" label="错次" width="80" />
      <el-table-column prop="wrong.lastWrongAt" label="最近错误" width="170" />
      <el-table-column label="题干" min-width="240">
        <template #default="{ row }">{{ row.question?.title }}</template>
      </el-table-column>
      <el-table-column label="操作" width="100">
        <template #default="{ row }">
          <el-button link type="danger" :disabled="removingIds.has(row.wrong.id)" @click="remove(row.wrong.id)">移除</el-button>
        </template>
      </el-table-column>
    </el-table>
    <div v-if="error" class="local-error" data-testid="wrong-book-error">
      <span>{{ error }}</span>
      <el-button data-testid="wrong-book-retry" link type="primary" @click="load">重试</el-button>
    </div>
    <el-pagination
      class="pager"
      background
      layout="prev, pager, next, total"
      :total="table.total"
      v-model:current-page="query.current"
      :page-size="query.size"
      @current-change="load"
    />
  </el-card>
</template>

<script setup>
import { reactive, ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { wrongBookPage, wrongBookDelete } from '@/api/biz'

const loading = ref(false)
const error = ref('')
const removingIds = reactive(new Set())
const query = reactive({ current: 1, size: 10 })
const table = reactive({ records: [], total: 0 })

async function load() {
  loading.value = true
  error.value = ''
  try {
    const res = await wrongBookPage(query)
    table.records = res.records
    table.total = res.total
  } catch (e) {
    error.value = e?.message || '错题本加载失败，请重试'
  } finally {
    loading.value = false
  }
}

async function remove(id) {
  if (removingIds.has(id)) return
  removingIds.add(id)
  try {
    await wrongBookDelete(id)
    ElMessage.success('已移除')
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '移除失败，请重试')
  } finally {
    removingIds.delete(id)
  }
}

onMounted(load)
</script>

<style scoped>
.pager {
  margin-top: 16px;
  justify-content: flex-end;
}
</style>
