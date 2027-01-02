<template>
  <Dialog :open="open" @update:open="handleOpenChange">
    <DialogContent
      data-testid="user-profile-dialog"
      class="ws-profile-dialog max-w-[600px] max-h-[86vh] flex flex-col overflow-hidden bg-[var(--ws-surface)] text-[var(--ws-ink)] border-[var(--ws-border)] p-0 gap-0"
    >
      <DialogHeader class="shrink-0 px-6 pt-6 pb-3">
        <DialogTitle class="text-[17px] font-semibold text-[var(--ws-ink)]">
          个人资料与账号设置
        </DialogTitle>
        <DialogDescription class="text-[13px] text-[var(--ws-ink-secondary)]">
          查看或更新个人资料与账号密码，修改后立即同步至当前工作台。
        </DialogDescription>
      </DialogHeader>

      <div class="flex-1 min-h-0 overflow-y-auto px-6 pb-5 space-y-4">
      <div class="flex items-center gap-3 rounded-xl border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/70 p-3">
        <Avatar class="size-11 shrink-0 border border-[var(--ws-border)] bg-[var(--ws-surface)]">
          <AvatarImage v-if="previewAvatar" :src="previewAvatar" :alt="displayName" />
          <AvatarFallback class="bg-[var(--ws-primary-soft)] text-[var(--ws-primary)] font-semibold text-sm">
            {{ displayInitial }}
          </AvatarFallback>
        </Avatar>
        <div class="min-w-0 flex-1">
          <div class="flex flex-wrap items-center gap-2">
            <span class="truncate text-[15px] font-semibold text-[var(--ws-ink)]">{{ displayName }}</span>
            <span class="inline-flex items-center rounded-md border border-[var(--ws-border)] bg-[var(--ws-surface)] px-2 py-0.5 text-[11px] font-medium text-[var(--ws-ink-secondary)]">
              {{ formatRole(profile?.roleCode) }}
            </span>
          </div>
          <p class="mt-0.5 text-[12px] text-[var(--ws-ink-muted)] truncate">
            账号：{{ profile?.username || '—' }}
            <template v-if="formattedCreateTime"> · 注册于 {{ formattedCreateTime }}</template>
          </p>
        </div>
      </div>

      <Tabs v-model="activeTab" class="mt-1">
        <TabsList class="grid w-full grid-cols-3">
          <TabsTrigger value="profile" data-testid="profile-tab-basic">基本资料</TabsTrigger>
          <TabsTrigger value="password" data-testid="profile-tab-password">修改密码</TabsTrigger>
          <TabsTrigger value="compliance" data-testid="profile-tab-compliance">隐私与合规</TabsTrigger>
        </TabsList>

        <TabsContent value="profile" class="mt-3 space-y-4">
          <div v-if="loadingProfile" class="py-6 text-center text-[13px] text-[var(--ws-ink-muted)]">
            正在加载个人资料…
          </div>
          <form v-else class="space-y-4" @submit.prevent="submitProfile">
            <div v-if="profileError" data-testid="profile-error" class="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-[12.5px] text-red-700">
              {{ profileError }}
            </div>
            <div v-if="profileSuccess" data-testid="profile-success" class="rounded-lg border border-emerald-200 bg-emerald-50 px-3 py-2 text-[12.5px] text-emerald-700">
              {{ profileSuccess }}
            </div>

            <fieldset class="space-y-3 rounded-lg border border-[var(--ws-border)] p-3.5">
              <legend class="px-1.5 text-[12px] font-semibold text-[var(--ws-ink-secondary)]">基本信息</legend>
              <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div class="space-y-1.5">
                  <Label for="ws-profile-nickname">昵称 / 姓名 <span class="text-red-500">*</span></Label>
                  <Input
                    id="ws-profile-nickname"
                    v-model="form.nickname"
                    data-testid="profile-input-nickname"
                    maxlength="32"
                    placeholder="请输入昵称或真实姓名"
                  />
                </div>
                <div class="space-y-1.5">
                  <div class="flex items-center justify-between gap-2">
                    <Label for="ws-profile-phone">手机号</Label>
                    <button
                      type="button"
                      data-testid="profile-phone-bind-open-btn"
                      class="text-[11.5px] font-medium text-[var(--ws-primary)] hover:underline cursor-pointer"
                      @click="togglePhoneBindPanel"
                    >
                      {{ phoneBindOpen ? '收起验证' : (profile?.phone ? '短信换绑' : '短信验证绑定') }}
                    </button>
                  </div>
                  <Input
                    id="ws-profile-phone"
                    v-model="form.phone"
                    data-testid="profile-input-phone"
                    maxlength="11"
                    placeholder="11位中国大陆手机号（可选）"
                  />
                </div>
                <div class="space-y-1.5">
                  <Label for="ws-profile-email">邮箱</Label>
                  <Input
                    id="ws-profile-email"
                    v-model="form.email"
                    data-testid="profile-input-email"
                    maxlength="64"
                    placeholder="name@example.com（可选）"
                  />
                </div>
                <div class="space-y-1.5">
                  <Label for="ws-profile-avatar">头像地址</Label>
                  <Input
                    id="ws-profile-avatar"
                    v-model="form.avatar"
                    data-testid="profile-input-avatar"
                    maxlength="255"
                    placeholder="https://... 或站内路径（可选）"
                  />
                  <MediaUploadField
                    scope="AVATAR"
                    :model-value="form.avatar"
                    accept="image/jpeg,image/png,image/webp"
                    :max-size-mb="2"
                    compact
                    label="上传本地头像"
                    hint="支持 JPG/PNG/WEBP，不超过 2 MB"
                    test-id-prefix="profile-avatar-upload"
                    @update:model-value="(url) => (form.avatar = url)"
                  />
                </div>
              </div>

              <!-- 按需展开的短信验证绑定/换绑面板（FEAT-01） -->
              <div
                v-if="phoneBindOpen"
                data-testid="profile-phone-bind-panel"
                class="mt-2 space-y-3 rounded-lg border border-dashed border-[var(--ws-primary)]/45 bg-[var(--ws-surface-muted)]/45 p-3"
              >
                <div class="flex items-center justify-between">
                  <span class="text-[12.5px] font-semibold text-[var(--ws-ink)]">
                    {{ profile?.phone ? '通过短信验证更换绑定手机号' : '通过短信验证绑定手机号' }}
                  </span>
                  <span class="text-[11px] text-[var(--ws-ink-muted)]">唯一性校验 · 实时生效</span>
                </div>

                <div v-if="bindError" data-testid="bind-phone-error" class="rounded-md border border-red-200 bg-red-50 px-2.5 py-1.5 text-[12px] text-red-700">
                  {{ bindError }}
                </div>

                <div class="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
                  <div class="space-y-1">
                    <Label for="ws-bind-new-phone">新手机号 <span class="text-red-500">*</span></Label>
                    <Input
                      id="ws-bind-new-phone"
                      v-model="bindForm.newPhone"
                      data-testid="bind-phone-input"
                      maxlength="11"
                      placeholder="请输入 11 位中国大陆手机号"
                    />
                  </div>
                  <div class="space-y-1">
                    <Label for="ws-bind-cur-pwd">当前登录密码 <span class="text-red-500">*</span></Label>
                    <Input
                      id="ws-bind-cur-pwd"
                      v-model="bindForm.currentPassword"
                      data-testid="bind-current-password-input"
                      type="password"
                      autocomplete="current-password"
                      placeholder="用于身份复核"
                    />
                  </div>
                </div>

                <div class="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
                  <div class="space-y-1">
                    <Label for="ws-bind-captcha">图形验证码 <span class="text-red-500">*</span></Label>
                    <div class="flex items-center gap-2">
                      <Input
                        id="ws-bind-captcha"
                        v-model="bindForm.captchaCode"
                        data-testid="bind-captcha-input"
                        placeholder="请输入计算结果"
                      />
                      <button
                        type="button"
                        data-testid="bind-captcha-refresh"
                        class="h-9 w-28 shrink-0 overflow-hidden rounded-md border border-[var(--ws-border)] bg-white text-[11px] text-[var(--ws-ink-muted)] cursor-pointer"
                        @click="refreshBindCaptcha"
                      >
                        <img v-if="bindCaptchaSvgUri" :src="bindCaptchaSvgUri" alt="图形验证码" class="h-full w-full object-contain" />
                        <span v-else>{{ bindCaptchaLoading ? '加载中…' : '获取验证码' }}</span>
                      </button>
                    </div>
                  </div>
                  <div class="space-y-1">
                    <Label for="ws-bind-sms-code">新手机验证码 <span class="text-red-500">*</span></Label>
                    <div class="flex items-center gap-2">
                      <Input
                        id="ws-bind-sms-code"
                        v-model="bindForm.newPhoneCode"
                        data-testid="bind-sms-code-input"
                        maxlength="6"
                        placeholder="6 位数字验证码"
                      />
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        data-testid="bind-send-code-btn"
                        :disabled="sendingBindSms || bindCooldown > 0"
                        @click="handleSendBindSms"
                      >
                        {{ sendingBindSms ? '发送中…' : (bindCooldown > 0 ? `${bindCooldown}s` : '获取验证码') }}
                      </Button>
                    </div>
                  </div>
                </div>

                <div class="flex justify-end gap-2">
                  <Button type="button" variant="outline" size="sm" @click="phoneBindOpen = false">取消</Button>
                  <Button
                    type="button"
                    size="sm"
                    data-testid="bind-phone-submit-btn"
                    :disabled="bindingPhone"
                    @click="submitPhoneBind"
                  >
                    {{ bindingPhone ? '验证绑定中…' : '确认绑定手机号' }}
                  </Button>
                </div>
              </div>
            </fieldset>

            <!-- STUDENT role section -->
            <fieldset v-if="roleCode === 'STUDENT'" class="space-y-3 rounded-lg border border-[var(--ws-border)] p-3.5">
              <legend class="px-1.5 text-[12px] font-semibold text-[var(--ws-ink-secondary)]">学员学车档案</legend>
              <div class="grid grid-cols-1 gap-2.5 text-[12.5px] sm:grid-cols-2">
                <div class="rounded-md bg-[var(--ws-surface-muted)]/60 px-3 py-2">
                  <span class="text-[var(--ws-ink-muted)]">所属驾校：</span>
                  <span class="font-medium text-[var(--ws-ink)]">{{ profile?.schoolName || '暂未报名' }}</span>
                </div>
                <div class="rounded-md bg-[var(--ws-surface-muted)]/60 px-3 py-2">
                  <span class="text-[var(--ws-ink-muted)]">指导教练：</span>
                  <span class="font-medium text-[var(--ws-ink)]">{{ profile?.coachName || '暂未分配' }}</span>
                </div>
                <div class="rounded-md bg-[var(--ws-surface-muted)]/60 px-3 py-2">
                  <span class="text-[var(--ws-ink-muted)]">当前阶段：</span>
                  <span class="font-medium text-[var(--ws-ink)]">{{ stageLabel(profile?.learningStage) }}</span>
                </div>
                <div class="rounded-md bg-[var(--ws-surface-muted)]/60 px-3 py-2">
                  <span class="text-[var(--ws-ink-muted)]">报名日期：</span>
                  <span class="font-medium text-[var(--ws-ink)]">{{ profile?.enrollDate || '—' }}</span>
                </div>
              </div>
              <div class="space-y-1.5">
                <Label for="ws-profile-idcard">
                  身份证号
                  <span v-if="profile?.idCardMasked" class="ml-1 font-normal text-[12px] text-[var(--ws-ink-muted)]">
                    （当前已登记：{{ profile.idCardMasked }}，不修改请留空）
                  </span>
                </Label>
                <Input
                  id="ws-profile-idcard"
                  v-model="form.idCardNo"
                  data-testid="profile-input-idcard"
                  maxlength="18"
                  placeholder="如需更新请输入 18 位身份证号，留空保持原值"
                />
              </div>
            </fieldset>

            <!-- COACH role section -->
            <fieldset v-if="roleCode === 'COACH'" class="space-y-3 rounded-lg border border-[var(--ws-border)] p-3.5">
              <legend class="px-1.5 text-[12px] font-semibold text-[var(--ws-ink-secondary)]">教练带教档案</legend>
              <div class="rounded-md bg-[var(--ws-surface-muted)]/60 px-3 py-2 text-[12.5px]">
                <span class="text-[var(--ws-ink-muted)]">所属驾校：</span>
                <span class="font-medium text-[var(--ws-ink)]">{{ profile?.schoolName || '—' }}</span>
              </div>
              <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div class="space-y-1.5">
                  <Label for="ws-profile-coach-license">教练证号</Label>
                  <Input
                    id="ws-profile-coach-license"
                    v-model="form.licenseNo"
                    data-testid="profile-input-license-no"
                    maxlength="64"
                    placeholder="例如 JZ-2026-0018"
                  />
                </div>
                <div class="space-y-1.5">
                  <Label for="ws-profile-coach-specialty">擅长科目 / 车型</Label>
                  <Input
                    id="ws-profile-coach-specialty"
                    v-model="form.specialty"
                    data-testid="profile-input-specialty"
                    maxlength="64"
                    placeholder="例如 C1 科目二/科目三"
                  />
                </div>
              </div>
              <div class="space-y-1.5">
                <Label for="ws-profile-coach-intro">个人带教简介</Label>
                <Textarea
                  id="ws-profile-coach-intro"
                  v-model="form.intro"
                  data-testid="profile-input-intro"
                  rows="3"
                  maxlength="512"
                  placeholder="介绍您的教龄、带教风格与教学特长"
                />
              </div>
            </fieldset>

            <!-- SCHOOL role section -->
            <fieldset v-if="roleCode === 'SCHOOL'" class="space-y-3 rounded-lg border border-[var(--ws-border)] p-3.5">
              <legend class="px-1.5 text-[12px] font-semibold text-[var(--ws-ink-secondary)]">驾校档案信息</legend>
              <div class="grid grid-cols-1 gap-2.5 text-[12.5px] sm:grid-cols-2">
                <div class="rounded-md bg-[var(--ws-surface-muted)]/60 px-3 py-2">
                  <span class="text-[var(--ws-ink-muted)]">驾校全称：</span>
                  <span class="font-medium text-[var(--ws-ink)]">{{ profile?.schoolProfile?.name || profile?.schoolName || '—' }}</span>
                </div>
                <div class="rounded-md bg-[var(--ws-surface-muted)]/60 px-3 py-2">
                  <span class="text-[var(--ws-ink-muted)]">资质许可证号：</span>
                  <span class="font-medium text-[var(--ws-ink)]">{{ profile?.schoolProfile?.licenseNo || '—' }}</span>
                </div>
              </div>
              <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div class="space-y-1.5">
                  <Label for="ws-profile-school-short">驾校简称 <span class="text-red-500">*</span></Label>
                  <Input
                    id="ws-profile-school-short"
                    v-model="form.shortName"
                    data-testid="profile-input-short-name"
                    maxlength="64"
                  />
                </div>
                <div class="space-y-1.5">
                  <Label for="ws-profile-school-city">所在城市</Label>
                  <Input id="ws-profile-school-city" v-model="form.city" maxlength="64" />
                </div>
                <div class="space-y-1.5 sm:col-span-2">
                  <Label for="ws-profile-school-address">驾校地址</Label>
                  <Input id="ws-profile-school-address" v-model="form.address" maxlength="255" />
                </div>
                <div class="space-y-1.5">
                  <Label for="ws-profile-school-cname">联系人</Label>
                  <Input id="ws-profile-school-cname" v-model="form.contactName" maxlength="64" />
                </div>
                <div class="space-y-1.5">
                  <Label for="ws-profile-school-cphone">联系电话</Label>
                  <Input id="ws-profile-school-cphone" v-model="form.contactPhone" maxlength="32" />
                </div>
                <div class="space-y-1.5">
                  <Label for="ws-profile-school-cemail">联系邮箱</Label>
                  <Input id="ws-profile-school-cemail" v-model="form.contactEmail" maxlength="128" />
                </div>
                <div class="space-y-1.5">
                  <Label for="ws-profile-school-hours">营业时间</Label>
                  <Input id="ws-profile-school-hours" v-model="form.workHours" maxlength="255" placeholder="例如 08:00-20:00" />
                </div>
                <div class="space-y-1.5">
                  <Label for="ws-profile-school-c1">C1 参考价（元）</Label>
                  <Input id="ws-profile-school-c1" v-model="form.priceC1" type="number" min="0" max="999999" step="1" />
                </div>
                <div class="space-y-1.5">
                  <Label for="ws-profile-school-c2">C2 参考价（元）</Label>
                  <Input id="ws-profile-school-c2" v-model="form.priceC2" type="number" min="0" max="999999" step="1" />
                </div>
              </div>
            </fieldset>

            <DialogFooter class="sticky bottom-0 z-10 -mx-6 mt-2 border-t border-[var(--ws-border)] bg-[var(--ws-surface)] px-6 py-3 gap-2">
              <Button type="button" variant="outline" @click="handleOpenChange(false)">取消</Button>
              <Button type="submit" data-testid="profile-save-btn" :disabled="savingProfile">
                {{ savingProfile ? '保存中…' : '保存资料' }}
              </Button>
            </DialogFooter>
          </form>
        </TabsContent>

        <TabsContent value="password" class="mt-3">
          <form class="space-y-4" @submit.prevent="submitPassword">
            <div v-if="pwdError" data-testid="password-error" class="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-[12.5px] text-red-700">
              {{ pwdError }}
            </div>
            <div v-if="pwdSuccess" data-testid="password-success" class="rounded-lg border border-emerald-200 bg-emerald-50 px-3 py-2 text-[12.5px] text-emerald-700">
              {{ pwdSuccess }}
            </div>

            <div class="space-y-3 rounded-lg border border-[var(--ws-border)] p-3.5">
              <div class="space-y-1.5">
                <Label for="ws-pwd-current">当前密码 <span class="text-red-500">*</span></Label>
                <div class="relative">
                  <Input
                    id="ws-pwd-current"
                    v-model="pwdForm.currentPassword"
                    data-testid="password-input-current"
                    :type="showPasswords ? 'text' : 'password'"
                    autocomplete="current-password"
                    placeholder="请输入当前登录密码"
                  />
                </div>
              </div>
              <div class="space-y-1.5">
                <Label for="ws-pwd-new">新密码（6–64 位） <span class="text-red-500">*</span></Label>
                <Input
                  id="ws-pwd-new"
                  v-model="pwdForm.newPassword"
                  data-testid="password-input-new"
                  :type="showPasswords ? 'text' : 'password'"
                  autocomplete="new-password"
                  maxlength="64"
                  placeholder="请输入至少 6 位的新密码"
                />
              </div>
              <div class="space-y-1.5">
                <Label for="ws-pwd-confirm">确认新密码 <span class="text-red-500">*</span></Label>
                <Input
                  id="ws-pwd-confirm"
                  v-model="pwdForm.confirmPassword"
                  data-testid="password-input-confirm"
                  :type="showPasswords ? 'text' : 'password'"
                  autocomplete="new-password"
                  maxlength="64"
                  placeholder="请再次输入新密码"
                />
              </div>
              <label class="inline-flex items-center gap-2 text-[12.5px] text-[var(--ws-ink-secondary)] cursor-pointer select-none">
                <input v-model="showPasswords" type="checkbox" class="rounded border-[var(--ws-border)]" />
                <span>显示明文密码</span>
              </label>
              <p class="text-[12px] text-[var(--ws-ink-muted)]">
                安全提示：修改密码成功后，当前设备会自动续期保持在线，其他已登录设备将立即下线。
              </p>
            </div>

            <DialogFooter class="sticky bottom-0 z-10 -mx-6 mt-2 border-t border-[var(--ws-border)] bg-[var(--ws-surface)] px-6 py-3 gap-2">
              <Button type="button" variant="outline" @click="handleOpenChange(false)">取消</Button>
              <Button type="submit" data-testid="password-save-btn" :disabled="savingPassword">
                {{ savingPassword ? '修改中…' : '确认修改密码' }}
              </Button>
            </DialogFooter>
          </form>
        </TabsContent>

        <TabsContent value="compliance" class="mt-3">
          <ComplianceProfileTab v-if="activeTab === 'compliance'" />
        </TabsContent>
      </Tabs>
      </div>
    </DialogContent>
  </Dialog>
