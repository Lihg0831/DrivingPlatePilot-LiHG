<template>
  <AuthSplitLayout
    title="驾校入驻"
    subtitle="请如实填写营业执照一致的驾校全称与经营许可证号，平台管理员审核通过后即可登录与公开展示"
    heading-id="register-school-heading"
    showcase-title="透明口碑 + AI 经营参谋，放大招生转化"
    :points="[
      '门户选校榜单与 AI 对比卡直连本地意向学员',
      '实时口碑五维洞察、亮点与待整改教练一屏掌控',
      '一键生成周期经营简报，招生约车报考全链路协同',
    ]"
    preview-question="如何快速掌握本校教练口碑与近期招生变化？"
    preview-answer="入驻后即可在驾校工作台查看 5 维口碑雷达、亮点/待整改教练榜单，并支持一键生成周期经营简报与教练群重点纪要。"
    preview-source="能力示例：驾校 AI 经营工作台"
  >
    <div v-if="pendingNotice" data-testid="school-pending-review-card" class="pending-card">
      <div class="pending-badge">等待平台管理员审核</div>
      <h3>入驻申请已提交，等待平台管理员审核</h3>
      <p class="pending-desc">{{ pendingNotice }}</p>
      <dl class="pending-meta">
        <div>
          <dt>驾校全称</dt>
          <dd>{{ form.name }}</dd>
        </div>
        <div>
          <dt>经营许可证号</dt>
          <dd class="mono">{{ form.licenseNo }}</dd>
        </div>
        <div>
          <dt>管理员账号</dt>
          <dd>{{ form.username }}</dd>
        </div>
        <div v-if="form.email.trim()">
          <dt>通知邮箱</dt>
          <dd>{{ form.email.trim() }}</dd>
        </div>
      </dl>
      <p class="pending-tip">审核通过后将自动启用账号、上架公开驾校榜单并创建本校教练协同群，届时即可登录工作台。</p>
      <div class="pending-actions">
        <router-link :to="{ path: '/login', query: { username: form.username.trim() } }" class="pending-btn-primary">
          前往登录页
        </router-link>
        <router-link to="/" class="pending-btn-secondary">返回首页</router-link>
      </div>
    </div>

    <el-form v-else :model="form" :rules="rules" ref="formRef" label-position="top" class="register-form" @submit.prevent="submit">
      <div class="two-col">
        <el-form-item label="所属城市" prop="city">
          <el-input v-model="form.city" size="large" placeholder="例如：武汉市" />
        </el-form-item>
        <el-form-item label="驾校简称" prop="shortName">
          <el-input v-model="form.shortName" size="large" placeholder="例如：南湖驾校" />
        </el-form-item>
      </div>
      <el-form-item label="驾校全称" prop="name">
        <el-input v-model="form.name" size="large" placeholder="与营业执照相同" />
      </el-form-item>
      <el-form-item label="经营许可证号 / 统一社会信用代码" prop="licenseNo">
        <el-input
          v-model="form.licenseNo"
          data-testid="school-register-licenseNo"
          size="large"
          placeholder="请输入 6–64 位经营许可证号或统一社会信用代码"
        />
      </el-form-item>
      <div class="two-col">
        <el-form-item label="联系电话（可选）" prop="contactPhone">
          <el-input
            v-model="form.contactPhone"
            data-testid="school-register-contactPhone"
            size="large"
            placeholder="手机或座机号"
          />
        </el-form-item>
        <el-form-item label="联系邮箱（可选）" prop="email">
          <el-input
            v-model="form.email"
            data-testid="school-register-email"
            size="large"
            type="email"
            placeholder="用于审核通知与找回密码"
            autocomplete="email"
          />
        </el-form-item>
      </div>
      <div class="two-col">
        <el-form-item label="管理员账号" prop="username">
          <el-input v-model="form.username" size="large" placeholder="请输入登录用户名" autocomplete="username" />
        </el-form-item>
        <el-form-item label="管理员密码" prop="password">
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
      <el-form-item label="营业执照 / 办学许可证照片（可选，支持智能识别自动填表）">
        <OcrRecognizeAction
          doc-type="BUSINESS_LICENSE"
          onboarding
          :file-id="qualificationUpload.fileId"
          :bind-token="qualificationUpload.bindToken"
          :preview-url="qualificationUpload.previewUrl"
          upload-label="上传营业执照照片"
          label="智能识别自动填表"
          hint="支持 JPG/PNG/WEBP，不超过 5 MB，仅用于平台入驻审核"
          test-id-prefix="school-license"
          upload-test-id-prefix="school-license-upload"
          @uploaded="handleQualificationUploaded"
          @cleared="clearQualificationUpload"
          @recognized="handleQualificationRecognized"
        />
      </el-form-item>
      <el-form-item class="submit-item">
        <el-button type="primary" size="large" native-type="submit" class="submit-btn" :loading="loading">
          提交入驻申请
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
        <router-link to="/register/coach">教练注册</router-link>
        <span class="sep" aria-hidden="true">·</span>
        <router-link to="/">返回首页</router-link>
      </nav>
    </template>
  </AuthSplitLayout>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Eye, EyeOff } from 'lucide-vue-next'
