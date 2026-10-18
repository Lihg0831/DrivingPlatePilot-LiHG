<template>
  <el-card class="exam-card">
    <template #header>模拟考试</template>
    <el-tabs v-model="activeSubject" class="exam-tabs">
      <el-tab-pane label="科目一" name="1">
        <MockExamPanel :guest="false" :identity-key="identityKey" :subject="1" />
      </el-tab-pane>
      <el-tab-pane label="科目四" name="4">
        <MockExamPanel :guest="false" :identity-key="identityKey" :subject="4" />
      </el-tab-pane>
    </el-tabs>
  </el-card>
</template>

<script setup>
import { computed, ref } from 'vue'
import MockExamPanel from '@/components/MockExamPanel.vue'
import { useUserStore } from '@/stores/user'

const activeSubject = ref('1')
const store = useUserStore()
const identityKey = computed(() => {
  const user = store.user || {}
  return [store.token || '', user.id ?? user.userId ?? user.username ?? user.nickname ?? '', user.roleCode || ''].join('::')
})
</script>

<style scoped>
/*
 * 工作台的 .main-inner 是按 1400px 设计的（给表格页用），但模拟考试页的内容
 * 只是在同一个卡片里放一个表单或一道题，铺满 1400px 会出现"卡片顶满、内容贴左"。
 * 这里在页面级收窄并居中，不碰 MainLayout，避免影响其它页面。
 *
 * 阶段样式挂在 MockExamPanel 的根元素上（子组件根元素会带上本组件的 scope id），
 * 所以可以用 :has() 按当前阶段切换宽度：设置态表单窄一点，答题/结果态宽一点。
 */
.exam-card { max-width: 1080px; margin: 0 auto; }
.exam-card:has(.phase-SETUP) { max-width: 880px; }
.exam-tabs :deep(.el-tabs__content) { padding-top: 6px; }
</style>
