<template>
  <div class="login-page">
    <div class="login-shell">
      <section class="login-showcase" aria-label="驾考直通车核心特色">
        <img
          v-if="!heroImageFailed"
          class="showcase-bg-img"
          :src="heroImage"
          alt=""
          aria-hidden="true"
          @error="heroImageFailed = true"
        />
        <div class="showcase-veil" aria-hidden="true"></div>

        <div class="showcase-content">
          <div class="showcase-brand">
            <span class="brand-badge" aria-hidden="true">
              <BrandMark :size="22" variant="mono" />
            </span>
            <div class="brand-text">
              <span class="brand-name">驾考直通车</span>
              <span class="brand-tag">科一至科四 · 一站拿证</span>
            </div>
          </div>

          <div class="showcase-copy">
            <h1 class="showcase-title">AI 伴学，<br />让拿证每一步都有数</h1>
            <ul class="showcase-points">
              <li>
                <span class="point-icon" aria-hidden="true"><MessageSquareText class="icon-svg" /></span>
                <span>公开驾校收费、评分口碑与交规难题实时问答</span>
              </li>
              <li>
                <span class="point-icon" aria-hidden="true"><ClipboardCheck class="icon-svg" /></span>
                <span>科一/科四模拟刷题、错题沉淀与薄弱章节复盘</span>
              </li>
              <li>
                <span class="point-icon" aria-hidden="true"><Layers class="icon-svg" /></span>
                <span>学员、教练、驾校三端智能工作台无缝协同</span>
              </li>
            </ul>
          </div>

          <div class="preview-card" aria-label="AI 问答示例">
            <div class="preview-question">高速能见度低于 100 米，车速和车距怎么记？</div>
            <div class="preview-answer">
              <span class="preview-ai-tag">AI</span>
              <div class="preview-answer-body">
                <p>记住口诀 <strong>「261、145、520」</strong>：能见度低于 100 米时，车速不超过 <strong>40 km/h</strong>、车距保持 <strong>50 米以上</strong>，并开启雾灯、近光灯、示廓灯、前后位灯及危险报警闪光灯。</p>
                <span class="preview-source">能力示例：科一/科四交规解析</span>
              </div>
            </div>
          </div>
        </div>
      </section>

      <section class="login-auth" aria-labelledby="login-heading">
        <div class="auth-inner">
          <div class="mobile-brand">
            <span class="brand-badge brand-badge--sm" aria-hidden="true">
              <BrandMark :size="18" variant="mono" />
            </span>
            <span>驾考直通车</span>
          </div>

          <div class="auth-header">
            <h2 id="login-heading">欢迎登录</h2>
            <p class="sub">登录驾考直通车，同步对话历史、错题本与专属工作台</p>
          </div>

          <div
            v-if="lockoutMessage"
            data-testid="login-lockout-banner"
            role="alert"
            class="lockout-banner"
          >
            <strong>账号已临时保护锁定</strong>
            <p>{{ lockoutMessage }}</p>
          </div>

          <el-form :model="form" :rules="rules" ref="formRef" label-width="0" class="login-form" @submit.prevent="onSubmit">
            <div class="field-group">
              <label class="field-label" for="login-username">用户名</label>
              <el-form-item prop="username">
                <el-input
                  id="login-username"
                  v-model="form.username"
                  size="large"
                  placeholder="请输入用户名"
                  autocomplete="username"
                  prefix-icon="User"
                />
              </el-form-item>
            </div>

            <div class="field-group">
              <div class="field-label-row">
                <label class="field-label" for="login-password">密码</label>
                <button
                  type="button"
                  data-testid="forgot-password-btn"
                  class="forgot-link"
                  @click="openResetDialog"
                >
                  忘记密码？
                </button>
              </div>
              <el-form-item prop="password">
                <el-input
                  id="login-password"
                  v-model="form.password"
                  size="large"
                  :type="passwordVisible ? 'text' : 'password'"
                  placeholder="请输入密码"
                  autocomplete="current-password"
                  prefix-icon="Lock"
                >
                  <template #suffix>
                    <button
                      type="button"
                      class="pwd-toggle-btn"
                      data-testid="login-password-toggle"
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

            <div v-if="captchaRequired" class="field-group" data-testid="login-captcha-box">
              <label class="field-label" for="login-captcha">图形验证码</label>
              <div class="captcha-row">
                <el-input
                  id="login-captcha"
                  v-model="form.captchaCode"
                  data-testid="login-captcha-input"
                  size="large"
                  placeholder="请输入验证码结果"
                  autocomplete="off"
                />
                <button
                  type="button"
                  data-testid="login-captcha-refresh"
                  class="captcha-img-btn"
                  :disabled="captchaLoading"
                  title="点击刷新图形验证码"
                  aria-label="刷新图形验证码"
                  @click="refreshLoginCaptcha"
                >
                  <img
                    v-if="captchaSvgUri"
                    :src="captchaSvgUri"
                    alt="图形验证码，点击刷新"
                    class="captcha-img"
                  />
                  <span v-else class="captcha-placeholder">{{ captchaLoading ? '加载中...' : '点击获取' }}</span>
                </button>
              </div>
              <p class="captcha-hint">为保护账号安全，请填写图中计算结果或字符（点击图片可刷新）。</p>
            </div>

            <el-form-item class="submit-item">
              <el-button type="primary" size="large" native-type="submit" class="submit-btn" :loading="loading">
                登录
              </el-button>
            </el-form-item>
          </el-form>

          <div class="auth-footer">
            <span class="footer-label">还没有账号？按身份快速加入</span>
            <nav class="links" aria-label="注册与返回入口">
              <router-link :to="studentRegisterLink" class="register-primary-link">学员注册</router-link>
              <span class="sep" aria-hidden="true">·</span>
              <router-link to="/register/coach">教练注册</router-link>
              <span class="sep" aria-hidden="true">·</span>
              <router-link to="/register/school">驾校入驻</router-link>
              <span class="sep" aria-hidden="true">·</span>
              <router-link to="/" class="home-link">返回首页</router-link>
            </nav>
          </div>
        </div>
      </section>
    </div>

    <p class="login-page-foot">驾考直通车 · 科一至科四 AI 智能伴学与多端协同平台</p>

    <!-- 邮箱验证码找回密码弹窗 -->
    <div
      v-if="resetOpen"
      class="reset-modal-backdrop"
      role="dialog"
      aria-modal="true"
      aria-labelledby="reset-dialog-title"
      data-testid="password-reset-dialog"
      @keydown.esc="closeResetDialog"
    >
      <div class="reset-modal-card">
        <div class="reset-modal-header">
          <div>
            <h3 id="reset-dialog-title">通过绑定邮箱找回密码</h3>
            <p>验证账号与绑定邮箱后，系统将发送 6 位邮箱验证码（5 分钟内有效）。</p>
          </div>
          <button
            type="button"
            class="reset-close-btn"
            aria-label="关闭找回密码弹窗"
            @click="closeResetDialog"
          >
            ✕
          </button>
        </div>

        <div v-if="resetError" data-testid="reset-error" role="alert" class="reset-alert reset-alert--error">
          {{ resetError }}
        </div>
        <div v-if="resetNotice" data-testid="reset-notice" class="reset-alert reset-alert--info">
          {{ resetNotice }}
        </div>

        <form class="reset-form" @submit.prevent="submitPasswordReset">
          <div class="reset-grid">
            <div class="field-group">
              <label class="field-label" for="reset-username">登录账号</label>
              <input
                id="reset-username"
                v-model="resetForm.username"
                data-testid="reset-username"
                type="text"
                class="reset-input"
                placeholder="请输入需要找回的用户名"
                autocomplete="username"
              />
            </div>

            <div class="field-group">
              <label class="field-label" for="reset-email">绑定邮箱</label>
              <input
                id="reset-email"
                v-model="resetForm.email"
                data-testid="reset-email"
                type="email"
                class="reset-input"
                placeholder="例如：123456@qq.com"
                autocomplete="email"
              />
            </div>
          </div>

          <div class="field-group">
            <label class="field-label" for="reset-captcha-input">图形验证码</label>
            <div class="captcha-row">
              <input
                id="reset-captcha-input"
                v-model="resetForm.captchaCode"
                data-testid="reset-captcha-input"
                type="text"
                class="reset-input"
                placeholder="请输入右侧图形验证码"
                autocomplete="off"
              />
              <button
                type="button"
                data-testid="reset-captcha-refresh"
                class="captcha-img-btn"
                :disabled="resetCaptchaLoading"
                title="点击刷新图形验证码"
                aria-label="刷新找回密码图形验证码"
                @click="refreshResetCaptcha"
              >
                <img
                  v-if="resetCaptchaSvgUri"
                  :src="resetCaptchaSvgUri"
                  alt="图形验证码，点击刷新"
                  class="captcha-img"
                />
                <span v-else class="captcha-placeholder">{{ resetCaptchaLoading ? '加载中...' : '点击获取' }}</span>
              </button>
            </div>
          </div>

          <div class="field-group">
            <label class="field-label" for="reset-email-code">邮箱验证码</label>
            <div class="email-code-row">
              <input
                id="reset-email-code"
                v-model="resetForm.code"
                data-testid="reset-email-code"
                type="text"
                maxlength="6"
                class="reset-input"
                placeholder="请输入 6 位数字验证码"
                autocomplete="one-time-code"
              />
              <button
                type="button"
                data-testid="reset-send-code-btn"
                class="send-code-btn"
                :disabled="sendingResetCode || resetCooldown > 0"
                @click="handleSendResetCode"
              >
                {{
                  sendingResetCode
                    ? '发送中...'
                    : resetCooldown > 0
                      ? `${resetCooldown}s 后重发`
                      : '获取邮箱验证码'
                }}
              </button>
            </div>
          </div>

          <div class="reset-grid">
            <div class="field-group">
              <label class="field-label" for="reset-new-password">新密码</label>
              <input
                id="reset-new-password"
                v-model="resetForm.newPassword"
                data-testid="reset-new-password"
                type="password"
                class="reset-input"
                placeholder="至少 8 位，需含字母和数字"
                autocomplete="new-password"
              />
            </div>

            <div class="field-group">
              <label class="field-label" for="reset-confirm-password">确认新密码</label>
              <input
                id="reset-confirm-password"
                v-model="resetForm.confirmPassword"
                data-testid="reset-confirm-password"
                type="password"
                class="reset-input"
                placeholder="请再次输入新密码"
                autocomplete="new-password"
              />
            </div>
          </div>

          <p class="reset-tip">
            提示：如账号尚未绑定邮箱，请先登录后在工作台左下角「个人资料」中绑定，或联系所属驾校 / 平台管理员协助重置。
          </p>

          <div class="reset-modal-actions">
            <button type="button" class="reset-btn-secondary" :disabled="resetSubmitting" @click="closeResetDialog">
              取消
            </button>
            <button
              type="submit"
              data-testid="reset-submit-btn"
              class="reset-btn-primary"
              :disabled="resetSubmitting"
            >
              {{ resetSubmitting ? '重置中...' : '确认重置密码' }}
            </button>
          </div>
        </form>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ClipboardCheck, Eye, EyeOff, Layers, MessageSquareText } from 'lucide-vue-next'
