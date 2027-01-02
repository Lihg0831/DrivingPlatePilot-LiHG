<template>
  <AuthSplitLayout
    title="教练注册"
    subtitle="选择所属驾校创建教练账号；填写有效驾校邀请码可免审激活，否则待驾校或管理员审核后开通"
    heading-id="register-coach-heading"
    showcase-title="AI 带教副驾驶，让每一节实操更省心"
    :points="[
      '学员学情抽屉一键生成 90 分钟个性化带教备课卡',
      '点选失误标签一键扩写专业课堂评语并同步师生消息',
      '练车群 AI 重点总结转群精华，通知传达零遗漏',
    ]"
    preview-question="学员刚通过科一升入科二，第一节课怎么安排？"
    preview-answer="建议优先完成座椅后视镜调节、半联动找点与低速直线控速，课后通过 AI 评语标签沉淀本次练车重点，同步发送给学员复习。"
    preview-source="能力示例：教练 AI 带教助手"
  >
    <div v-if="pendingNotice" data-testid="coach-pending-review-card" class="pending-card">
      <div class="pending-badge">待所属驾校或管理员审核</div>
      <h3>教练入驻申请已提交</h3>
      <p class="pending-desc">{{ pendingNotice }}</p>
      <dl class="pending-meta">
        <div>
          <dt>登录账号</dt>
          <dd>{{ form.username }}</dd>
        </div>
        <div v-if="selectedSchoolName">
          <dt>申请驾校</dt>
          <dd>{{ selectedSchoolName }}</dd>
        </div>
        <div v-if="form.licenseNo.trim()">
          <dt>教练证号</dt>
          <dd>{{ form.licenseNo.trim() }}</dd>
        </div>
      </dl>
      <p class="pending-tip">审核通过后账号将自动激活并同步加入本校教练协同群，届时可直接使用账号登录工作台。</p>
      <div class="pending-actions">
        <router-link :to="{ path: '/login', query: { username: form.username.trim() } }" class="pending-btn-primary">
          前往登录页
        </router-link>
        <router-link to="/" class="pending-btn-secondary">返回首页</router-link>
      </div>
    </div>

    <el-form v-else :model="form" :rules="rules" ref="formRef" label-position="top" class="register-form" @submit.prevent="submit">
      <el-form-item label="所属驾校" prop="schoolId">
        <el-select v-model="form.schoolId" size="large" placeholder="请选择所属驾校" filterable style="width: 100%">
          <el-option v-for="s in schools" :key="s.id" :label="s.name" :value="s.id" />
        </el-select>
      </el-form-item>
      <div class="two-col">
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" size="large" placeholder="请输入登录用户名" autocomplete="username" />
        </el-form-item>
        <el-form-item label="登录密码" prop="password">
          <el-input
            v-model="form.password"
            size="large"
            :type="passwordVisible ? 'text' : 'password'"
            placeholder="请设置登录密码"
            autocomplete="new-password"
          >
            <template #suffix>
              <button
                type="button"
                class="pwd-toggle-btn"
                :aria-label="passwordVisible ? '隐藏密码' : '显示密码'"
                :aria-pressed="passwordVisible"
                @click="passwordVisible = !passwordVisible"
              >
                <EyeOff v-if="passwordVisible" class="pwd-toggle-icon" />
                <Eye v-else class="pwd-toggle-icon" />
              </button>
            </template>
          </el-input>
        </el-form-item>
      </div>
      <div class="two-col">
        <el-form-item label="驾校邀请码（可选）" prop="inviteCode">
          <el-input
            v-model="form.inviteCode"
            data-testid="coach-register-inviteCode"
            size="large"
            placeholder="填有效邀请码免审激活"
            autocomplete="off"
          />
        </el-form-item>
        <el-form-item label="教练证号（可选）" prop="licenseNo">
          <el-input
            v-model="form.licenseNo"
            data-testid="coach-register-licenseNo"
            size="large"
            placeholder="例如：JZ-2026-0018"
          />
        </el-form-item>
      </div>
      <el-form-item label="绑定邮箱（可选，用于找回密码）" prop="email">
        <el-input
          v-model="form.email"
          data-testid="coach-register-email"
          size="large"
          type="email"
          placeholder="例如：coach@qq.com（选填）"
          autocomplete="email"
        />
      </el-form-item>
      <el-form-item label="教练证照片（可选，支持智能识别自动填表）">
        <OcrRecognizeAction
          doc-type="COACH_LICENSE"
          onboarding
          :file-id="qualificationUpload.fileId"
          :bind-token="qualificationUpload.bindToken"
          :preview-url="qualificationUpload.previewUrl"
          upload-label="上传教练证照片"
          label="智能识别自动填表"
          hint="支持 JPG/PNG/WEBP，不超过 5 MB，仅用于所属驾校与平台审核"
          test-id-prefix="coach-license"
          upload-test-id-prefix="coach-license-upload"
          @uploaded="handleQualificationUploaded"
          @cleared="clearQualificationUpload"
          @recognized="handleQualificationRecognized"
        />
      </el-form-item>
      <el-form-item class="submit-item">
        <el-button type="primary" size="large" native-type="submit" class="submit-btn" :loading="loading">
          {{ form.inviteCode.trim() ? '使用邀请码注册并登录' : '提交教练入驻申请' }}
        </el-button>
      </el-form-item>
    </el-form>

    <template #footer>
      <span class="footer-label">已有账号或其他角色？</span>
      <nav class="links" aria-label="登录与切换注册入口">
        <router-link to="/login" class="primary-link">返回登录</router-link>
        <span class="sep" aria-hidden="true">·</span>
        <router-link to="/register">学员注册</router-link>
        <span class="sep" aria-hidden="true">·</span>
        <router-link to="/register/school">驾校入驻</router-link>
        <span class="sep" aria-hidden="true">·</span>
        <router-link to="/">返回首页</router-link>
      </nav>
    </template>
  </AuthSplitLayout>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Eye, EyeOff } from 'lucide-vue-next'
