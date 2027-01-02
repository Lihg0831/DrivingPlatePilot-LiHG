<template>
  <Dialog v-model:open="coachDlg">
    <DialogContent class="max-w-[92vw] sm:max-w-xl max-h-[90vh] overflow-y-auto">
      <DialogHeader>
        <DialogTitle>新增教练</DialogTitle>
        <DialogDescription>
          创建教练登录账号并绑定所属驾校与执教资质信息。
        </DialogDescription>
      </DialogHeader>

      <form class="space-y-4" @submit.prevent="saveCoach">
        <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <div v-if="store.isAdmin" class="space-y-1.5">
            <Label for="coach-school-id">所属驾校 <span class="text-destructive">*</span></Label>
            <Select
              :model-value="coachForm.schoolId != null ? String(coachForm.schoolId) : ''"
              :disabled="schoolsLoading"
              @update:model-value="coachForm.schoolId = parseOptionalNumber($event)"
            >
              <SelectTrigger id="coach-school-id" class="w-full" data-testid="coach-field-schoolId">
                <SelectValue :placeholder="schoolsLoading ? '加载驾校中...' : '请选择驾校'">
                  {{ selectedSchoolLabel(coachForm.schoolId) }}
                </SelectValue>
              </SelectTrigger>
              <SelectContent>
                <SelectItem
                  v-for="s in schoolOpts"
                  :key="s.id"
                  :value="String(s.id)"
                >
                  {{ s.name }} (#{{ s.id }})
                </SelectItem>
              </SelectContent>
            </Select>
          </div>
          <div class="space-y-1.5">
            <Label for="coach-nickname">昵称</Label>
            <Input
              id="coach-nickname"
              v-model="coachForm.nickname"
              data-testid="coach-field-nickname"
              placeholder="例如：张教练"
            />
          </div>
          <div class="space-y-1.5">
            <Label for="coach-username">用户名 <span class="text-destructive">*</span></Label>
            <Input
              id="coach-username"
              v-model="coachForm.username"
              autocomplete="off"
              data-testid="coach-field-username"
              placeholder="登录账号"
            />
          </div>
          <div class="space-y-1.5">
            <Label for="coach-password">密码 <span class="text-destructive">*</span></Label>
            <div class="relative">
              <Input
                id="coach-password"
                v-model="coachForm.password"
                :type="showCoachPassword ? 'text' : 'password'"
                autocomplete="new-password"
                data-testid="coach-field-password"
                class="pr-9"
                placeholder="初始登录密码"
              />
              <button
                type="button"
                class="absolute inset-y-0 right-0 flex items-center px-2.5 text-muted-foreground hover:text-foreground cursor-pointer"
                :aria-label="showCoachPassword ? '隐藏密码' : '显示密码'"
                @click="showCoachPassword = !showCoachPassword"
              >
                <EyeOff v-if="showCoachPassword" class="size-4" aria-hidden="true" />
                <Eye v-else class="size-4" aria-hidden="true" />
              </button>
            </div>
          </div>
          <div class="space-y-1.5">
            <Label for="coach-phone">手机</Label>
            <Input
              id="coach-phone"
              v-model="coachForm.phone"
              data-testid="coach-field-phone"
              placeholder="联系电话"
            />
          </div>
          <div class="space-y-1.5">
            <Label for="coach-license">教练证号</Label>
            <Input
              id="coach-license"
              v-model="coachForm.licenseNo"
              data-testid="coach-field-licenseNo"
              placeholder="教练员证编号"
            />
          </div>
          <div class="space-y-1.5 sm:col-span-2">
            <Label for="coach-specialty">擅长科目</Label>
            <Input
              id="coach-specialty"
              v-model="coachForm.specialty"
              data-testid="coach-field-specialty"
              placeholder="例如：科目二倒车入库、坡道起步"
            />
          </div>
          <div class="space-y-1.5 sm:col-span-2">
            <Label for="coach-intro">个人简介</Label>
            <Textarea
              id="coach-intro"
              v-model="coachForm.intro"
              data-testid="coach-field-intro"
              placeholder="可选，教学经验或带教风格说明"
              rows="2"
            />
          </div>
        </div>

        <DialogFooter>
          <Button type="button" variant="outline" :disabled="submitting" @click="coachDlg = false">
            取消
          </Button>
          <Button type="submit" :disabled="submitting" data-testid="coach-save-btn">
            <Loader2 v-if="submitting" class="size-4 animate-spin" aria-hidden="true" />
            <span>{{ submitting ? '保存中...' : '保存教练' }}</span>
          </Button>
        </DialogFooter>
      </form>
    </DialogContent>
  </Dialog>

  <Dialog v-model:open="stuDlg">
    <DialogContent class="max-w-[92vw] sm:max-w-xl max-h-[90vh] overflow-y-auto">
      <DialogHeader>
        <DialogTitle>新增学员</DialogTitle>
        <DialogDescription>
          创建学员账号并按需关联所属驾校与带教教练。
        </DialogDescription>
      </DialogHeader>

      <form class="space-y-4" @submit.prevent="saveStudent">
        <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <div v-if="store.isAdmin" class="space-y-1.5">
            <Label for="stu-school-id">所属驾校 <span class="text-destructive">*</span></Label>
            <Select
              :model-value="stuForm.schoolId != null ? String(stuForm.schoolId) : ''"
              :disabled="schoolsLoading"
              @update:model-value="handleStudentSchoolChange($event)"
            >
              <SelectTrigger id="stu-school-id" class="w-full" data-testid="student-field-schoolId">
                <SelectValue :placeholder="schoolsLoading ? '加载驾校中...' : '请选择驾校'">
                  {{ selectedSchoolLabel(stuForm.schoolId) }}
                </SelectValue>
              </SelectTrigger>
              <SelectContent>
                <SelectItem
                  v-for="s in schoolOpts"
                  :key="s.id"
                  :value="String(s.id)"
                >
                  {{ s.name }} (#{{ s.id }})
                </SelectItem>
              </SelectContent>
            </Select>
          </div>
          <div class="space-y-1.5">
            <Label for="stu-coach-id">绑定教练</Label>
            <Select
              :model-value="stuForm.coachId != null ? String(stuForm.coachId) : NO_COACH_VALUE"
              :disabled="coachesLoading"
              @update:model-value="handleStudentCoachChange($event)"
            >
              <SelectTrigger id="stu-coach-id" class="w-full" data-testid="student-field-coachId">
                <SelectValue :placeholder="coachesLoading ? '加载教练中...' : '可选，暂不绑定'">
                  {{ selectedCoachLabel(stuForm.coachId) }}
                </SelectValue>
              </SelectTrigger>
              <SelectContent>
                <SelectItem :value="NO_COACH_VALUE">暂不绑定教练</SelectItem>
                <SelectItem
                  v-for="c in coachOpts"
                  :key="c.coachId"
                  :value="String(c.coachId)"
                >
                  {{ c.nickname || c.username || `教练 #${c.coachId}` }}（{{ c.username || `#${c.coachId}` }}）
                </SelectItem>
              </SelectContent>
            </Select>
          </div>
          <div class="space-y-1.5">
            <Label for="stu-username">用户名 <span class="text-destructive">*</span></Label>
            <Input
              id="stu-username"
              v-model="stuForm.username"
              autocomplete="off"
              data-testid="student-field-username"
              placeholder="登录账号"
            />
          </div>
          <div class="space-y-1.5">
            <Label for="stu-password">密码 <span class="text-destructive">*</span></Label>
            <div class="relative">
              <Input
                id="stu-password"
                v-model="stuForm.password"
                :type="showStuPassword ? 'text' : 'password'"
                autocomplete="new-password"
                data-testid="student-field-password"
                class="pr-9"
                placeholder="初始登录密码"
              />
              <button
                type="button"
                class="absolute inset-y-0 right-0 flex items-center px-2.5 text-muted-foreground hover:text-foreground cursor-pointer"
                :aria-label="showStuPassword ? '隐藏密码' : '显示密码'"
                @click="showStuPassword = !showStuPassword"
              >
                <EyeOff v-if="showStuPassword" class="size-4" aria-hidden="true" />
                <Eye v-else class="size-4" aria-hidden="true" />
              </button>
            </div>
          </div>
          <div class="space-y-1.5">
            <Label for="stu-nickname">昵称</Label>
            <Input
              id="stu-nickname"
              v-model="stuForm.nickname"
              data-testid="student-field-nickname"
              placeholder="学员姓名或昵称"
            />
          </div>
          <div class="space-y-1.5">
            <Label for="stu-phone">手机</Label>
            <Input
              id="stu-phone"
              v-model="stuForm.phone"
              data-testid="student-field-phone"
              placeholder="联系电话"
            />
          </div>
          <div class="space-y-1.5 sm:col-span-2">
            <Label for="stu-id-card">身份证号</Label>
            <Input
              id="stu-id-card"
              v-model="stuForm.idCardNo"
              data-testid="student-field-idCardNo"
              placeholder="可选，用于报名及考务建档"
            />
          </div>
        </div>

        <DialogFooter>
          <Button type="button" variant="outline" :disabled="submitting" @click="stuDlg = false">
            取消
          </Button>
          <Button type="submit" :disabled="submitting" data-testid="student-save-btn">
            <Loader2 v-if="submitting" class="size-4 animate-spin" aria-hidden="true" />
            <span>{{ submitting ? '保存中...' : '保存学员' }}</span>
          </Button>
        </DialogFooter>
      </form>
    </DialogContent>
  </Dialog>
</template>

<script setup>
import { Eye, EyeOff, Loader2 } from 'lucide-vue-next'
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
import { NO_COACH_VALUE, parseOptionalNumber } from '../useUserListState'

const props = defineProps({
  state: { type: Object, required: true },
})

const {
  store,
  submitting,
  showCoachPassword,
  showStuPassword,
  coachDlg,
  stuDlg,
  coachForm,
  stuForm,
  schoolOpts,
  schoolsLoading,
  coachOpts,
  coachesLoading,
  selectedSchoolLabel,
  selectedCoachLabel,
  handleStudentSchoolChange,
  handleStudentCoachChange,
  saveCoach,
  saveStudent,
} = props.state
</script>
