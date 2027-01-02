<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent
      class="max-w-[92vw] sm:max-w-lg overflow-visible"
      @interact-outside="preventElPopperDismiss"
      @pointer-down-outside="preventElPopperDismiss"
    >
      <DialogHeader>
        <DialogTitle>提交报考</DialogTitle>
        <DialogDescription>
          选择目标考场、考试科目与计划考试日期，提交后等待驾校或平台审核确认。
        </DialogDescription>
      </DialogHeader>

      <form class="space-y-4" @submit.prevent="emit('save')">
        <div class="max-h-[calc(90vh-11rem)] space-y-3 overflow-y-auto pr-1">
          <WsErrorBanner
            v-if="venueError"
            :message="venueError"
            :loading="venuesLoading"
            test-id="exam-venues-error"
            retry-test-id="retry-venues"
            @retry="emit('retry-venues')"
          />

          <div class="space-y-1.5">
            <div class="flex items-center justify-between gap-2">
              <Label>考场 <span class="text-destructive">*</span></Label>
              <span
                v-if="venuesLoading"
                data-testid="exam-venues-loading"
                class="inline-flex items-center gap-1 text-xs text-muted-foreground"
              >
                <Loader2 class="size-3 animate-spin" aria-hidden="true" />
                <span>加载考场列表中...</span>
              </span>
              <span v-else class="text-xs text-muted-foreground tabular-nums">
                可选 {{ filteredVenues.length }} / {{ venueOpts.length }} 个考场
              </span>
            </div>

            <div class="grid grid-cols-1 gap-2 sm:grid-cols-2">
              <div class="relative">
                <Search
                  class="pointer-events-none absolute top-1/2 left-2.5 size-3.5 -translate-y-1/2 text-muted-foreground"
                  aria-hidden="true"
                />
                <Input
                  :model-value="venueKeyword"
                  data-testid="exam-venue-search"
                  aria-label="筛选考场"
                  placeholder="输入关键字筛选考场..."
                  class="pl-8"
                  @update:model-value="emit('update:venueKeyword', $event)"
                />
              </div>

              <Select v-model="form.venueName" :disabled="venuesLoading">
                <SelectTrigger class="w-full" data-testid="exam-reg-field-venueName">
                  <SelectValue :placeholder="venuesLoading ? '正在加载考场...' : '选择考场'">
                    <span v-if="form.venueName" class="text-foreground">{{ form.venueName }}</span>
                    <span v-else>{{ venuesLoading ? '正在加载考场...' : '选择考场' }}</span>
                  </SelectValue>
                </SelectTrigger>
                <SelectContent>
                  <SelectItem
                    v-for="v in filteredVenues"
                    :key="v.id"
                    :value="v.name"
                  >
                    {{ v.name }}
                  </SelectItem>
                  <div
                    v-if="filteredVenues.length === 0"
                    data-testid="exam-venue-empty"
                    class="px-2 py-3 text-center text-xs text-muted-foreground"
                  >
                    暂无匹配考场
                  </div>
                </SelectContent>
              </Select>
            </div>
          </div>

          <div class="space-y-1.5">
            <Label>科目 <span class="text-destructive">*</span></Label>
            <div role="group" aria-label="考试科目" class="grid grid-cols-2 gap-2 sm:grid-cols-4">
              <Button
                v-for="item in subjectOptions"
                :key="item.value"
                type="button"
                size="sm"
                :variant="form.examSubject === item.value ? 'default' : 'outline'"
                :aria-pressed="form.examSubject === item.value"
                :data-testid="`exam-subject-${item.value}`"
                @click="form.examSubject = item.value"
              >
                {{ item.label }}
              </Button>
            </div>
          </div>

          <div class="space-y-1.5">
            <Label>考试日</Label>
            <el-date-picker
              v-model="form.examDate"
              type="date"
              value-format="YYYY-MM-DD"
              placeholder="请选择计划考试日期"
              :disabled-date="disablePastDates"
              :append-to="datePopperHostRef || undefined"
              class="w-full!"
              data-testid="exam-reg-field-date"
            />
          </div>

          <div class="space-y-1.5">
            <Label for="exam-reg-remark">备注</Label>
            <Textarea
              id="exam-reg-remark"
              v-model="form.remark"
              rows="2"
              data-testid="exam-reg-field-remark"
              placeholder="可选，填写备考说明或场次偏好"
            />
          </div>
        </div>

        <DialogFooter>
          <Button
            type="button"
            variant="outline"
            data-testid="close-exam-dialog"
            :disabled="saveLoading"
            @click="emit('update:open', false)"
          >
            取消
          </Button>
          <Button
            type="submit"
            data-testid="exam-reg-submit-btn"
            :data-loading="String(saveLoading)"
            :disabled="saveLoading"
          >
            <Loader2 v-if="saveLoading" class="size-4 animate-spin" aria-hidden="true" />
            <span>提交</span>
          </Button>
        </DialogFooter>
      </form>

      <div
        ref="datePopperHostRef"
        data-testid="exam-reg-date-popper-host"
        class="absolute top-0 left-0 h-0 w-0 overflow-visible"
      />
    </DialogContent>
  </Dialog>
</template>

<script setup>
import { ref } from 'vue'
import { Loader2, Search } from 'lucide-vue-next'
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
import { Textarea } from '@/components/ui/textarea'
import { WsErrorBanner } from '@/components/workspace'

defineProps({
  open: Boolean,
  form: { type: Object, required: true },
  venueOpts: { type: Array, default: () => [] },
  filteredVenues: { type: Array, default: () => [] },
  venueKeyword: { type: String, default: '' },
  venueError: { type: String, default: '' },
  venuesLoading: Boolean,
  saveLoading: Boolean,
  subjectOptions: { type: Array, default: () => [] },
})

const emit = defineEmits(['update:open', 'update:venueKeyword', 'retry-venues', 'save'])

const datePopperHostRef = ref(null)

function disablePastDates(date) {
  if (!date) return false
  const startOfToday = new Date()
  startOfToday.setHours(0, 0, 0, 0)
  return date.getTime() < startOfToday.getTime()
}

function preventElPopperDismiss(event) {
  const target = event?.target || event?.detail?.originalEvent?.target
  if (target?.closest?.('.el-popper, .el-picker-panel, .el-select-dropdown')) {
    event.preventDefault()
  }
}
</script>
