<template>
  <div class="page">
    <el-card class="card">
      <h2>教练注册</h2>
      <p class="hint">选择所属驾校并创建教练账号，登录后可管理名下学员与排班。</p>
      <el-form :model="form" :rules="rules" ref="formRef" :label-position="labelPosition" label-width="100px" @submit.prevent="submit">
        <el-form-item label="所属驾校" prop="schoolId">
          <el-select v-model="form.schoolId" placeholder="请选择所属驾校" filterable style="width: 100%">
            <el-option v-for="s in schools" :key="s.id" :label="s.name" :value="s.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" placeholder="请输入登录用户名" autocomplete="username" />
        </el-form-item>
        <el-form-item label="密码" prop="password">
          <el-input v-model="form.password" type="password" show-password placeholder="请设置登录密码" autocomplete="new-password" />
        </el-form-item>
        <el-form-item>
          <div class="action-row">
            <el-button type="primary" native-type="submit" :loading="loading">注册</el-button>
            <el-button @click="$router.push('/login')">返回登录</el-button>
            <el-button @click="$router.push('/')">返回首页</el-button>
          </div>
          <div class="switch-links">
            <router-link to="/register">学员注册</router-link>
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
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { schoolsPublic } from '@/api/biz'
import { registerCoach } from '@/api/auth'
import { isHandledApiError } from '@/api/request'

const router = useRouter()
const formRef = ref()
const schools = ref([])
const loading = ref(false)
const labelPosition = ref(typeof window !== 'undefined' && window.innerWidth < 480 ? 'top' : 'right')
function syncLabelPosition() {
  if (typeof window !== 'undefined') {
    labelPosition.value = window.innerWidth < 480 ? 'top' : 'right'
  }
}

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
  window.addEventListener('resize', syncLabelPosition, { passive: true })
  try {
    schools.value = await schoolsPublic()
  } catch (err) {
    if (!isHandledApiError(err)) {
      ElMessage.error(err?.message || '驾校列表加载失败，请刷新重试')
    }
  }
})
onBeforeUnmount(() => window.removeEventListener('resize', syncLabelPosition))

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
    ElMessage.success('注册成功，请登录')
    router.push('/login')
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
