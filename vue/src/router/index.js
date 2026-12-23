import { createRouter, createWebHistory } from 'vue-router'
import { useUserStore } from '@/stores/user'
import routes from './routes'

function defaultWorkspacePath(role) {
  const m = {
    ADMIN: '/app/dashboard',
    SCHOOL: '/app/dashboard',
    COACH: '/app/my-students',
    STUDENT: '/app/appointments',
  }
  return m[role] || '/app/appointments'
}

const router = createRouter({ history: createWebHistory(), routes })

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
  if (!store.token) {
    return next({ name: 'Login', query: { redirect: to.fullPath } })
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