import AuthSplitLayout from '@/components/auth/AuthSplitLayout.vue'
import OcrRecognizeAction from '@/components/common/OcrRecognizeAction.vue'
import { schoolsPublic } from '@/api/biz'
import { login, registerCoach } from '@/api/auth'
import { isHandledApiError } from '@/api/request'
import { useUserStore } from '@/stores/user'
import { defaultWorkspacePath } from '@/router'

const router = useRouter()
const store = useUserStore()
const formRef = ref()
const schools = ref([])
const loading = ref(false)
const passwordVisible = ref(false)
const pendingNotice = ref('')
const qualificationUpload = reactive({
  fileId: null,
  bindToken: '',
  previewUrl: '',
  ocrTaskId: null,
})

function handleQualificationUploaded(vo) {
  qualificationUpload.fileId = vo?.fileId ?? null
  qualificationUpload.bindToken = vo?.bindToken || ''
  qualificationUpload.previewUrl = vo?.previewUrl || vo?.url || ''
  qualificationUpload.ocrTaskId = null
}

function clearQualificationUpload() {
  qualificationUpload.fileId = null
  qualificationUpload.bindToken = ''
  qualificationUpload.previewUrl = ''
  qualificationUpload.ocrTaskId = null
}

function handleQualificationRecognized(ocrRes) {
  qualificationUpload.ocrTaskId = ocrRes?.taskId ?? null
  const fields = ocrRes?.fields || {}
  if (fields.licenseNo?.value) {
    form.licenseNo = fields.licenseNo.value
  }
  if (ocrRes?.hasLowConfidence) {
    ElMessage.warning('识别完成，部分标黄字段置信度较低，请人工核对后再提交')
  } else {
    ElMessage.success('已智能识别教练证并回填证号，请核对后提交')
  }
}

const form = reactive({
  schoolId: null,
  username: '',
  password: '',
  inviteCode: '',
  licenseNo: '',
  email: '',
})

const selectedSchoolName = computed(() => {
  const match = schools.value.find((s) => Number(s.id) === Number(form.schoolId))
  return match?.name || ''
})

const rules = {
  schoolId: [{ required: true, message: '请选择所属驾校', trigger: 'change' }],
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
  email: [
    {
      validator: (_rule, value, callback) => {
        const trimmed = String(value || '').trim()
        if (!trimmed || /^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/.test(trimmed)) {
          callback()
          return
        }
        callback(new Error('请输入正确的邮箱格式'))
      },
      trigger: 'blur',
    },
  ],
}

onMounted(async () => {
  try {
    schools.value = await schoolsPublic()
  } catch (err) {
    if (!isHandledApiError(err)) {
      ElMessage.error(err?.message || '驾校列表加载失败，请刷新重试')
    }
  }
})

