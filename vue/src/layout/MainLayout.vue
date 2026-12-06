<template>
  <el-container class="layout-root" @keydown.esc="handleNavEscape">
    <el-aside
      id="workspace-navigation"
      width="232px"
      class="aside"
      :class="{ 'is-open': navOpen }"
      :inert="mobileNavHidden ? '' : undefined"
      :aria-hidden="mobileNavHidden ? 'true' : undefined"
    >
      <div class="brand" @click="$router.push('/')" title="返回首页">
        <span class="brand-mark" aria-hidden="true"><BrandMark :size="20" /></span>
        <span class="brand-text">驾考一点通</span>
        <el-tooltip content="关闭导航" placement="right">
          <el-button
            ref="navCloseRef"
            class="mobile-nav-close"
            text
            circle
            aria-label="关闭工作台导航"
            @click.stop="closeNav"
          >
            <el-icon><Close /></el-icon>
          </el-button>
        </el-tooltip>
      </div>
      <el-menu
        class="side-menu"
        :default-active="active"
        router
        :background-color="'transparent'"
        text-color="#cbd5e1"
        active-text-color="#38bdf8"
      >
        <template v-for="item in menus" :key="item.path">
          <el-menu-item v-if="visible(item)" :index="item.path">
            <span>{{ item.title }}</span>
          </el-menu-item>
        </template>
      </el-menu>
      <div class="aside-foot">工作台</div>
    </el-aside>
    <button
      v-if="navOpen"
      type="button"
      class="mobile-nav-overlay"
      aria-label="关闭工作台导航"
      @click="closeNav"
    />
    <el-container class="right-col">
      <el-header class="header" height="56px">
        <div class="header-leading">
          <el-tooltip :content="navOpen ? '关闭导航' : '打开导航'" placement="bottom">
            <el-button
              ref="navToggleRef"
              class="mobile-nav-toggle"
              text
              circle
              data-testid="mobile-nav-toggle"
              :aria-label="navOpen ? '关闭工作台导航' : '打开工作台导航'"
              :aria-expanded="navOpen"
              aria-controls="workspace-navigation"
              @click="toggleNav"
            >
              <el-icon><Menu /></el-icon>
            </el-button>
          </el-tooltip>
          <div class="header-title">{{ currentTitle }}</div>
        </div>
        <div class="header-right">
          <el-button type="primary" link @click="$router.push('/')">门户首页</el-button>
          <el-divider direction="vertical" />
          <span class="nick">{{ user?.nickname }}（{{ roleLabel(user?.roleCode) }}）</span>
          <el-divider direction="vertical" />
          <el-button type="primary" link @click="logout">退出</el-button>
        </div>
      </el-header>
      <el-main class="main">
        <div class="main-inner">
          <router-view />
        </div>
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Close, Menu } from '@element-plus/icons-vue'
import { useRoute, useRouter } from 'vue-router'
import BrandMark from '@/components/BrandMark.vue'
import { appChildRoutes } from '@/router/routes'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const store = useUserStore()
const user = computed(() => store.user)
const navOpen = ref(false)
const navToggleRef = ref(null)
const navCloseRef = ref(null)
const mobileQuery = window.matchMedia('(max-width: 900px)')
const isMobile = ref(mobileQuery.matches)
const mobileNavHidden = computed(() => isMobile.value && !navOpen.value)

const agentModelRoute = appChildRoutes.find((item) => item.name === 'AgentModelSettings')
const agentModelMenu = agentModelRoute
  ? [{
      path: `/app/${agentModelRoute.path}`,
      title: agentModelRoute.meta?.title || 'Agent 模型配置',
      roles: agentModelRoute.meta?.roles || [],
    }]
  : []