import BrandMark from '@/components/BrandMark.vue'
import heroImage from '@/assets/imgs/home-hero.jpg'
import {
  fetchCaptcha,
  login,
  resetPasswordByEmail,
  sendPasswordResetCode,
} from '@/api/auth'
import { chatClaimGuest } from '@/api/chat'
import { isHandledApiError } from '@/api/request'
import { clearGuestIdentity, loadGuestIdentity } from '@/features/chat/guestChatIdentity'
import { useUserStore } from '@/stores/user'
import { defaultWorkspacePath } from '@/router'

const EMAIL_RE = /^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/

const router = useRouter()
const route = useRoute()
const store = useUserStore()
const formRef = ref()
const loading = ref(false)
const passwordVisible = ref(false)
const heroImageFailed = ref(false)

const captchaRequired = ref(false)
const captchaId = ref('')
const captchaSvgUri = ref('')
const captchaLoading = ref(false)
const lockoutMessage = ref('')

const form = reactive({
  username: typeof route.query?.username === 'string' ? route.query.username : '',
  password: '',
  captchaCode: '',
})

const resetOpen = ref(false)
const resetCaptchaId = ref('')
const resetCaptchaSvgUri = ref('')
const resetCaptchaLoading = ref(false)
const sendingResetCode = ref(false)
const resetSubmitting = ref(false)
const resetCooldown = ref(0)
const resetError = ref('')
const resetNotice = ref('')
let resetTimerId = null

