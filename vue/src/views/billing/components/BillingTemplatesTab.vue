<template>
  <div class="space-y-4">
    <WsFilterBar>
      <p class="text-xs text-muted-foreground">
        管理驾校自定义电子培训协议模板；未配置时自动采用平台默认标准协议模板。
      </p>
      <template #actions>
        <Button
          type="button"
          size="sm"
          data-testid="template-create-btn"
          @click="openTemplateDialog(null)"
        >
          <Plus class="size-3.5" aria-hidden="true" />
          <span>新增协议模板</span>
        </Button>
      </template>
    </WsFilterBar>

    <WsDataTable
      data-testid="templates-table"
      aria-label="电子协议模板列表"
      min-width="720px"
      :loading="templatesLoading"
      :empty="!templatesLoading && templates.length === 0"
      empty-title="暂无自定义协议模板"
      empty-description="点击「新增协议模板」可配置驾校专属电子协议条款。"
    >
      <template #header>
        <TableRow>
          <TableHead>协议标题</TableHead>
          <TableHead class="w-28">版本号</TableHead>
          <TableHead class="w-28">所属范围</TableHead>
          <TableHead class="w-24">默认</TableHead>
          <TableHead class="w-24">状态</TableHead>
          <TableHead class="w-28 text-right">操作</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="tpl in templates" :key="tpl.id">
        <TableCell class="text-xs font-medium">{{ tpl.title }}</TableCell>
        <TableCell class="font-mono text-xs">{{ tpl.version }}</TableCell>
        <TableCell class="text-xs">{{ tpl.schoolId === 0 ? '平台通用' : `驾校 #${tpl.schoolId}` }}</TableCell>
        <TableCell class="text-xs">{{ tpl.isDefault === 1 ? '默认模板' : '普通' }}</TableCell>
        <TableCell class="text-xs">{{ tpl.status === 'ACTIVE' ? '启用' : '停用' }}</TableCell>
        <TableCell class="text-right">
          <Button
            type="button"
            variant="ghost"
            size="sm"
            class="h-7 px-2 text-xs"
            :disabled="userStore.isSchool && tpl.schoolId === 0"
            @click="openTemplateDialog(tpl)"
          >
            编辑
          </Button>
        </TableCell>
      </TableRow>
    </WsDataTable>

    <Dialog v-if="canManageBilling" v-model:open="templateDlgOpen">
      <DialogContent class="max-w-[95vw] sm:max-w-2xl max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{{ templateForm.id ? '编辑电子协议模板' : '新增电子协议模板' }}</DialogTitle>
          <DialogDescription class="text-xs">
            支持使用占位符 &#123;&#123;schoolName&#125;&#125;、&#123;&#123;studentName&#125;&#125;、&#123;&#123;packageName&#125;&#125;、&#123;&#123;totalAmount&#125;&#125; 等；保存时自动过滤危险脚本。
          </DialogDescription>
        </DialogHeader>

        <div class="space-y-3 text-xs">
          <div class="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div class="space-y-1">
              <Label>协议标题 *</Label>
              <Input v-model="templateForm.title" placeholder="机动车驾驶培训电子服务协议" class="h-9 text-xs" />
            </div>
            <div class="space-y-1">
              <Label>版本号 *</Label>
              <Input v-model="templateForm.version" placeholder="v1.0" class="h-9 text-xs" />
            </div>
          </div>
          <div class="space-y-1">
            <Label>协议 HTML 正文 *</Label>
            <Textarea v-model="templateForm.contentHtml" rows="8" class="font-mono text-xs" />
          </div>
          <div class="flex items-center gap-4">
            <label class="inline-flex items-center gap-2 cursor-pointer">
              <input v-model="templateForm.isDefault" type="checkbox" class="size-4 accent-blue-600" />
              <span>设为默认模板</span>
            </label>
            <select v-model="templateForm.status" class="h-8 rounded-md border border-input bg-background px-2 text-xs">
              <option value="ACTIVE">启用</option>
              <option value="INACTIVE">停用</option>
            </select>
          </div>
        </div>

        <DialogFooter>
          <Button type="button" variant="outline" size="sm" @click="templateDlgOpen = false">取消</Button>
          <Button type="button" size="sm" :disabled="templateSaving" data-testid="template-save-submit-btn" @click="saveTemplate">
            {{ templateSaving ? '保存中...' : '保存模板' }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>

<script setup>
import { Plus } from 'lucide-vue-next'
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
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import { Textarea } from '@/components/ui/textarea'
import { WsDataTable, WsFilterBar } from '@/components/workspace'

const props = defineProps({
  state: { type: Object, required: true },
})

const {
  userStore,
  canManageBilling,
  templatesLoading,
  templates,
  templateDlgOpen,
  templateSaving,
  templateForm,
  openTemplateDialog,
  saveTemplate,
} = props.state
</script>
