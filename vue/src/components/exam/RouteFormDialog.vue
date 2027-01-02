<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent class="max-w-[92vw] sm:max-w-xl max-h-[90vh] overflow-y-auto">
      <DialogHeader>
        <DialogTitle>{{ form.id ? '编辑线路' : '添加线路' }}</DialogTitle>
        <DialogDescription>
          配置考试线路名称、示意图地址及高德路径规划锚点坐标数组。
        </DialogDescription>
      </DialogHeader>

      <form class="space-y-4" @submit.prevent="emit('save')">
        <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <div class="space-y-1.5">
            <Label for="route-name">线路名 <span class="text-destructive">*</span></Label>
            <Input
              id="route-name"
              v-model="form.routeName"
              data-testid="route-field-name"
              placeholder="例如：科目三 1 号线"
            />
          </div>

          <div class="space-y-1.5">
            <Label for="route-sort">排序</Label>
            <Input
              id="route-sort"
              type="number"
              :model-value="form.sortOrder"
              data-testid="route-field-sortOrder"
              class="tabular-nums"
              @update:model-value="form.sortOrder = parseSortOrder($event)"
            />
          </div>

          <div class="space-y-1.5 sm:col-span-2">
            <Label for="route-map-image">示意图 URL</Label>
            <Input
              id="route-map-image"
              v-model="form.mapImageUrl"
              data-testid="route-field-mapImageUrl"
              placeholder="可选，静态示意图地址"
            />
            <MediaUploadField
              scope="VENUE_MAP"
              :model-value="form.mapImageUrl || ''"
              accept="image/jpeg,image/png,image/webp"
              :max-size-mb="5"
              compact
              label="上传线路示意图"
              hint="支持 JPG/PNG/WEBP，不超过 5 MB"
              test-id-prefix="route-map-upload"
              @update:model-value="(url) => (form.mapImageUrl = url || '')"
            />
          </div>

          <div class="space-y-1.5 sm:col-span-2">
            <Label for="route-path-json">路线坐标 JSON</Label>
            <Textarea
              id="route-path-json"
              v-model="form.routePathJson"
              rows="4"
              data-testid="route-field-routePathJson"
              class="font-mono text-xs"
              placeholder="路径规划锚点 [[lng,lat],...]，至少 2 个点；途经点将作为驾车途经点参与规划"
            />
          </div>

          <div class="space-y-1.5 sm:col-span-2">
            <Label for="route-desc">说明</Label>
            <Textarea
              id="route-desc"
              v-model="form.routeDesc"
              rows="2"
              data-testid="route-field-routeDesc"
              placeholder="可选，记录关键考点、掉头或加减档路段提示"
            />
          </div>
        </div>

        <Alert v-if="formError" variant="destructive" data-testid="route-form-error">
          <AlertCircle class="size-4" aria-hidden="true" />
          <AlertTitle>校验或保存失败</AlertTitle>
          <AlertDescription>{{ formError }}</AlertDescription>
        </Alert>

        <DialogFooter>
          <Button
            type="button"
            variant="outline"
            data-testid="close-route-dialog"
            @click="emit('update:open', false)"
          >
            取消
          </Button>
          <Button
            type="submit"
            data-testid="save-route"
            :data-loading="String(saving)"
            :disabled="saving"
          >
            <Loader2 v-if="saving" class="size-4 animate-spin" aria-hidden="true" />
            <span>保存</span>
          </Button>
        </DialogFooter>
      </form>
    </DialogContent>
  </Dialog>
</template>

<script setup>
import { AlertCircle, Loader2 } from 'lucide-vue-next'
import MediaUploadField from '@/components/common/MediaUploadField.vue'
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert'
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
import { Textarea } from '@/components/ui/textarea'

defineProps({
  open: Boolean,
  form: { type: Object, required: true },
  saving: Boolean,
  formError: { type: String, default: '' },
})

const emit = defineEmits(['update:open', 'save'])

function parseSortOrder(raw) {
  if (raw === '' || raw === null || raw === undefined) return 0
  const num = Number(raw)
  return Number.isFinite(num) ? Math.trunc(num) : 0
}
</script>