const resetForm = reactive({
  username: '',
  email: '',
  captchaCode: '',
  code: '',
  newPassword: '',
  confirmPassword: '',
})

const studentRegisterLink = computed(() => {
  const redirect = typeof route.query?.redirect === 'string' ? route.query.redirect : ''
  const match = redirect.match(/[?&]enrollSchoolId=(\d+)/)
  if (match?.[1]) {
    return { path: '/register', query: { enrollSchoolId: match[1] } }
  }
  return '/register'
})

const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
}

async function refreshLoginCaptcha() {
  if (captchaLoading.value || typeof fetchCaptcha !== 'function') return
  captchaLoading.value = true
  try {
    const res = await fetchCaptcha({ silentError: true })
    captchaId.value = res?.captchaId || ''
    captchaSvgUri.value = res?.svgDataUri || ''
  } catch {
    captchaId.value = ''
    captchaSvgUri.value = ''
  } finally {
    captchaLoading.value = false
  }
}

async function refreshResetCaptcha() {
  if (resetCaptchaLoading.value || typeof fetchCaptcha !== 'function') return
  resetCaptchaLoading.value = true
  try {
    const res = await fetchCaptcha({ silentError: true })
    resetCaptchaId.value = res?.captchaId || ''
    resetCaptchaSvgUri.value = res?.svgDataUri || ''
  } catch {
    resetCaptchaId.value = ''
    resetCaptchaSvgUri.value = ''
  } finally {
    resetCaptchaLoading.value = false
  }
}