</template>

<script setup>
import { computed, defineAsyncComponent, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { changeMyPassword, fetchMe, updateMyProfile } from '@/api/auth'
import { bindPhone, fetchSmsCaptcha, sendSmsCode } from '@/api/sms'
import { Avatar, AvatarFallback, AvatarImage } from '@/components/ui/avatar'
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
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { Textarea } from '@/components/ui/textarea'
import { useUserStore } from '@/stores/user'
import { formatRole } from '@/utils/labelMaps'
import MediaUploadField from '@/components/common/MediaUploadField.vue'

const ComplianceProfileTab = defineAsyncComponent(() => import('@/components/compliance/ComplianceProfileTab.vue'))

const props = defineProps({
  open: { type: Boolean, default: false },
})

const emit = defineEmits(['update:open', 'updated'])

const store = useUserStore()

const activeTab = ref('profile')
const loadingProfile = ref(false)
const savingProfile = ref(false)
const savingPassword = ref(false)
const profileError = ref('')
const profileSuccess = ref('')
const pwdError = ref('')
const pwdSuccess = ref('')
const showPasswords = ref(false)

const profile = ref(null)

const form = reactive({
  nickname: '',
  phone: '',
  email: '',
  avatar: '',
  idCardNo: '',
  licenseNo: '',
  specialty: '',
  intro: '',
  shortName: '',
  city: '',
  address: '',
  contactName: '',
  contactPhone: '',
  contactEmail: '',
  workHours: '',
  priceC1: '',
  priceC2: '',
})

const pwdForm = reactive({
  currentPassword: '',
  newPassword: '',
  confirmPassword: '',
})

const phoneBindOpen = ref(false)
const bindCaptchaId = ref('')
const bindCaptchaSvgUri = ref('')
const bindCaptchaLoading = ref(false)
const sendingBindSms = ref(false)
const bindingPhone = ref(false)
const bindCooldown = ref(0)
const bindError = ref('')
let bindTimerId = null

const bindForm = reactive({
  newPhone: '',
  captchaCode: '',
  newPhoneCode: '',
  currentPassword: '',
})

const roleCode = computed(() => String(profile.value?.roleCode || store.user?.roleCode || '').toUpperCase())
const displayName = computed(() => form.nickname.trim() || profile.value?.nickname || profile.value?.username || '工作台成员')
const displayInitial = computed(() => displayName.value.trim().slice(0, 1) || '用')
const previewAvatar = computed(() => {
  const candidate = (form.avatar || '').trim()
  if (/^(https?:\/\/|\/(?!\/))/i.test(candidate)) return candidate
  return ''
})
const formattedCreateTime = computed(() => {
  const raw = profile.value?.createTime
  if (!raw) return ''
  return String(raw).slice(0, 10)
})

function stageLabel(stage) {
  return {
    1: '科目一在学',
    2: '科目二实操',
    3: '科目三路考',
    4: '科目四理论',
    5: '已结业',
  }[Number(stage)] || '未设置'
}

function hydrateForm(data) {
  profile.value = data || store.user || null
  const p = profile.value || {}
  form.nickname = p.nickname || ''
  form.phone = p.phone || ''
  form.email = p.email || ''
  form.avatar = p.avatar || ''
  form.idCardNo = ''
  form.licenseNo = p.coachLicenseNo || ''
  form.specialty = p.coachSpecialty || ''
  form.intro = p.coachIntro || ''
  const sp = p.schoolProfile || {}
  form.shortName = sp.shortName || ''
  form.city = sp.city || ''
  form.address = sp.address || ''
  form.contactName = sp.contactName || ''
  form.contactPhone = sp.contactPhone || ''
  form.contactEmail = sp.contactEmail || ''
  form.workHours = sp.workHours || ''
  form.priceC1 = sp.priceC1 != null ? String(sp.priceC1) : ''
  form.priceC2 = sp.priceC2 != null ? String(sp.priceC2) : ''
}

function resetMessages() {
  profileError.value = ''
  profileSuccess.value = ''
  pwdError.value = ''
  pwdSuccess.value = ''
}

function resetPwdForm() {
  pwdForm.currentPassword = ''
  pwdForm.newPassword = ''
  pwdForm.confirmPassword = ''
  showPasswords.value = false
}

function stopBindCooldown() {
  if (bindTimerId !== null) {
    globalThis.clearInterval(bindTimerId)
    bindTimerId = null
  }
  bindCooldown.value = 0
}

function startBindCooldown(seconds = 60) {
  stopBindCooldown()
  bindCooldown.value = seconds
  bindTimerId = globalThis.setInterval(() => {
    if (bindCooldown.value <= 1) {
      stopBindCooldown()
    } else {
      bindCooldown.value -= 1
    }
  }, 1000)
}

async function refreshBindCaptcha() {
  if (bindCaptchaLoading.value || typeof fetchSmsCaptcha !== 'function') return
  bindCaptchaLoading.value = true
  try {
    const res = await fetchSmsCaptcha({ silentError: true })
    bindCaptchaId.value = res?.captchaId || ''
    bindCaptchaSvgUri.value = res?.svgDataUri || ''
  } catch {
    bindCaptchaId.value = ''
    bindCaptchaSvgUri.value = ''
  } finally {
    bindCaptchaLoading.value = false
  }
}

function togglePhoneBindPanel() {
  phoneBindOpen.value = !phoneBindOpen.value
  if (phoneBindOpen.value) {
    bindError.value = ''
    bindForm.newPhone = ''
    bindForm.captchaCode = ''
    bindForm.newPhoneCode = ''
    bindForm.currentPassword = ''
    void refreshBindCaptcha()
  }
}

async function handleSendBindSms() {
  if (sendingBindSms.value || bindCooldown.value > 0) return
  bindError.value = ''
  const phone = bindForm.newPhone.trim()
  if (!/^1[3-9]\d{9}$/.test(phone)) {
    bindError.value = '请输入正确的 11 位中国大陆手机号'
    return
  }
  if (!bindForm.captchaCode.trim() || !bindCaptchaId.value) {
    bindError.value = '请先输入图形验证码'
    if (!bindCaptchaId.value) void refreshBindCaptcha()
    return
  }
  sendingBindSms.value = true
  try {
    await sendSmsCode({
      phone,
      bizType: 'BIND_PHONE',
      captchaId: bindCaptchaId.value,
      captchaCode: bindForm.captchaCode.trim(),
    })
    startBindCooldown(60)
  } catch (err) {
    bindError.value = err?.message || '发送短信验证码失败'
    bindForm.captchaCode = ''
    void refreshBindCaptcha()
  } finally {
    sendingBindSms.value = false
  }
}

async function submitPhoneBind() {
  if (bindingPhone.value) return
  bindError.value = ''
  const newPhone = bindForm.newPhone.trim()
  if (!/^1[3-9]\d{9}$/.test(newPhone)) {
    bindError.value = '请输入正确的 11 位中国大陆手机号'
    return
  }
  if (!bindForm.currentPassword) {
    bindError.value = '请输入当前登录密码进行身份复核'
    return
  }
  if (!/^\d{6}$/.test(bindForm.newPhoneCode.trim())) {
    bindError.value = '请输入 6 位数字短信验证码'
    return
  }
  bindingPhone.value = true
  try {
    const updated = await bindPhone({
      newPhone,
      newPhoneCode: bindForm.newPhoneCode.trim(),
      currentPassword: bindForm.currentPassword,
    })
    if (updated) {
      hydrateForm(updated)
      if (typeof store.setUser === 'function') {
        store.setUser(updated)
      } else {
        store.user = updated
      }
      emit('updated', updated)
    } else {
      form.phone = newPhone
    }
    phoneBindOpen.value = false
    stopBindCooldown()
    profileSuccess.value = '手机号验证绑定成功并已同步'
  } catch (err) {
    bindError.value = err?.message || '手机号绑定失败，请核对验证码或密码'
  } finally {
    bindingPhone.value = false
  }
}

async function loadLatestProfile() {
  loadingProfile.value = true
  resetMessages()
  hydrateForm(store.user)
  try {
    const latest = await fetchMe()
    if (latest) {
      hydrateForm(latest)
      if (typeof store.setUser === 'function') {
        store.setUser(latest)
      } else {
        store.user = latest
      }
    }
  } catch (err) {
    profileError.value = err?.message || '个人资料加载失败'
  } finally {
    loadingProfile.value = false
  }
}

watch(
  () => props.open,
  (isOpen) => {
    if (isOpen) {
      activeTab.value = 'profile'
      phoneBindOpen.value = false
      resetPwdForm()
      loadLatestProfile()
    }
  },
)

onBeforeUnmount(() => {
  stopBindCooldown()
})

function handleOpenChange(nextOpen) {
  emit('update:open', Boolean(nextOpen))
}

function buildRolePayload() {
  const payload = {
    nickname: form.nickname.trim(),
    phone: form.phone.trim(),
    email: form.email.trim(),
    avatar: form.avatar.trim(),
  }
  if (roleCode.value === 'STUDENT') {
    if (form.idCardNo.trim()) {
      payload.idCardNo = form.idCardNo.trim()
    }
  } else if (roleCode.value === 'COACH') {
    payload.licenseNo = form.licenseNo.trim()
    payload.specialty = form.specialty.trim()
    payload.intro = form.intro.trim()
  } else if (roleCode.value === 'SCHOOL') {
    payload.shortName = form.shortName.trim()
    payload.city = form.city.trim()
    payload.address = form.address.trim()
    payload.contactName = form.contactName.trim()
    payload.contactPhone = form.contactPhone.trim()
    payload.contactEmail = form.contactEmail.trim()
    payload.workHours = form.workHours.trim()
    payload.priceC1 = form.priceC1 === '' ? null : Number(form.priceC1)
    payload.priceC2 = form.priceC2 === '' ? null : Number(form.priceC2)
  }
  return payload
}

async function submitProfile() {
  if (savingProfile.value) return
  profileError.value = ''
  profileSuccess.value = ''

  if (!form.nickname.trim()) {
    profileError.value = '昵称/姓名不能为空'
    return
  }
  if (form.phone.trim() && !/^1[3-9]\d{9}$/.test(form.phone.trim())) {
    profileError.value = '请输入正确的 11 位手机号'
    return
  }
  if (form.email.trim() && !/^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/.test(form.email.trim())) {
    profileError.value = '请输入正确的邮箱格式'
    return
  }
  if (roleCode.value === 'STUDENT' && form.idCardNo.trim() && !/^\d{17}[\dXx]$/.test(form.idCardNo.trim())) {
    profileError.value = '请输入 18 位有效身份证号'
    return
  }
  if (roleCode.value === 'SCHOOL' && !form.shortName.trim()) {
    profileError.value = '驾校简称不能为空'
    return
  }

  savingProfile.value = true
  try {
    const updated = await updateMyProfile(buildRolePayload())
    if (updated) {
      hydrateForm(updated)
      if (typeof store.setUser === 'function') {
        store.setUser(updated)
      } else {
        store.user = updated
      }
      emit('updated', updated)
    }
    profileSuccess.value = '个人资料已保存并同步'
  } catch (err) {
    profileError.value = err?.message || '保存失败，请稍后重试'
  } finally {
    savingProfile.value = false
  }
}

async function submitPassword() {
  if (savingPassword.value) return
  pwdError.value = ''
  pwdSuccess.value = ''

  if (!pwdForm.currentPassword) {
    pwdError.value = '请输入当前密码'
    return
  }
  if (pwdForm.newPassword.length < 6 || pwdForm.newPassword.length > 64) {
    pwdError.value = '新密码长度需在 6 到 64 位之间'
    return
  }
  if (pwdForm.newPassword !== pwdForm.confirmPassword) {
    pwdError.value = '两次输入的新密码不一致'
    return
  }
  if (pwdForm.newPassword === pwdForm.currentPassword) {
    pwdError.value = '新密码不能与当前密码相同'
    return
  }

  savingPassword.value = true
  try {
    const resp = await changeMyPassword({
      currentPassword: pwdForm.currentPassword,
      newPassword: pwdForm.newPassword,
    })
    if (resp?.token && typeof store.setAuth === 'function') {
      if (resp.refreshToken !== undefined) {
        store.setAuth(resp.token, resp.user || profile.value, resp.refreshToken)
      } else {
        store.setAuth(resp.token, resp.user || profile.value)
      }
    }
    if (resp?.user) {
      hydrateForm(resp.user)
    }
    resetPwdForm()
    pwdSuccess.value = '密码已更新，其他设备登录已自动失效'
  } catch (err) {
    pwdError.value = err?.message || '修改密码失败，请检查当前密码'
  } finally {
    savingPassword.value = false
  }
}
</script>