const menus = [
  { path: '/app/dashboard', title: '数据看板', roles: ['ADMIN', 'SCHOOL'] },
  { path: '/app/schools', title: '驾校管理', roles: ['ADMIN'] },
  { path: '/app/users', title: '账号管理', roles: ['ADMIN', 'SCHOOL'] },
  { path: '/app/questions', title: '题库管理', roles: ['ADMIN'] },
  { path: '/app/knowledge-base', title: 'AI知识库', roles: ['ADMIN'] },
  ...agentModelMenu,
  { path: '/app/intelligent-assistant', title: '智能助手', roles: ['ADMIN', 'SCHOOL', 'COACH'] },
  { path: '/app/enrollments', title: '招生管理', roles: ['ADMIN', 'SCHOOL'] },
  { path: '/app/my-students', title: '我的学员', roles: ['COACH'] },
  { path: '/app/my-driving', title: '我的学车', roles: ['STUDENT'] },
  { path: '/app/appointments', title: '练车预约', roles: ['ADMIN', 'SCHOOL', 'COACH', 'STUDENT'] },
  { path: '/app/trainings', title: '培训签到', roles: ['ADMIN', 'SCHOOL', 'COACH', 'STUDENT'] },
  { path: '/app/venues', title: '考场与线路', roles: ['ADMIN', 'SCHOOL', 'COACH', 'STUDENT'] },
  { path: '/app/exam-reg', title: '考场报考', roles: ['ADMIN', 'SCHOOL', 'COACH', 'STUDENT'] },
  { path: '/app/mock-exam', title: '模拟考试', roles: ['STUDENT'] },
  { path: '/app/mock-records', title: '考试记录', roles: ['STUDENT', 'COACH'] },
  { path: '/app/wrong-book', title: '错题本', roles: ['STUDENT'] },
  { path: '/app/reports', title: '报表导出', roles: ['ADMIN', 'SCHOOL'] },
]

function visible(item) {
  return item.roles.includes(store.user?.roleCode)
}

const active = computed(() => route.path)
const currentTitle = computed(() => route.meta.title || '')

function focusControl(control) {
  const element = control.value?.$el || control.value
  element?.focus?.()
}

async function openNav() {
  navOpen.value = true
  await nextTick()
  focusControl(navCloseRef)
}

async function closeNav({ restoreFocus = true } = {}) {
  if (!navOpen.value) return
  navOpen.value = false
  if (restoreFocus) {
    await nextTick()
    focusControl(navToggleRef)
  }
}

function toggleNav() {
  if (navOpen.value) closeNav()
  else openNav()
}

function handleNavEscape(event) {
  if (!navOpen.value) return
  event.preventDefault()
  event.stopPropagation()
  closeNav()
}

function syncMobileViewport(event) {
  isMobile.value = event.matches
  if (!event.matches) closeNav({ restoreFocus: false })
}

onMounted(() => mobileQuery.addEventListener('change', syncMobileViewport))
onBeforeUnmount(() => mobileQuery.removeEventListener('change', syncMobileViewport))

watch(() => route.fullPath, () => closeNav({ restoreFocus: false }))

function roleLabel(code) {
  const m = { ADMIN: '管理员', SCHOOL: '驾校', COACH: '教练', STUDENT: '学员' }
  return m[code] || code
}

function logout() {
  store.clearAuth()
  router.push({ name: 'Home' })
}
</script>