function stopResetCooldown() {
  if (resetTimerId !== null) {
    globalThis.clearInterval(resetTimerId)
    resetTimerId = null
  }
  resetCooldown.value = 0
}

function startResetCooldown(seconds = 60) {
  stopResetCooldown()
  resetCooldown.value = seconds
  resetTimerId = globalThis.setInterval(() => {
    if (resetCooldown.value <= 1) {
      stopResetCooldown()
    } else {
      resetCooldown.value -= 1
    }
  }, 1000)
}

function openResetDialog() {
  resetError.value = ''
  resetNotice.value = ''
  resetForm.username = form.username.trim()
  resetForm.captchaCode = ''
  resetForm.code = ''
  resetForm.newPassword = ''
  resetForm.confirmPassword = ''
  resetOpen.value = true
  void refreshResetCaptcha()
}

function closeResetDialog() {
  if (resetSubmitting.value) return
  resetOpen.value = false
}

async function handleSendResetCode() {
  if (sendingResetCode.value || resetCooldown.value > 0) return
  resetError.value = ''
  resetNotice.value = ''

  const username = resetForm.username.trim()
  const email = resetForm.email.trim()
  const captchaCode = resetForm.captchaCode.trim()
  if (!username) {
    resetError.value = '请先输入登录账号'
    return
  }
  if (!EMAIL_RE.test(email)) {
    resetError.value = '请输入正确的绑定邮箱地址'
    return
  }
  if (!captchaCode || !resetCaptchaId.value) {
    resetError.value = '请先输入图形验证码'
    if (!resetCaptchaId.value) void refreshResetCaptcha()
    return
  }

  sendingResetCode.value = true
  try {
    await sendPasswordResetCode({
      username,
      email,
      captchaId: resetCaptchaId.value,
      captchaCode,
    })
    resetNotice.value = '邮箱验证码已发送，请查收邮件并在 5 分钟内完成重置。'
    ElMessage.success('验证码已发送至绑定邮箱')
    startResetCooldown(60)
  } catch (err) {
    resetError.value = err?.message || '发送邮箱验证码失败，请核对信息后重试'
    resetForm.captchaCode = ''
    void refreshResetCaptcha()
  } finally {
    sendingResetCode.value = false
  }
}

async function submitPasswordReset() {
  if (resetSubmitting.value) return
  resetError.value = ''
  resetNotice.value = ''

  const username = resetForm.username.trim()
  const email = resetForm.email.trim()
  const code = resetForm.code.trim()
  const newPassword = resetForm.newPassword
  if (!username) {
    resetError.value = '请输入登录账号'
    return
  }
  if (!EMAIL_RE.test(email)) {
    resetError.value = '请输入正确的绑定邮箱地址'
    return
  }
  if (!/^\d{6}$/.test(code)) {
    resetError.value = '请输入 6 位数字邮箱验证码'
    return
  }
  if (newPassword.length < 8 || !/[A-Za-z]/.test(newPassword) || !/\d/.test(newPassword)) {
    resetError.value = '新密码至少 8 位，且需同时包含字母和数字'
    return
  }
  if (newPassword !== resetForm.confirmPassword) {
    resetError.value = '两次输入的新密码不一致'
    return
  }

  resetSubmitting.value = true
  try {
    await resetPasswordByEmail({
      username,
      email,
      code,
      newPassword,
    })
    ElMessage.success('密码重置成功，请使用新密码登录')
    form.username = username
    form.password = ''
    lockoutMessage.value = ''
    resetOpen.value = false
    stopResetCooldown()
  } catch (err) {
    resetError.value = err?.message || '密码重置失败，请核对验证码后重试'
  } finally {
    resetSubmitting.value = false
  }
}