async function submit() {
  if (loading.value) return
  loading.value = true
  try {
    try {
      await formRef.value?.validate()
    } catch {
      return
    }
    const payload = {
      schoolId: form.schoolId,
      username: form.username,
      password: form.password,
    }
    if (form.inviteCode.trim()) payload.inviteCode = form.inviteCode.trim().toUpperCase()
    if (form.licenseNo.trim()) payload.licenseNo = form.licenseNo.trim()
    if (form.email.trim()) payload.email = form.email.trim()
    if (qualificationUpload.fileId && qualificationUpload.bindToken) {
      payload.licenseAttachmentFileId = qualificationUpload.fileId
      payload.licenseAttachmentBindToken = qualificationUpload.bindToken
    }
    if (qualificationUpload.ocrTaskId) {
      payload.ocrTaskId = qualificationUpload.ocrTaskId
    }

    const regRes = await registerCoach(payload)
    if (regRes?.pendingReview === true) {
      pendingNotice.value = regRes.message || '您的教练入驻申请已提交，等待所属驾校或管理员审核通过后登录'
      ElMessage.success('入驻申请已提交，请等待审核')
      return
    }
    try {
      const res = await login({ username: form.username, password: form.password })
      if (res?.token && res?.user) {
        if (res.refreshToken !== undefined) {
          store.setAuth(res.token, res.user, res.refreshToken)
        } else {
          store.setAuth(res.token, res.user)
        }
        ElMessage.success('注册并登录成功')
        router.push(defaultWorkspacePath(res.user?.roleCode))
        return
      }
    } catch {
      // fallback to login page
    }
    ElMessage.success('注册成功，请登录')
    router.push({ path: '/login', query: { username: form.username.trim() } })
  } catch (err) {
    if (!isHandledApiError(err)) {
      ElMessage.error(err?.message || '注册失败，请稍后重试')
    }
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.two-col {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.register-form :deep(.el-form-item) {
  margin-bottom: 14px;
}

.register-form :deep(.el-form-item__label) {
  color: #334155;
  font-size: 13px;
  font-weight: 600;
  padding-bottom: 4px;
}

.register-form :deep(.el-input__wrapper),
.register-form :deep(.el-select__wrapper) {
  border-radius: 10px;
}

.submit-item {
  margin-top: 8px;
  margin-bottom: 0;
}

.submit-btn {
  width: 100%;
  height: 44px;
  border-radius: 10px;
  font-size: 14.5px;
  font-weight: 600;
}

.pending-card {
  padding: 20px;
  border: 1px solid #bfdbfe;
  border-radius: 14px;
  background: #f8fbff;
}

.pending-badge {
  display: inline-block;
  margin-bottom: 10px;
  padding: 3px 10px;
  border-radius: 999px;
  background: #fef3c7;
  color: #92400e;
  font-size: 12px;
  font-weight: 700;
}

.pending-card h3 {
  margin: 0 0 8px;
  color: #0f172a;
  font-size: 18px;
  font-weight: 700;
}

.pending-desc {
  margin: 0 0 14px;
  color: #334155;
  font-size: 13.5px;
  line-height: 1.6;
}

.pending-meta {
  display: grid;
  gap: 6px;
  margin: 0 0 12px;
  padding: 12px;
  border-radius: 10px;
  background: #ffffff;
  border: 1px solid #e2e8f0;
  font-size: 13px;
}

.pending-meta > div {
  display: flex;
  justify-content: space-between;
  gap: 8px;
}

.pending-meta dt {
  color: #64748b;
}

.pending-meta dd {
  margin: 0;
  color: #0f172a;
  font-weight: 600;
}

.pending-tip {
  margin: 0 0 16px;
  color: #526074;
  font-size: 12.5px;
  line-height: 1.5;
}

.pending-actions {
  display: flex;
  gap: 10px;
}

.pending-btn-primary,
.pending-btn-secondary {
  flex: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 40px;
  border-radius: 10px;
  font-size: 13.5px;
  font-weight: 600;
  text-decoration: none;
}

.pending-btn-primary {
  background: #2563eb;
  color: #ffffff;
}

.pending-btn-secondary {
  border: 1px solid #cbd5e1;
  background: #ffffff;
  color: #334155;
}

.pwd-toggle-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 2px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: #526074;
  cursor: pointer;
}

.pwd-toggle-btn:hover {
  color: #2563eb;
}

.pwd-toggle-icon {
  width: 16px;
  height: 16px;
}

.footer-label {
  display: block;
  margin-bottom: 10px;
  color: #526074;
  font-size: 12px;
}

.links {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: 6px 4px;
  font-size: 13px;
}

.links a {
  padding: 2px 5px;
  border-radius: 6px;
  color: #334155;
  font-weight: 600;
  text-decoration: none;
  transition: color 160ms ease, background-color 160ms ease;
}

.links a:hover {
  background: #eff6ff;
  color: #2563eb;
}

.links .primary-link {
  color: #2563eb;
}

.sep {
  margin: 0 2px;
  color: #cbd5e1;
}

@media (max-width: 520px) {
  .two-col {
    grid-template-columns: 1fr;
    gap: 0;
  }
}
</style>
