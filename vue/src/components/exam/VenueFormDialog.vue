<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent class="max-w-[92vw] sm:max-w-xl max-h-[90vh] overflow-y-auto">
      <DialogHeader>
        <DialogTitle>{{ venueEditId ? '编辑考场' : '新增考场' }}</DialogTitle>
        <DialogDescription>
          维护考场基础档案、地址与高德地图经纬度坐标，支持按地址一键地理编码。
        </DialogDescription>
      </DialogHeader>

      <form class="space-y-4" @submit.prevent="emit('save')">
        <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <div class="space-y-1.5 sm:col-span-2">
            <Label for="venue-name">名称 <span class="text-destructive">*</span></Label>
            <Input
              id="venue-name"
              v-model="form.name"
              data-testid="venue-field-name"
              placeholder="请输入考场名称"
            />
          </div>

          <div class="space-y-1.5 sm:col-span-2">
            <Label for="venue-address">地址</Label>
            <Textarea
              id="venue-address"
              v-model="form.address"
              rows="2"
              data-testid="venue-field-address"
              placeholder="请输入考场详细地址，填写后可按地址解析坐标"
              @update:model-value="emit('address-input')"
            />
          </div>

          <div class="space-y-1.5 sm:col-span-2">
            <div class="flex flex-wrap items-center justify-between gap-2">
              <Label>坐标（经度 / 纬度）</Label>
              <Button
                type="button"
                variant="outline"
                size="sm"
                class="h-7 px-2.5 text-xs"
                data-testid="venue-geocode-btn"
                :disabled="geoLoading"
                @click="emit('geocode')"
              >
                <Loader2 v-if="geoLoading" class="size-3 animate-spin" aria-hidden="true" />
                <Compass v-else class="size-3" aria-hidden="true" />
                <span>{{ geoLoading ? '解析中...' : '按地址解析' }}</span>
              </Button>
            </div>
            <div class="grid grid-cols-1 gap-2 sm:grid-cols-2">
              <Input
                type="number"
                step="0.000001"
                :model-value="form.longitude ?? ''"
                data-testid="venue-field-longitude"
                aria-label="经度"
                class="font-mono text-xs tabular-nums sm:text-sm"
                placeholder="经度，例如 114.305393"
                @update:model-value="form.longitude = parseOptionalNumber($event)"
              />
              <Input
                type="number"
                step="0.000001"
                :model-value="form.latitude ?? ''"
                data-testid="venue-field-latitude"
                aria-label="纬度"
                class="font-mono text-xs tabular-nums sm:text-sm"
                placeholder="纬度，例如 30.593099"
                @update:model-value="form.latitude = parseOptionalNumber($event)"
              />
            </div>
          </div>

          <div class="space-y-1.5">
            <Label for="venue-phone">电话</Label>
            <Input
              id="venue-phone"
              v-model="form.phone"
              data-testid="venue-field-phone"
              class="tabular-nums"
              placeholder="考场联系电话"
            />
          </div>

          <div class="space-y-1.5">
            <Label for="venue-region">区县</Label>
            <Input
              id="venue-region"
              v-model="form.region"
              data-testid="venue-field-region"
              placeholder="例如：洪山区"
            />
          </div>

          <div class="space-y-1.5 sm:col-span-2">
            <Label for="venue-remark">备注</Label>
            <Textarea
              id="venue-remark"
              v-model="form.remark"
              rows="2"
              data-testid="venue-field-remark"
              placeholder="可选，填写考场开放时段或交通提示"
            />
          </div>
        </div>

        <Alert v-if="geoError" variant="destructive" data-testid="venue-geocode-error">
          <AlertCircle class="size-4" aria-hidden="true" />
          <AlertTitle>地址解析失败</AlertTitle>
          <AlertDescription>{{ geoError }}</AlertDescription>
        </Alert>

        <Alert v-if="formError" variant="destructive" data-testid="venue-form-error">
          <AlertCircle class="size-4" aria-hidden="true" />
          <AlertTitle>保存失败</AlertTitle>
          <AlertDescription>{{ formError }}</AlertDescription>
        </Alert>

        <DialogFooter>
          <Button
            type="button"
            variant="outline"
            data-testid="close-venue-dialog"
            @click="emit('update:open', false)"
          >
            取消
          </Button>
          <Button
            type="submit"
            data-testid="save-venue"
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
import { AlertCircle, Compass, Loader2 } from 'lucide-vue-next'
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
  venueEditId: { type: [Number, String, null], default: null },
  form: { type: Object, required: true },
  saving: Boolean,
  formError: { type: String, default: '' },
  geoLoading: Boolean,
  geoError: { type: String, default: '' },
})

const emit = defineEmits(['update:open', 'save', 'geocode', 'address-input'])

function parseOptionalNumber(raw) {
  if (raw === '' || raw === null || raw === undefined) return undefined
  const num = Number(raw)
  return Number.isFinite(num) ? num : undefined
}
</script>