async function onSubmit() {
  if (loading.value) return
  loading.value = true
  try {
    try {
      await formRef.value?.validate()
    } catch {
      return
    }
    if (captchaRequired.value && !form.captchaCode.trim()) {
      ElMessage.warning('请输入图形验证码')
      return
    }
    const payload = {
      username: form.username,
      password: form.password,
    }
    if (captchaRequired.value) {
      payload.captchaId = captchaId.value
      payload.captchaCode = form.captchaCode.trim()
    }
    const res = await login(payload)
    lockoutMessage.value = ''
    if (res.refreshToken !== undefined) {
      store.setAuth(res.token, res.user, res.refreshToken)
    } else {
      store.setAuth(res.token, res.user)
    }
    if (res.user?.roleCode === 'STUDENT') {
      const savedGuest = loadGuestIdentity()
      if (savedGuest?.guestToken) {
        clearGuestIdentity()
        try {
          await chatClaimGuest(savedGuest.guestToken)
        } catch {
          // ignore expired or already-claimed guest sessions silently
        }
      }
    }
    ElMessage.success('登录成功')
    const redirect = route.query.redirect || defaultWorkspacePath(res.user?.roleCode)
    router.push(redirect)
  } catch (err) {
    const code = Number(err?.code)
    if (code === 4011) {
      lockoutMessage.value = ''
      captchaRequired.value = true
      form.captchaCode = ''
      await refreshLoginCaptcha()
      if (!isHandledApiError(err)) {
        ElMessage.warning(err?.message || '请完成图形验证码校验')
      }
    } else if (code === 423) {
      lockoutMessage.value = err?.message || '连续登录失败次数过多，账号已临时锁定 15 分钟，请稍后再试'
      if (!isHandledApiError(err)) {
        ElMessage.error(lockoutMessage.value)
      }
    } else {
      lockoutMessage.value = ''
      if (captchaRequired.value) {
        form.captchaCode = ''
        void refreshLoginCaptcha()
      }
      if (!isHandledApiError(err)) {
        ElMessage.error(err?.message || '登录失败，请检查账号和密码')
      }
    }
  } finally {
    loading.value = false
  }
}

onBeforeUnmount(() => {
  stopResetCooldown()
})
</script>

