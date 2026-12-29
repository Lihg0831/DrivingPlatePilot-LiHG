import { createRouter, createWebHistory } from 'vue-router'
import { ensureFreshAccessToken } from '@/api/authSession'
import { useUserStore } from '@/stores/user'
import { isJwtExpired } from '@/utils/jwt'
import routes from './routes'

function defaultWorkspacePath(role) {
  const m = {
    ADMIN: '/app/dashboard',
    SCHOOL: '/app/dashboard',
    COACH: '/app/my-students',
    STUDENT: '/app/my-driving',
  }
  return m[role] || '/app/my-driving'
}

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior(to, from, savedPosition) {
    if (savedPosition) return savedPosition
    if (to.path === from.path) return false
    return { top: 0, left: 0 }
  },
})

router.beforeEach(async (to, from, next) => {
  const store = useUserStore()
  if (to.meta.public) {
    if (store.token && (to.name === 'Login' || to.name === 'Register' || to.name === 'RegisterCoach' || to.name === 'RegisterSchool')) {
      if (!store.user) {
        try {
          await store.loadProfile({ silentError: true, skipUnauthorizedRedirect: true })
        } catch {
          store.clearAuth()
          return next()
        }
      }
      return next(defaultWorkspacePath(store.user?.roleCode))
    }
    return next()
  }
  if (!store.token || isJwtExpired(store.token)) {
    if (store.refreshToken) {
      const freshToken = await ensureFreshAccessToken()
      if (!freshToken) {
        return next({ name: 'Login', query: { redirect: to.fullPath } })
      }
    } else {
      if (store.token) {
        store.clearAuth()
      }
      return next({ name: 'Login', query: { redirect: to.fullPath } })
    }
  }
  if (!store.user) {
    try {
      await store.loadProfile()
    } catch {
      store.clearAuth()
      return next({ name: 'Login' })
    }
  }
  const need = to.meta.roles
  if (need?.length && !need.includes(store.user.roleCode)) {
    return next({ path: defaultWorkspacePath(store.user.roleCode) })
  }
  next()
})

export default router
export { defaultWorkspacePath }