import AuthSplitLayout from '@/components/auth/AuthSplitLayout.vue'
import OcrRecognizeAction from '@/components/common/OcrRecognizeAction.vue'
import { login, registerSchool } from '@/api/auth'
import { isHandledApiError } from '@/api/request'
import { useUserStore } from '@/stores/user'
import { defaultWorkspacePath } from '@/router'

const router = useRouter()
const store = useUserStore()
const formRef = ref()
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
  if (fields.companyName?.value) {
    form.name = fields.companyName.value
  }
  if (fields.creditCode?.value) {
    form.licenseNo = fields.creditCode.value
  }
  if (ocrRes?.hasLowConfidence) {
    ElMessage.warning('识别完成，部分标黄字段置信度较低，请人工核对后再提交')
  } else {
    ElMessage.success('已智能识别营业执照并回填，请核对后提交')
  }
}

const form = reactive({
  city: '',
  name: '',
  shortName: '',
  licenseNo: '',
  contactPhone: '',
  email: '',
  username: '',
  password: '',
})
const rules = {
  city: [{ required: true, message: '请输入所属城市', trigger: 'blur' }],
  name: [{ required: true, message: '请输入驾校全称', trigger: 'blur' }],
  shortName: [{ required: true, message: '请输入驾校简称', trigger: 'blur' }],
  licenseNo: [
    { required: true, message: '请输入经营许可证号或统一社会信用代码', trigger: 'blur' },
    { min: 6, max: 64, message: '长度需在 6 到 64 位之间', trigger: 'blur' },
  ],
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
  username: [{ required: true, message: '请输入管理员账号', trigger: 'blur' }],
  password: [{ required: true, message: '请输入管理员密码', trigger: 'blur' }],
}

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
      city: form.city.trim(),
      name: form.name.trim(),
      shortName: form.shortName.trim(),
      licenseNo: form.licenseNo.trim(),
      username: form.username.trim(),
      password: form.password,
    }
    if (form.contactPhone.trim()) payload.contactPhone = form.contactPhone.trim()
    if (form.email.trim()) payload.email = form.email.trim()
    if (qualificationUpload.fileId && qualificationUpload.bindToken) {
      payload.licenseAttachmentFileId = qualificationUpload.fileId
      payload.licenseAttachmentBindToken = qualificationUpload.bindToken
    }
    if (qualificationUpload.ocrTaskId) {
      payload.ocrTaskId = qualificationUpload.ocrTaskId
    }

    const regRes = await registerSchool(payload)
    if (regRes?.pendingReview === true) {
      pendingNotice.value = regRes.message || '驾校入驻申请已提交，请等待平台管理员审核通过后登录'
      ElMessage.success('入驻申请已提交，等待平台管理员审核')
      return
    }
    try {
      const res = await login({ username: payload.username, password: payload.password })
      if (res?.token && res?.user) {
        if (res.refreshToken !== undefined) {
          store.setAuth(res.token, res.user, res.refreshToken)
        } else {
          store.setAuth(res.token, res.user)
        }
        ElMessage.success('入驻并登录成功')
        router.push(defaultWorkspacePath(res.user?.roleCode))
        return
      }
    } catch {
      // fallback to login page
    }
    ElMessage.success('入驻成功，请使用管理员账号登录工作台')
    router.push({ path: '/login', query: { username: payload.username } })
  } catch (err) {
    if (!isHandledApiError(err)) {
      ElMessage.error(err?.message || '入驻提交失败，请稍后重试')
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
  margin-bottom: 12px;
}

.register-form :deep(.el-form-item__label) {
  color: #334155;
  font-size: 13px;
  font-weight: 600;
  padding-bottom: 4px;
}

.register-form :deep(.el-input__wrapper) {
  border-radius: 10px;
  box-shadow: 0 0 0 1px #cbd5e1 inset;
}

.register-form :deep(.el-input__wrapper.is-focus) {
  box-shadow: 0 0 0 1.5px #2563eb inset;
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
  font-size: 17px;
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
  flex: none;
}

.pending-meta dd {
  margin: 0;
  color: #0f172a;
  font-weight: 600;
  text-align: right;
  word-break: break-all;
}

.pending-meta dd.mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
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