<style scoped>
.login-page {
  --lp-canvas: #e8eff8;
  --lp-surface: #ffffff;
  --lp-surface-soft: #dce7f5;
  --lp-border: #dce4ef;
  --lp-border-strong: #cbd5e1;
  --lp-ink: #0f172a;
  --lp-ink-secondary: #334155;
  --lp-ink-muted: #526074;
  --lp-primary: #2563eb;
  --lp-primary-hover: #1d4ed8;
  --lp-primary-tint: #eff6ff;
  --lp-primary-line: #bfdbfe;
  --el-color-primary: #2563eb;
  --el-color-primary-light-3: #60a5fa;
  --el-color-primary-light-5: #93c5fd;
  --el-color-primary-light-7: #bfdbfe;
  --el-color-primary-light-9: #eff6ff;
  --el-color-primary-dark-2: #1d4ed8;

  position: relative;
  min-block-size: 100dvh;
  display: grid;
  align-content: center;
  justify-items: center;
  gap: 18px;
  padding: clamp(20px, 3vw, 36px) 24px;
  box-sizing: border-box;
  background-color: var(--lp-canvas);
  background-image:
    radial-gradient(62% 58% at 10% 10%, rgba(37, 99, 235, 0.16) 0%, rgba(37, 99, 235, 0) 68%),
    radial-gradient(48% 50% at 88% 16%, rgba(56, 189, 248, 0.14) 0%, rgba(56, 189, 248, 0) 64%),
    radial-gradient(52% 48% at 86% 92%, rgba(245, 158, 11, 0.12) 0%, rgba(245, 158, 11, 0) 66%),
    linear-gradient(145deg, #eef4fc 0%, #e4ecf8 52%, #ecf2fa 100%);
  color: var(--lp-ink);
  overflow: clip;
}

.login-page::before {
  content: '';
  position: absolute;
  inset: 0;
  background-image: radial-gradient(circle, rgba(30, 58, 138, 0.12) 1px, transparent 1px);
  background-size: 24px 24px;
  -webkit-mask-image: radial-gradient(ellipse 88% 82% at 50% 50%, #000 32%, transparent 100%);
  mask-image: radial-gradient(ellipse 88% 82% at 50% 50%, #000 32%, transparent 100%);
  pointer-events: none;
}

.login-shell {
  position: relative;
  z-index: 1;
  display: grid;
  grid-template-columns: minmax(0, 1.14fr) minmax(0, 0.86fr);
  inline-size: min(1100px, 100%);
  min-block-size: 632px;
  border: 1px solid rgba(148, 163, 184, 0.38);
  border-radius: 24px;
  background: var(--lp-surface);
  box-shadow:
    0 1px 2px rgba(15, 23, 42, 0.05),
    0 16px 36px rgba(15, 23, 42, 0.09),
    0 36px 72px -18px rgba(30, 58, 138, 0.18);
  overflow: clip;
}

.login-page-foot {
  position: relative;
  z-index: 1;
  margin: 0;
  color: var(--lp-ink-muted);
  font-size: 12.5px;
  font-weight: 500;
  letter-spacing: 0.01em;
  text-align: center;
}

.login-showcase {
  position: relative;
  display: flex;
  flex-direction: column;
  padding: 38px 40px;
  border-inline-end: 1px solid var(--lp-border);
  background: var(--lp-surface-soft);
  overflow: clip;
}

.showcase-bg-img {
  position: absolute;
  inset: 0;
  inline-size: 100%;
  block-size: 100%;
  object-fit: cover;
  object-position: 64% center;
  opacity: 0.48;
  filter: saturate(0.94) contrast(1.18) brightness(0.97);
  pointer-events: none;
}

.showcase-veil {
  position: absolute;
  inset: 0;
  background:
    linear-gradient(
      115deg,
      rgba(248, 250, 252, 0.80) 0%,
      rgba(241, 246, 255, 0.54) 48%,
      rgba(239, 246, 255, 0.22) 100%
    ),
    linear-gradient(
      180deg,
      rgba(248, 250, 252, 0.30) 0%,
      rgba(248, 250, 252, 0) 42%,
      rgba(241, 245, 249, 0.46) 100%
    );
  pointer-events: none;
}

.showcase-content {
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 24px;
  flex: 1;
}

.showcase-brand {
  display: inline-flex;
  align-items: center;
  gap: 11px;
  inline-size: fit-content;
  padding: 6px 14px 6px 6px;
  border: 1px solid rgba(255, 255, 255, 0.86);
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.80);
  backdrop-filter: blur(8px);
  box-shadow: 0 4px 14px rgba(15, 23, 42, 0.06);
}

.brand-badge {
  display: inline-grid;
  place-items: center;
  inline-size: 38px;
  block-size: 38px;
  border-radius: 10px;
  background: var(--lp-primary);
  color: #ffffff;
  flex: none;
}

.brand-badge--sm {
  inline-size: 30px;
  block-size: 30px;
  border-radius: 8px;
}

.brand-text {
  display: flex;
  flex-direction: column;
  gap: 1px;
  line-height: 1.2;
}

.brand-name {
  color: var(--lp-ink);
  font-size: 16px;
  font-weight: 800;
  letter-spacing: -0.02em;
}

.brand-tag {
  color: var(--lp-ink-muted);
  font-size: 11.5px;
  font-weight: 600;
}

.showcase-title {
  margin: 0;
  color: var(--lp-ink);
  font-size: clamp(24px, 2.2vw, 31px);
  font-weight: 800;
  line-height: 1.28;
  letter-spacing: -0.025em;
  text-shadow: 0 1px 14px rgba(255, 255, 255, 0.82);
}

.showcase-points {
  display: grid;
  gap: 10px;
  margin: 18px 0 0;
  padding: 0;
  list-style: none;
}

.showcase-points li {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 9px 12px;
  border: 1px solid rgba(255, 255, 255, 0.84);
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.78);
  backdrop-filter: blur(8px);
  box-shadow: 0 2px 10px rgba(15, 23, 42, 0.05);
  color: var(--lp-ink);
  font-size: 13.5px;
  font-weight: 600;
  line-height: 1.48;
}

.point-icon {
  display: inline-grid;
  place-items: center;
  inline-size: 28px;
  block-size: 28px;
  border: 1px solid var(--lp-primary-line);
  border-radius: 8px;
  background: var(--lp-primary-tint);
  color: var(--lp-primary);
  flex: none;
}

.icon-svg {
  inline-size: 15px;
  block-size: 15px;
}

.preview-card {
  display: grid;
  gap: 10px;
  padding: 15px 16px;
  border: 1px solid rgba(255, 255, 255, 0.92);
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.93);
  backdrop-filter: blur(12px);
  box-shadow: 0 12px 28px rgba(15, 23, 42, 0.10);
}

.preview-question {
  justify-self: end;
  padding: 7px 12px;
  border: 1px solid var(--lp-primary-line);
  border-radius: 12px 12px 4px 12px;
  background: var(--lp-primary-tint);
  color: var(--lp-ink);
  font-size: 12.5px;
  font-weight: 600;
}

.preview-answer {
  display: flex;
  align-items: flex-start;
  gap: 9px;
}

.preview-ai-tag {
  flex: none;
  padding: 2px 7px;
  border-radius: 6px;
  background: var(--lp-primary-tint);
  color: var(--lp-primary);
  font-size: 11px;
  font-weight: 700;
}

