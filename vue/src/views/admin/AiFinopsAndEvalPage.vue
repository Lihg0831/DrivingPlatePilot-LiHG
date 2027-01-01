<template>
  <div class="space-y-6" data-testid="ai-finops-eval-page">
    <WsPageHeader
      title="AI 成本与评测"
      description="统一管理全平台 AI Token 成本账本、智能分级模型路由、全局日/月预算熔断保护，以及 104 条纯合成黄金评测竞技场回放对比。"
      badge="平台与治理"
    />

    <Tabs v-model="activeTab" class="space-y-4">
      <TabsList class="grid w-full max-w-md grid-cols-2">
        <TabsTrigger value="finops" data-testid="tab-ai-finops">
          AI 成本与分级路由
        </TabsTrigger>
        <TabsTrigger value="eval" data-testid="tab-eval-arena">
          黄金评测竞技场
        </TabsTrigger>
      </TabsList>

      <TabsContent value="finops" class="space-y-4">
        <AiFinopsTab />
      </TabsContent>

      <TabsContent value="eval" class="space-y-4">
        <EvalArenaTab v-if="visitedEval" />
      </TabsContent>
    </Tabs>
  </div>
</template>

<script setup>
import { reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import AiFinopsTab from '@/components/admin/AiFinopsTab.vue'
import EvalArenaTab from '@/components/admin/EvalArenaTab.vue'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { WsPageHeader } from '@/components/workspace'

defineOptions({ name: 'WsAiFinopsAndEval' })

const route = useRoute()
const initialTab = route?.query?.tab === 'eval' ? 'eval' : 'finops'
const activeTab = ref(initialTab)
const visitedTabs = reactive({
  finops: true,
  eval: initialTab === 'eval',
})
const visitedEval = ref(initialTab === 'eval')

watch(activeTab, (val) => {
  if (val === 'eval') {
    visitedTabs.eval = true
    visitedEval.value = true
  }
})

watch(
  () => route?.query?.tab,
  (tab) => {
    if (tab === 'eval') {
      activeTab.value = 'eval'
    } else if (tab === 'finops') {
      activeTab.value = 'finops'
    }
  },
)
</script>
