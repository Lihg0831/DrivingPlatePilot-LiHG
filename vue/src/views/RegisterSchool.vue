<template>
  <div class="page">
    <el-card class="card">
      <h2>驾校入驻</h2>
      <p class="hint">请如实填写与营业执照一致的驾校全称，审核与展示均以该名称为准。</p>
      <el-form :model="form" :rules="rules" ref="formRef" :label-position="labelPosition" label-width="110px" @submit.prevent="submit">
        <el-form-item label="所属城市" prop="city">
          <el-input v-model="form.city" placeholder="例如：武汉市" />
        </el-form-item>
        <el-form-item label="驾校全称" prop="name">
          <el-input v-model="form.name" placeholder="与营业执照相同" />
        </el-form-item>
        <el-form-item label="驾校简称" prop="shortName">
          <el-input v-model="form.shortName" placeholder="例如：南湖驾校" />
        </el-form-item>
        <el-form-item label="管理员账号" prop="username">
          <el-input v-model="form.username" placeholder="请输入登录用户名" autocomplete="username" />
        </el-form-item>
        <el-form-item label="管理员密码" prop="password">
          <el-input v-model="form.password" type="password" show-password placeholder="请设置登录密码" autocomplete="new-password" />
        </el-form-item>
        <el-form-item>
          <div class="action-row">
            <el-button type="primary" native-type="submit" :loading="loading">提交入驻</el-button>
            <el-button @click="$router.push('/login')">返回登录</el-button>
            <el-button @click="$router.push('/')">返回首页</el-button>
          </div>
          <div class="switch-links">
            <router-link to="/register">学员注册</router-link>
            <span class="sep">|</span>
            <router-link to="/register/coach">教练注册</router-link>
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
import { registerSchool } from '@/api/auth'
import { isHandledApiError } from '@/api/request'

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
    ElMessage.success('入驻成功，请使用管理员账号登录工作台')
    router.push('/login')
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
  width: min(100%, 520px);
}
h2 {
  text-align: center;
  margin-bottom: 12px;
}
.hint {
  font-size: 13px;
  color: #62716a;
  margin: 0 0 20px;
  text-align: center;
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