.preview-answer-body {
  display: grid;
  gap: 7px;
  min-inline-size: 0;
}

.preview-answer-body p {
  margin: 0;
  color: var(--lp-ink-secondary);
  font-size: 12.5px;
  line-height: 1.6;
}

.preview-answer-body strong {
  color: var(--lp-ink);
  font-weight: 700;
}

.preview-source {
  display: inline-flex;
  align-items: center;
  width: fit-content;
  padding: 3px 8px;
  border: 1px solid #a7f3d0;
  border-radius: 6px;
  background: #ecfdf5;
  color: #047857;
  font-size: 11px;
  font-weight: 600;
}

.login-auth {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: clamp(32px, 4vw, 48px) clamp(24px, 4vw, 46px);
  background: var(--lp-surface);
}

.auth-inner {
  inline-size: min(100%, 348px);
}

.mobile-brand {
  display: none;
  align-items: center;
  gap: 9px;
  margin-block-end: 20px;
  color: var(--lp-ink);
  font-size: 16px;
  font-weight: 800;
}

.auth-header {
  margin-block-end: 22px;
}

h2 {
  margin: 0;
  color: var(--lp-ink);
  font-size: 24px;
  font-weight: 800;
  letter-spacing: -0.02em;
}

.sub {
  margin: 8px 0 0;
  color: var(--lp-ink-muted);
  font-size: 13px;
  line-height: 1.6;
}

.lockout-banner {
  margin-block-end: 16px;
  padding: 10px 12px;
  border: 1px solid #fca5a5;
  border-radius: 10px;
  background: #fef2f2;
  color: #991b1b;
  font-size: 12.5px;
  line-height: 1.5;
}

.lockout-banner strong {
  display: block;
  margin-block-end: 2px;
  font-size: 13px;
}

.lockout-banner p {
  margin: 0;
}

.login-form {
  display: grid;
  gap: 4px;
}

.field-group {
  display: grid;
  gap: 6px;
}

.field-label-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.field-label {
  color: var(--lp-ink-secondary);
  font-size: 13px;
  font-weight: 600;
}

.forgot-link {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--lp-primary);
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
}

.forgot-link:hover {
  color: var(--lp-primary-hover);
  text-decoration: underline;
}

.captcha-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 128px;
  gap: 8px;
  align-items: stretch;
}

.captcha-img-btn {
  display: grid;
  place-items: center;
  padding: 2px;
  height: 40px;
  border: 1px solid var(--lp-border-strong);
  border-radius: 10px;
  background: #f8fafc;
  overflow: hidden;
  cursor: pointer;
}

.captcha-img-btn:hover {
  border-color: var(--lp-primary);
}

.captcha-img {
  width: 100%;
  height: 100%;
  object-fit: contain;
  display: block;
}

.captcha-placeholder {
  font-size: 12px;
  color: var(--lp-ink-muted);
}

.captcha-hint {
  margin: 0 0 8px;
  color: var(--lp-ink-muted);
  font-size: 11.5px;
}

.login-form :deep(.el-input__wrapper) {
  border-radius: 10px;
  box-shadow: 0 0 0 1px var(--lp-border-strong) inset;
}

.login-form :deep(.el-input__wrapper.is-focus) {
  box-shadow: 0 0 0 1.5px var(--lp-primary) inset;
}

.submit-item {
  margin-block: 8px 0;
}

.submit-btn {
  inline-size: 100%;
  block-size: 44px;
  border-radius: 10px;
  font-size: 14.5px;
  font-weight: 600;
}

.auth-footer {
  margin-block-start: 26px;
  padding-block-start: 20px;
  border-top: 1px solid var(--lp-border);
  text-align: center;
}

.footer-label {
  display: block;
  margin-block-end: 10px;
  color: var(--lp-ink-muted);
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
  padding: 2px 4px;
  border-radius: 6px;
  color: var(--lp-ink-secondary);
  font-weight: 600;
  transition: color 160ms ease, background-color 160ms ease;
}

.links a:hover {
  background: var(--lp-primary-tint);
  color: var(--lp-primary);
}

.links a:focus-visible {
  outline: 2px solid var(--lp-primary);
  outline-offset: 2px;
}

.links .home-link,
.links .register-primary-link {
  color: var(--lp-primary);
}

.pwd-toggle-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 2px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--lp-ink-muted);
  cursor: pointer;
}

.pwd-toggle-btn:hover {
  color: var(--lp-primary);
}

.pwd-toggle-btn:focus-visible {
  outline: 2px solid var(--lp-primary);
  outline-offset: 2px;
}

