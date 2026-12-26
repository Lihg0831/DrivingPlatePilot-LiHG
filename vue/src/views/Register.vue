<template>
  <div class="page">
    <el-card class="card">
      <h2>学员注册</h2>
      <p class="hint">注册后可在首页选择驾校与教练完成报名。</p>
      <el-form :model="form" :rules="rules" ref="formRef" :label-position="labelPosition" label-width="90px" @submit.prevent="submit">
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" placeholder="请输入登录用户名" autocomplete="username" />
        </el-form-item>
        <el-form-item label="密码" prop="password">
          <el-input v-model="form.password" type="password" show-password placeholder="请设置登录密码" autocomplete="new-password" />
        </el-form-item>
        <el-form-item class="actions-item">
          <div class="action-row">
            <el-button type="primary" native-type="submit" :loading="loading">注册</el-button>
            <el-button @click="goLogin">返回登录</el-button>
            <el-button @click="$router.push('/')">返回首页</el-button>
          </div>
          <div class="switch-links">
            <router-link to="/register/coach">教练注册</router-link>
            <span class="sep">|</span>
            <router-link to="/register/school">驾校入驻</router-link>
          </div>
        </el-form-item>
      </el-form>
    </el-card>
  </div>
</template>

<script setup>
import { onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { registerStudent } from '@/api/auth'
import { isHandledApiError } from '@/api/request'

const route = useRoute()
const router = useRouter()
const formRef = ref()
const loading = ref(false)
const labelPosition = ref(typeof window !== 'undefined' && window.innerWidth < 480 ? 'top' : 'right')
function syncLabelPosition() {
  if (typeof window !== 'undefined') {
    labelPosition.value = window.innerWidth < 480 ? 'top' : 'right'
  }
}
onMounted(() => window.addEventListener('resize', syncLabelPosition, { passive: true }))
onBeforeUnmount(() => window.removeEventListener('resize', syncLabelPosition))

const form = reactive({
  username: '',
  password: '',
})
const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
}

function buildLoginRoute() {
  const enrollSchoolId = route?.query?.enrollSchoolId
  if (enrollSchoolId) {
    return {
      path: '/login',
      query: { redirect: `/?scroll=enroll&enrollSchoolId=${encodeURIComponent(String(enrollSchoolId))}` },
    }
  }
  return '/login'
}

function goLogin() {
  router.push(buildLoginRoute())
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
    await registerStudent(form)
    ElMessage.success('注册成功，请登录')
    router.push(buildLoginRoute())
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
.page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  box-sizing: border-box;
  background: #f6f4ee;
}
.card {
  width: min(100%, 480px);
}
h2 {
  text-align: center;
  margin-bottom: 8px;
}
.hint {
  text-align: center;
  color: #62716a;
  font-size: 13px;
  margin-bottom: 20px;
}
.action-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.switch-links {
  margin-top: 10px;
  font-size: 13px;
}
.sep {
  margin: 0 8px;
  color: #dcdfe6;
}
</style>
