<script setup>
import { Loader2 } from 'lucide-vue-next'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Button } from '@/components/ui/button'

const props = defineProps({
  open: { type: Boolean, default: false },
  title: { type: String, default: '确认操作' },
  description: { type: String, default: '' },
  confirmText: { type: String, default: '确认' },
  cancelText: { type: String, default: '取消' },
  variant: {
    type: String,
    default: 'default',
    validator: (v) => ['default', 'destructive'].includes(v),
  },
  loading: { type: Boolean, default: false },
})

const emit = defineEmits(['update:open', 'confirm'])

function handleOpenChange(nextOpen) {
  if (props.loading && !nextOpen) return
  emit('update:open', nextOpen)
}

function handleCancel() {
  if (props.loading) return
  emit('update:open', false)
}

function handleConfirm() {
  if (props.loading) return
  emit('confirm')
}

function preventDismissWhileLoading(event) {
  if (props.loading) {
    event.preventDefault()
  }
}
</script>

<template>
  <Dialog :open="props.open" @update:open="handleOpenChange">
    <DialogContent
      data-slot="ws-confirm-dialog"
      :show-close-button="!props.loading"
      :aria-describedby="props.description ? undefined : null"
      class="sm:max-w-md"
      @escape-key-down="preventDismissWhileLoading"
      @pointer-down-outside="preventDismissWhileLoading"
    >
      <DialogHeader>
        <DialogTitle>{{ props.title }}</DialogTitle>
        <DialogDescription v-if="props.description">
          {{ props.description }}
        </DialogDescription>
      </DialogHeader>

      <slot />

      <DialogFooter>
        <Button
          type="button"
          variant="outline"
          :disabled="props.loading"
          data-testid="ws-confirm-cancel"
          @click="handleCancel"
        >
          {{ props.cancelText }}
        </Button>
        <Button
          type="button"
          :variant="props.variant === 'destructive' ? 'destructive' : 'default'"
          :disabled="props.loading"
          data-testid="ws-confirm-submit"
          @click="handleConfirm"
        >
          <Loader2 v-if="props.loading" class="size-4 animate-spin" aria-hidden="true" />
          <span>{{ props.confirmText }}</span>
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