.pwd-toggle-icon {
  inline-size: 16px;
  block-size: 16px;
}

.sep {
  margin: 0 2px;
  color: var(--lp-border-strong);
}

/* 找回密码弹窗 */
.reset-modal-backdrop {
  position: fixed;
  inset: 0;
  z-index: 1200;
  display: grid;
  place-items: center;
  padding: 20px;
  background: rgba(15, 23, 42, 0.48);
  backdrop-filter: blur(4px);
}

.reset-modal-card {
  width: min(520px, 100%);
  max-height: 90vh;
  overflow-y: auto;
  padding: 24px;
  border: 1px solid var(--lp-border);
  border-radius: 18px;
  background: #ffffff;
  color: var(--lp-ink);
  box-shadow: 0 24px 56px rgba(15, 23, 42, 0.22);
}

.reset-modal-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 16px;
}

.reset-modal-header h3 {
  margin: 0;
  font-size: 18px;
  font-weight: 700;
  color: var(--lp-ink);
}

.reset-modal-header p {
  margin: 4px 0 0;
  font-size: 12.5px;
  color: var(--lp-ink-muted);
  line-height: 1.5;
}

.reset-close-btn {
  display: inline-grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--lp-ink-muted);
  font-size: 14px;
  cursor: pointer;
}

.reset-close-btn:hover {
  background: #f1f5f9;
  color: var(--lp-ink);
}

.reset-alert {
  margin-bottom: 12px;
  padding: 9px 12px;
  border-radius: 10px;
  font-size: 12.5px;
  line-height: 1.5;
}

.reset-alert--error {
  border: 1px solid #fecaca;
  background: #fef2f2;
  color: #b91c1c;
}

.reset-alert--info {
  border: 1px solid #a7f3d0;
  background: #ecfdf5;
  color: #047857;
}

.reset-form {
  display: grid;
  gap: 12px;
}

.reset-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.reset-input {
  width: 100%;
  height: 40px;
  padding: 0 12px;
  border: 1px solid var(--lp-border-strong);
  border-radius: 10px;
  background: #ffffff;
  color: var(--lp-ink);
  font-size: 13.5px;
  box-sizing: border-box;
  outline: none;
}

.reset-input:focus {
  border-color: var(--lp-primary);
  box-shadow: 0 0 0 2px rgba(37, 99, 235, 0.14);
}

.email-code-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 136px;
  gap: 8px;
}

.send-code-btn {
  height: 40px;
  padding: 0 12px;
  border: 1px solid var(--lp-primary-line);
  border-radius: 10px;
  background: var(--lp-primary-tint);
  color: var(--lp-primary);
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  white-space: nowrap;
}

.send-code-btn:hover:not(:disabled) {
  background: #dbeafe;
}

.send-code-btn:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.reset-tip {
  margin: 0;
  padding: 8px 10px;
  border-radius: 8px;
  background: #f8fafc;
  color: var(--lp-ink-muted);
  font-size: 12px;
  line-height: 1.5;
}

.reset-modal-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 4px;
}

.reset-btn-secondary,
.reset-btn-primary {
  height: 38px;
  padding: 0 16px;
  border-radius: 10px;
  font-size: 13.5px;
  font-weight: 600;
  cursor: pointer;
}

.reset-btn-secondary {
  border: 1px solid var(--lp-border-strong);
  background: #ffffff;
  color: var(--lp-ink-secondary);
}

.reset-btn-primary {
  border: 0;
  background: var(--lp-primary);
  color: #ffffff;
}

.reset-btn-primary:hover:not(:disabled) {
  background: var(--lp-primary-hover);
}

.reset-btn-primary:disabled,
.reset-btn-secondary:disabled {
  opacity: 0.65;
  cursor: not-allowed;
}

@media (max-width: 960px) {
  .login-page {
    padding: 16px;
  }

  .login-shell {
    grid-template-columns: 1fr;
    inline-size: min(440px, 100%);
    min-block-size: auto;
    border-radius: 18px;
  }

  .login-showcase {
    display: none;
  }

  .mobile-brand {
    display: inline-flex;
  }
}

@media (max-width: 520px) {
  .reset-grid {
    grid-template-columns: 1fr;
  }
}

@media (forced-colors: active) {
  .login-page::before,
  .showcase-veil {
    display: none;
  }

  .login-shell,
  .showcase-brand,
  .showcase-points li,
  .preview-card {
    border: 1px solid CanvasText;
    background: Canvas;
    color: CanvasText;
  }
}

@media (prefers-reduced-motion: reduce) {
  .links a {
    transition: none;
  }
}
</style>
