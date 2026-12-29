<template>
  <AuthSplitLayout
    title="学员注册"
    subtitle="注册后自动登录，立即保存错题本、模拟成绩并完成在线选校报名"
    heading-id="register-student-heading"
    showcase-title="30 秒开启你的 AI 驾考伴学之旅"
  >
    <el-form :model="form" :rules="rules" ref="formRef" label-position="top" class="register-form" @submit.prevent="submit">
      <el-form-item label="用户名" prop="username">
        <el-input v-model="form.username" size="large" placeholder="请输入登录用户名" autocomplete="username" />
      </el-form-item>
      <el-form-item label="登录密码" prop="password">
        <el-input
          v-model="form.password"
          size="large"
          :type="passwordVisible ? 'text' : 'password'"
          placeholder="请设置登录密码（至少 6 位，建议 8 位含字母数字）"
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
      <el-form-item label="绑定邮箱（可选，用于找回密码）" prop="email">
        <el-input
          v-model="form.email"
          data-testid="student-register-email"
          size="large"
          type="email"
          placeholder="例如：123456@qq.com（选填）"
          autocomplete="email"
        />
      </el-form-item>
      <el-form-item class="submit-item">
        <el-button type="primary" size="large" native-type="submit" class="submit-btn" :loading="loading">
          立即注册并登录
        </el-button>
      </el-form-item>
    </el-form>

    <template #footer>
      <span class="footer-label">已有账号或其他角色？</span>
      <nav class="links" aria-label="登录与切换注册入口">
        <button type="button" class="link-btn primary" @click="goLogin">返回登录</button>
        <span class="sep" aria-hidden="true">·</span>
        <router-link to="/register/coach">教练注册</router-link>
        <span class="sep" aria-hidden="true">·</span>
        <router-link to="/register/school">驾校入驻</router-link>
        <span class="sep" aria-hidden="true">·</span>
        <router-link to="/">返回首页</router-link>
      </nav>
    </template>
  </AuthSplitLayout>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Eye, EyeOff } from 'lucide-vue-next'
import AuthSplitLayout from '@/components/auth/AuthSplitLayout.vue'
import { login, registerStudent } from '@/api/auth'
import { chatClaimGuest } from '@/api/chat'
import { isHandledApiError } from '@/api/request'
import { clearGuestIdentity, loadGuestIdentity } from '@/features/chat/guestChatIdentity'
import { useUserStore } from '@/stores/user'
import { defaultWorkspacePath } from '@/router'

const route = useRoute()
const router = useRouter()
const store = useUserStore()
const formRef = ref()
const loading = ref(false)
const passwordVisible = ref(false)

const form = reactive({
  username: '',
  password: '',
  email: '',
})
const rules = {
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

function buildPostAuthTarget() {
  const enrollSchoolId = route?.query?.enrollSchoolId
  if (enrollSchoolId) {
    return `/?scroll=enroll&enrollSchoolId=${encodeURIComponent(String(enrollSchoolId))}`
  }
  return ''
}

function buildLoginRoute(withUsername = false) {
  const query = {}
  const target = buildPostAuthTarget()
  if (target) query.redirect = target
  if (withUsername && form.username.trim()) query.username = form.username.trim()
  return Object.keys(query).length ? { path: '/login', query } : '/login'
}

function goLogin() {
  router.push(buildLoginRoute(false))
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
      username: form.username,
      password: form.password,
    }
    if (form.email.trim()) {
      payload.email = form.email.trim()
    }
    await registerStudent(payload)
    try {
      const res = await login({ username: form.username, password: form.password })
      if (res?.token && res?.user) {
        if (res.refreshToken !== undefined) {
          store.setAuth(res.token, res.user, res.refreshToken)
        } else {
          store.setAuth(res.token, res.user)
        }
        const savedGuest = loadGuestIdentity()
        if (savedGuest?.guestToken) {
          clearGuestIdentity()
          try {
            await chatClaimGuest(savedGuest.guestToken)
          } catch {
            // ignore expired or already-claimed guest sessions silently
          }
        }
        ElMessage.success('注册并登录成功')
        const target = buildPostAuthTarget() || defaultWorkspacePath(res.user?.roleCode)
        router.push(target)
        return
      }
    } catch {
      // fallback to login page with username prefilled
    }
    ElMessage.success('注册成功，请登录')
    router.push(buildLoginRoute(true))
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

.links a,
.link-btn {
  padding: 2px 5px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: #334155;
  font: inherit;
  font-weight: 600;
  cursor: pointer;
  text-decoration: none;
  transition: color 160ms ease, background-color 160ms ease;
}

.links a:hover,
.link-btn:hover {
  background: #eff6ff;
  color: #2563eb;
}

.link-btn.primary {
  color: #2563eb;
}

.sep {
  margin: 0 2px;
  color: #cbd5e1;
}
</style>
