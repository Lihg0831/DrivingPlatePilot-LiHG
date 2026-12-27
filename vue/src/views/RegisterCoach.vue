<template>
  <AuthSplitLayout
    title="教练注册"
    subtitle="选择所属驾校创建教练账号，启用 AI 带教备课、评语扩写与师生协同"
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
    <el-form :model="form" :rules="rules" ref="formRef" label-position="top" class="register-form" @submit.prevent="submit">
      <el-form-item label="所属驾校" prop="schoolId">
        <el-select v-model="form.schoolId" size="large" placeholder="请选择所属驾校" filterable style="width: 100%">
          <el-option v-for="s in schools" :key="s.id" :label="s.name" :value="s.id" />
        </el-select>
      </el-form-item>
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
      <el-form-item class="submit-item">
        <el-button type="primary" size="large" native-type="submit" class="submit-btn" :loading="loading">
          立即注册并登录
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
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Eye, EyeOff } from 'lucide-vue-next'
import AuthSplitLayout from '@/components/auth/AuthSplitLayout.vue'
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

const form = reactive({
  schoolId: null,
  username: '',
  password: '',
})
const rules = {
  schoolId: [{ required: true, message: '请选择所属驾校', trigger: 'change' }],
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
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
  try {
    await formRef.value?.validate()
  } catch {
    return
  }
  loading.value = true
  try {
    await registerCoach(form)
    try {
      const res = await login({ username: form.username, password: form.password })
      if (res?.token && res?.user) {
        store.setAuth(res.token, res.user)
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
</style>
