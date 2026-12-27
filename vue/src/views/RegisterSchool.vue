<template>
  <AuthSplitLayout
    title="驾校入驻"
    subtitle="请如实填写与营业执照一致的驾校全称，审核与公示均以该名称为准"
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
    <el-form :model="form" :rules="rules" ref="formRef" label-position="top" class="register-form" @submit.prevent="submit">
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
      <el-form-item class="submit-item">
        <el-button type="primary" size="large" native-type="submit" class="submit-btn" :loading="loading">
          提交入驻并登录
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
import { login, registerSchool } from '@/api/auth'
import { isHandledApiError } from '@/api/request'
import { useUserStore } from '@/stores/user'
import { defaultWorkspacePath } from '@/router'

const router = useRouter()
const store = useUserStore()
const formRef = ref()
const loading = ref(false)
const passwordVisible = ref(false)

const form = reactive({
  city: '',
  name: '',
  shortName: '',
  username: '',
  password: '',
})
const rules = {
  city: [{ required: true, message: '请输入所属城市', trigger: 'blur' }],
  name: [{ required: true, message: '请输入驾校全称', trigger: 'blur' }],
  shortName: [{ required: true, message: '请输入驾校简称', trigger: 'blur' }],
  username: [{ required: true, message: '请输入管理员账号', trigger: 'blur' }],
  password: [{ required: true, message: '请输入管理员密码', trigger: 'blur' }],
}

async function submit() {
  if (loading.value) return
  try {
    await formRef.value?.validate()
  } catch {
    return
  }
  loading.value = true
  try {
    await registerSchool(form)
    try {
      const res = await login({ username: form.username, password: form.password })
      if (res?.token && res?.user) {
        store.setAuth(res.token, res.user)
        ElMessage.success('入驻并登录成功')
        router.push(defaultWorkspacePath(res.user?.roleCode))
        return
      }
    } catch {
      // fallback to login page
    }
    ElMessage.success('入驻成功，请使用管理员账号登录工作台')
    router.push({ path: '/login', query: { username: form.username.trim() } })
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
  margin-bottom: 14px;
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