<style scoped>
.layout-root {
  min-height: 100vh;
}
.aside {
  display: flex;
  flex-direction: column;
  background: linear-gradient(180deg, #0f172a 0%, #1e293b 100%);
  border-right: 1px solid rgba(148, 163, 184, 0.15);
}
.brand {
  position: relative;
  height: 56px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 0 16px;
  border-bottom: 1px solid rgba(148, 163, 184, 0.12);
  cursor: pointer;
}
/*
  品牌标识从"一根渐变竖条"换成汽车剪影：竖条不含任何业务含义，
  汽车图形一眼说明这是驾考/学车产品，且与首页顶栏使用同一个 BrandMark 组件。
*/
.brand-mark {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: 8px;
  background: linear-gradient(180deg, #38bdf8, #1450aa);
  color: #f8fafc;
}
.brand-text {
  color: #f8fafc;
  font-weight: 700;
  font-size: 16px;
  letter-spacing: 0.02em;
}
.side-menu {
  flex: 1;
  border-right: none;
  padding: 8px 0 12px;
}
.side-menu :deep(.el-menu-item) {
  margin: 2px 10px;
  border-radius: 8px;
}
.side-menu :deep(.el-menu-item.is-active) {
  background: rgba(56, 189, 248, 0.12) !important;
}
.aside-foot {
  padding: 12px 16px 16px;
  font-size: 12px;
  color: #64748b;
  text-align: center;
  border-top: 1px solid rgba(148, 163, 184, 0.1);
}
.right-col {
  min-width: 0;
}
.mobile-nav-toggle,
.mobile-nav-close,
.mobile-nav-overlay {
  display: none;
}
.header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 24px;
  border-bottom: 1px solid var(--ydt-border);
  background: var(--ydt-surface);
  box-shadow: 0 1px 0 rgba(15, 23, 42, 0.04);
}
.header-leading {
  display: flex;
  align-items: center;
  min-width: 0;
}
.header-title {
  font-size: 17px;
  font-weight: 600;
  color: var(--ydt-text);
  letter-spacing: 0.01em;
}
.header-right {
  display: flex;
  align-items: center;
  gap: 8px;
}
.nick {
  color: var(--ydt-text-secondary);
  font-size: 14px;
}
.main {
  background: var(--ydt-page-bg);
  padding: 20px 24px 28px;
}
.main-inner {
  max-width: 1400px;
  margin: 0 auto;
}

/*
 * 桌面端把导航钉在视口里（用户 2026-09-20）：此前 .aside 是 .layout-root 的 flex 子项，
 * 父级默认 align-items: stretch 把它拉到和整篇文档一样高，于是滚动条一拉，左侧目录就跟着走。
 * height: 100vh 是这条规则能生效的前提：cross size 一旦不是 auto，stretch 就退化为 flex-start，
 * 元素才拿回"可滑动余量"；只写 position: sticky 而不给高度，元素与容器等高，sticky 是 no-op。
 * 祖先链（#app → .layout-root）没有 overflow，满足 sticky 的第二个条件。
 * 栏内滚动不需要这里再声明：Element Plus 的 .el-aside 自带 overflow: auto。
 */
@media (min-width: 901px) {
  .aside {
    position: sticky;
    top: 0;
    align-self: flex-start;
    height: 100vh;
  }
}

@media (max-width: 900px) {
  .layout-root,
  .right-col {
    width: 100%;
    min-width: 0;
  }
  .aside {
    position: fixed;
    inset: 0 auto 0 0;
    z-index: 1001;
    height: 100dvh;
    transform: translateX(-100%);
    transition: transform 180ms ease;
    box-shadow: 12px 0 28px rgba(15, 23, 42, 0.24);
  }
  .aside.is-open {
    transform: translateX(0);
  }
  .side-menu {
    min-height: 0;
    overflow-y: auto;
  }
  .mobile-nav-toggle,
  .mobile-nav-close {
    display: inline-flex;
  }
  .mobile-nav-close {
    position: absolute;
    right: 8px;
    color: #cbd5e1;
  }
  .mobile-nav-overlay {
    display: block;
    position: fixed;
    inset: 0;
    z-index: 1000;
    padding: 0;
    border: 0;
    background: rgba(15, 23, 42, 0.42);
  }
  .header {
    gap: 12px;
    padding: 0 16px;
  }
  .header-leading {
    gap: 4px;
  }
  .header-title {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .header-right :deep(.el-divider--vertical),
  .nick {
    display: none;
  }
  .main {
    padding: 16px;
  }
}

@media (max-width: 560px) {
  .header {
    padding: 0 12px;
  }
  .main {
    padding: 12px;
  }
}
</style>
