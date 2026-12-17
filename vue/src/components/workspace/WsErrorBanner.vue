<script setup>
import { AlertCircle, RefreshCw } from 'lucide-vue-next'
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert'
import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'

const props = defineProps({
  message: { type: String, default: '请求失败，请稍后重试' },
  retryTestId: { type: String, default: '' },
  loading: { type: Boolean, default: false },
  testId: { type: String, default: '' },
  class: { type: [String, Array, Object], default: '' },
})

const emit = defineEmits(['retry'])
</script>

<template>
  <Alert
    variant="destructive"
    data-slot="ws-error-banner"
    :data-testid="props.testId || undefined"
    :class="cn('items-center', props.class)"
  >
    <AlertCircle class="size-4" aria-hidden="true" />
    <div class="col-start-2 flex flex-wrap items-center justify-between gap-3">
      <div class="min-w-0 space-y-0.5">
        <AlertTitle>加载失败</AlertTitle>
        <AlertDescription>{{ props.message }}</AlertDescription>
      </div>
      <Button
        type="button"
        variant="outline"
        size="sm"
        :disabled="props.loading"
        :data-testid="props.retryTestId || undefined"
        class="shrink-0"
        @click="emit('retry')"
      >
        <RefreshCw class="size-3.5" :class="{ 'animate-spin': props.loading }" aria-hidden="true" />
        <span>{{ props.loading ? '重试中...' : '重试' }}</span>
      </Button>
    </div>
  </Alert>
</template>
